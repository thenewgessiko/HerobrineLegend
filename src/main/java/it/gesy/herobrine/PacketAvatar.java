package it.gesy.herobrine;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemProfile;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.npc.NPC;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.wrapper.play.server.*;
import java.util.*;
import net.kyori.adventure.text.Component;

/** Packet-only avatar. NPC supplies motion, rotation and equipment for both entity types. */
final class PacketAvatar extends NPC {
    static final String ENABLED="engine.virtual-mannequins";
    private final Set<Object> mannequins=new HashSet<>();

    PacketAvatar(UserProfile profile,int id) {
        super(profile,id,Component.empty());
    }

    static boolean supported(boolean enabled,int server,int client) {
        return enabled && server==client && (server==776 || server==777);
    }

    static ItemProfile skin(UserProfile profile) {
        if(profile.getTextureProperties().isEmpty())return new ItemProfile(profile.getName(),profile.getUUID(),List.of());
        var property=profile.getTextureProperties().getFirst();
        return new ItemProfile(profile.getName(),profile.getUUID(),List.of(
                new ItemProfile.Property("textures",property.getValue(),property.getSignature())));
    }

    // Only sent after MANNEQUIN spawn. Slot 17 has a different type on PLAYER.
    static List<EntityData<?>> appearance(UserProfile profile) {
        return List.of(
            new EntityData<>(2,EntityDataTypes.OPTIONAL_ADV_COMPONENT,Optional.empty()),
            new EntityData<>(3,EntityDataTypes.BOOLEAN,false),
            new EntityData<>(4,EntityDataTypes.BOOLEAN,true),
            new EntityData<>(5,EntityDataTypes.BOOLEAN,true),
            new EntityData<>(16,EntityDataTypes.BYTE,(byte)127),
            new EntityData<>(17,EntityDataTypes.RESOLVABLE_PROFILE,skin(profile)),
            new EntityData<>(18,EntityDataTypes.BOOLEAN,false),
            new EntityData<>(19,EntityDataTypes.OPTIONAL_ADV_COMPONENT,Optional.empty()));
    }

    static List<EntityData<?>> sleepingData(String name,org.bukkit.Location at){
        return List.of(
            new EntityData<>(2,EntityDataTypes.OPTIONAL_ADV_COMPONENT,Optional.<Component>of(Component.text(name))),
            new EntityData<>(3,EntityDataTypes.BOOLEAN,true),
            new EntityData<>(6,EntityDataTypes.ENTITY_POSE,com.github.retrooper.packetevents.protocol.entity.pose.EntityPose.SLEEPING),
            new EntityData<>(14,EntityDataTypes.OPTIONAL_BLOCK_POSITION,Optional.of(
                new com.github.retrooper.packetevents.util.Vector3i(at.getBlockX(),at.getBlockY(),at.getBlockZ()))));
    }
    void sleeping(Object channel,String name,org.bukkit.Location at){
        spawnMannequin(channel);
        PacketEvents.getAPI().getProtocolManager().sendPacket(channel,
                new WrapperPlayServerEntityMetadata(getId(),sleepingData(name,at)));
    }
    boolean spawnConfigured(Object channel,boolean strict,boolean compatible) {
        if(!strict){super.spawn(channel);return false;}
        if(!compatible)throw new IllegalStateException("Unsupported mannequin protocol");
        spawnMannequin(channel);
        if(!isMannequin(channel))throw new IllegalStateException("Missing mannequin after spawn");
        return true;
    }

    void spawnMannequin(Object channel) { spawnMannequin(channel,null); }

    void spawnMannequin(Object channel,Impostor event) {
        if (hasSpawned(channel)) return;
        var spawn=new WrapperPlayServerSpawnEntity(getId(),getProfile().getUUID(),EntityTypes.MANNEQUIN,
                getLocation(),getLocation().getYaw(),0,null);
        List<EntityData<?>> initial=new ArrayList<>(appearance(getProfile()));
        if(event!=null) {
            var changes=disguiseData(event);
            initial.removeIf(old->changes.stream().anyMatch(change->change.getIndex()==old.getIndex()));
            initial.addAll(changes);
        }
        var metadata=new WrapperPlayServerEntityMetadata(getId(),initial);
        var protocol=PacketEvents.getAPI().getProtocolManager();
        protocol.sendPacket(channel,spawn);
        getChannels().add(channel);
        mannequins.add(channel);
        try {
            protocol.sendPacket(channel,metadata);
        } catch (RuntimeException error) {
            despawn(channel);
            throw error;
        }
    }

    boolean isMannequin(Object channel) { return mannequins.contains(channel); }

    void disguise(Object channel,Impostor event) {
        if(!isMannequin(channel)) return;
        PacketEvents.getAPI().getProtocolManager().sendPacket(channel,new WrapperPlayServerEntityMetadata(getId(),disguiseData(event)));
    }

    private static List<EntityData<?>> disguiseData(Impostor event) {
        var label=Component.text(event.name).decoration(
                net.kyori.adventure.text.format.TextDecoration.OBFUSCATED,event.corrupt);
        boolean show=event.nametag;
        List<EntityData<?>> data=new ArrayList<>();
        data.add(new EntityData<>(2,EntityDataTypes.OPTIONAL_ADV_COMPONENT,
                show ? Optional.<Component>of(label) : Optional.<Component>empty()));
        data.add(new EntityData<>(3,EntityDataTypes.BOOLEAN,show));
        if(event.corrupt) data.add(new EntityData<>(17,EntityDataTypes.RESOLVABLE_PROFILE,skin(event.dark)));
        data.add(new EntityData<>(0,EntityDataTypes.BYTE,(byte)(event.crouch?2:0)));
        data.add(new EntityData<>(6,EntityDataTypes.ENTITY_POSE,event.crouch?
                com.github.retrooper.packetevents.protocol.entity.pose.EntityPose.CROUCHING:
                com.github.retrooper.packetevents.protocol.entity.pose.EntityPose.STANDING));
        return data;
    }

    void reveal(UserProfile skinProfile) {
        if (mannequins.size()!=1 || getChannels().size()!=1)
            throw new IllegalStateException("Expected a private mannequin");
        var metadata=new WrapperPlayServerEntityMetadata(getId(),List.of(
                new EntityData<>(17,EntityDataTypes.RESOLVABLE_PROFILE,skin(skinProfile))));
        PacketEvents.getAPI().getProtocolManager().sendPacket(mannequins.iterator().next(),metadata);
    }

    @Override public void despawn(Object channel) {
        if (!hasSpawned(channel)) return;
        boolean mannequin=mannequins.remove(channel);
        super.despawn(channel);
        if (!mannequin) PacketEvents.getAPI().getProtocolManager().sendPacket(channel,
                new WrapperPlayServerPlayerInfoRemove(getProfile().getUUID()));
    }
    @Override public void despawnAll() {
        for(Object channel:List.copyOf(getChannels())) despawn(channel);
    }
}
