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
    private final LimboSky sky;
    private final DreamPackets packets=new DreamPackets();
    private final Map<UUID,Session> sessions=new HashMap<>();
    private final Map<UUID,Long> nights=new HashMap<>();
    private final Set<UUID> recovering=new HashSet<>();
    private final Path returns;
    private long tick;
    Nightmares(HerobrineLegendPlugin plugin,EncounterState state,HerobrineController live){
        this.plugin=plugin;this.state=state;this.live=live;
        limbo=new Limbo(plugin);
        sky=new LimboSky(plugin.getLogger());
        refreshSky();
        returns=plugin.getDataFolder().toPath().resolve("returns");
    }
    void refreshSky(){
        sky.enabled=plugin.getConfig().getBoolean(DreamClock.L+"nether-fog",true)
                && plugin.getConfig().getBoolean("nightmares.enabled",true)
                && plugin.getConfig().getBoolean(DreamClock.L+"enabled",true);
    }
    void start(){
        PacketEvents.getAPI().getEventManager().registerListener(sky);
        Bukkit.getPluginManager().registerEvents(this,plugin);
        PacketEvents.getAPI().getEventManager().registerListener(packets);
        Bukkit.getScheduler().runTaskTimer(plugin,this::update,1,1);
        for(Player p:Bukkit.getOnlinePlayers())recover(p);
    }
    @EventHandler(priority=EventPriority.NORMAL)
    public void dreamChunk(org.bukkit.event.world.ChunkLoadEvent event){
        limbo.tint(event.getChunk());
    }
    boolean isLimbo(World w){return limbo.owns(w);}
    boolean contains(Player p){return sessions.containsKey(p.getUniqueId()) || recovering.contains(p.getUniqueId());}
    void stopAll(){
        for(Session s:List.copyOf(sessions.values()))s.finish(false);
    }
    void close(){
        stopAll();
        PacketEvents.getAPI().getEventManager().unregisterListener(packets);
        PacketEvents.getAPI().getEventManager().unregisterListener(sky);
        limbo.close();
    }
    // Pair a direct manual command with the actual Overworld save during dispatch.
    // Wait until the next tick so save-all flush has returned before reading files.
    private boolean armed,confirmed;
    private void armSave(){
        if(armed || !limbo.enabled())return;
        armed=true;
        Bukkit.getScheduler().runTask(plugin,()->{
            armed=false;
            if(confirmed)limbo.requestSave();
            confirmed=false;
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void flushPlayer(PlayerCommandPreprocessEvent e){
        if(limbo.enabled() && e.getPlayer().isOp() && LimboTerrain.command(e.getMessage()) && e.getMessage().strip().endsWith("save-all"))
            e.setMessage(e.getMessage().strip()+" flush");
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void flushConsole(org.bukkit.event.server.ServerCommandEvent e){
        if(limbo.enabled() && e.getSender() instanceof org.bukkit.command.ConsoleCommandSender
                && LimboTerrain.command(e.getCommand()) && e.getCommand().strip().endsWith("save-all"))
            e.setCommand(e.getCommand().strip()+" flush");
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void savePlayer(PlayerCommandPreprocessEvent e){
        if(e.getPlayer().isOp() && LimboTerrain.command(e.getMessage()))armSave();
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void saveConsole(org.bukkit.event.server.ServerCommandEvent e){
        if(e.getSender() instanceof org.bukkit.command.ConsoleCommandSender && LimboTerrain.command(e.getCommand()))armSave();
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void saved(org.bukkit.event.world.WorldSaveEvent e){
        if(armed && limbo.isOrigin(e.getWorld()))confirmed=true;
    }
    private void update(){
        if(++tick==1)limbo.resumeCleanup();
        limbo.tick();
        limbo.maintain(
                sessions.values().stream().anyMatch(s->s.kind==LIMBO));
        if(!state.isActive())nights.clear();
        // Vanilla cannot see a sleeper once the player has moved into a private copy.
        if(state.isActive() && !sessions.isEmpty() && tick%10==0){
            for(var dream:sessions.values()){
                World home=dream.bed.getWorld();
                if(home.getPlayers().stream().anyMatch(other->!contains(other) && other.isSleeping() && other.getSleepTicks()>=100)){
                    try{morning(home);}catch(RuntimeException|LinkageError err){plugin.getLogger().warning("Dawn skipped: "+err);}
                    break;
                }
            }
        }
        for(Session s:List.copyOf(sessions.values())){
            try{
                if(!state.isActive() || s.p.isDead() || !s.p.isOnline() || !(s.bed.getBlock().getBlockData() instanceof Bed)
                        || s.p.getWorld()!=(s.transferred?s.area.world:s.bed.getWorld())) s.finish(false);
                else s.step(System.nanoTime());
            }catch(Exception|LinkageError err){
                plugin.getLogger().log(java.util.logging.Level.WARNING,"Nightmare aborted",err);
                s.finish(false);
            }
        }
        if(tick%20==0)for(UUID id:List.copyOf(recovering)){
            var p=Bukkit.getPlayer(id);
            if(p!=null && !pendingHome.containsKey(id))recover(p);
        }
    }
    private boolean allSleeping(World source){
        int total=0,sleepers=0;
        for(var player:Bukkit.getOnlinePlayers()){
            if(player.getGameMode()==GameMode.SPECTATOR)continue;
            total++;
            Session dream=sessions.get(player.getUniqueId());
            if(dream!=null && !dream.cancel && dream.bed.getWorld()==source || player.getWorld()==source && player.isSleeping())
                sleepers++;
        }
        return SleepVote.unanimous(total,sleepers);
    }
    private boolean holdingBed(World w){
        return sessions.values().stream().anyMatch(s->s.kind==PARALYSIS && !s.cancel && !s.finished && s.bed.getWorld()==w);
    }
    private boolean awaitingLimbo(World w){
        return sessions.values().stream().anyMatch(s->s.kind==LIMBO && !s.transferred && !s.cancel && s.bed.getWorld()==w);
    }
    private boolean dreamingIn(World w){
        return sessions.values().stream().anyMatch(s->s.bed.getWorld()==w);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void skip(org.bukkit.event.world.TimeSkipEvent event){
        World w=event.getWorld();
        if(dreamingIn(w) && NightSkip.sleep(event) && (holdingBed(w) || awaitingLimbo(w) || !allSleeping(w)))event.setCancelled(true);
    }
    private void morning(World w){
        if(w.getEnvironment()!=World.Environment.NORMAL || holdingBed(w) || awaitingLimbo(w) || !allSleeping(w))return;
        long remaining=SleepVote.untilDawn(w.getFullTime());
        if(remaining>0){
            w.setFullTime(w.getFullTime()+remaining);
            for(Player other:w.getPlayers())if(other.isSleeping() && !contains(other))other.wakeup(false);
        }
    }
    @EventHandler public void commands(org.bukkit.event.server.ServerCommandEvent event){
        if(event.getSender() instanceof org.bukkit.command.BlockCommandSender sender
                && isLimbo(sender.getBlock().getWorld()))event.setCancelled(true);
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
        if(anchor==null || w!=anchor.getWorld() || !plugin.encounterWorld(w,anchor.getWorld()) || w.getEnvironment()!=World.Environment.NORMAL
                || w.getTime()<12542 || w.getTime()>23460 || contains(p))return;
        var kind=DreamClock.select(plugin.getHorrorManager().getFear(p),plugin.getConfig());
        if(kind==null)return;
        if(live.busy(p) || (kind!=REST && !live.supportsImpostor(p))){
            if(kind==LIMBO)plugin.getLogger().fine("Limbo skipped for "+p.getName()+
                    (live.busy(p)?": encounter active":": mannequin unsupported"));
            return;
        }
        long day=Math.floorDiv(w.getFullTime(),24000);
        if(plugin.getConfig().getBoolean("nightmares.once-per-night",true)
                && Objects.equals(nights.get(p.getUniqueId()),day)){
            if(kind==LIMBO)plugin.getLogger().fine("Limbo skipped for "+p.getName()+": nightmare already played tonight");
            return;
        }
        var session=new Session(p,head(event.getBed()),kind);
        sessions.put(p.getUniqueId(),session);
        if(kind==PARALYSIS)packets.paralysis.add(p.getUniqueId());
        nights.put(p.getUniqueId(),day);
    }
    @EventHandler public void leave(PlayerBedLeaveEvent e){
        Session s=sessions.get(e.getPlayer().getUniqueId());
        if(s!=null && !s.waking && s.kind==PARALYSIS && !s.finished){
            s.cancel=true;
            return;
        }
        if(s!=null && !s.waking && (s.kind==LIMBO || System.nanoTime()-s.created<seconds(4))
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
    private final Map<UUID,Location> pendingHome=new HashMap<>();
    private void resetMotion(Player p){
        p.setVelocity(new org.bukkit.util.Vector());
        p.setFallDistance(0);
    }
    private void recover(Player p){
        if(!Files.exists(file(p))){recovering.remove(p.getUniqueId());return;}
        recovering.add(p.getUniqueId());
        if(!p.isOnline() || p.isDead())return;
        try{
            var at=YamlConfiguration.loadConfiguration(file(p).toFile()).getLocation("bed");
            if(at==null || at.getWorld()==null || isLimbo(at.getWorld()))throw new IllegalStateException("Missing return world");
            Location destination=BedLanding.resolve(at);
            if(destination==null){
                plugin.getLogger().warning("No clear bed landing for "+p.getName()+"; returning to world spawn");
                destination=at.getWorld().getSpawnLocation();
            }
            Location pending=pendingHome.remove(p.getUniqueId());
            if(pending==null || !BedLanding.reached(destination,p.getLocation())){
                resetMotion(p);
                if(!p.teleport(destination) || p.getWorld()!=at.getWorld())return;
                resetMotion(p);
                if(pending==null && plugin.isEnabled()){
                    pendingHome.put(p.getUniqueId(),destination);
                    Bukkit.getScheduler().runTask(plugin,()->{
                        if(p.isOnline() && pendingHome.containsKey(p.getUniqueId()))recover(p);
                    });
                    return;
                }
                if(!BedLanding.reached(destination,p.getLocation()))return;
            }
            resetMotion(p);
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
        pendingHome.remove(e.getPlayer().getUniqueId());
        recovering.remove(e.getPlayer().getUniqueId());
    }
    private final class Session {
        final Player p;
        final UUID id;
        final Location bed;
        final DreamClock.Kind kind;
        final long created=System.nanoTime(), duration;
        DreamClock clock;
        final long oldTime;
        final boolean relative;
        final int oldAir,oldFire;
        boolean cancel,waking,transferred,internal,started,finished,blackout;
        HerobrineController actor;
        PacketAvatar body;
        MirrorReplay.Gear gear;
        Limbo.Area area;

        Location landing;
        int corrections;
        long retryAt;
        void alignLanding(){
            if(!BedLanding.reached(landing,p.getLocation())){
                if(tick<retryAt)return;
                if(++corrections>3)throw new IllegalStateException("Limbo arrival displaced repeatedly at "+p.getLocation());
                plugin.getLogger().fine("Correcting Limbo landing for "+p.getName()+" from Y="+p.getLocation().getY()+" to Y="+landing.getY());
                internal=true;
                try{
                    resetMotion(p);
                    if(!p.teleport(landing))throw new IllegalStateException("Landing correction cancelled");
                    resetMotion(p);
                }finally{internal=false;}
                retryAt=tick+3;
            }
        }
        final ParalysisSequence paralysis=new ParalysisSequence();
        final BedsideSmoke bedsideSmoke=new BedsideSmoke();
        int previous=-1,nextSearch;
        LimboSequence sequence;
        Location previousSpot;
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
            if((previous<0 || kind==PARALYSIS) && area==null && !p.isSleeping()){finish(false);return;}
            if(kind==LIMBO){limboStep(now);return;}
            long elapsed=now-created;
            if(kind==PARALYSIS){
                paralysisStep(now,(int)(Math.min(duration,elapsed)*400/duration));
                return;
            }
            if(elapsed>=duration){finish(true);return;}
            int f=(int)(elapsed*kind.seconds*20/duration);
            if(previous==f){
                if(kind==BEDSIDE && actor!=null)actor.bedsideSmoke(bedsideSmoke,now);
                return;
            }
            if(previous<0){
                p.setPlayerTime(18000,false);
                sound("ambient.cave",.68f);
            }
            if(kind==REST){
                beat(f,40); steps(f,Math.max(1,8-f/20.0));
            }else if(kind==BEDSIDE){
                if(f<160)steps(f,Math.max(1,8-f/20.0));
                if(previous<130 && f>=130)dark(PotionEffectType.DARKNESS,45);
                if(f>=160){
                    if(!waking)rise();
                    if(actor!=null && !actor.bedsideSupported(bed)){
                        actor.hideDream(false);
                        actor=null;
                    }
                    if(actor==null && f>=nextSearch){
                        nextSearch=f+5;
                        actor=live.bedsideActor(p,bed,false);
                        if(actor!=null)bedsideSmoke.start(now,false);
                    }
                    if(actor!=null){
                        if(f>=220 && f<260)actor.dreamPitch((f-220)*1.5f);
                        if(f>=260 && previous<260){
                            actor.dreamPitch(0);
                            sound("entity.warden.roar",.65f);
                            bedsideSmoke.start(now,true);
                        }
                        actor.bedsideSmoke(bedsideSmoke,now);
                    }
                }
                if(previous<280 && f>=280)dark(PotionEffectType.BLINDNESS,20);
            }
            previous=f;
        }
        void paralysisStep(long now,int f){
            var cue=paralysis.advance(f,now);
            switch(cue){
                case WAKE -> {finish(true);return;}
                case WAIT -> {return;}
                case VANISH -> {
                    var ending=actor;
                    actor=null;
                    if(ending!=null)ending.vanishBedside();
                    return;
                }
                default -> {}
            }
            if(previous<0){
                p.setPlayerTime(18000,false);
                sound("ambient.cave",.68f);
            }
            if(previous!=f){
                if(f<370)beat(f,f<140?36:f<280?24:14);
                if(actor!=null && !actor.bedsideSupported(bed)){
                    actor.hideDream(false);
                    actor=null;
                }
                if(actor==null && f>=nextSearch && cue!=ParalysisSequence.Cue.SMOKE){
                    nextSearch=f+5;
                    actor=live.bedsideActor(p,bed,true);
                }
                if(actor!=null)actor.paralysisLook(f);
                previous=f;
            }
            if(cue==ParalysisSequence.Cue.ROAR){
                sound("entity.warden.roar",.65f);
                bedsideSmoke.start(now,true);
            }
            if(actor!=null)actor.bedsideSmoke(bedsideSmoke,now);
        }
        void limboStep(long now)throws Exception{
            if(area==null)area=limbo.allocate(bed);
            if(area==null || (!area.ready && !area.failed)){
                if(now-created>=seconds(Math.clamp(plugin.getConfig().getInt(DreamClock.L+"copy-timeout-seconds",600),30,3600))){
                    plugin.getLogger().warning("Limbo full snapshot timed out");finish(false);
                }
                return;
            }
            if(!transferred)clock=new DreamClock(now,plugin.getConfig());
            if(transferred && !started && !BedLanding.reached(landing,p.getLocation())){
                alignLanding();
                return;
            }
            var phase=clock.advance(now);
            if(phase==DreamClock.Phase.TIMEOUT || (area!=null && area.failed)){
                plugin.getLogger().warning("Limbo preparation interrupted for "+p.getName());
                finish(false);return;
            }
            if(phase==DreamClock.Phase.WAKE){finish(true);return;}
            if(!area.ready)return;
            if(!transferred){
                landing=area.matchesBed()?BedLanding.resolve(area.bed()):null;
                if(landing==null){
                    plugin.getLogger().warning("No safe matching bed in saved Limbo terrain. Use save-all after changing beds.");
                    finish(false);
                    return;
                }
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
                landing.setYaw(home.getYaw());
                resetMotion(p);
                if(area.fog && sky.enabled){
                    if(area.world.getMinHeight()==-64 && area.world.getMaxHeight()==320)
                        sky.enter(id,area.world.getKey().toString());
                    else plugin.getLogger().warning("Limbo sky skipped: custom world height");
                }
                sequence=new LimboSequence(plugin.getConfig(),clock);
                clock.transferring();
                packets.pending.put(id,clock);
                internal=true;
                try{transferred=p.teleport(landing) && p.getWorld()==area.world;}
                finally{internal=false;}
                if(!transferred){finish(false);return;}
                resetMotion(p);
                p.setPlayerTime(18000,false);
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
            previous=f;
            var action=sequence.step(f,actor!=null && !sequence.hunting() && actor.limboGaze(),
                    actor==null || !sequence.hunting() || actor.dreamVisible(),
                    actor==null?0:actor.limboDistance());
            switch(action){
                case WAIT -> {return;}
                case SPAWN -> {
                    actor=live.limboActor(p,area,previousSpot);
                    if(actor==null)return; // retry in this window only
                    sequence.spawned(f);
                    sound("ambient.cave",.55f);
                    plugin.getLogger().fine("Limbo "+sequence.at(f)+" MANNEQUIN for "+p.getName()+" at "+(f/20.0)+"s");
                }
                case LOOK -> actor.dreamLook();
                case SCARE -> actor.limboScare(area);
                case VANISH, STARE, RELOCATE, ESCAPED -> {
                    if(action==LimboSequence.Action.RELOCATE)previousSpot=actor.limboPosition();
                    actor.limboVanish(action==LimboSequence.Action.STARE);
                    actor=null;
                    return;
                }
                case RUN -> {
                    if(actor.dreamMove(.32)){finish(true);return;}
                }
            }
            actor.limboSmoke(sequence.hunting(),sequence.age(f));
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
            packets.paralysis.remove(id);
            if(normal && kind==PARALYSIS && actor!=null){
                try{actor.vanishBedside();}
                catch(RuntimeException | LinkageError ex){plugin.getLogger().warning("Paralysis despawn: "+ex);}
                actor=null;
            }
            if(normal){
                try{morning(bed.getWorld());}
                catch(RuntimeException|LinkageError failure){plugin.getLogger().warning("Dawn skipped: "+failure);}
            }
            sky.leave(id);
            sessions.remove(id);
            packets.pending.remove(id);
            if(!normal)nights.remove(id);
            try{
                if(actor!=null){
                    if(normal && kind==BEDSIDE)actor.vanishBedside();
                    else if(normal && kind==LIMBO)actor.limboVanish(false);
                    else actor.hideDream(normal);
                }
            }catch(RuntimeException ex){plugin.getLogger().warning("Dream despawn: "+ex);}
            try{
                if(body!=null)body.despawnAll();
            }catch(RuntimeException ex){plugin.getLogger().warning("Sleeper despawn: "+ex);}
            try{
                if(p.isOnline()){
                    rise();
                    clearBlackout();
                    if(transferred || (kind!=LIMBO && p.getWorld()==bed.getWorld()))p.setPlayerTime(oldTime,relative);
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
            if(e.getTo().getY()<=s.area.world.getMinHeight())s.cancel=true;
        }
        var from=e.getFrom().clone();
        from.setYaw(e.getTo().getYaw());from.setPitch(e.getTo().getPitch());
        e.setTo(from);
    }
    @EventHandler(ignoreCancelled=true,priority=EventPriority.HIGHEST)
    public void teleport(PlayerTeleportEvent e){
        var s=sessions.get(e.getPlayer().getUniqueId());
        if(s!=null && s.internal)return;
        if(s!=null || (e.getTo()!=null && isLimbo(e.getTo().getWorld())))e.setCancelled(true);
    }
    private boolean protectedPlayer(org.bukkit.entity.Entity entity){
        return entity instanceof Player p && (contains(p) || isLimbo(p.getWorld()));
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
    @EventHandler public void spawn(EntitySpawnEvent e){if(isLimbo(e.getLocation().getWorld()) && !(e.getEntity() instanceof Player))e.setCancelled(true);}
    @EventHandler public void flow(BlockFromToEvent e){if(isLimbo(e.getBlock().getWorld()))e.setCancelled(true);}
    @EventHandler public void fire(BlockIgniteEvent e){if(isLimbo(e.getBlock().getWorld()))e.setCancelled(true);}
    @EventHandler public void burn(EntityCombustEvent e){if(protectedPlayer(e.getEntity()))e.setCancelled(true);}
    @EventHandler public void physics(BlockPhysicsEvent e){
        Block b=e.getBlock();
        if(!isLimbo(b.getWorld()))return;
        if(LimboControls.circuit(b.getType().name())){
            for(Session s:sessions.values()){
                if(s.kind==LIMBO && s.started && s.area.contains(b.getLocation()))return;
            }
        }
        e.setCancelled(true);
    }
    @EventHandler public void pistonPush(BlockPistonExtendEvent e){if(isLimbo(e.getBlock().getWorld()))e.setCancelled(true);}
    @EventHandler public void pistonPull(BlockPistonRetractEvent e){if(isLimbo(e.getBlock().getWorld()))e.setCancelled(true);}
    @EventHandler public void dispense(BlockDispenseEvent e){if(isLimbo(e.getBlock().getWorld()))e.setCancelled(true);}
    @EventHandler public void bucketIn(PlayerBucketFillEvent e){if(protectedPlayer(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void bucketOut(PlayerBucketEmptyEvent e){if(protectedPlayer(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void explode(BlockExplodeEvent e){if(isLimbo(e.getBlock().getWorld()))e.setCancelled(true);}
}
