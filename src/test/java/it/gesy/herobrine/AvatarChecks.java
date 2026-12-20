package it.gesy.herobrine;

import com.github.retrooper.packetevents.*;
import com.github.retrooper.packetevents.injector.ChannelInjector;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.manager.server.*;
import com.github.retrooper.packetevents.netty.NettyManager;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemProfile;
import com.github.retrooper.packetevents.wrapper.play.server.*;
import java.util.*;
import com.github.retrooper.packetevents.wrapper.configuration.server.WrapperConfigServerRegistryData;
import com.github.retrooper.packetevents.wrapper.configuration.server.WrapperConfigServerRegistryData.RegistryElement;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.protocol.nbt.NBTCompound;
import java.lang.reflect.Proxy;

/** Exercise real PacketEvents wrappers with a recording transport, no Minecraft server. */
public class AvatarChecks extends PacketEventsAPI<Object> {
    final List<Object> sent=new ArrayList<>();
    final ProtocolManager manager=(ProtocolManager)Proxy.newProxyInstance(getClass().getClassLoader(),
        new Class[]{ProtocolManager.class},(obj,method,args)->{
            if (method.getName().equals("sendPacket")) sent.add(args[1]);
            return null;
        });
    public boolean isLoaded(){return true;}
    public boolean isInitialized(){return true;}
    public boolean isTerminated(){return false;}
    public void init(){}
    public Object getPlugin(){return null;}
    public ProtocolManager getProtocolManager(){return manager;}
    public ServerManager getServerManager(){return ()->ServerVersion.V_26_3;}
    public PlayerManager getPlayerManager(){return null;}
    public NettyManager getNettyManager(){return null;}
    public ChannelInjector getInjector(){return null;}
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args) {
        var api=new AvatarChecks();
        PacketEvents.setAPI(api);
        for(var version:List.of(ServerVersion.V_26_2,ServerVersion.V_26_3)){
            var originals=List.of(new RegistryElement(new ResourceLocation("minecraft:overworld"),null),
                    new RegistryElement(new ResourceLocation("minecraft:the_end"),null),
                    new RegistryElement(new ResourceLocation("minecraft:the_nether"),null));
            var registry=new WrapperConfigServerRegistryData(new ResourceLocation("minecraft:dimension_type"),originals);
            registry.setServerVersion(version);
            check(LimboSky.append(registry)==3);
            check(registry.getElements().subList(0,3).equals(originals));
            check(LimboSky.append(registry)==3 && registry.getElements().size()==4);
            var def=(NBTCompound)registry.getElements().get(3).getData();
            check(def.getStringTagValueOrThrow("skybox").equals("none"));
            check(def.getNumberTagValueOrThrow("min_y").intValue()==-64 && def.getNumberTagValueOrThrow("height").intValue()==384);
            check(def.getCompoundTagOrThrow("attributes").getNumberTagValueOrThrow("minecraft:visual/fog_end_distance").intValue()==96);
            var sky=new LimboSky(java.util.logging.Logger.getAnonymousLogger());
            var channel=new Object();
            var other=new Object();
            var client=version.toClientVersion();
            sky.remember(channel,3);
            check(sky.resolve(channel,client,null)==3 && sky.resolve(other,client,null)==-1);
            sky.forget(channel);
            check(sky.resolve(channel,client,null)==-1);
            var skyType=com.github.retrooper.packetevents.protocol.world.dimension.DimensionType.CODEC.decode(def,registry);
            var key=new ResourceLocation("minecraft:dimension_type");
            var mock=(com.github.retrooper.packetevents.util.mappings.IRegistry<?>)Proxy.newProxyInstance(
                api.getClass().getClassLoader(),new Class[]{com.github.retrooper.packetevents.util.mappings.IRegistry.class},
                (o,m,params)->switch(m.getName()){
                    case "getRegistryKey" -> key;
                    case "getByName" -> LimboSky.KEY.equals(params[1])?skyType:null;
                    case "getId" -> 7;
                    case "getById" -> params[1].equals(7)?skyType:null;
                    default -> null;
                });
            check(sky.resolve(channel,client,mock)==7 && sky.resolve(other,client,null)==-1);
            def.setTag("height",new com.github.retrooper.packetevents.protocol.nbt.NBTInt(256));
            check(LimboSky.append(registry)==-1);
            System.out.println("PASS: Limbo registry replay, channel handover, registry recovery, disconnect, invalid height "+version);
            check(LimboSky.matches("limbo","limbo",3) && !LimboSky.matches("limbo","overworld",3)
                    && !LimboSky.matches(null,"limbo",3) && !LimboSky.matches("limbo","limbo",-1));
        }
        System.out.println("PASS: Limbo sky dimension decode, 26.2/26.3, geometry, untouched registry IDs, destination isolation");
        for(int s=765;s<780;s++)for(int c=765;c<780;c++){
            check(PacketAvatar.supported(true,s,c)==(s==c && (c==776||c==777)));
            check(!PacketAvatar.supported(false,s,c));
        }
        var a=new PacketAvatar(HerobrineController.freshProfile("original","one"),12345);
        var viewer=new Object();
        try{a.spawnConfigured(viewer,true,false);throw new AssertionError();}
        catch(IllegalStateException expected){check(api.sent.isEmpty() && !a.hasSpawned(viewer));}
        check(a.spawnConfigured(viewer,true,true));
        a.spawnMannequin(viewer);
        check(api.sent.size()==2 && a.isMannequin(viewer));
        var spawn=(WrapperPlayServerSpawnEntity)api.sent.getFirst();
        check(spawn.getEntityType()==EntityTypes.MANNEQUIN && spawn.getEntityId()==12345);
        var meta=(WrapperPlayServerEntityMetadata)api.sent.getLast();
        check(meta.getEntityMetadata().stream().anyMatch(d->d.getIndex()==19 && d.getValue().equals(Optional.empty())));
        check(meta.getEntityMetadata().stream().anyMatch(d->d.getIndex()==3 && d.getValue().equals(false)));
        a.reveal(HerobrineController.freshProfile("corrupt","two"));
        check(api.sent.size()==3);
        var update=(WrapperPlayServerEntityMetadata)api.sent.getLast();
        check(update.getEntityId()==12345 && update.getEntityMetadata().size()==1);
        var data=update.getEntityMetadata().getFirst();
        check(data.getType()==EntityDataTypes.RESOLVABLE_PROFILE && data.getIndex()==17);
        var texture=((ItemProfile)data.getValue()).getProperties().getFirst();
        check(texture.getValue().equals("corrupt") && texture.getSignature().equals("two"));
        a.despawnAll();
        check(api.sent.size()==4 && api.sent.getLast() instanceof WrapperPlayServerDestroyEntities);
        api.sent.clear();
        a.spawnMannequin(viewer);
        a.spawnMannequin(new Object());
        check(a.getChannels().size()==2);
        a.updateRotation(45f,35f);
        a.despawnAll();
        check(a.getChannels().isEmpty() && !a.isMannequin(viewer));
        check(api.sent.stream().filter(p->p instanceof WrapperPlayServerDestroyEntities).count()==2);
        api.sent.clear();
        check(!a.spawnConfigured(viewer,false,false));
        check(!a.isMannequin(viewer));
        check(api.sent.getFirst() instanceof WrapperPlayServerPlayerInfoUpdate);
        check(((WrapperPlayServerSpawnEntity)api.sent.get(1)).getEntityType()==EntityTypes.PLAYER);
        a.despawnAll();
        check(api.sent.getLast() instanceof WrapperPlayServerPlayerInfoRemove);
        System.out.println("PASS: mannequin spawn, hidden label, one entity at reveal, two viewers, rotation and despawn");
    }
}
