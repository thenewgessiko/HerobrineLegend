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

    void spawnMannequin(Object channel) {
        if (hasSpawned(channel)) return;
        var spawn=new WrapperPlayServerSpawnEntity(getId(),getProfile().getUUID(),EntityTypes.MANNEQUIN,
                getLocation(),getLocation().getYaw(),0,null);
        var metadata=new WrapperPlayServerEntityMetadata(getId(),appearance(getProfile()));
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
