package it.gesy.herobrine;

import com.github.retrooper.packetevents.PacketEvents;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Bed;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.block.*;
import org.bukkit.potion.*;
import org.bukkit.configuration.file.YamlConfiguration;
import java.nio.file.*;
import java.util.*;
import static it.gesy.herobrine.DreamClock.Kind.*;
import static it.gesy.herobrine.DreamClock.seconds;

final class Nightmares implements Listener {
    private final HerobrineLegendPlugin plugin;
    private final EncounterState state;
    private final HerobrineController live;
    private final Limbo limbo;
    private final DreamPackets packets=new DreamPackets();
    private final Map<UUID,Session> sessions=new HashMap<>();
    private final Map<UUID,Long> nights=new HashMap<>();
    private final Set<UUID> recovering=new HashSet<>();
    private final Path returns;
    private long tick;
    Nightmares(HerobrineLegendPlugin plugin,EncounterState state,HerobrineController live){
        this.plugin=plugin;this.state=state;this.live=live;
        limbo=new Limbo(plugin);
        returns=plugin.getDataFolder().toPath().resolve("returns");
    }
    void start(){
        Bukkit.getPluginManager().registerEvents(this,plugin);
        PacketEvents.getAPI().getEventManager().registerListener(packets);
        Bukkit.getScheduler().runTaskTimer(plugin,this::update,1,1);
        for(Player p:Bukkit.getOnlinePlayers())recover(p);
    }
    boolean contains(Player p){return sessions.containsKey(p.getUniqueId()) || recovering.contains(p.getUniqueId());}
    void stopAll(){
        for(Session s:List.copyOf(sessions.values()))s.finish(false);
    }
    void close(){
        stopAll();
        PacketEvents.getAPI().getEventManager().unregisterListener(packets);
        limbo.close();
    }
    private void update(){
        if(++tick==1)limbo.resumeCleanup();
        limbo.tick();
        if(!state.isActive())nights.clear();
        for(Session s:List.copyOf(sessions.values())){
            try{
                if(!state.isActive() || s.p.isDead() || !s.p.isOnline() || !(s.bed.getBlock().getBlockData() instanceof Bed)
                        || s.p.getWorld()!=(s.transferred?limbo.world:s.bed.getWorld())) s.finish(false);
                else s.step(System.nanoTime());
            }catch(Exception|LinkageError err){
                plugin.getLogger().log(java.util.logging.Level.WARNING,"Nightmare aborted",err);
                s.finish(false);
            }
        }
        if(tick%20==0)for(UUID id:List.copyOf(recovering)){
            var p=Bukkit.getPlayer(id);
            if(p!=null)recover(p);
        }
    }
    private Location head(Block block){
        if(block.getBlockData() instanceof Bed b && b.getPart()==Bed.Part.FOOT)block=block.getRelative(b.getFacing());
        return block.getLocation().add(.5,0,.5);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void reserve(PlayerBedEnterEvent event){
        Location at=head(event.getBed());
        if(contains(event.getPlayer()) || sessions.values().stream().anyMatch(s->s.bed.equals(at)))event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void enter(PlayerBedEnterEvent event){
        if(event.getBedEnterResult()!=PlayerBedEnterEvent.BedEnterResult.OK || !state.isActive())return;
        Player p=event.getPlayer();
        World w=p.getWorld();
        var anchor=state.getAnchor();
        if(anchor==null || w!=anchor.getWorld() || w.getEnvironment()!=World.Environment.NORMAL
                || w.getTime()<12542 || w.getTime()>23460 || live.busy(p) || contains(p))return;
        var kind=DreamClock.select(plugin.getHorrorManager().getFear(p),plugin.getConfig());
        if(kind==null || (kind!=REST && !live.supportsImpostor(p)))return;
        long day=Math.floorDiv(w.getFullTime(),24000);
        if(plugin.getConfig().getBoolean("nightmares.once-per-night",true)
                && Objects.equals(nights.get(p.getUniqueId()),day))return;
        var session=new Session(p,head(event.getBed()),kind);
        sessions.put(p.getUniqueId(),session);
        nights.put(p.getUniqueId(),day);
    }
    @EventHandler public void leave(PlayerBedLeaveEvent e){
        Session s=sessions.get(e.getPlayer().getUniqueId());
        if(s!=null && !s.waking && System.nanoTime()-s.created<seconds(4)
                && e.getPlayer().getWorld()==s.bed.getWorld() && s.bed.getWorld().getTime()>12541)s.cancel=true;
    }
    private Path file(Player p){return returns.resolve(p.getUniqueId()+".yml");}
    private void remember(Player p,Location at)throws Exception{
        Files.createDirectories(returns);
        var data=new YamlConfiguration();
        data.set("bed",at);
        Path temp=Files.createTempFile(returns,"bed",".tmp");
        try{
            data.save(temp.toFile());
            Files.move(temp,file(p),StandardCopyOption.ATOMIC_MOVE);
        }finally{Files.deleteIfExists(temp);}
    }
    private Location safe(Location bed){
        for(int r=0;r<=3;r++)for(int x=-r;x<=r;x++)for(int z=-r;z<=r;z++)for(int dy:new int[]{0,1,-1,2}){
            Location at=bed.clone().add(x,dy,z);
            var b=at.getBlock();
            var floor=b.getRelative(0,-1,0);
            if(floor.getBlockData() instanceof Bed)at.subtract(0,.4375,0);
            else if(!floor.getType().isSolid() || floor.getType()==Material.MAGMA_BLOCK || floor.getType()==Material.CACTUS)continue;
            if(b.isEmpty() && b.getRelative(0,1,0).isEmpty())return at;
        }
        return bed.getWorld().getSpawnLocation();
    }
    private void recover(Player p){
        if(!Files.exists(file(p))){recovering.remove(p.getUniqueId());return;}
        recovering.add(p.getUniqueId());
        if(!p.isOnline() || p.isDead())return;
        try{
            var at=YamlConfiguration.loadConfiguration(file(p).toFile()).getLocation("bed");
            if(at==null || at.getWorld()==null || at.getWorld()==limbo.world)throw new IllegalStateException("Missing return world");
            Location destination=safe(at);
            if(!p.teleport(destination) || p.getWorld()!=at.getWorld()
                    || destination.distanceSquared(p.getLocation())>4)return;
            p.setFallDistance(0);
            p.saveData();
            Files.deleteIfExists(file(p));
            live.afterWake(p);
            recovering.remove(p.getUniqueId());
        }catch(Exception ex){if(tick%100==0)plugin.getLogger().warning("Pending return for "+p.getName()+": "+ex);}
    }
    @EventHandler public void join(PlayerJoinEvent e){
        Player p=e.getPlayer();
        if(Files.exists(file(p))){
            recovering.add(p.getUniqueId());
            Bukkit.getScheduler().runTask(plugin,()->recover(p));
        }
    }
    @EventHandler public void quit(PlayerQuitEvent e){
        var s=sessions.get(e.getPlayer().getUniqueId());
        if(s!=null)s.finish(false);
        recovering.remove(e.getPlayer().getUniqueId());
    }
    private final class Session {
        final Player p;
        final UUID id;
        final Location bed;
        final DreamClock.Kind kind;
        final long created=System.nanoTime(), duration;
        final DreamClock clock;
        final long oldTime;
        final boolean relative;
        final int oldAir,oldFire;
        boolean cancel,waking,transferred,internal,started,finished,blackout;
        HerobrineController actor;
        PacketAvatar body;
        MirrorReplay.Gear gear;
        Limbo.Area area;
        int previous=-1;
        Session(Player p,Location bed,DreamClock.Kind kind){
            this.p=p;this.id=p.getUniqueId();this.bed=bed;this.kind=kind;
            oldTime=p.getPlayerTimeOffset();relative=p.isPlayerTimeRelative();
            oldAir=p.getRemainingAir();oldFire=p.getFireTicks();
            duration=seconds(Math.clamp(plugin.getConfig().getInt(kind.path+"duration-seconds",kind.seconds),2,180));
            clock=new DreamClock(created,plugin.getConfig());
        }
        void rise(){
            waking=true;
            if(p.isSleeping())p.wakeup(false);
        }
        void sound(String key,float pitch){
            p.playSound(p.getLocation(),"minecraft:"+key,1f,pitch);
        }
        void beat(int frame,int period){
            if(frame%period==0 || frame%period==5)sound("entity.warden.heartbeat",frame%period==0?.8f:.92f);
        }
        void steps(int frame,double distance){
            if(frame%10!=0)return;
            var at=p.getLocation();
            double a=Math.toRadians(at.getYaw());
            p.playSound(at.add(Math.sin(a)*distance,0,-Math.cos(a)*distance),"minecraft:block.stone.step",1,.7f);
        }
        void dark(PotionEffectType effect,int ticks){
            if(!p.hasPotionEffect(effect))p.addPotionEffect(new PotionEffect(effect,ticks,0,false,false,false));
        }
        void step(long now)throws Exception{
            if(cancel){finish(false);return;}
            if(previous<0 && area==null && !p.isSleeping()){finish(false);return;}
            if(kind==LIMBO){limboStep(now);return;}
            long elapsed=now-created;
            if(elapsed>=duration){finish(true);return;}
            int f=(int)(elapsed*kind.seconds*20/duration);
            if(previous==f)return;
            if(previous<0){
                p.setPlayerTime(18000,false);
                if(kind==PARALYSIS)rise();
                sound("ambient.cave",.68f);
            }
            if(kind==REST){
                beat(f,40); steps(f,Math.max(1,8-f/20.0));
            }else if(kind==BEDSIDE){
                if(f<160)steps(f,Math.max(1,8-f/20.0));
                if(previous<130 && f>=130)dark(PotionEffectType.DARKNESS,45);
                if(f>=160 && actor==null){
                    rise();
                    var foot=((Bed)bed.getBlock().getBlockData()).getFacing().getOppositeFace();
                    actor=live.dreamActor(p,2,bed.clone().add(foot.getDirection().multiply(2)));
                }
                if(f>=220 && f<260)actor.dreamPitch((f-220)*1.5f);
                if(previous<260 && f>=260){actor.dreamPitch(0);sound("entity.warden.roar",.65f);}
                if(previous<280 && f>=280)dark(PotionEffectType.BLINDNESS,20);
            }else{
                beat(f,f<140?36:f<280?24:14);
                if(actor==null)actor=live.dreamActor(p,5,null);
                if(f<320)actor.dreamMove(.013);
                else actor.dreamPitch(Math.min(50,f-320));
                if(previous<370 && f>=370){sound("entity.enderman.stare",.6f);dark(PotionEffectType.DARKNESS,30);}
            }
            previous=f;
        }
        void limboStep(long now)throws Exception{
            var phase=clock.advance(now);
            if(phase==DreamClock.Phase.TIMEOUT || (area!=null && area.failed)){
                plugin.getLogger().warning("Limbo preparation interrupted for "+p.getName());
                finish(false);return;
            }
            if(phase==DreamClock.Phase.WAKE){finish(true);return;}
            if(area==null){area=limbo.allocate(bed);return;}
            if(!area.ready)return;
            if(!transferred){
                if(!(area.bed().getBlock().getBlockData() instanceof Bed))throw new IllegalStateException("Bed copy unavailable");
                rise();
                var home=bed.clone();
                home.setYaw(p.getLocation().getYaw());
                remember(p,home);
                if(plugin.getConfig().getBoolean(DreamClock.L+"sleeping-clone",true)){
                    body=live.sleeper(p,bed);gear=MirrorReplay.Gear.capture(p);
                }
                if(!p.hasPotionEffect(PotionEffectType.BLINDNESS)){
                    dark(PotionEffectType.BLINDNESS,60);blackout=true;
                }
                Location to=area.bed().add(0,.5625,0);
                to.setYaw(home.getYaw());
                clock.transferring();
                packets.pending.put(id,clock);
                internal=true;
                try{transferred=p.teleport(to) && p.getWorld()==limbo.world;}
                finally{internal=false;}
                if(!transferred){finish(false);return;}
                p.setFallDistance(0);
                syncBody();
                return;
            }
            if(tick%5==0)syncBody();
            if(!area.contains(p.getLocation())){finish(false);return;}
            if(phase==DreamClock.Phase.WAITING || phase==DreamClock.Phase.STABILIZING){
                if(blackout && tick%20==0)p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS,60,0,false,false,false));
                return;
            }
            if(!started){
                started=true;
                packets.pending.remove(id);
                clearBlackout();
                sound("ambient.cave",.66f);
            }
            int f=(int)(clock.elapsed(now)/50_000_000L);
            if(f==previous)return;
            if(plugin.getConfig().getBoolean(DreamClock.L+"ash-particles",true) && f%4==0)
                p.spawnParticle(Particle.ASH,p.getEyeLocation(),22,6,3,6,.02);
            if(plugin.getConfig().getBoolean(DreamClock.L+"nether-sounds",true) && f%160==0)
                sound("ambient.nether_wastes.mood",.75f);
            // Keep the build-up in the last 15 seconds before the chase.
            int cue=f-(int)(clock.hunt/50_000_000L)+300;
            if(cue>=0 && cue<200)steps(cue,Math.max(1,11-cue/20.0));
            if(cue>=200 && phase!=DreamClock.Phase.CHASING)beat(cue-200,18);
            if(phase==DreamClock.Phase.CHASING){
                if(actor==null){actor=live.dreamActor(p,java.util.concurrent.ThreadLocalRandom.current().nextInt(8,13),null);sound("ambient.cave",.55f);}
                if(actor.dreamMove(.32)){sound("entity.enderman.teleport",.6f);finish(true);return;}
            }
            previous=f;
        }
        void syncBody(){
            if(body==null)return;
            Set<Object> current=new HashSet<>();
            for(Player v:bed.getWorld().getPlayers()){
                if(v==p || !v.canSee(p) || v.getLocation().distanceSquared(bed)>48*48 || !live.supportsImpostor(v))continue;
                Object ch=PacketEvents.getAPI().getPlayerManager().getChannel(v);
                if(ch==null)continue;
                current.add(ch);
                if(!body.hasSpawned(ch)){body.sleeping(ch,p.getName(),bed);gear.apply(body);}
            }
            for(Object ch:List.copyOf(body.getChannels()))if(!current.contains(ch))body.despawn(ch);
        }
        void clearBlackout(){
            if(blackout){p.removePotionEffect(PotionEffectType.BLINDNESS);blackout=false;}
        }
        void finish(boolean normal){
            if(finished)return;
            finished=true;
            sessions.remove(id);
            packets.pending.remove(id);
            if(!normal)nights.remove(id);
            try{
                if(actor!=null)actor.hideDream(normal);
            }catch(RuntimeException ex){plugin.getLogger().warning("Dream despawn: "+ex);}
            try{
                if(body!=null)body.despawnAll();
            }catch(RuntimeException ex){plugin.getLogger().warning("Sleeper despawn: "+ex);}
            try{
                if(p.isOnline()){
                    rise();
                    clearBlackout();
                    if(kind!=LIMBO && p.getWorld()==bed.getWorld())p.setPlayerTime(oldTime,relative);
                    if(transferred){
                        p.setFallDistance(0);p.setRemainingAir(oldAir);p.setFireTicks(oldFire);
                    }
                }
            }finally{
                if(normal && kind!=LIMBO)live.afterWake(p);
                if(area!=null)area.release();
                if(kind==LIMBO && Files.exists(file(p)))recover(p);
            }
        }
    }
    @EventHandler(ignoreCancelled=true)
    public void move(PlayerMoveEvent e){
        if(e instanceof PlayerTeleportEvent || e.getTo()==null || e.getTo().getWorld()!=e.getFrom().getWorld())return;
        var s=sessions.get(e.getPlayer().getUniqueId());
        if(s==null || s.internal || s.p.isSleeping())return;
        if(e.getFrom().distanceSquared(e.getTo())<1.e-10)return;
        if(s.kind==LIMBO && s.started){
            if(s.area.contains(e.getTo()))return;
            if(e.getTo().getY()<=Limbo.FLOOR-Limbo.BELOW)s.cancel=true;
        }
        var from=e.getFrom().clone();
        from.setYaw(e.getTo().getYaw());from.setPitch(e.getTo().getPitch());
        e.setTo(from);
    }
    @EventHandler(ignoreCancelled=true,priority=EventPriority.HIGHEST)
    public void teleport(PlayerTeleportEvent e){
        var s=sessions.get(e.getPlayer().getUniqueId());
        if(s!=null && s.internal)return;
        if(s!=null || (limbo.world!=null && e.getTo()!=null && e.getTo().getWorld()==limbo.world))e.setCancelled(true);
    }
    private boolean protectedPlayer(org.bukkit.entity.Entity entity){
        return entity instanceof Player p && (contains(p) || p.getWorld()==limbo.world);
    }
    @EventHandler public void portal(PlayerPortalEvent e){if(protectedPlayer(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void creative(InventoryCreativeEvent e){if(protectedPlayer(e.getWhoClicked()))e.setCancelled(true);}
    @EventHandler public void stand(PlayerInteractAtEntityEvent e){if(protectedPlayer(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void damage(EntityDamageEvent e){
        if(protectedPlayer(e.getEntity()) || e instanceof EntityDamageByEntityEvent hit && protectedPlayer(hit.getDamager()))e.setCancelled(true);
    }
    @EventHandler public void hunger(FoodLevelChangeEvent e){if(protectedPlayer(e.getEntity()))e.setCancelled(true);}
    @EventHandler public void item(PlayerDropItemEvent e){if(protectedPlayer(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void click(InventoryClickEvent e){if(protectedPlayer(e.getWhoClicked()))e.setCancelled(true);}
    @EventHandler public void drag(InventoryDragEvent e){if(protectedPlayer(e.getWhoClicked()))e.setCancelled(true);}
    @EventHandler public void pickup(EntityPickupItemEvent e){if(protectedPlayer(e.getEntity()))e.setCancelled(true);}
    @EventHandler public void eat(PlayerItemConsumeEvent e){if(protectedPlayer(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void command(PlayerCommandPreprocessEvent e){if(protectedPlayer(e.getPlayer()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST)
    public void interact(PlayerInteractEvent e){
        if(!protectedPlayer(e.getPlayer()))return;
        Session s=sessions.get(e.getPlayer().getUniqueId());
        Block b=e.getClickedBlock();
        if(s!=null && s.kind==LIMBO && s.started && b!=null && s.area.contains(b.getLocation())
                && LimboControls.permitted(b.getType().name(),e.getAction())){
            // Preserve other plugins' block denials and vanilla iron door behavior.
            if(e.getAction()==Action.RIGHT_CLICK_BLOCK)e.setUseItemInHand(Event.Result.DENY);
            return;
        }
        e.setCancelled(true);
    }
    @EventHandler public void entity(PlayerInteractEntityEvent e){if(protectedPlayer(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void swap(PlayerSwapHandItemsEvent e){if(protectedPlayer(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void destroy(BlockBreakEvent e){if(protectedPlayer(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void place(BlockPlaceEvent e){if(protectedPlayer(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void spawn(EntitySpawnEvent e){if(e.getLocation().getWorld()==limbo.world && !(e.getEntity() instanceof Player))e.setCancelled(true);}
    @EventHandler public void flow(BlockFromToEvent e){if(e.getBlock().getWorld()==limbo.world)e.setCancelled(true);}
    @EventHandler public void fire(BlockIgniteEvent e){if(e.getBlock().getWorld()==limbo.world)e.setCancelled(true);}
    @EventHandler public void burn(EntityCombustEvent e){if(protectedPlayer(e.getEntity()))e.setCancelled(true);}
    @EventHandler public void physics(BlockPhysicsEvent e){
        Block b=e.getBlock();
        if(b.getWorld()!=limbo.world)return;
        if(LimboControls.circuit(b.getType().name())){
            for(Session s:sessions.values()){
                if(s.kind==LIMBO && s.started && s.area.contains(b.getLocation()))return;
            }
        }
        e.setCancelled(true);
    }
    @EventHandler public void pistonPush(BlockPistonExtendEvent e){if(e.getBlock().getWorld()==limbo.world)e.setCancelled(true);}
    @EventHandler public void pistonPull(BlockPistonRetractEvent e){if(e.getBlock().getWorld()==limbo.world)e.setCancelled(true);}
    @EventHandler public void dispense(BlockDispenseEvent e){if(e.getBlock().getWorld()==limbo.world)e.setCancelled(true);}
    @EventHandler public void bucketIn(PlayerBucketFillEvent e){if(protectedPlayer(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void bucketOut(PlayerBucketEmptyEvent e){if(protectedPlayer(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void explode(BlockExplodeEvent e){if(e.getBlock().getWorld()==limbo.world)e.setCancelled(true);}
}
