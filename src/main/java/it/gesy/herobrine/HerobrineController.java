package it.gesy.herobrine;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemSwingAnimation;
import com.github.retrooper.packetevents.protocol.player.TextureProperty;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.protocol.vector.vecdelta.LinearVecDelta;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSwingAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.bukkit.scoreboard.Team;
import org.bukkit.scoreboard.Scoreboard;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/** Drives the client-side player NPC and the first stalking/attack behaviour. */
public final class HerobrineController implements Listener {
    private enum Mode { NONE, IMPOSTOR, MIRROR, ADVANCED, STALKING, STALKING_JUMPSCARE, ATTACK_WINDUP, ATTACKING }

    private static final AtomicInteger ENTITY_IDS = new AtomicInteger(1_500_000_000);
    private static final int ATTACK_DURATION_TICKS = 5 * 20;
    private final HerobrineLegendPlugin plugin;
    private final EncounterState state;
    private HorrorManager horrorManager;

    public void setHorrorManager(HorrorManager manager) { this.horrorManager = manager; }
    private final Random random = new Random();
    private BukkitTask task;
    private final MirrorSkins mirrorSkins;
    private MirrorReplay mirror;
    private Scoreboard mirrorBoard;
    private PacketAvatar npc;
    private boolean mirrorMannequin;
    private Player target;
    private Location npcLocation;
    private Mode mode = Mode.NONE;
    // A +5 award must never reclassify the encounter already on screen.
    private boolean aggressiveStalking;
    private AdvancedStalking advanced;
    private Possession possession;
    private World possessionWorld;
    private Location walkGoal;
    private int detourTicks;
    private Vector detour;
    private int modeTicks;
    private int modeDurationTicks;
    private int nextAttemptTicks;
    // Independent absolute stalking clock: never restart at NPC despawn.
    private long encounterClockTicks;
    private long nextStalkingAttemptAt;
    private boolean nextStalkingVanishLightning;
    private boolean eyeTriggeredVanish;
    private int attackCooldownTicks;
    private boolean forcedAttack;
    private int stalkingContactCooldown;
    private String npcProfileName;
    private String npcTeamName;
    private int jumpTicksRemaining;
    private double verticalVelocity;
    private final Map<UUID,Long> searchRetry=new HashMap<>();
    private final EncounterCooldown cooldown=new EncounterCooldown();
    void afterWake(Player player){
        // The nightmare task runs before this tick's encounter task.
        if(state.isActive())cooldown.woke(player.getUniqueId(),encounterClockTicks+1);
    }
    private final Soundscape midpointSoundscape;
    private final Map<UUID, Integer> completedHunts = new HashMap<>();
    private UUID lastSelectedTarget;
    private boolean huntingAppearanceInProgress;
    private int jumpscareRushTicks;

    public HerobrineController(HerobrineLegendPlugin plugin, EncounterState state) {
        this.plugin = plugin;
        this.state = state;
        this.impostorGear=new ImpostorGear(plugin);
        this.mirrorSkins = new MirrorSkins(plugin);
        this.midpointSoundscape = new Soundscape(plugin);
    }

    @EventHandler
    public void onPossessionLoad(org.bukkit.event.world.EntitiesLoadEvent event) {
        Possession.recover(event.getEntities());
    }

    @EventHandler
    public void onPossessionUnload(org.bukkit.event.world.EntitiesUnloadEvent event) {
        if (possession != null) possession.detach(event.getEntities());
    }

    public void start() {
        for(World world:Bukkit.getWorlds()) Possession.recover(world.getEntitiesByClass(org.bukkit.entity.Mob.class));
        if (task != null) task.cancel();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    public void shutdown() {
        for(Player player:Bukkit.getOnlinePlayers()) impostorGear.remember(player);
        mirrorSkins.close();
        if (task != null) task.cancel();
        task = null;
        despawn();
    }

    /** Called by the ritual manager so deactivation is visible immediately. */
    public void deactivateImmediately() {
        huntingAppearanceInProgress = false;
        cooldown.clear();
        completedHunts.clear();
        lastSelectedTarget = null;
        despawn();
        nextAttemptTicks = 0;
        nextStalkingAttemptAt = encounterClockTicks;
    }

    /** Re-applies settings after /herobrinelegend reload. */
    public void refreshConfiguration() {
        mirrorSkins.reload(plugin);
        despawn();
        nextAttemptTicks = 0;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        impostorGear.remember(event.getPlayer());
        if (possession != null && target == event.getPlayer()) despawn(false);
        if (npc == null) return;
        Object channel = PacketEvents.getAPI().getPlayerManager().getChannel(event.getPlayer());
        if (channel != null && mirror == null) npc.despawn(channel);
        if (target != null && target.getUniqueId().equals(event.getPlayer().getUniqueId())) {
            despawn();
            nextAttemptTicks = 20;
        }
    }

    /** Forces a five-second attack regardless of fear, but only while the altar is active. */
    public boolean forceAttack(Player player) {
        if (impostor != null || possession != null || mirror != null || !state.isActive() || player == null || plugin.dreaming(player) || !player.isOnline() || !canRender(player) || player.isDead()
                || player.getGameMode() == org.bukkit.GameMode.SPECTATOR) return false;
        var anchor=state.getAnchor();
        if(anchor==null || !plugin.encounterWorld(player.getWorld(),anchor.getWorld()))return false;
        Location spawn = findSpawnLocation(player);
        if (spawn == null) return false;
        despawn();
        target = player;
        npcLocation = spawn;
        mode = Mode.ATTACK_WINDUP;
        forcedAttack = true;
        modeTicks = 0;
        modeDurationTicks = ATTACK_DURATION_TICKS;
        attackCooldownTicks = 0;
        createNpc(spawn);
        if (npc == null) {
            despawn();
            return false;
        }
        if(!updateViewers())return false;
        plugin.getLogger().info("Forced Herobrine attack on " + player.getName());
        return true;
    }

    /** Forced visual encounter; requires an active altar and does not modify fear. */
    public boolean forceJumpscare(Player player) {
        if (impostor != null || possession != null || mirror != null || !state.isActive() || player == null || plugin.dreaming(player) || !player.isOnline() || !canRender(player) || player.isDead()
                || player.getGameMode() == org.bukkit.GameMode.SPECTATOR) return false;
        var anchor=state.getAnchor();
        if(anchor==null || !plugin.encounterWorld(player.getWorld(),anchor.getWorld()))return false;
        Location spawn = findSpawnLocation(player);
        if (spawn == null) return false;
        despawn();
        target = player;
        npcLocation = spawn;
        mode = Mode.STALKING;
        aggressiveStalking = FearRoadmap.choose(horrorManager == null ? 0 : horrorManager.getFear(player),false,plugin.getConfig()).aggressive();
        forcedAttack = false;
        modeTicks = 0;
        modeDurationTicks = plugin.getConfig().getInt("herobrine.stalking.duration-seconds", 15) * 20;
        createNpc(spawn);
        if (npc == null) { despawn(); return false; }
        if(!updateViewers())return false;
        plugin.getLogger().info("Forced Herobrine jumpscare on " + player.getName());
        return true;
    }

    private void tick() {
        encounterClockTicks++;
        if(encounterClockTicks%20==0){
            cooldown.expire(encounterClockTicks);
            searchRetry.values().removeIf(until->until<=encounterClockTicks);
        }
        long stalkingInterval = Math.max(1, plugin.getConfig().getInt("herobrine.stalking.check-interval-ticks", 300));
        boolean stalkingSlot = encounterClockTicks >= nextStalkingAttemptAt;
        if (!state.isActive()) {
            huntingAppearanceInProgress = false;
            cooldown.clear();
            completedHunts.clear();
            lastSelectedTarget = null;
            if (npc != null || possession != null) despawn(possession == null);
            nextStalkingAttemptAt = encounterClockTicks + 300;
            return;
        }

        if (possession != null) {
            try {
                Location anchor=state.getAnchor();
                if (target==null || !target.isOnline() || target.isDead() || anchor==null
                        || !plugin.encounterWorld(target.getWorld(),anchor.getWorld()) || target.getWorld()!=possessionWorld
                        || target.getGameMode()==org.bukkit.GameMode.SPECTATOR) despawn(false);
                else if (!possession.advance(target)) despawn(true);
            } catch (RuntimeException error) {
                plugin.getLogger().warning("Possession interrupted: "+error);
                despawn(false);
            }
            return;
        }

        if (npc == null) {
            // One server-wide cooldown, measured from the last actual NPC disappearance.
            if (stalkingSlot) {
                nextStalkingAttemptAt = encounterClockTicks + stalkingInterval;
            }
            if(cooldown.takeMidpoint(encounterClockTicks)) playGlobalCooldownMidpoint();
            if(cooldown.ready(encounterClockTicks)) tryStartNextEligibleEncounter();
            return;
        }

        if (target == null || !target.isOnline() || target.isDead()
                || !target.getWorld().equals(npcLocation.getWorld())) {
            huntingAppearanceInProgress = false;
            despawn();
            nextAttemptTicks = 20;
            return;
        }

        if (mode==Mode.IMPOSTOR) {
            try { tickImpostor(); }
            catch(RuntimeException failure){
                plugin.getLogger().log(java.util.logging.Level.WARNING,"Impostor interrupted",failure);
                despawn(false);
            }
            return;
        }
        if (mode == Mode.MIRROR) {
            try { tickMirror(); }
            catch (RuntimeException failure) { abortMirror(failure); }
            return;
        }

        if (horrorManager != null && (mode == Mode.ATTACK_WINDUP || mode == Mode.ATTACKING)
                && !forcedAttack && !horrorManager.isHunting(target)) {
            despawn();
            return;
        }
        if(!updateViewers())return;
        modeTicks++;
        // Exactly one additional dark entity voice, 2 seconds after a stalking
        // appearance. This is audio only: it must not raise Fear or reset timers.
        // It never plays during hunting, nor if Herobrine has already vanished.
        if (mode == Mode.STALKING && modeTicks == 40 && target != null) {
            float pitch = 0.50f + random.nextFloat() * 0.22f;
            target.playSound(npcLocation, Sound.ENTITY_ENDERMAN_SCREAM, 0.9f, pitch);
        }
        emitManifestationSmoke();
        if (stalkingContactCooldown > 0) stalkingContactCooldown--;

        if (mode == Mode.ADVANCED) {
            tickAdvanced();
            return;
        }
        if (mode == Mode.STALKING_JUMPSCARE) {
            faceTarget();
            emitPresenceParticles();
            // Instant face-to-face jumpscare, not a walking chase.
            if (jumpscareRushTicks > 0) {
                jumpscareRushTicks = 0;
                Location playerFeet = target.getLocation();
                Vector facing = playerFeet.getDirection().setY(0);
                if (facing.lengthSquared() < 0.001) facing = new Vector(0, 0, 1);
                Location close = playerFeet.clone().add(facing.normalize().multiply(1.0));
                if (!hasRoom(close)) close = playerFeet.clone();
                close.setYaw(yawToward(close, target.getEyeLocation()));
                close.setPitch(0);
                npcLocation = close;
                npc.setLocation(toPacketLocation(close));
                npc.despawnAll();
                if(!updateViewers())return;
                faceTarget();
                target.damage(1.0);
                applyStalkingContactEffects(target, false);
                modeTicks = 0;
                return;
            }
            if (modeTicks >= 20) {
                despawn();
                nextAttemptTicks = Math.max(1, plugin.getConfig().getInt("herobrine.stalking.check-interval-ticks", 300));
            }
            return;
        }

        if (mode == Mode.STALKING) {
            if (modeTicks >= Math.max(1, plugin.getConfig().getInt("herobrine.stalking.duration-seconds", 15)) * 20) {
                despawn();
                nextAttemptTicks = Math.max(1, plugin.getConfig().getInt("herobrine.stalking.check-interval-ticks", 300));
                return;
            }
            faceTarget();
            emitPresenceParticles();
            if (npcLocation.distanceSquared(target.getLocation()) <= 2.25
                    && stalkingContactCooldown == 0 && !isTargetLookingAtHerobrine()) {
                stalkingContactCooldown = 60;
                applyStalkingContactEffects(target, !aggressiveStalking);
                Location impact = target.getLocation();
                spawnOriginalVanishParticles(target.getWorld(), impact);
                playStalkingVanishLightning(target.getWorld(), impact);
                target.damage(1.0);
                despawn(false);
                nextAttemptTicks = Math.max(1, plugin.getConfig().getInt("herobrine.stalking.check-interval-ticks", 300));
                return;
            }
            if (plugin.getConfig().getBoolean("herobrine.stalking.vanish-when-looked-at", true)
                    && npcLocation.distanceSquared(target.getLocation()) > 4.0
                    && isTargetLookingAtHerobrine()) {
                eyeTriggeredVanish = true;
                if (aggressiveStalking
                        && plugin.getConfig().getBoolean("herobrine.stalking.eye-jumpscare.enabled", true)) {
                    mode = Mode.STALKING_JUMPSCARE;
                    modeTicks = 0;
                    jumpscareRushTicks = 1; // instant face-to-face teleport
                    target.getWorld().playSound(target.getLocation(), Sound.ENTITY_GHAST_SCREAM, 1.0f, 0.65f);
                } else {
                    despawn();
                    nextAttemptTicks = Math.max(1, plugin.getConfig().getInt("herobrine.stalking.check-interval-ticks", 300));
                }
                return;
            }
            // Stalking ends after 15 seconds or when the player looks directly into its eyes.
            return;
        }

        if (mode == Mode.ATTACK_WINDUP) {
            faceTarget();
            emitPresenceParticles();
            if (modeTicks >= 20) {
                mode = Mode.ATTACKING;
                modeTicks = 0;
            }
            return;
        }

        if (mode == Mode.ATTACKING) {
            if (!forcedAttack && (horrorManager == null || !horrorManager.isHunting(target))) {
                mode = Mode.STALKING;
                aggressiveStalking = FearRoadmap.choose(horrorManager == null ? 0 : horrorManager.getFear(target),false,plugin.getConfig()).aggressive();
                modeTicks = 0;
                modeDurationTicks = randomBetween(100, 160);
                return;
            }
            faceTarget();
            chaseTarget();
            if (modeTicks >= Math.max(1, plugin.getConfig().getInt("combat.chase.duration-seconds", 5) * 20)) {
                despawn();
                nextAttemptTicks = randomBetween(40, 100);
            }
        }
    }

    private void startHuntingEncounter(Player player, Location spawn) {
        target = player;
        mode = Mode.ATTACK_WINDUP;
        modeTicks = 0;
        modeDurationTicks = ATTACK_DURATION_TICKS;
        attackCooldownTicks = 0;
        forcedAttack = false;
        npcLocation = spawn;
        createNpc(spawn);
        if (npc == null) { despawn(); return; }
        if(!updateViewers())return;
        if (horrorManager != null) horrorManager.onEncounter(player, true);
    }

    /** Audio-only midpoint. Uses the same fair next-target order, without spawning an NPC. */
    private void playGlobalCooldownMidpoint() {
        Location anchor = state.getAnchor();
        if (anchor == null || anchor.getWorld() == null || horrorManager == null) return;
        List<Player> candidates = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!cooldown.eligible(player.getUniqueId(),encounterClockTicks)
                    || plugin.dreaming(player) || !canRender(player) || !plugin.encounterWorld(player.getWorld(),anchor.getWorld()) || player.isDead()
                    || player.getGameMode() == org.bukkit.GameMode.SPECTATOR
                    || horrorManager.getFear(player) < plugin.getConfig().getInt("herobrine.stalking.min-fear-to-appear", 30)) continue;
            candidates.add(player);
        }
        if (candidates.isEmpty()) return;
        candidates.sort(java.util.Comparator.comparing(p -> p.getUniqueId().toString()));
        int startIndex = 0;
        if (lastSelectedTarget != null) {
            for (int i = 0; i < candidates.size(); i++) {
                if (candidates.get(i).getUniqueId().toString().compareTo(lastSelectedTarget.toString()) > 0) {
                    startIndex = i;
                    break;
                }
            }
        }
        Player nextTarget = candidates.get(startIndex);
        if (horrorManager.isHunting(nextTarget)) midpointSoundscape.playHuntingMidpointHeartbeat(nextTarget);
        else midpointSoundscape.playGuaranteedStalkingMidpoint(nextTarget);
    }

    private void tryStartNextEligibleEncounter() {
        Location anchor = state.getAnchor();
        if (anchor == null || anchor.getWorld() == null || horrorManager == null) return;
        List<Player> candidates = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!cooldown.eligible(player.getUniqueId(),encounterClockTicks)
                    || plugin.dreaming(player) || !canRender(player) || !plugin.encounterWorld(player.getWorld(),anchor.getWorld()) || player.isDead()
                    || player.getGameMode() == org.bukkit.GameMode.SPECTATOR
                    || horrorManager.getFear(player) < plugin.getConfig().getInt("herobrine.stalking.min-fear-to-appear", 30)) continue;
            candidates.add(player);
        }
        if (candidates.isEmpty()) return;
        // Deterministic round-robin: after the last served UUID, pick the next
        // eligible player. Newly joining players naturally enter the rotation.
        candidates.sort(java.util.Comparator.comparing(p -> p.getUniqueId().toString()));
        int startIndex = 0;
        if (lastSelectedTarget != null) {
            for (int i = 0; i < candidates.size(); i++) {
                if (candidates.get(i).getUniqueId().toString().compareTo(lastSelectedTarget.toString()) > 0) {
                    startIndex = i;
                    break;
                }
            }
        }
        for (int offset = 0; offset < candidates.size(); offset++) {
            Player player = candidates.get((startIndex + offset) % candidates.size());
            int initialFear = horrorManager.getFear(player);
            boolean hunting = horrorManager.isHunting(player);
            boolean scheduled = !hunting && MirrorReplay.selected(initialFear,plugin.getConfig());
            if (scheduled && mirrorSkins.pending(player.getName())) continue;
            FearRoadmap plan = FearRoadmap.choose(horrorManager.getFear(player),
                    horrorManager.isHunting(player),plugin.getConfig());
            var act=Impostor.select(plan,plugin.getConfig());
            if(act!=null) {
                try { if(startImpostor(player,act)) return; }
                catch(RuntimeException failure){
                    plugin.getLogger().log(java.util.logging.Level.WARNING,"Impostor unavailable",failure);
                    if(impostor!=null){despawn(false);return;}
                }
            }
            if (Possession.selected(plan,plugin.getConfig())) {
                Possession event=new Possession(player,plugin.getConfig());
                if (!event.empty()) {
                    possession=event;
                    possessionWorld=player.getWorld();
                    target=player;
                    lastSelectedTarget=player.getUniqueId();
                    try {
                        event.begin(player);
                        horrorManager.onAppearance(player,event.sounds,false);
                    } catch (RuntimeException failure) {
                        plugin.getLogger().warning("Possession start failed: "+failure);
                        despawn(false);
                        return;
                    }
                    plugin.getLogger().fine("Possession near "+player.getName()+" at Fear "+initialFear);
                    return;
                }
            }
            if(searchRetry.getOrDefault(player.getUniqueId(),0L)>encounterClockTicks)continue;
            Location spawn = findSpawnLocation(player);
            if (spawn == null){
                searchRetry.put(player.getUniqueId(),encounterClockTicks+10);
                continue;
            }
            lastSelectedTarget = player.getUniqueId();
            if (plan.hunting()) {
                startHuntingEncounter(player, spawn);
                if (npc != null) huntingAppearanceInProgress = true;
            } else {
                if (plan.mirror()) {
                    if (tryMirror(player,spawn)) return;
                    plugin.getLogger().warning("Doppelganger unavailable for " + player.getName()
                            + " at Fear " + plan.start() + ". Check signed skins and connection. Using stalking.");
                }
                target = player;
                mode = plan.advanced() ? Mode.ADVANCED : Mode.STALKING;
                if (plan.advanced()) advanced = new AdvancedStalking(plugin.getConfig());
                aggressiveStalking = plan.aggressive();
                modeTicks = 0;
                modeDurationTicks = plugin.getConfig().getInt("herobrine.stalking.duration-seconds", 15) * 20;
                attackCooldownTicks = 0;
                forcedAttack = false;
                npcLocation = spawn;
                createNpc(spawn);
                if (npc != null) {
                    if(!updateViewers())return;
                    horrorManager.onEncounter(player, false);
                    plugin.getLogger().fine("Herobrine stalking near " + player.getName());
                }
            }
            if (npc != null) return;
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMirrorSwing(org.bukkit.event.player.PlayerAnimationEvent event) {
        if (mirror != null && target == event.getPlayer()
                && event.getAnimationType() == org.bukkit.event.player.PlayerAnimationType.ARM_SWING)
            mirror.swung = true;
    }

    private Impostor impostor;
    private final ImpostorGear impostorGear;
    private final SkinRotation rotations=new SkinRotation();

    private boolean strictMannequin(){return plugin.getConfig().getBoolean(PacketAvatar.ENABLED,true);}
    private boolean canRender(Player p){
        return PacketEvents.getAPI().getPlayerManager().getChannel(p)!=null
                && (!strictMannequin() || supportsImpostor(p));
    }
    boolean supportsImpostor(Player p) {
        var client=PacketEvents.getAPI().getPlayerManager().getClientVersion(p);
        return client!=null && PacketAvatar.supported(plugin.getConfig().getBoolean(PacketAvatar.ENABLED,true),
                PacketEvents.getAPI().getServerManager().getVersion().getProtocolVersion(),client.getProtocolVersion());
    }

    private Location impostorSpawn(Player p,Impostor.Act act) {
        Location origin=p.getLocation();
        origin.setPitch(0);
        boolean behind=act==Impostor.Act.FOLLOWER;
        Vector front=origin.getDirection().multiply(behind?-1:1);
        int start=act==Impostor.Act.OBSERVER?8+random.nextInt(5):behind?6:8;
        for(int distance=start;distance>=4;distance--){
            for(int angle:new int[]{0,25,-25,55,-55,80,-80}){
                Location at=origin.clone().add(front.clone().rotateAroundY(Math.toRadians(angle)).multiply(distance));
                if(!at.getWorld().isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4)) continue;
                at.setX(at.getBlockX()+.5); at.setZ(at.getBlockZ()+.5);
                for(int dy:new int[]{0,-1,1,-2,2}){
                    at.setY(origin.getBlockY()+dy);
                    if(!isSafe(at) || !hasRoom(at)) continue;
                    Vector ray=at.clone().add(0,1.55,0).subtract(p.getEyeLocation()).toVector();
                    if(at.getWorld().rayTraceBlocks(p.getEyeLocation(),ray.clone().normalize(),ray.length(),
                            org.bukkit.FluidCollisionMode.NEVER,true)!=null) continue;
                    at.setYaw(yawToward(at,origin)+(act==Impostor.Act.OBSERVER?115:0));
                    return at;
                }
            }
        }
        return null;
    }

    private boolean startImpostor(Player p,Impostor.Act act) {
        if(!supportsImpostor(p)) return false;
        var identities=mirrorSkins.identities();
        String name=rotations.draw(identities,p.getName(),random);
        if(name==null) return false;
        var pair=mirrorSkins.get(name);
        if(pair==null) return false;
        Location spawn=impostorSpawn(p,act);
        if(spawn==null) return false;
        var dark=pair.corrupted();
        var normal=pair.normal();
        impostor=new Impostor(act,name,freshProfile(dark.value(),dark.signature()),plugin.getConfig());
        impostor.startYaw=spawn.getYaw();
        mode=Mode.IMPOSTOR;
        modeTicks=0;
        target=p;
        npcLocation=spawn;
        npc=new PacketAvatar(freshProfile(normal.value(),normal.signature()),ENTITY_IDS.getAndIncrement());
        npc.setLocation(toPacketLocation(spawn));
        if(!syncImpostor().contains(p)){
            despawn(false);
            return true;
        }
        rotations.commit(p.getName(),identities.get(name));
        lastSelectedTarget=p.getUniqueId();
        horrorManager.onAppearance(p,false,false);
        plugin.getLogger().fine("Impostor "+act+" as "+name+" for "+p.getName());
        return true;
    }

    // One audience for the actor, its profile changes, sounds, particles and fake lightning.
    private List<Player> syncImpostor(){
        boolean newViewer=false;
        List<Player> viewers=new ArrayList<>();
        var manager=PacketEvents.getAPI().getPlayerManager();
        for(Player viewer:Bukkit.getOnlinePlayers()){
            Object channel=manager.getChannel(viewer);
            if(channel==null) continue;
            boolean visible=!plugin.dreaming(viewer) && viewer.getWorld()==npcLocation.getWorld()
                    && Impostor.visible(impostor.name,viewer.getName(),viewer.getLocation().distanceSquared(npcLocation),impostor.radius)
                    && supportsImpostor(viewer);
            if(!visible){
                if(npc.hasSpawned(channel)) npc.despawn(channel);
                continue;
            }
            if(!npc.hasSpawned(channel)){
                npc.spawnMannequin(channel,impostor);
                newViewer=true;
                npc.updateRotation(npcLocation.getYaw(),npcLocation.getPitch());
            }
            viewers.add(viewer);
        }
        impostorGear.sync(impostor,npc,modeTicks,newViewer);
        return viewers;
    }

    private void rotateImpostor(float yaw,float pitch) {
        npcLocation.setYaw(yaw);
        npcLocation.setPitch(pitch);
        npc.setLocation(toPacketLocation(npcLocation));
        npc.updateRotation(yaw,pitch);
    }

    private void walkImpostor(Location goal,double speed,List<Player> viewers){
        Location before=npcLocation.clone();
        moveAdvanced(goal,speed,goal!=walkGoal);
        if(impostor.sounds && modeTicks%8==0 && hasSupport(npcLocation) && before.distanceSquared(npcLocation)>.001){
            var floor=npcLocation.clone().subtract(0,.15,0).getBlock().getBlockData().getSoundGroup();
            for(Player v:viewers) v.playSound(npcLocation,floor.getStepSound(),.48f,1f);
        }
    }

    private void tickImpostor(){
        if(target.getGameMode()==org.bukkit.GameMode.SPECTATOR ||
                target.getLocation().distanceSquared(npcLocation)>impostor.radius*impostor.radius){
            despawn(false); return;
        }
        int t=impostor.time(++modeTicks);
        if(ImpostorGear.digging(impostor.act,t)){
            if(impostor.work==null || !impostor.work.valid(npcLocation)){
                if(impostor.work!=null || impostor.previous<100 || modeTicks%10==0)
                    impostor.work=WandererWork.find(npcLocation);
            }
        } else impostor.work=null;
        var viewers=syncImpostor();
        if(!viewers.contains(target)){despawn(false);return;}
        boolean betrayal=impostor.act==Impostor.Act.BETRAYAL;
        if(t>=400){
            for(Player v:viewers){
                if(impostor.particles) emitVanishParticles(v::spawnParticle,npcLocation);
                if(impostor.sounds) playVanishSound(v,npcLocation);
            }
            if(betrayal && impostor.lightning) impostorFlash(viewers);
            despawn(false);
            return;
        }
        Location beforeMotion=npcLocation;
        boolean wasCrouched=impostor.crouch;
        boolean wasCorrupt=impostor.corrupt;
        Location player=target.getLocation();
        float yaw=yawToward(npcLocation,player);
        switch(impostor.act){
            case OBSERVER -> {
                if(t<100) rotateImpostor(impostor.startYaw+(float)Math.sin(t*.05)*9,12);
                else if(t<200){
                    double diff=Math.IEEEremainder(yaw-impostor.startYaw,360);
                    rotateImpostor(impostor.startYaw+(float)(diff*(t-100)/100),12*(200-t)/100f);
                } else if(t<300) faceTarget();
                else rotateImpostor(yaw,42f*Math.min((t-300)/60f,(400-t)/40f));
            }
            case WANDERER -> {
                impostor.crouch=Impostor.greeting(t-200);
                if(t<100 || t>=260 && t<340){
                    if(walkGoal==null || horizontalGap(walkGoal)<.55 || modeTicks%52==0){
                        double a=random.nextDouble()*2*Math.PI;
                        walkGoal=player.clone().add(Math.cos(a)*6,0,Math.sin(a)*6);
                    }
                    walkImpostor(walkGoal,.15,viewers);
                } else if(t<200){
                    var work=impostor.work;
                    if(work==null){ faceTarget(); break; }
                    var direction=npcLocation.clone().setDirection(work.aim().toVector()
                            .subtract(npcLocation.toVector()).setY(work.aim().getY()-npcLocation.getY()-1.62));
                    rotateImpostor(direction.getYaw(),direction.getPitch());
                    if(modeTicks%7==0){
                        MirrorReplay.swing(npc,this::swingMainArm);
                        var block=work.block().getBlockData();
                        if(impostor.sounds) for(Player v:viewers)
                            v.playSound(work.aim(),block.getSoundGroup().getHitSound(),.7f,.95f);
                    }
                } else faceTarget();
            }
            case FOLLOWER -> {
                double gap=horizontalGap(player);
                if(t>=340) rotateImpostor(yaw+30f*(float)Math.sin((t-340)*Math.PI/15),0);
                else if(!watchingAdvanced() && gap>5) walkImpostor(player,Math.min(.31,gap-5),viewers);
                else faceTarget();
            }
            case BETRAYAL -> {
                impostor.crouch=Impostor.greeting(t-100);
                if(t<100 && horizontalGap(player)>1.85) walkImpostor(player,.16,viewers);
                else if(t>=240 && t<320) rotateImpostor(yaw,Math.min(35,35f*(t-240)/40));
                else faceTarget();
                if(impostor.crossed(t,240) && impostor.sounds)
                    for(Player v:viewers) corruptionCue(v,false);
                if(t>=280) impostor.corrupt=true;
                if(t>=280 && t<320 && modeTicks%5==0 && impostor.particles)
                    for(Player v:viewers) corruptionSmoke(v::spawnParticle,npcLocation.clone().add(0,1,0));
                if(impostor.crossed(t,320)) for(Player v:viewers){
                    if(impostor.particles) emitVanishParticles(v::spawnParticle,npcLocation);
                    if(impostor.sounds) corruptionCue(v,true);
                }
                if(impostor.crossed(t,360) && teleportNearTarget()){
                    viewers=syncImpostor();
                    if(impostor.sounds) for(Player v:viewers){
                        v.playSound(npcLocation,Sound.ENTITY_ENDERMAN_STARE,1f,.60f);
                        v.playSound(npcLocation,Sound.ENTITY_GHAST_SCREAM,1.1f,.55f);
                    }
                    if(impostor.effectTicks>0) for(var type:List.of(PotionEffectType.BLINDNESS,PotionEffectType.NAUSEA))
                        target.addPotionEffect(new PotionEffect(type,impostor.effectTicks,0,false,false,true));
                    if(impostor.damage>0) target.damage(impostor.damage);
                }
            }
        }
        if(beforeMotion==npcLocation && (!hasSupport(npcLocation) || verticalVelocity!=0)){
            Location next=resolveCollision(npcLocation,new Vector());
            moveNpcSmoothly(npcLocation,next);
            npcLocation=next;
            npc.setLocation(toPacketLocation(next));
        }
        if(wasCorrupt!=impostor.corrupt || wasCrouched!=impostor.crouch)
            for(Object channel:npc.getChannels()) npc.disguise(channel,impostor);
        impostor.previous=t;
    }

    private void corruptionCue(Player viewer,boolean snap){
        if(snap) viewer.playSound(npcLocation,Sound.ENTITY_WARDEN_AGITATED,1f,.60f);
        else viewer.playSound(npcLocation,Sound.AMBIENT_CAVE,1f,.75f);
    }

    private void impostorFlash(List<Player> viewers){
        int id=ENTITY_IDS.getAndIncrement();
        UUID uuid=UUID.randomUUID();
        for(Player v:viewers){
            var manager=PacketEvents.getAPI().getPlayerManager();
            manager.sendPacket(v,new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity(
                    id,uuid,com.github.retrooper.packetevents.protocol.entity.type.EntityTypes.LIGHTNING_BOLT,
                    toPacketLocation(npcLocation),0f,0,null));
            if(impostor.sounds) v.playSound(npcLocation,Sound.ENTITY_LIGHTNING_BOLT_THUNDER,.65f,.85f);
            Bukkit.getScheduler().runTaskLater(plugin,()->{
                if(v.isOnline()) manager.sendPacket(v,new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities(id));
            },5L);
        }
    }

    private boolean tryMirror(Player player, Location spawn) {
        MirrorSkins.Pair pair = mirrorSkins.get(player.getName());
        if (pair == null) return false;
        if (PacketEvents.getAPI().getPlayerManager().getChannel(player)==null) return false;
        // Prefer visible ground in front of the player at the same elevation.
        Location origin = player.getLocation();
        origin.setPitch(0);
        Vector forward = origin.getDirection();
        for (int distance=6; distance>=4; distance--) {
            Location pos = origin.clone().add(forward.clone().multiply(distance));
            pos.setY(origin.getBlockY());
            if (!isSafe(pos) || !hasRoom(pos)) continue;
            Vector sight = pos.clone().add(0,1.55,0).subtract(player.getEyeLocation()).toVector();
            if (player.getWorld().rayTraceBlocks(player.getEyeLocation(),sight.clone().normalize(),sight.length(),
                    org.bukkit.FluidCollisionMode.NEVER,true) != null) continue;
            pos.setYaw(yawToward(pos,origin));
            pos.setPitch(0);
            spawn = pos;
            break;
        }
        try {
            int serverProtocol = PacketEvents.getAPI().getServerManager().getVersion().getProtocolVersion();
            var clientVersion = PacketEvents.getAPI().getPlayerManager().getClientVersion(player);
            int clientProtocol = clientVersion==null ? -1 : clientVersion.getProtocolVersion();
            boolean basic = !strictMannequin() && plugin.getConfig().getBoolean("doppelganger.basic-packets",false);
            int skinIndex = basic ? -1 : MirrorReplay.skinIndex(serverProtocol,clientProtocol);
            mode = Mode.MIRROR;
            modeTicks = 0;
            forcedAttack = false;
            huntingAppearanceInProgress = false;
            target = player;
            npcLocation = spawn;
            plugin.getLogger().fine("Doppelganger spawn: server=" + serverProtocol
                    + " client=" + clientProtocol + " skinIndex=" + skinIndex + " basic=" + basic + " eyesOnBase=true");
            mirror = new MirrorReplay(player,spawn,pair,basic,skinIndex,MirrorReplay.readDelay(plugin.getConfig()));
            showMirror(false);
            horrorManager.onEncounter(player,false);
            plugin.getLogger().fine("Doppelganger active: "+player.getName());
        } catch (RuntimeException failure) {
            abortMirror(failure);
        }
        return true;
    }

    private void abortMirror(RuntimeException failure) {
        plugin.getLogger().log(java.util.logging.Level.WARNING,"Doppelganger cancelled",failure);
        despawn(false);
    }

    private void showMirror(boolean reveal) {
        Object channel = PacketEvents.getAPI().getPlayerManager().getChannel(target);
        if (channel==null) throw new IllegalStateException("Missing player channel");
        MirrorSkins.Signed texture = mirror.pair.texture(reveal);
        createNpc(npcLocation, texture.value(), texture.signature());
        mirrorMannequin=spawnHidden(target,channel);
        if (!mirrorMannequin) mirrorBoard=target.getScoreboard();
        mirror.spawned(npc);
        npc.updateRotation(npcLocation.getYaw(),npcLocation.getPitch());
    }

    private void clearMirrorProfile() {
        if (npc != null) npc.despawnAll();
        mirrorMannequin=false;
        npc = null;
        clearMirrorTeam();
        npcTeamName = null;
        npcProfileName = null;
    }

    private void clearMirrorTeam() {
        if (mirrorBoard != null && npcTeamName != null) {
            Team team = mirrorBoard.getTeam(npcTeamName);
            if (team != null) team.unregister();
        }
        mirrorBoard = null;
    }

    private void tickMirror() {
        if (target.getGameMode()==org.bukkit.GameMode.SPECTATOR || target.getLocation().distanceSquared(npcLocation)>64*64) {
            despawn(false);
            return;
        }
        int tick = ++modeTicks;
        if (tick >= MirrorReplay.END) {
            playVanishSound(target, npcLocation);
            emitVanishParticles(target::spawnParticle,npcLocation);
            despawn(false);
            return;
        }
        if (!mirrorMannequin && target.getScoreboard()!=mirrorBoard) {
            clearMirrorTeam();
            mirrorBoard=target.getScoreboard();
            hideNameFor(target);
        }
        MirrorReplay.Frame f = mirror.advance(tick,target);
        if (f != null) {
            Vector delta = mirror.plane.reflect(f.at().toVector().subtract(mirror.previous.toVector()));
            mirror.previous = f.at();
            // Ignore teleports. Sweep each step and slide along blocked axes.
            if (delta.lengthSquared() <= 4) {
                int steps = Math.max(1,(int)Math.ceil(delta.length()/.2));
                delta.multiply(1.0/steps);
                for (int i=0;i<steps;i++) {
                    if (delta.getY()>0) shiftMirror(0,delta.getY(),0);
                    shiftMirror(delta.getX(),0,0);
                    shiftMirror(0,0,delta.getZ());
                    if (delta.getY()<0) shiftMirror(0,delta.getY(),0);
                }
            }
            npcLocation.setYaw(mirror.plane.reflectYaw(f.at().getYaw()));
            npcLocation.setPitch(f.at().getPitch());
            npc.updateLocation(toPacketLocation(npcLocation));
            mirror.pose(npc,f.crouch(),f.sprint());
            if (!mirror.basicPackets && !mirror.worn.equals(f.gear())) {
                mirror.worn = f.gear();
                mirror.worn.apply(npc);
            }
            if (!mirror.basicPackets && f.swing()) MirrorReplay.swing(npc,this::swingMainArm);
        }
        // Follow the moving copy, but never broadcast this private manifestation.
        emitManifestationSmoke();
        if (tick < MirrorReplay.STOP) return;
        mirror.pose(npc,false,false);
        if (tick == MirrorReplay.CORRUPT) corruptionCue(target,false);
        faceTarget();
        if (tick == MirrorReplay.REVEAL) {
            if (mirrorMannequin) {
                var dark=mirror.pair.corrupted();
                // Only the texture profile changes. Entity UUID, ID, equipment and gaze stay intact.
                npc.reveal(freshProfile(dark.value(),dark.signature()));
            } else {
                clearMirrorProfile();
                showMirror(true);
            }
        }
        if (MirrorReplay.smokeAt(tick)) {
            corruptionSmoke(target::spawnParticle,npcLocation.clone().add(0,1,0));
        }
        if (tick == MirrorReplay.SNAP) {
            emitVanishParticles(target::spawnParticle,npcLocation);
            corruptionCue(target,true);
        }
    }

    private void shiftMirror(double x,double y,double z) {
        if (x==0 && y==0 && z==0) return;
        Location next = npcLocation.clone().add(x,y,z);
        if (MirrorReplay.Plane.canMove(npcLocation,next,target.getLocation()) && hasRoom(next)) npcLocation = next;
    }

    // Search loaded columns around the player's feet, never the dimension roof.
    private Location visibleGround(Player player,int min,int max,boolean forward, Limbo.Area area){
        return visibleGround(player,min,max,forward,area,null);
    }
    private Location visibleGround(Player player,int min,int max,boolean forward, Limbo.Area area,Location avoid){
        Location origin=player.getLocation(),eye=player.getEyeLocation();
        World w=origin.getWorld();
        double heading=forward?origin.getYaw():random.nextDouble()*360;
        if(avoid!=null)heading=yawToward(avoid,origin);
        for(int pass=0;pass<(forward?2:1);pass++){
            for(int r=max;r>=min;r--){
                for(int i=pass==0?0:5;i<(forward && pass==0?5:16);i++){
                    double a=Math.toRadians(heading+(i%2==0?1:-1)*((i+1)/2)*22.5);
                    int x=(int)Math.floor(origin.getX()-Math.sin(a)*r);
                    int z=(int)Math.floor(origin.getZ()+Math.cos(a)*r);
                    if(!w.isChunkLoaded(x>>4,z>>4))continue;
                    for(int dy:new int[]{0,-1,1,-2,2,-3,3}){
                        int y=origin.getBlockY()+dy;
                        if(y<=w.getMinHeight() || y+1>=w.getMaxHeight())continue;
                        Location at=new Location(w,x+.5,y,z+.5);
                        if(area!=null && !area.contains(at))continue;
                        if(avoid!=null && (avoid.distanceSquared(at)<4 ||
                                origin.distanceSquared(at)>=origin.distanceSquared(avoid)))continue;
                        if(!isSafe(at) || !hasRoom(at) || at.getBlock().isLiquid()
                                || w.getBlockAt(x,y+1,z).isLiquid())continue;
                        var floor=w.getBlockAt(x,y-1,z);
                        if(floor.getBoundingBox().getMaxY()<y-.01)continue;
                        Vector ray=at.clone().add(0,1.55,0).toVector().subtract(eye.toVector());
                        double length=ray.length();
                        if(length<.1 || w.rayTraceBlocks(eye,ray.normalize(),length,org.bukkit.FluidCollisionMode.NEVER,true)!=null)continue;
                        at.setYaw(yawToward(at,origin));
                        return at;
                    }
                }
            }
        }
        return null;
    }
    private Location findSpawnLocation(Player player) {
        World world = player.getWorld();
        double min = Math.max(4.0, plugin.getConfig().getDouble("herobrine.stalking.min-distance", 10.0));
        double max = Math.max(min + 1.0, plugin.getConfig().getDouble("herobrine.stalking.max-distance", 30.0));
        if(world.getEnvironment()==World.Environment.NETHER || world.getEnvironment()==World.Environment.THE_END){
            int near=Math.clamp((int)Math.ceil(min),2,32);
            int far=Math.clamp((int)Math.floor(max),near,32);
            Location point=visibleGround(player,near,near+random.nextInt(far-near+1),false,null);
            if(point==null)point=visibleGround(player,2,near-1,false,null);
            return point;
        }
        for (int attempt = 0; attempt < 24; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double distance = min + random.nextDouble() * (max - min);
            int x = (int) Math.floor(player.getLocation().getX() + Math.cos(angle) * distance);
            int z = (int) Math.floor(player.getLocation().getZ() + Math.sin(angle) * distance);
            int y = world.getHighestBlockYAt(x, z) + 1;
            Location candidate = new Location(world, x + 0.5, y, z + 0.5);
            if (isSafe(candidate)) {
                candidate.setYaw(yawToward(candidate, player.getLocation()));
                return candidate;
            }
        }
        return null;
    }

    private boolean isSafe(Location location) {
        return location.getBlock().isPassable()
                && location.clone().add(0, 1, 0).getBlock().isPassable()
                && location.clone().subtract(0, 1, 0).getBlock().getType().isSolid();
    }

    private void createNpc(Location location) {
        String texture = plugin.getConfig().getString("herobrine.appearance.skin.texture-value", "");
        String signature = plugin.getConfig().getString("herobrine.appearance.skin.signature", "");
        if (texture == null || texture.isBlank()) {
            plugin.getLogger().severe("Skin texture-value mancante in config.yml; NPC non creato.");
            mode = Mode.NONE;
            target = null;
            return;
        }
        createNpc(location,texture,signature);
    }

    static UserProfile freshProfile(String texture, String signature) {
        UUID id = UUID.randomUUID();
        String name = "HB" + id.toString().replace("-", "").substring(0,12);
        return new UserProfile(id,name,List.of(new TextureProperty("textures",texture,
                signature == null || signature.isBlank() ? null : signature)));
    }

    private void createNpc(Location location, String texture, String signature) {
        UserProfile profile = freshProfile(texture,signature);
        npcProfileName = profile.getName();
        npcTeamName = npcProfileName.toLowerCase(java.util.Locale.ROOT);
        npc = new PacketAvatar(profile, ENTITY_IDS.getAndIncrement());
        npc.setLocation(toPacketLocation(location));
    }

    private final java.util.Set<UUID> failedViewers=new java.util.HashSet<>();
    private boolean updateViewers() {
        if(impostor!=null)return syncImpostor().contains(target);
        if(npc==null || npcLocation==null)return false;
        var manager=PacketEvents.getAPI().getPlayerManager();
        for(Player viewer:Bukkit.getOnlinePlayers()){
            Object channel=manager.getChannel(viewer);
            if(channel==null)continue;
            if(!plugin.dreaming(viewer) && viewer.getWorld()==npcLocation.getWorld()){
                if(!npc.hasSpawned(channel) && !failedViewers.contains(viewer.getUniqueId())){
                    try{spawnHidden(viewer,channel);}
                    catch(RuntimeException failure){
                        failedViewers.add(viewer.getUniqueId());
                        plugin.getLogger().warning("Avatar unavailable for "+viewer.getName()+": "+failure);
                    }
                }
            }else if(npc.hasSpawned(channel))npc.despawn(channel);
        }
        Object channel=manager.getChannel(target);
        if(channel!=null && npc.hasSpawned(channel) && (!strictMannequin() || npc.isMannequin(channel)))return true;
        huntingAppearanceInProgress=false;
        despawn(false);
        return false;
    }

    private boolean spawnHidden(Player viewer,Object channel){
        boolean strict=strictMannequin();
        if(!strict)hideNameFor(viewer);
        return npc.spawnConfigured(channel,strict,strict && supportsImpostor(viewer));
    }

    private void hideNameFor(Player viewer) {
        if (npcProfileName == null || npcTeamName == null) return;
        Scoreboard board = viewer.getScoreboard();
        Team team = board.getTeam(npcTeamName);
        if (team == null) team = board.registerNewTeam(npcTeamName);
        team.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.NEVER);
        team.addEntry(npcProfileName);
    }

    private void removeNameTeams() {
        if (npcTeamName == null) return;
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            Team team = viewer.getScoreboard().getTeam(npcTeamName);
            if (team != null) team.unregister();
        }
        npcTeamName = null;
        npcProfileName = null;
    }

    private void faceTarget() {faceTarget(-1);}
    void paralysisLook(int frame){faceTarget(frame);}
    private void faceTarget(int paralysisFrame) {
        if (npc == null || target == null) return;
        Location eyes = npcLocation.clone().add(0, 1.62, 0);
        Location targetEyes = target.getEyeLocation();
        npcLocation.setYaw(yawToward(eyes, targetEyes));
        double horizontal = Math.hypot(targetEyes.getX() - eyes.getX(), targetEyes.getZ() - eyes.getZ());
        float pitch = (float) Math.toDegrees(Math.atan2(eyes.getY() - targetEyes.getY(), horizontal));
        float limit = mode==Mode.MIRROR ? 20f : 85f;
        pitch = Math.max(-limit, Math.min(limit, pitch));
        if(paralysisFrame>=0)pitch=ParalysisSequence.pitch(paralysisFrame,pitch);
        if (mode==Mode.MIRROR && mirror!=null) {
            if (modeTicks==MirrorReplay.CORRUPT) mirror.startPitch=pitch;
            pitch=MirrorReplay.pitchAt(modeTicks,mirror.startPitch,pitch);
        }
        npcLocation.setPitch(pitch);
        npc.updateRotation(npcLocation.getYaw(), npcLocation.getPitch());
    }

    private boolean watchingAdvanced() {
        Location eye=target.getEyeLocation();
        var box=new org.bukkit.util.BoundingBox(npcLocation.getX()-.34,npcLocation.getY(),
                npcLocation.getZ()-.34,npcLocation.getX()+.34,npcLocation.getY()+1.85,npcLocation.getZ()+.34);
        Vector direction=eye.getDirection();
        var hit=box.rayTrace(eye.toVector(),direction,40);
        if(hit==null) return false;
        double distance=hit.getHitPosition().distance(eye.toVector());
        return distance<.01 || eye.getWorld().rayTraceBlocks(eye,direction,distance,
                org.bukkit.FluidCollisionMode.NEVER,true)==null;
    }

    private void tickAdvanced() {
        Location player=target.getLocation();
        if (player.distanceSquared(npcLocation)>48*48) { despawn(); return; }
        var previous=advanced.phase;
        boolean seen=previous==AdvancedStalking.Phase.WALK && watchingAdvanced();
        boolean reached=previous==AdvancedStalking.Phase.FOLLOW
                && player.distanceSquared(npcLocation)<=1.85*1.85
                && Math.abs(player.getY()-npcLocation.getY())<=1.1
                && hasSupport(npcLocation) && verticalVelocity<=0 && hasClearAttackPath();
        advanced.advance(seen,reached);
        if (seen) {
            detourTicks=0;
            midpointSoundscape.playAppearanceEerie(target);
        }
        switch(advanced.phase) {
            case WALK -> {
                if(walkGoal==null || modeTicks%45==0 || horizontalGap(walkGoal)<.55
                        || horizontalGap(player)>advanced.radius+1) {
                    double angle=random.nextDouble()*2*Math.PI;
                    double radius=advanced.radius*(.35+.65*random.nextDouble());
                    walkGoal=player.clone().add(Math.cos(angle)*radius,0,Math.sin(angle)*radius);
                }
                moveAdvanced(walkGoal,.16,false);
            }
            case FOLLOW -> moveAdvanced(player,.31,true);
            case NO -> {
                if(advanced.ticks==0) faceTarget();
                float yaw=npcLocation.getYaw()+advanced.headOffset();
                for(Object channel:npc.getChannels())
                    PacketEvents.getAPI().getProtocolManager().sendPacket(channel,
                        new com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook(
                                npc.getId(),yaw));
            }
            case DONE -> {
                eyeTriggeredVanish=previous==AdvancedStalking.Phase.NO;
                despawn();
            }
        }
    }

    private double horizontalGap(Location goal) {
        return Math.hypot(goal.getX()-npcLocation.getX(),goal.getZ()-npcLocation.getZ());
    }

    private boolean safeStep(Vector direction) {
        Location probe=npcLocation.clone().add(direction.clone().multiply(.8));
        if(!probe.getWorld().isChunkLoaded(probe.getBlockX()>>4,probe.getBlockZ()>>4)) return false;
        if(!hasRoom(probe) && !hasRoom(probe.clone().add(0,1.01,0))) return false;
        for(int i=0;i<4;i++) {
            var block=probe.clone().subtract(0,i+.1,0).getBlock();
            if(block.isLiquid()) return false;
            if(!block.isPassable()) return true;
        }
        return false;
    }

    private void moveAdvanced(Location goal,double speed,boolean following) {
        double gap=horizontalGap(goal);
        Vector direction=goal.toVector().subtract(npcLocation.toVector()).setY(0);
        if(gap>.001) direction.normalize();
        else direction.zero();
        if(detourTicks>0) { direction=detour.clone(); detourTicks--; }
        boolean grounded=hasSupport(npcLocation) && verticalVelocity<=0;
        if(grounded && direction.lengthSquared()>.01 && !safeStep(direction)) {
            detourTicks=0;
            for(int angle:new int[]{45,-45,85,-85,135,-135}) {
                Vector side=direction.clone().rotateAroundY(Math.toRadians(angle));
                if(safeStep(side)) {
                    detour=side;
                    detourTicks=5;
                    direction=side;
                    break;
                }
            }
            if(detourTicks==0) direction.zero();
        }
        double step=following && gap<1.4 && hasClearAttackPath() ? 0 : Math.min(speed,gap);
        Location next=resolveCollision(npcLocation,direction.clone().multiply(step));
        if(grounded && next.distanceSquared(npcLocation)<.00001) {
            walkGoal=null;
            detourTicks=0;
        }
        float yaw=direction.lengthSquared()<.01 ? npcLocation.getYaw()
                : yawToward(npcLocation,npcLocation.clone().add(direction));
        next.setYaw(yaw);
        next.setPitch(0);
        moveNpcSmoothly(npcLocation,next);
        npcLocation=next;
        npc.setLocation(toPacketLocation(next));
        if(following) faceTarget();
        else npc.updateRotation(yaw,0);
    }

    private boolean isTargetLookingAtHerobrine() {
        Location eyes = npcLocation.clone().add(0, 1.62, 0);
        Location playerEyes = target.getEyeLocation();
        Vector toEyes = eyes.toVector().subtract(playerEyes.toVector());
        double distance = toEyes.length();
        if (distance < 0.001) return true;
        Vector ray = toEyes.normalize();
        // Narrow eye contact, not just looking toward the NPC's body.
        double dot = playerEyes.getDirection().normalize().dot(ray);
        double tolerance = Math.atan2(0.19, distance);
        if (dot < Math.cos(Math.max(Math.toRadians(2.5), tolerance))) return false;
        return target.getWorld().rayTraceBlocks(playerEyes, ray, distance) == null;
    }

    private boolean teleportNearTarget() {
        Location player = target.getLocation();
        Vector forward = player.getDirection().setY(0);
        if (forward.lengthSquared() < 0.001) forward = new Vector(1, 0, 0);
        forward.normalize();
        // Appear within view, but not inside the player's collision box.
        for (double angle : new double[]{0, 45, -45, 90, -90, 180}) {
            Vector offset = forward.clone().rotateAroundY(Math.toRadians(angle)).multiply(1.7);
            Location candidate = player.clone().add(offset);
            candidate.setY(player.getY());
            if (!hasRoom(candidate) || !hasSupport(candidate)) continue;
            if(impostor!=null) {
                Vector ray=candidate.clone().add(0,1.55,0).subtract(target.getEyeLocation()).toVector();
                if(player.getWorld().rayTraceBlocks(target.getEyeLocation(),ray.clone().normalize(),ray.length(),
                        org.bukkit.FluidCollisionMode.NEVER,true)!=null) continue;
                verticalVelocity=0;
                jumpTicksRemaining=0;
            }
            candidate.setYaw(yawToward(candidate, target.getEyeLocation()));
            candidate.setPitch(0);
            // NPC.setLocation updates server-side position; packet teleport must reach viewers too.
            npcLocation = candidate;
            npc.setLocation(toPacketLocation(candidate));
            npc.despawnAll();
            if(!updateViewers())return false;
            faceTarget();
            return true;
        }
        return false;
    }

    private void chaseTargetWithoutDamage() {
        if (npc == null || target == null) return;
        Vector delta = target.getLocation().toVector().subtract(npcLocation.toVector());
        Vector horizontal = new Vector(delta.getX(), 0, delta.getZ());
        if (horizontal.lengthSquared() < 0.0001) return;
        Vector motion = horizontal.normalize().multiply(Math.min(0.65, horizontal.length()));
        Location next = resolveCollision(npcLocation, motion);
        next.setYaw(npcLocation.getYaw());
        next.setPitch(npcLocation.getPitch());
        moveNpcSmoothly(npcLocation, next);
        npcLocation = next;
        npc.setLocation(toPacketLocation(npcLocation));
    }

    private void chaseTarget() {
        if (npc == null || target == null) return;
        Location targetLocation = target.getLocation();
        Vector delta = targetLocation.toVector().subtract(npcLocation.toVector());
        double distance = delta.length();
        if (distance > 0.001) {
            // Client relative-move packets have limited delta range; keep each step small.
            double speed = Math.min(0.9, Math.max(0.05, plugin.getConfig().getDouble("combat.chase.speed-blocks-per-tick", 0.28)));
            // Horizontal steering: the target's vertical position must not steal jump speed.
            Vector horizontal = new Vector(delta.getX(), 0, delta.getZ());
            Vector step = horizontal.lengthSquared() < 0.0001 ? new Vector(0, 0, 0)
                    : horizontal.normalize().multiply(Math.min(speed, Math.sqrt(delta.getX() * delta.getX() + delta.getZ() * delta.getZ())));
            Location next = resolveCollision(npcLocation, step);
            // Do not abort the entire chase tick when a wall blocks horizontal movement.
            // Vertical jump/gravity must still advance, and melee logic must still run.
            next.setYaw(npcLocation.getYaw());
            next.setPitch(npcLocation.getPitch());
            moveNpcSmoothly(npcLocation, next);
            npcLocation = next;
            npc.setLocation(toPacketLocation(npcLocation));
        }

        if (distance <= 2.0 && hasClearAttackPath() && attackCooldownTicks-- <= 0) {
            attackCooldownTicks = Math.max(1, (int) Math.round(plugin.getConfig().getInt("combat.attack.cooldown-ticks", 20)));
            MirrorReplay.swing(npc,this::swingMainArm);
            double damage = Math.max(0.0, plugin.getConfig().getDouble("combat.attack.damage", 4.0));
            target.damage(damage);
            Vector knockback = target.getLocation().toVector().subtract(npcLocation.toVector());
            if (knockback.lengthSquared() > 0.001) target.setVelocity(knockback.normalize().multiply(0.35).setY(0.18));
        }
    }

    /** Packet NPC physics: jump ahead of a one-block ledge, integrate vertical
     * velocity every tick and never pass through solid blocks. */
    private Location resolveCollision(Location origin, Vector motion) {
        Location feet = origin.clone();
        Vector horizontal = motion.clone().setY(0);
        boolean grounded = hasSupport(feet);

        if (grounded && verticalVelocity <= 0 && jumpTicksRemaining == 0
                && plugin.getConfig().getBoolean("combat.chase.auto-jump", true)
                && horizontal.lengthSquared() > 0.00001) {
            Vector direction = horizontal.clone().normalize();
            // Anticipate a raised floor by at least one block before contact.
            // Detect the actual solid foot-level block, not only a full-body
            // collision (which may miss the ledge at fractional positions).
            boolean oneBlockLedge = false;
            boolean walking = mode==Mode.ADVANCED && advanced.phase==AdvancedStalking.Phase.WALK
                    || mode==Mode.IMPOSTOR && impostor.act==Impostor.Act.WANDERER;
            for (double distance = walking ? .4 : 1.0; distance <= (walking ? 1.15 : 2.0); distance += 0.20) {
                Location probe = feet.clone().add(direction.clone().multiply(distance));
                Location footBlock = probe.clone().add(0, 0.10, 0);
                Location landing = probe.clone().add(0, 1.01, 0);
                if (!footBlock.getBlock().isPassable()
                        && hasRoom(landing)
                        && hasRoom(feet.clone().add(0, 1.01, 0))) {
                    oneBlockLedge = true;
                    break;
                }
            }
            if (oneBlockLedge) {
                verticalVelocity = 0.52;
                jumpTicksRemaining = 1;
            }
        }

        // Vertical physics must run even while horizontal movement is blocked.
        if (jumpTicksRemaining > 0 || !grounded) {
            double dy = verticalVelocity;
            if (dy > 0) {
                // Move upward in small steps to prevent ceiling clipping.
                double remaining = dy;
                while (remaining > 0.0001) {
                    double step = Math.min(0.10, remaining);
                    Location up = feet.clone().add(0, step, 0);
                    if (!hasRoom(up)) {
                        verticalVelocity = 0;
                        break;
                    }
                    feet = up;
                    remaining -= step;
                }
            } else if (dy < 0) {
                double remaining = Math.min(0.65, -dy);
                while (remaining > 0.0001) {
                    double step = Math.min(0.10, remaining);
                    Location down = feet.clone().subtract(0, step, 0);
                    if (!hasRoom(down) || hasSupport(down)) {
                        // Stop at the current floor; never snap upwards into
                        // an unrelated block or fall through the landing ledge.
                        if (mode==Mode.ADVANCED || mode==Mode.IMPOSTOR) {
                            // Finish short descents so a landed avatar can start the head gesture.
                            for(int fine=0;fine<12 && !hasSupport(feet);fine++) {
                                Location lower=feet.clone().subtract(0,.01,0);
                                if(!hasRoom(lower)) break;
                                feet=lower;
                            }
                        }
                        verticalVelocity = 0;
                        jumpTicksRemaining = 0;
                        break;
                    }
                    feet = down;
                    remaining -= step;
                }
            }
            // Do not cancel the upward half of a jump merely because a floor
            // is still close below the NPC.
            if (verticalVelocity > 0 || !hasSupport(feet)) {
                verticalVelocity = Math.max(-0.65, verticalVelocity - 0.08);
            } else {
                verticalVelocity = 0;
                jumpTicksRemaining = 0;
            }
        } else {
            verticalVelocity = 0;
        }

        Location candidate = feet.clone().add(horizontal);
        if (hasRoom(candidate)) return candidate;
        Location alongX = feet.clone().add(horizontal.getX(), 0, 0);
        Location alongZ = feet.clone().add(0, 0, horizontal.getZ());
        if (hasRoom(alongX)) return alongX;
        if (hasRoom(alongZ)) return alongZ;
        return feet;
    }

    private boolean hasRoom(Location feet) {
        double[] offsets = {-0.29, 0.29};
        for (double dx : offsets) for (double dz : offsets) {
            for (double y : new double[]{0.05, 0.65, 1.25, 1.75}) {
                if (!feet.clone().add(dx, y, dz).getBlock().isPassable()) return false;
            }
        }
        return true;
    }

    private boolean hasSupport(Location feet) {
        return !feet.clone().subtract(0, 0.1, 0).getBlock().isPassable();
    }

    private boolean hasClearAttackPath() {
        Location eye = npcLocation.clone().add(0, 1.6, 0);
        Location other = target.getEyeLocation();
        Vector ray = other.toVector().subtract(eye.toVector());
        double length = ray.length();
        return length < 0.01 || npcLocation.getWorld().rayTraceBlocks(eye, ray.normalize(), length) == null;
    }

    private void applyStalkingContactEffects(Player player, boolean knockbackEnabled) {
        int ticks = Math.max(1, plugin.getConfig().getInt("herobrine.stalking.contact.effect-duration-ticks", 60));
        player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, ticks, 0, false, false, true));
        player.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, ticks, 0, false, false, true));
        player.getWorld().playSound(player.getLocation(), Sound.ENTITY_GHAST_SCREAM, 1.1f, 0.55f);
        if (knockbackEnabled && npcLocation != null) {
            Vector push = player.getLocation().toVector().subtract(npcLocation.toVector()).setY(0);
            if (push.lengthSquared() < 0.001) push = player.getLocation().getDirection().multiply(-1).setY(0);
            if (push.lengthSquared() < 0.001) push = new Vector(1, 0, 0);
            double strength = Math.max(0.0, plugin.getConfig().getDouble("herobrine.stalking.contact.knockback-strength", 2.0));
            player.setVelocity(push.normalize().multiply(strength * 0.5).setY(0.45));
        }
    }

    static boolean manifestationDue(org.bukkit.configuration.ConfigurationSection config, boolean hunting, int tick) {
        String key = hunting ? "hunting-duration-seconds" : "duration-seconds";
        int seconds = config.getInt("herobrine.appearance.manifestation-smoke." + key, hunting ? 1 : 3);
        return tick > 0 && tick % 2 == 0 && tick <= 20L * seconds;
    }

    private void emitManifestationSmoke() {
        if (npcLocation == null || !plugin.getConfig().getBoolean("herobrine.appearance.manifestation-smoke.enabled", true)) return;
        boolean hunting = mode == Mode.ATTACK_WINDUP || mode == Mode.ATTACKING;
        if (!manifestationDue(plugin.getConfig(),hunting,modeTicks)) return;
        emitSmokeAtActor(mode == Mode.MIRROR ? target::spawnParticle : npcLocation.getWorld()::spawnParticle);
    }

    void bedsideSmoke(BedsideSmoke smoke,long now){
        if(npcLocation==null || !plugin.getConfig().getBoolean("herobrine.appearance.manifestation-smoke.enabled",true))return;
        smoke.pulse(now,()->emitSmokeAtActor(target::spawnParticle,true),(x,y,z,speed)->{
            // A count of zero sends a single directed particle to the dreamer.
            Location origin=npcLocation.clone().add(.18*x,1.1+.18*y,.18*z);
            target.spawnParticle(Particle.LARGE_SMOKE,origin,0,x,y,z,speed);
        });
    }

    private void emitSmokeAtActor(ParticleSink smoke){emitSmokeAtActor(smoke,false);}
    private void emitSmokeAtActor(ParticleSink smoke,boolean feet){
        World world = npcLocation.getWorld();
        int around = Math.max(0, plugin.getConfig().getInt("herobrine.appearance.manifestation-smoke.around-herobrine-count", 2));
        if (around > 0) smoke.emit(Particle.SMOKE, npcLocation.clone().add(0, feet?.12:.9, 0), around, .28, feet?.05:.65, .28, .003);
        int count = Math.max(0, plugin.getConfig().getInt("herobrine.appearance.manifestation-smoke.ground-particle-count", 65));
        double radius = Math.max(0, plugin.getConfig().getDouble("herobrine.appearance.manifestation-smoke.ground-radius", 5.0));
        java.util.concurrent.ThreadLocalRandom rng = java.util.concurrent.ThreadLocalRandom.current();
        for (int i = 0; i < count; i++) {
            double x = npcLocation.getX() + (radius > 0 ? rng.nextDouble(-radius, radius) : 0);
            double z = npcLocation.getZ() + (radius > 0 ? rng.nextDouble(-radius, radius) : 0);
            Location point = new Location(world, x, npcLocation.getY() + 1.0, z);
            for (int depth = 0; depth < 5; depth++) {
                Location floor = point.clone().subtract(0, depth, 0);
                if (floor.clone().subtract(0, 0.25, 0).getBlock().getType().isSolid()
                        && floor.getBlock().isPassable()) {
                    smoke.emit(Particle.SMOKE, floor.add(0, 0.12, 0), 1, 0.12, 0.06, 0.12, 0.002);
                    break;
                }
            }
        }
    }

    private void emitPresenceParticles() {
        if (npcLocation == null || modeTicks % 5 != 0) return;
        npcLocation.getWorld().spawnParticle(Particle.SMOKE, npcLocation.clone().add(0, 1, 0), 3, .25, .65, .25, .01);
    }

    private void playStalkingVanishLightning(World world, Location at) {
        if (mode != Mode.ADVANCED && mode != Mode.STALKING && mode != Mode.STALKING_JUMPSCARE) return;
        boolean lightning = nextStalkingVanishLightning;
        nextStalkingVanishLightning = !nextStalkingVanishLightning;
        if (lightning) world.strikeLightningEffect(at);
    }

    private static void playVanishSound(Player viewer, Location at) {
        viewer.playSound(at, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.55f);
    }

    private void playDespawnEffects() {
        if (npcLocation == null || mode == Mode.NONE) return;
        World world = npcLocation.getWorld();
        Location at = npcLocation.clone();
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (plugin.dreaming(viewer) || !viewer.getWorld().equals(world) || viewer.getLocation().distanceSquared(at) > 48 * 48) continue;
            if (eyeTriggeredVanish) {
                viewer.playSound(at, Sound.ENTITY_ENDERMAN_STARE, 1.0f, 0.60f);
            }
            playVanishSound(viewer, at);
        }
        spawnOriginalVanishParticles(world, at);
        playStalkingVanishLightning(world, at);
    }

    private void spawnOriginalVanishParticles(World world, Location at) {
        // Soul/enchanted spectral burst, matching the original 1.8 particle family.
        emitVanishParticles(world::spawnParticle,at);
    }

    @FunctionalInterface
    private interface ParticleSink {
        void emit(Particle type, Location at, int count, double dx, double dy, double dz, double speed);
    }

    // One recipe for world-visible Herobrine and private mirror encounters.
    private static void emitVanishParticles(ParticleSink sink, Location at) {
        spectralBurst(sink,at.clone().add(0,1,0));
    }

    private static void corruptionSmoke(ParticleSink sink,Location center) {
        sink.emit(Particle.LARGE_SMOKE,center,45,.32,.6,.32,.015);
    }

    static void possessionSmoke(Location center) {
        corruptionSmoke(center.getWorld()::spawnParticle,center);
    }

    static void possessionFinale(Location center) {
        spectralBurst(center.getWorld()::spawnParticle,center);
    }

    private static void spectralBurst(ParticleSink sink,Location center) {
        sink.emit(Particle.SOUL, center, 42, .42, .75, .42, .045);
        sink.emit(Particle.SOUL_FIRE_FLAME, center, 28, .35, .7, .35, .025);
        sink.emit(Particle.END_ROD, center, 16, .3, .6, .3, .035);
        sink.emit(Particle.ENCHANT, center, 35, .5, .8, .5, .12);
    }

    /** Sends native relative movement packets so the player model animates while running. */
    private void moveNpcSmoothly(Location from, Location to) {
        if (npc == null) return;
        double dx = to.getX() - from.getX();
        double dy = to.getY() - from.getY();
        double dz = to.getZ() - from.getZ();
        WrapperPlayServerEntityRelativeMoveAndRotation packet =
                new WrapperPlayServerEntityRelativeMoveAndRotation(
                        npc.getId(), new LinearVecDelta(dx, dy, dz),
                        to.getYaw(), to.getPitch(), true);
        for (Object channel : npc.getChannels()) {
            PacketEvents.getAPI().getProtocolManager().sendPacket(channel, packet);
        }
    }

    private void swingMainArm() {
        if (npc == null) return;
        WrapperPlayServerSwingAnimation packet = new WrapperPlayServerSwingAnimation(
                npc.getId(), InteractionHand.MAIN_HAND,
                new ItemSwingAnimation(ItemSwingAnimation.Type.WHACK, 6));
        for (Object channel : npc.getChannels()) {
            PacketEvents.getAPI().getProtocolManager().sendPacket(channel, packet);
        }
    }

    private void despawn() { despawn(true); }

    private void despawn(boolean effects) {
        if (npc != null || possession != null) {
            // Every real disappearance starts a 30-second GLOBAL cooldown.
            // One guaranteed, target-local sound is scheduled at the 15-second midpoint.
            cooldown.restart(encounterClockTicks);
        }
        if (possession != null) {
            Possession ending=possession;
            possession=null;
            possessionWorld=null;
            try { ending.release(effects && state.isActive()); }
            catch (RuntimeException error) { plugin.getLogger().warning("Possession cleanup: "+error); }
        }
        if (npc != null && target != null && !forcedAttack) {
            UUID id = target.getUniqueId();
            if (huntingAppearanceInProgress && (mode == Mode.ATTACK_WINDUP || mode == Mode.ATTACKING)) {
                int count = completedHunts.merge(id, 1, Integer::sum);
                if (count >= 6 && horrorManager != null) {
                    horrorManager.finishHunting(target);
                    completedHunts.remove(id);
                }
            }
        }
        huntingAppearanceInProgress = false;
        if (mode == Mode.MIRROR) {
            clearMirrorProfile();
            mirror = null;
        } else if (npc != null && effects && impostor==null) playDespawnEffects();
        failedViewers.clear();
        impostorGear.clear();
        impostor=null;
        if (npc != null) npc.despawnAll();
        removeNameTeams();
        jumpTicksRemaining = 0;
        verticalVelocity = 0;
        npc = null;
        target = null;
        npcLocation = null;
        mode = Mode.NONE;
        modeTicks = 0;
        forcedAttack = false;
        jumpscareRushTicks = 0;
        advanced=null; walkGoal=null; detour=null; detourTicks=0;
        eyeTriggeredVanish = false;
    }

    private int randomBetween(int min, int max) {
        return min + random.nextInt(Math.max(1, max - min + 1));
    }

    private float yawToward(Location from, Location to) {
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        return (float) Math.toDegrees(Math.atan2(-dx, dz));
    }

    private com.github.retrooper.packetevents.protocol.world.Location toPacketLocation(Location location) {
        return new com.github.retrooper.packetevents.protocol.world.Location(
                location.getX(), location.getY(), location.getZ(), location.getYaw(), location.getPitch());
    }

    // Private actors share movement and skins, never the global scheduler or hunt state.
    private HerobrineController(HerobrineController live){
        plugin=live.plugin;
        state=live.state;
        mirrorSkins=live.mirrorSkins;
        midpointSoundscape=live.midpointSoundscape;
        impostorGear=live.impostorGear;
    }
    boolean busy(Player p){return target==p;}
    PacketAvatar sleeper(Player p, Location bed){
        var pair=mirrorSkins.get(p.getName());
        UserProfile profile;
        if(pair!=null) profile=freshProfile(pair.normal().value(),pair.normal().signature());
        else {
            var original=PacketEvents.getAPI().getPlayerManager().getUser(p).getProfile();
            profile=new UserProfile(UUID.randomUUID(),p.getName(),original.getTextureProperties());
        }
        var body=new PacketAvatar(profile,ENTITY_IDS.getAndIncrement());
        body.setLocation(toPacketLocation(bed));
        return body;
    }
    HerobrineController limboActor(Player p,Limbo.Area area,Location avoid){
        Location spot=visibleGround(p,2,avoid==null?8+random.nextInt(5):5,true,area,avoid);
        if(spot==null)spot=visibleGround(p,1,1,true,area,avoid);
        if(spot==null || !hasSupport(spot))return null;
        return dreamActor(p,0,spot);
    }
    Location limboPosition(){return npcLocation.clone();}
    double limboDistance(){return npcLocation.distance(target.getLocation());}
    boolean limboGaze(){return isTargetLookingAtHerobrine();}
    void limboSmoke(boolean hunting,int age){
        mode=hunting?Mode.ATTACKING:Mode.STALKING;
        modeTicks=age+2;
        emitManifestationSmoke();
        if(!hunting)emitPresenceParticles();
    }
    void limboVanish(boolean stared){
        hideDream(true);
        playVanishSound(target,npcLocation);
        if(stared)target.playSound(npcLocation,Sound.ENTITY_ENDERMAN_STARE,1f,.60f);
    }
    void limboScare(Limbo.Area area){
        Location feet=target.getLocation();
        Vector forward=feet.getDirection().setY(0);
        if(forward.lengthSquared()<.001)forward=new Vector(0,0,1);
        Location close=feet.clone().add(forward.normalize());
        if(!hasRoom(close) || !area.contains(close) || !hasSupport(close)
                || target.getWorld().rayTraceBlocks(target.getEyeLocation(),forward,1)!=null)
            close=visibleGround(target,1,1,true,area);
        if(close==null)close=feet;
        close.setYaw(yawToward(close,target.getEyeLocation()));
        close.setPitch(0);
        Object channel=PacketEvents.getAPI().getPlayerManager().getChannel(target);
        if(channel==null)throw new IllegalStateException("Missing Limbo viewer");
        npc.despawnAll();
        npcLocation=close;
        npc.setLocation(toPacketLocation(close));
        npc.spawnMannequin(channel);
        faceTarget();
        // Keep real health and Fear untouched in dreams.
        applyStalkingContactEffects(target,false);
    }
    HerobrineController dreamActor(Player p,int distance,Location preferred){
        if(!supportsImpostor(p))throw new IllegalStateException("Incompatible dream mannequin protocol");
        var actor=new HerobrineController(this);
        actor.target=p;
        Location base=p.getLocation();
        Location fallback=null;
        if(preferred!=null && actor.hasRoom(preferred) && actor.hasSupport(preferred))fallback=preferred;
        search: for(int r=fallback==null?distance:0;r>=1;r--){
            for(int i=0;i<16;i++){
                double angle=Math.toRadians(base.getYaw()+((i%2==0?1:-1)*((i+1)/2)*22.5));
                for(int dy:new int[]{0,-1,1,-2,2,-3,3}){
                    var at=base.clone().add(-Math.sin(angle)*r,dy,Math.cos(angle)*r);
                    at.setX(at.getBlockX()+.5); at.setZ(at.getBlockZ()+.5); at.setY(at.getBlockY());
                    if(!actor.hasRoom(at) || !actor.hasSupport(at) || at.getBlock().isLiquid())continue;
                    actor.npcLocation=at;
                    if(fallback==null)fallback=at;
                    if(actor.hasClearAttackPath()){fallback=at;break search;}
                }
            }
        }
        if(fallback==null) fallback=base.clone().add(base.getDirection().setY(0).multiply(1.25));
        return actor.spawnPrivateDream(p,fallback);
    }
    HerobrineController bedsideActor(Player p,Location bed,boolean front){
        if(!supportsImpostor(p))throw new IllegalStateException("Incompatible dream mannequin protocol");
        Location at=BedsideFloor.find(bed,p.getEyeLocation(),front);
        if(at==null)return null;
        var actor=new HerobrineController(this);
        actor.target=p;
        at.setYaw(yawToward(at,p.getEyeLocation()));
        return actor.spawnPrivateDream(p,at);
    }
    boolean bedsideSupported(Location bed){return BedsideFloor.supported(bed,npcLocation);}
    void vanishBedside(){
        hideDream(true);
        playVanishSound(target,npcLocation);
    }
    private HerobrineController spawnPrivateDream(Player p,Location fallback){
        npcLocation=fallback;
        createNpc(fallback);
        Object ch=PacketEvents.getAPI().getPlayerManager().getChannel(p);
        if(npc==null || ch==null)throw new IllegalStateException("Missing nightmare actor or channel");
        try{
            npc.spawnMannequin(ch);
            faceTarget();
            return this;
        }catch(RuntimeException e){npc.despawnAll();throw e;}
    }
    boolean dreamVisible(){return hasClearAttackPath();}
    void dreamLook(){faceTarget();}
    boolean dreamMove(double speed){
        moveAdvanced(target.getLocation(),speed,true);
        boolean hit=npcLocation.distanceSquared(target.getLocation())<=3.42 && hasClearAttackPath();
        if(hit && speed>.2)swingMainArm();
        return hit;
    }
    void dreamPitch(float pitch){rotateImpostor(npcLocation.getYaw(),pitch);}
    void hideDream(boolean effects){
        npc.despawnAll();
        if(effects)emitVanishParticles(target::spawnParticle,npcLocation);
    }
}
