package it.gesy.herobrine;

import org.bukkit.*;
import org.bukkit.block.data.BlockData;
import org.bukkit.generator.ChunkGenerator;
import java.nio.file.*;
import java.util.*;
import java.io.IOException;

/** Plugin-owned empty dimension. Only areas reserved here may be cleared. */
final class Limbo {
    static final int FLOOR=64, BELOW=12, HEIGHT=40;
    private final HerobrineLegendPlugin plugin;
    private final Path folder;
    private final Map<Integer,Area> areas=new HashMap<>();
    private int turn;
    World world;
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
    void resumeCleanup(){
        String name=plugin.getConfig().getString(DreamClock.L+"world-name","herobrine_limbo");
        if(!name.matches("[a-zA-Z0-9_-]{1,48}") || !Files.isRegularFile(folder.resolve("owner-"+name)))return;
        try(var pending=Files.newDirectoryStream(folder,"*.area")){
            if(pending.iterator().hasNext())open();
        }catch(Exception|LinkageError e){plugin.getLogger().warning("Pending Limbo cleanup: "+e);}
    }
    private void rule(World w,String key,String value){
        try{
            if(!w.setGameRuleValue(key,value))plugin.getLogger().fine("Unsupported Limbo rule: "+key);
        }catch(IllegalArgumentException ignored){}
    }
    void open() throws IOException {
        if(world!=null) return;
        String name=plugin.getConfig().getString(DreamClock.L+"world-name","herobrine_limbo");
        if(!name.matches("[a-zA-Z0-9_-]{1,48}")) throw new IOException("Invalid limbo world name");
        Files.createDirectories(folder);
        Path marker=folder.resolve("owner-"+name);
        World existing=Bukkit.getWorld(name);
        boolean known=Files.isRegularFile(marker);
        if(!known && (existing!=null || Files.exists(Bukkit.getWorldContainer().toPath().resolve(name))))
            throw new IOException("Refusing to use an existing unowned world: "+name);
        World w=existing!=null?existing:new WorldCreator(name).environment(World.Environment.NETHER)
                .generator(new VoidGenerator()).generateStructures(false).createWorld();
        if(w==null || w.getEnvironment()!=World.Environment.NETHER || w==Bukkit.getWorlds().getFirst())
            throw new IOException("Could not create separate Nether environment");
        if(known && !Files.readString(marker).equals(w.getUID().toString()))
            throw new IOException("Limbo world ID mismatch");
        if(!known) Files.writeString(marker,w.getUID().toString(),StandardOpenOption.CREATE_NEW);
        w.setAutoSave(false);
        rule(w,"doMobSpawning","false");
        rule(w,"doFireTick","false");
        rule(w,"randomTickSpeed","0");
        // The Nether environment supplies the atmosphere. It has no writable world clock.
        world=w;
        plugin.getLogger().info("Limbo ready: "+name+" ("+(known?"reopened":"created")+")");
        try(var stream=Files.newDirectoryStream(folder,w.getUID()+"-*.area")){
            for(Path path:stream){
                String[] parts=Files.readString(path).split(",");
                int slot=Integer.parseInt(parts[0]),radius=Integer.parseInt(parts[1]);
                if(slot<1 || slot>20000 || radius<8 || radius>64 || !path.equals(mark(slot))) continue;
                Area orphan=new Area(slot,radius,null);
                orphan.release();
                areas.put(slot,orphan);
            }
        }
    }
    private Path mark(int slot){return folder.resolve(world.getUID()+"-"+slot+".area");}
    Area allocate(Location head)throws IOException {
        open();
        int slot=1;
        while(areas.containsKey(slot)) slot++;
        int radius=Math.clamp(plugin.getConfig().getInt(DreamClock.L+"copy-radius",64),8,64);
        Area a=new Area(slot,radius,head.clone());
        Files.writeString(mark(slot),slot+","+radius,StandardOpenOption.CREATE_NEW);
        areas.put(slot,a);
        return a;
    }
    void tick(){
        if(areas.isEmpty())return;
        var jobs=areas.values().stream().filter(a->a.cleaning || !a.ready).toList();
        if(jobs.isEmpty())return;
        long end=System.nanoTime()+5_000_000L;
        for(int i=0;i<jobs.size();i++){
            var a=jobs.get(Math.floorMod(turn++,jobs.size()));
            try {
                if(a.cleaning && world.getPlayers().stream().anyMatch(p->Math.abs(p.getLocation().getX()-a.cx)<a.radius+2))continue;
                if(a.step(Math.min(end,System.nanoTime()+Math.max(500000L,5000000L/jobs.size())))){
                    if(a.cleaning){
                        a.unpin();
                        Files.deleteIfExists(mark(a.slot));
                        areas.remove(a.slot);
                    } else a.ready=true;
                }
            }catch(Exception e){
                plugin.getLogger().warning("Limbo area "+a.slot+" failed: "+e);
                if(a.cleaning){a.unpin();a.ready=true;a.cleaning=false;}
                else {a.failed=true;a.release();}
            }
            if(System.nanoTime()>=end)break;
        }
    }
    void close(){
        for(Area a:areas.values()) a.unpin();
        if(world!=null && world.getPlayers().isEmpty()) Bukkit.unloadWorld(world,false);
    }
    final class Area {
        final int slot,radius,cx,size;
        final Location source;
        final Map<Long,Chunk> pinned=new HashMap<>();
        final Map<Long,ChunkSnapshot> snapshots=new HashMap<>();
        boolean ready,cleaning,failed;
        int cursor,limit;
        Area(int slot,int radius,Location head){
            this.slot=slot; this.radius=radius; this.source=head; cx=slot*1024; size=radius*2;
            limit=size*size*HEIGHT;
        }
        Location bed(){return new Location(world,cx+.5,FLOOR,.5);}
        boolean contains(Location pos){
            return pos.getWorld()==world && Math.abs(pos.getX()-cx)<radius-1 && Math.abs(pos.getZ())<radius-1
                    && pos.getY()>FLOOR-BELOW && pos.getY()<FLOOR+HEIGHT-BELOW-1;
        }
        void release(){
            if(cleaning)return;
            cleaning=true;
            ready=false;
            snapshots.clear();
            if(source!=null) limit=Math.min(limit,cursor+1);
            cursor=0;
        }
        void unpin(){
            for(Chunk c:pinned.values())c.removePluginChunkTicket(plugin);
            pinned.clear();
        }
        boolean step(long end){
            // Column major, each chunk snapshot contains block states only.
            while(cursor<limit){
                int column=cursor/HEIGHT, dx=column%size-radius,dz=column/size-radius;
                int x=cx+dx,z=dz;
                long destKey=((long)(x>>4)<<32)^((z>>4)&0xffffffffL);
                if(!pinned.containsKey(destKey)){
                    Chunk dest=world.getChunkAt(x>>4,z>>4);
                    dest.addPluginChunkTicket(plugin);
                    pinned.put(destKey,dest);
                }
                ChunkSnapshot snap=null;
                int sx=0,sz=0;
                if(!cleaning){
                    sx=source.getBlockX()+dx;sz=source.getBlockZ()+dz;
                    long key=((long)(sx>>4)<<32)^((sz>>4)&0xffffffffL);
                    snap=snapshots.get(key);
                    if(snap==null){
                        var c=source.getWorld().getChunkAt(sx>>4,sz>>4,false);
                        if(c!=null && c.isLoaded())snap=c.getChunkSnapshot(false,false,false);
                        if(snap==null) throw new IllegalStateException("Missing source chunk");
                        snapshots.put(key,snap);
                    }
                }
                int stop=Math.min(limit,(column+1)*HEIGHT);
                while(cursor<stop){
                    int dy=cursor%HEIGHT-BELOW;
                    int y=FLOOR+dy;
                    if(cleaning){
                        var b=world.getBlockAt(x,y,z);
                        if(!b.isEmpty())b.setType(Material.AIR,false);
                    } else {
                        int sy=source.getBlockY()+dy;
                        if(sy>=source.getWorld().getMinHeight() && sy<source.getWorld().getMaxHeight()){
                            Material mat=snap.getBlockType(sx&15,sy,sz&15);
                            if(!mat.isAir() && mat!=Material.END_PORTAL && mat!=Material.END_GATEWAY
                                    && mat!=Material.NETHER_PORTAL && mat!=Material.SPAWNER
                                    && mat!=Material.TRIAL_SPAWNER && mat!=Material.VAULT){
                                BlockData data=snap.getBlockData(sx&15,sy,sz&15);
                                world.getBlockAt(x,y,z).setBlockData(data,false);
                            }
                        }
                    }
                    cursor++;
                }
                if(System.nanoTime()>=end) break;
            }
            if(cursor>=limit){snapshots.clear();return true;}
            return false;
        }
    }
}
