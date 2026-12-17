package it.gesy.herobrine;

import java.util.ArrayDeque;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import com.github.retrooper.packetevents.protocol.npc.NPC;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.entity.data.*;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.PacketEvents;
import static io.github.retrooper.packetevents.util.SpigotConversionUtil.fromBukkitItemStack;

final class MirrorReplay {
    static final int DELAY=40, STOP=240, CORRUPT=300, REVEAL=320, END=360;
    static final java.util.List<Integer> DEFAULT_LEVELS = java.util.List.of(40,75,90);

    static boolean migrate(org.bukkit.configuration.ConfigurationSection config) {
        if (!config.isConfigurationSection("doppelganger")) return false;
        boolean old = config.contains("doppelganger.chance-percent");
        boolean missing = !config.contains("doppelganger.fear-levels");
        boolean missingUpload = !config.contains("doppelganger.upload-to-mineskin");
        if (missingUpload) config.set("doppelganger.upload-to-mineskin",true);
        if (old) config.set("doppelganger.chance-percent",null);
        if (missing) config.set("doppelganger.fear-levels",DEFAULT_LEVELS);
        boolean missingAuto = config.isConfigurationSection("skin-corruption")
                && !config.contains("skin-corruption.auto-detect");
        if (missingAuto) config.set("skin-corruption.auto-detect",true);
        return old || missing || missingUpload || missingAuto;
    }

    static boolean selected(int fear, org.bukkit.configuration.ConfigurationSection config) {
        return fear>=30 && fear<100 && config.getBoolean("doppelganger.enabled",true)
                && config.getIntegerList("doppelganger.fear-levels").contains(fear);
    }
    record Gear(ItemStack main, ItemStack off, ItemStack head, ItemStack chest, ItemStack legs, ItemStack feet) {
        static Gear capture(Player p) {
            var inv = p.getInventory();
            return new Gear(inv.getItemInMainHand().clone(), inv.getItemInOffHand().clone(),
                copy(inv.getHelmet()), copy(inv.getChestplate()), copy(inv.getLeggings()), copy(inv.getBoots()));
        }
        private static ItemStack copy(ItemStack item) {
            return item == null ? new ItemStack(org.bukkit.Material.AIR) : item.clone();
        }
        void apply(NPC npc, boolean reveal) {
            npc.setMainHand(fromBukkitItemStack(main));
            npc.setOffHand(fromBukkitItemStack(off));
            npc.setHelmet(reveal ? null : fromBukkitItemStack(head));
            npc.setChestplate(fromBukkitItemStack(chest));
            npc.setLeggings(fromBukkitItemStack(legs));
            npc.setBoots(fromBukkitItemStack(feet));
            npc.updateEquipment();
        }
    }
    record Frame(Location at, boolean crouch, boolean sprint, boolean swing, Gear gear) {}
    final MirrorSkins.Pair pair;
    final ArrayDeque<Frame> frames = new ArrayDeque<>();
    // A vertical mirror plane perpendicular to the initial line of sight.
    // Keep the plane fixed, so turning or strafing doesn't rotate the movement axes.
    record Plane(double nx, double nz, double yaw) {
        static Plane between(Location player, Location copy) {
            double x = copy.getX()-player.getX(), z = copy.getZ()-player.getZ();
            double d = Math.hypot(x,z);
            if (d < 1e-6) throw new IllegalArgumentException("Invalid mirror distance");
            return new Plane(x/d,z/d,Math.toDegrees(Math.atan2(-x,z)));
        }
        org.bukkit.util.Vector reflect(org.bukkit.util.Vector step) {
            double dot = step.getX()*nx + step.getZ()*nz;
            return new org.bukkit.util.Vector(step.getX()-2*dot*nx,step.getY(),step.getZ()-2*dot*nz);
        }
        float reflectYaw(float angle) {
            return (float)Math.IEEEremainder(2*yaw+180-angle,360);
        }
        static boolean canMove(Location from, Location to, Location player) {
            double x = player.getX(), z = player.getZ();
            double gap = Math.hypot(to.getX()-x,to.getZ()-z);
            return gap >= 1.2 || gap >= Math.hypot(from.getX()-x,from.getZ()-z);
        }
    }
    final Plane plane;
    Location previous;
    Gear worn;
    boolean swung;
    private int flags = 0;
    private final int skinIndex;
    final boolean basicPackets;

    // The player model flags moved when mannequins were added in 1.21.9.
    // 17 is absorption (float) on those versions, never send a byte there.
    private static int layerSlot(int protocol) {
        return switch (protocol) {
            case 767,768,769,770,771,772 -> 17;
            // Verified through Minecraft 26.3 (777): Avatar model flags = 16.
            case 773,774,775,776,777 -> 16;
            default -> -1;
        };
    }

    static int skinIndex(int serverProtocol, int clientProtocol) {
        int serverIndex = layerSlot(serverProtocol);
        return serverIndex == layerSlot(clientProtocol) ? serverIndex : -1;
    }

    void spawned(NPC npc, boolean reveal) {
        flags = 0;
        if (basicPackets) return;
        updateAppearance(npc,reveal);
    }

    static byte layerMask(boolean layered, boolean reveal) {
        return (byte)(layered && !reveal ? 0x3f : 0x7f);
    }

    void updateAppearance(NPC npc, boolean reveal) {
        if (skinIndex >= 0) {
            var layers = new WrapperPlayServerEntityMetadata(npc.getId(),java.util.List.of(
                    new EntityData<>(skinIndex,EntityDataTypes.BYTE,layerMask(pair.layered(),reveal))));
            for (Object channel : npc.getChannels())
                PacketEvents.getAPI().getProtocolManager().sendPacket(channel,layers);
        }
        worn.apply(npc,reveal);
    }

    MirrorReplay(Player p, Location spawn, MirrorSkins.Pair pair, boolean basicPackets, int skinIndex) {
        this.basicPackets = basicPackets;
        this.skinIndex = skinIndex;
        this.pair = pair;
        previous = p.getLocation();
        plane = Plane.between(previous,spawn);
        capture(p);
        worn = frames.getFirst().gear();
    }
    void capture(Player p) {
        frames.addLast(new Frame(p.getLocation(),p.isSneaking(),p.isSprinting(),swung,Gear.capture(p)));
        swung = false;
    }
    static boolean replaying(int tick) { return tick >= DELAY && tick < STOP; }
    Frame advance(int tick, Player p) {
        if (tick < STOP-DELAY) capture(p);
        return replaying(tick) ? frames.removeFirst() : null;
    }
    static void swing(NPC npc, Runnable modern) {
        if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_26_3)) {
            modern.run();
            return;
        }
        var packet = new WrapperPlayServerEntityAnimation(npc.getId(),
                WrapperPlayServerEntityAnimation.EntityAnimationType.SWING_MAIN_ARM);
        for (Object channel : npc.getChannels()) PacketEvents.getAPI().getProtocolManager().sendPacket(channel,packet);
    }
    void pose(NPC npc, boolean crouch, boolean sprint) {
        int mask = (crouch?2:0) | (sprint?8:0);
        if (basicPackets || flags == mask) return;
        flags = mask;
        var packet = new WrapperPlayServerEntityMetadata(npc.getId(),java.util.List.of(
            new EntityData<>(0,EntityDataTypes.BYTE,(byte)mask),
            new EntityData<>(6,EntityDataTypes.ENTITY_POSE,crouch?EntityPose.CROUCHING:EntityPose.STANDING)));
        for (Object channel : npc.getChannels()) PacketEvents.getAPI().getProtocolManager().sendPacket(channel,packet);
    }
}
