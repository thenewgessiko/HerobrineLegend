package it.gesy.herobrine;

import org.bukkit.*;
import org.bukkit.generator.ChunkGenerator;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.io.IOException;

/** One reusable, isolated world shell per concurrent dream. No region writes while loaded. */
final class Limbo {
    private final HerobrineLegendPlugin plugin;
    private final Path folder;
    private final Map<Integer,Area> areas=new HashMap<>();
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"Herobrine-Limbo-copy");t.setDaemon(true);return t;
    });
    private String prefix;
    Limbo(HerobrineLegendPlugin plugin){
        this.plugin=plugin;
        folder=plugin.getDataFolder().toPath().resolve("limbo");
    }
    static final class VoidGenerator extends ChunkGenerator {
        @Override public Location getFixedSpawnLocation(World w,Random random){return new Location(w,0,80,0);}
        @Override public boolean shouldGenerateNoise(){return false;}
        @Override public boolean shouldGenerateSurface(){return false;}
        @Override public boolean shouldGenerateCaves(){return false;}
        @Override public boolean shouldGenerateDecorations(){return false;}
        @Override public boolean shouldGenerateMobs(){return false;}
        @Override public boolean shouldGenerateStructures(){return false;}
    }
    boolean owns(World w){
        return w!=null && prefix!=null && w.getName().startsWith(prefix);
    }
    // Only touch an opened, ownership-checked snapshot. Never match by name alone.
    void tint(Chunk chunk){
        if(areas.isEmpty())return;
        World world=chunk.getWorld();
        for(Area a:areas.values()){
            if(a.world==world && a.fog && !a.cleaning){
                LimboFog.paint(world,chunk);
                return;
            }
        }
    }
    private void init()throws IOException{
        if(prefix!=null)return;
        Files.createDirectories(folder);
        String name=plugin.getConfig().getString(DreamClock.L+"world-name","herobrine_limbo");
        if(!name.matches("[a-z0-9_-]{1,48}"))throw new IOException("Invalid limbo world name");
        Path id=folder.resolve("full-id");
        if(!Files.exists(id))Files.writeString(id,UUID.randomUUID().toString(),StandardOpenOption.CREATE_NEW);
        prefix=name+"_full_"+UUID.fromString(Files.readString(id)).toString().substring(0,12)+"_";
    }
    private void checkDetached(Path dest)throws IOException{
        for(World active:Bukkit.getWorlds()){
            Path base=active.getWorldFolder().toPath();
            for(Path region:List.of(base.resolve("region"),base.resolve("dimensions/minecraft/overworld/region"))){
                if(Files.exists(region) && Files.isSameFile(region,dest))throw new IOException("Refusing to edit a loaded world");
            }
        }
    }
    void resumeCleanup(){
        try{
            init();
            try(var entries=Files.newDirectoryStream(folder,prefix+"*.owner")){
                for(var path:entries){
                    String key=path.getFileName().toString().replace(".owner","");
                    if(Bukkit.getWorld(key)!=null)continue;
                    var info=Files.readAllLines(path);
                    if(info.size()!=2)continue;
                    var dir=Path.of(info.get(1)).toRealPath();
                    if(!dir.getFileName().toString().equals(key))continue;
                    checkDetached(dir.resolve("region"));
                    RegionCopy.clear(dir.resolve("region"),UUID.fromString(info.get(0)).toString());
                }
            }
        }catch(Exception e){plugin.getLogger().warning("Limbo recovery: "+e);}
    }
    private final LimboStandby<Area> standby=new LimboStandby<>();
    private World origin;
    private LimboTerrain terrain;
    private CompletableFuture<Void> capture;
    private boolean ready,requested;
    private volatile boolean closed;
    boolean enabled(){
        var c=plugin.getConfig();
        return c.getBoolean("nightmares.enabled",true) && c.getBoolean(DreamClock.L+"enabled",true);
    }
    boolean isOrigin(World world){return origin==world && origin!=null;}
    void requestSave(){if(enabled())requested=true;}
    void maintain(boolean waiting){
        var config=plugin.getConfig();
        if(!enabled())return;
        if(origin==null){
            origin=Bukkit.getWorlds().stream().filter(w->w.getEnvironment()==World.Environment.NORMAL && !owns(w)).findFirst().orElse(null);
            if(origin==null)return;
            terrain=new LimboTerrain(folder.resolve("terrain").resolve(origin.getUID().toString()));
            requested=true;
        }
        if(capture!=null && capture.isDone()){
            try{
                capture.join();
                ready=true;
                standby.reset(Area::release);
                plugin.getLogger().info("Limbo terrain updated from "+origin.getName());
            }catch(CompletionException ex){
                ready=terrain.available();
                plugin.getLogger().warning("Limbo terrain update failed: "+ex.getCause()+
                    (ready?" Keeping previous snapshot.":" Run save-all to retry."));
            }
            capture=null;
        }
        if(requested && capture==null){
            requested=false;
            Path source=origin.getWorldFolder().toPath();
            long timeout=TimeUnit.SECONDS.toNanos(Math.clamp(config.getInt(DreamClock.L+"copy-timeout-seconds",600),30,3600));
            plugin.getLogger().info("Capturing saved terrain for Limbo from "+origin.getName());
            capture=CompletableFuture.runAsync(()->{
                long start=System.nanoTime();
                try{terrain.capture(source,()->closed || System.nanoTime()-start>=timeout);}
                catch(IOException ex){throw new CompletionException(ex);}
            },worker);
        }
        if(!ready || capture!=null)return;
        long now=System.nanoTime();
        Area pending=standby.building();
        if(pending!=null){
            if(pending.ready){
                standby.publish(now,Area::release);
                plugin.getLogger().info("Limbo standby ready: "+pending.name);
            }else if(pending.failed || pending.cleaning ||
                    standby.expired(now,Math.clamp(config.getInt(DreamClock.L+"copy-timeout-seconds",600),30,3600))){
                pending.release();
                standby.failed(now);
                plugin.getLogger().warning("Limbo refresh failed or timed out. "+
                        (standby.hasReady()?"Keeping previous ready copy.":"No previous ready copy.")+" Retrying private copy only.");
            }
        }
        // Replenish the private world only from frozen terrain.
        if(waiting || !config.getBoolean(DreamClock.L+"preload",true) || !standby.due(now)
                || areas.values().stream().anyMatch(a->a.claimed || a.cleaning))return;
        try{standby.begin(create(origin.getSpawnLocation()),now);}
        catch(Exception|LinkageError err){
            standby.failed(now);
            plugin.getLogger().warning("Limbo preload unavailable: "+err);
        }
    }
    Area allocate(Location head)throws IOException{
        if(!isOrigin(head.getWorld()))throw new IOException("Limbo snapshot belongs to another world");
        if(capture!=null)return null;
        if(!ready)throw new IOException("No Limbo snapshot. Run save-all.");
        Area a=standby.take();
        if(a==null || a.failed || a.cleaning)return fresh(head);
        a.claimed=true;

        a.source=head.clone();
        plugin.getLogger().info("Limbo reserved "+a.name+(a.ready?" (ready)":" (copy in progress)"));
        return a;
    }
    private Area fresh(Location head)throws IOException{
        var a=create(head);
        a.claimed=true;
        return a;
    }
    private Area create(Location head)throws IOException{
        init();
        int slot=1;
        while(areas.containsKey(slot))slot++;
        var a=new Area(slot,head.clone());
        areas.put(slot,a);
        try{a.begin();return a;}
        catch(Exception|LinkageError e){a.release();throw e;}
    }
    void tick(){
        for(Area a:List.copyOf(areas.values())){
            if(a.job!=null && !a.job.isDone())continue;
            try{
                if(a.cleaning){
                    if(a.world!=null && (!a.world.getPlayers().isEmpty() || !Bukkit.unloadWorld(a.world,false)))continue;
                    a.world=null;
                    if(a.marked){checkDetached(a.dest);RegionCopy.clear(a.dest,a.token);}
                    areas.remove(a.slot);
                }else if(!a.ready && a.job!=null){
                    var result=a.job.join();
                    a.open();
                    plugin.getLogger().info("Limbo ready: "+a.name+" ("+result.files()+" region files, "+result.bytes()+" bytes, "+result.retries()+" region retries)");
                    a.ready=true;
                }
            }catch(Exception|LinkageError e){
                plugin.getLogger().warning("Limbo "+a.name+": "+e);
                if(a.cleaning){a.marked=false;areas.remove(a.slot);}
                else {a.failed=true;a.release();}
            }
        }
    }
    void close(){
        closed=true;
        for(Area a:areas.values())a.release();
        worker.shutdown();
        tick();
    }
    final class Area {
        final int slot;
        final String name;
        Location source;
        boolean claimed;
        World world;
        String token;
        Path dest;
        boolean marked,ready,failed,fog;
        volatile boolean cleaning;
        CompletableFuture<RegionCopy.Result> job;
        Area(int slot,Location head){this.slot=slot;source=head;name=prefix+slot;}
        private World load()throws IOException{
            if(Bukkit.getWorld(name)!=null)throw new IOException("World already loaded: "+name);
            World w=new WorldCreator(name).environment(World.Environment.NORMAL)
                    .generator(new VoidGenerator()).generateStructures(false).createWorld();
            if(w==null || w==source.getWorld() || w==Bukkit.getWorlds().getFirst()
                    || !name.equals(w.getName()) || w.getEnvironment()!=World.Environment.NORMAL)
                throw new IOException("Invalid dream world");
            return w;
        }
        void begin()throws IOException{
            World original=source.getWorld();
            Path record=folder.resolve(name+".owner");
            if(Bukkit.getWorld(name)!=null)throw new IOException("Occupied world "+name);
            if(!Files.exists(record)){
                if(Files.exists(Bukkit.getWorldContainer().toPath().resolve(name)))throw new IOException("Unowned world "+name);
                world=load();
                Path base=world.getWorldFolder().toPath().toRealPath();
                if(!base.getFileName().toString().equals(name) || base.equals(original.getWorldFolder().toPath().toRealPath()))
                    throw new IOException("Unsafe world path "+base);
                token=world.getUID().toString();
                if(!Bukkit.unloadWorld(world,false))throw new IOException("Failed to unload new Limbo");
                world=null;
                dest=base.resolve("region");
                Files.createDirectories(dest);
                if(Files.isSymbolicLink(dest))throw new IOException("Linked region directory");
                Files.writeString(dest.resolve(RegionCopy.OWNER),token,StandardOpenOption.CREATE_NEW);
                Files.writeString(record,token+"\n"+base,StandardOpenOption.CREATE_NEW);
            }else{
                var lines=Files.readAllLines(record);
                token=UUID.fromString(lines.getFirst()).toString();
                var base=Path.of(lines.get(1)).toRealPath();
                if(!base.getFileName().toString().equals(name))throw new IOException("Unexpected region path");
                dest=base.resolve("region");
            }

            checkDetached(dest);

            RegionCopy.clear(dest,token);
            marked=true;

            plugin.getLogger().info("Preparing full Limbo snapshot "+name);
            job=CompletableFuture.supplyAsync(()->{
                try{return terrain.cloneInto(dest,token,()->cleaning || closed);}
                catch(IOException e){throw new CompletionException(e);}
            },worker);
        }
        void open()throws IOException{
            world=load();
            if(!world.getUID().toString().equals(token) || !Files.isSameFile(world.getWorldFolder().toPath().resolve("region"),dest))
                throw new IOException("Limbo world changed");
            world.setAutoSave(false);
            fog=plugin.getConfig().getBoolean(DreamClock.L+"nether-fog",true);
            if(fog){
                LimboFog.limitView(world,plugin.getLogger());
                for(Chunk chunk:world.getLoadedChunks())tint(chunk);
            }
            for(String key:List.of("doMobSpawning","doFireTick","commandBlocksEnabled","doWeatherCycle"))
                try{world.setGameRuleValue(key,"false");}catch(IllegalArgumentException ignored){}
            try{world.setGameRuleValue("randomTickSpeed","0");}catch(IllegalArgumentException ignored){}
        }
        boolean matchesBed(){
            if(!(source.getBlock().getBlockData() instanceof org.bukkit.block.data.type.Bed actual))return false;
            var head=bed().getBlock();
            return head.getType()==source.getBlock().getType()
                    && head.getBlockData() instanceof org.bukkit.block.data.type.Bed b
                    && b.getPart()==org.bukkit.block.data.type.Bed.Part.HEAD && b.getFacing()==actual.getFacing()
                    && head.getRelative(b.getFacing().getOppositeFace()).getBlockData() instanceof org.bukkit.block.data.type.Bed foot
                    && foot.getPart()==org.bukkit.block.data.type.Bed.Part.FOOT && foot.getFacing()==b.getFacing();
        }
        Location bed(){var loc=source.clone();loc.setWorld(world);return loc;}
        boolean contains(Location pos){
            return world!=null && pos.getWorld()==world && pos.getY()>=world.getMinHeight() && pos.getY()<world.getMaxHeight()
                    && world.getWorldBorder().isInside(pos);
        }
        void release(){cleaning=true;ready=false;}
    }
}
