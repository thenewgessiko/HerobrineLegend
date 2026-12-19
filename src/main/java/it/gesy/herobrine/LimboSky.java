package it.gesy.herobrine;

import com.github.retrooper.packetevents.event.*;
import com.github.retrooper.packetevents.protocol.nbt.*;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.dimension.*;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.wrapper.configuration.server.WrapperConfigServerRegistryData;
import com.github.retrooper.packetevents.wrapper.configuration.server.WrapperConfigServerRegistryData.RegistryElement;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerRespawn;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/** Advertise one extra visual dimension at configuration, then select it only
 * for a validated private destination. Never change vanilla registry IDs. */
final class LimboSky extends PacketListenerAbstract {
    static final String KEY="herobrinelegend:limbo_sky";
    private final Map<User,Integer> ids=new ConcurrentHashMap<>();
    private final Map<UUID,String> destinations=new ConcurrentHashMap<>();
    private final Logger log;
    volatile boolean enabled;
    LimboSky(Logger log){super(PacketListenerPriority.HIGH);this.log=log;}
    void enter(UUID player,String key){destinations.put(player,key);}
    void leave(UUID player){destinations.remove(player);}
    @Override public void onUserDisconnect(UserDisconnectEvent event){
        ids.remove(event.getUser());
    }
    static int append(WrapperConfigServerRegistryData packet){
        if(!"minecraft:dimension_type".equals(String.valueOf(packet.getRegistryKey())))return -1;
        var entries=packet.getElements();
        if(entries==null || entries.isEmpty())return -1;
        boolean overworld=false,nether=false;
        for(var entry:entries){
            String key=entry.getId().toString();
            if(KEY.equals(key))return -1;
            if(key.equals("minecraft:overworld"))overworld=true;
            if(key.equals("minecraft:the_nether"))nether=true;
        }
        if(!overworld || !nether)return -1;
        // The known-packs handshake often omits vanilla NBT. Build a full
        // network definition even when the vanilla elements have null data.
        var data=new NBTCompound();
        data.setTag("min_y",new NBTInt(-64));
        data.setTag("height",new NBTInt(384));
        data.setTag("logical_height",new NBTInt(384));
        data.setTag("coordinate_scale",new NBTDouble(1));
        data.setTag("has_skylight",new NBTByte(false));
        data.setTag("has_ceiling",new NBTByte(true));
        data.setTag("has_fixed_time",new NBTByte(true));
        data.setTag("has_ender_dragon_fight",new NBTByte(false));
        data.setTag("skybox",new NBTString("none"));
        data.setTag("cardinal_light",new NBTString("nether"));
        data.setTag("infiniburn",new NBTString("#minecraft:infiniburn_nether"));
        data.setTag("ambient_light",new NBTFloat(.1f));
        data.setTag("monster_spawn_light_level",new NBTInt(7));
        data.setTag("monster_spawn_block_light_limit",new NBTInt(15));
        var visual=new NBTCompound();
        visual.setTag("minecraft:visual/fog_color",new NBTString("#330808"));
        visual.setTag("minecraft:visual/fog_start_distance",new NBTFloat(10));
        visual.setTag("minecraft:visual/fog_end_distance",new NBTFloat(96));
        visual.setTag("minecraft:visual/sky_light_factor",new NBTFloat(0));
        visual.setTag("minecraft:visual/ambient_light_color",new NBTString("#302821"));
        data.setTag("attributes",visual);
        var parsed=DimensionType.CODEC.decode(data,packet);
        if(parsed.getHeight()!=384 || parsed.getMinY()!=-64 || parsed.getSkybox()!=DimensionType.Skybox.NONE)return -1;
        var updated=new ArrayList<>(entries);
        updated.add(new RegistryElement(new ResourceLocation(KEY),data));
        packet.setElements(updated);
        return entries.size();
    }
    static boolean matches(String expected,String actual,int index){
        return expected!=null && expected.equals(actual) && index>=0;
    }
    @Override public void onPacketSend(PacketSendEvent event){
        if(event.isCancelled())return;
        var type=event.getPacketType();
        if(type!=PacketType.Configuration.Server.REGISTRY_DATA && type!=PacketType.Play.Server.RESPAWN)return;
        User user=event.getUser();
        if(user.getClientVersion()==null)return;
        int protocol=user.getClientVersion().getProtocolVersion();
        if((protocol!=776 && protocol!=777) || protocol!=event.getServerVersion().getProtocolVersion())return;
        try{
            if(type==PacketType.Configuration.Server.REGISTRY_DATA){
                if(!enabled)return;
                var packet=new WrapperConfigServerRegistryData(event);
                if(!"minecraft:dimension_type".equals(String.valueOf(packet.getRegistryKey())))return;
                ids.remove(user);
                int index=append(packet);
                if(index>=0){
                    event.markForReEncode(true);
                    ids.put(user,index);
                }
                return;
            }
            UUID player=user.getUUID();
            if(player==null)return;
            String key=destinations.get(player);
            if(key==null)return;
            int index=ids.getOrDefault(user,-1);
            var packet=new WrapperPlayServerRespawn(event);
            if(matches(key,packet.getWorldName().orElse(null),index)){
                packet.setDimensionTypeRef(new DimensionTypeRef.IdRef(index));
                event.markForReEncode(true);
                log.info("Limbo Nether sky selected for "+key);
            }else log.warning("Limbo sky unavailable: expected "+key+", actual "+packet.getWorldName()+", index "+index);
        }catch(RuntimeException | LinkageError ex){
            log.warning("Limbo sky fallback: "+ex);
        }
    }
}
