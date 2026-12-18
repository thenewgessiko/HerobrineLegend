package it.gesy.herobrine;

import java.util.*;
import org.bukkit.configuration.ConfigurationSection;
import com.github.retrooper.packetevents.protocol.player.UserProfile;

final class Impostor {
    enum Act { OBSERVER, WANDERER, FOLLOWER, BETRAYAL }
    static final Map<String,Object> DEFAULTS=Map.of("enabled",true,"duration-seconds",20,
        "viewer-radius",48,"nametag",true,"damage",1.0,"effects-seconds",3,"lightning",true,
        "sounds",true,"particles",true);
    static boolean install(ConfigurationSection c) {
        boolean changed=false;
        for(var e:DEFAULTS.entrySet()) if(!c.contains("impostor."+e.getKey())){
            c.set("impostor."+e.getKey(),e.getValue());
            changed=true;
        }
        return changed;
    }
    static Act select(FearRoadmap plan,ConfigurationSection c) {
        int f=plan.start();
        if(plan.mirror() || plan.hunting() || plan.advanced() || plan.aggressive()
            || !c.getBoolean("impostor.enabled",true) || f<120 || f>=145) return null;
        return Act.values()[Math.min(3,(f-120)/5)];
    }
    static String choose(Collection<String> ready,String target,String last,Set<String> nearby,Random rng) {
        var pool=new ArrayList<>(ready);
        pool.removeIf(target::equalsIgnoreCase);
        if(pool.size()>1) pool.removeIf(n->n.equalsIgnoreCase(last));
        var distant=pool.stream().filter(n->!nearby.contains(n.toLowerCase(Locale.ROOT))).toList();
        if(!distant.isEmpty()) return distant.get(rng.nextInt(distant.size()));
        return pool.isEmpty()?null:pool.get(rng.nextInt(pool.size()));
    }
    static boolean visible(String identity,String viewer,double distanceSquared,int radius){
        return !identity.equalsIgnoreCase(viewer) && distanceSquared<=radius*radius;
    }
    static boolean greeting(int t) { return t>=0 && t<10 || t>=24 && t<34; }
    final Act act;
    final String name;
    final UserProfile dark;
    final int radius,duration,effectTicks;
    final boolean nametag,sounds,particles,lightning;
    final double damage;
    float startYaw;
    int previous=-1;
    boolean crouch,corrupt;
    Impostor(Act act,String name,UserProfile dark,ConfigurationSection c) {
        this.act=act; this.name=name; this.dark=dark;
        radius=Math.clamp(c.getInt("impostor.viewer-radius",48),8,96);
        duration=20*Math.clamp(c.getInt("impostor.duration-seconds",20),10,60);
        effectTicks=20*Math.clamp(c.getInt("impostor.effects-seconds",3),0,30);
        damage=Math.clamp(c.getDouble("impostor.damage",1.0),0,20);
        nametag=c.getBoolean("impostor.nametag",true);
        sounds=c.getBoolean("impostor.sounds",true);
        particles=c.getBoolean("impostor.particles",true);
        lightning=c.getBoolean("impostor.lightning",true);
    }
    int time(int tick){return tick*400/duration;}
    boolean crossed(int now,int at){return previous<at && now>=at;}

}
