package it.gesy.herobrine;

import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.wrapper.play.server.*;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemProfile;

public final class ImpostorChecks {
    static void check(boolean ok){if(!ok) throw new AssertionError();}
    public static void main(String[] args) throws Exception {
        var c=new YamlConfiguration();
        c.load(new java.io.File("src/main/resources/config.yml"));
        check(!Impostor.install(c));
        var old=new YamlConfiguration();
        old.set("impostor.viewer-radius",40);
        check(Impostor.install(old) && !Impostor.install(old) && old.getInt("impostor.viewer-radius")==40);
        for(int i=0;i<=200;i++){
            var act=Impostor.select(FearRoadmap.choose(i,i==200,c),c);
            if(i<120 || i>=145 || i==140) check(act==null);
            else check(act.ordinal()==Math.min(3,(i-120)/5));
        }
        var random=new Random(13);
        check(Impostor.choose(List.of("Me"),"me",null,Set.of(),random)==null);
        check(Impostor.choose(List.of("Me","Offline"),"me",null,Set.of(),random).equals("Offline"));
        check(Impostor.choose(List.of("Me","Close","Far"),"me",null,Set.of("close"),random).equals("Far"));
        check(Impostor.choose(List.of("Me","Close","Far"),"me","FAR",Set.of("close"),random).equals("Close"));
        check(!Impostor.visible("Friend","FRIEND",1,48));
        check(Impostor.visible("Friend","Me",100,48) && !Impostor.visible("Friend","Other",2500,48));
        var api=new AvatarChecks();
        PacketEvents.setAPI(api);
        var dark=HerobrineController.freshProfile("corrupt","two");
        var event=new Impostor(Impostor.Act.BETRAYAL,"Friend",dark,c);
        check(event.duration==400 && event.effectTicks==60 && event.damage==1);
        for(int seconds=10;seconds<=60;seconds++){
            c.set("impostor.duration-seconds",seconds);
            var e=new Impostor(Impostor.Act.BETRAYAL,"Friend",dark,c);
            int[] counts=new int[4];
            for(int i=1;i<=e.duration;i++){
                int now=e.time(i);
                for(int j=0;j<4;j++) if(e.crossed(now,240+40*j)) counts[j]++;
                e.previous=now;
            }
            for(int x:counts)check(x==1);
        }
        var a=new PacketAvatar(HerobrineController.freshProfile("normal","one"),42);
        Object one=new Object(), two=new Object(), excluded=new Object();
        for(Object channel:List.of(one,two)){
            a.spawnMannequin(channel,event);
        }
        check(api.sent.size()==4 && !a.hasSpawned(excluded));
        event.corrupt=true;
        for(Object channel:List.of(one,two,excluded))a.disguise(channel,event);
        check(api.sent.size()==6);
        for(Object obj:api.sent.subList(4,6)){
            var packet=(WrapperPlayServerEntityMetadata)obj;
            check(packet.getEntityId()==42);
            check(packet.getEntityMetadata().stream().anyMatch(x->x.getIndex()==17 &&
                ((ItemProfile)x.getValue()).getProperties().getFirst().getValue().equals("corrupt")));
        }
        var late=new Object();
        a.spawnMannequin(late,event);
        var latest=(WrapperPlayServerEntityMetadata)api.sent.getLast();
        check(latest.getEntityMetadata().stream().anyMatch(x->x.getIndex()==3 && x.getValue().equals(true)));
        check(latest.getEntityMetadata().stream().filter(x->x.getIndex()==17).count()==1);
        check(latest.getEntityMetadata().stream().anyMatch(x->x.getIndex()==17 && ((ItemProfile)x.getValue()).getProperties().getFirst().getValue().equals("corrupt")));
        var name=(net.kyori.adventure.text.Component)((Optional<?>)latest.getEntityMetadata().stream().filter(x->x.getIndex()==2).findFirst().orElseThrow().getValue()).orElseThrow();
        check(name.hasDecoration(net.kyori.adventure.text.format.TextDecoration.OBFUSCATED));
        a.despawn(one);
        a.spawnMannequin(one,event);
        check(((WrapperPlayServerEntityMetadata)api.sent.getLast()).getEntityMetadata().stream().anyMatch(x->x.getIndex()==3 && x.getValue().equals(true)));
        a.despawnAll();
        check(api.sent.stream().noneMatch(p->p instanceof WrapperPlayServerPlayerInfoUpdate));
        check(a.getChannels().isEmpty());
        System.out.println("PASS: Impostor selection, offline, exclusion, milestones, migration, timing, shared skin switch, late viewer, no TAB");
    }
}
