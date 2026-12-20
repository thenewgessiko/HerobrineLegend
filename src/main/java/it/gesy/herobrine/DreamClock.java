package it.gesy.herobrine;

import java.util.concurrent.TimeUnit;
import org.bukkit.configuration.ConfigurationSection;

final class DreamClock {
    enum Kind {
        REST("restless-sleep",65,99,8), BEDSIDE("the-bedside",100,134,15),
        LIMBO("the-limbo",135,169,180), PARALYSIS("sleep-paralysis",170,199,20);
        final String path;
        final int min,max,seconds;
        Kind(String key,int min,int max,int seconds){
            this.path="nightmares."+key+"."; this.min=min; this.max=max; this.seconds=seconds;
        }
    }
    static final String L=Kind.LIMBO.path;
    static Kind select(int fear,ConfigurationSection c){
        if(!c.getBoolean("nightmares.enabled",true) || fear>=FearRoadmap.maximum(c)) return null;
        for(var k:Kind.values()) if(fear>=c.getInt(k.path+"min-fear",k.min)
                && fear<=c.getInt(k.path+"max-fear",k.max) && c.getBoolean(k.path+"enabled",true)) return k;
        return null;
    }
    static boolean install(ConfigurationSection c){
        var settings=new java.util.LinkedHashMap<String,Object>();
        settings.put("nightmares.enabled",true);
        settings.put("nightmares.once-per-night",true);
        for(Kind k:Kind.values()){
            settings.put(k.path+"enabled",true);
            settings.put(k.path+"min-fear",k.min);
            settings.put(k.path+"max-fear",k.max);
            settings.put(k.path+"duration-seconds",k.seconds);
        }
        settings.put(L+"world-name","herobrine_limbo");
        settings.put(L+"preload",true);

        settings.put(L+"copy-timeout-seconds",600);
        settings.put(L+"stabilization-seconds",2);
        settings.put(L+"preparation-timeout-seconds",30);
        settings.put(L+"stalking.start-after-seconds",60);
        settings.put(L+"stalking.aggressive-after-seconds",120);
        settings.put(L+"stalking.duration-seconds",15);
        settings.put(L+"hunting.escape-distance",16);
        settings.put(L+"hunting.start-after-seconds",150);
        settings.put(L+"nether-fog",true);
        settings.put(L+"nether-sounds",true);
        settings.put(L+"ash-particles",true);
        settings.put(L+"sleeping-clone",true);
        boolean changed=c.contains(L+"copy-radius");
        if(changed)c.set(L+"copy-radius",null);
        if(c.contains(L+"refresh-minutes")){c.set(L+"refresh-minutes",null);changed=true;}
        if(c.getInt(L+"timing-version",1)<2){
            // Upgrade the old stock pair once. Leave customized pairs untouched.
            if(c.getInt(L+"duration-seconds",60)==60 && c.getInt(L+"hunting.start-after-seconds",30)==30){
                c.set(L+"duration-seconds",120);
                c.set(L+"hunting.start-after-seconds",90);
            }
            c.set(L+"timing-version",2);
            changed=true;
        }
        if(c.getInt(L+"timing-version",1)<3){
            if(c.getInt(L+"duration-seconds",120)==120 && c.getInt(L+"hunting.start-after-seconds",90)==90){
                c.set(L+"duration-seconds",180);
                c.set(L+"hunting.start-after-seconds",150);
            }
            c.set(L+"timing-version",3);
            changed=true;
        }
        for(var e:settings.entrySet()) if(!c.contains(e.getKey())){
            c.set(e.getKey(),e.getValue()); changed=true;
        }
        return changed;
    }
    enum Phase { PREPARING, WAITING, STABILIZING, EXPLORING, CHASING, WAKE, TIMEOUT }
    final long created,timeout,delay,length,hunt;
    private Integer expected;
    private long confirmed,start;
    private boolean loaded,ack;
    private Phase phase=Phase.PREPARING;
    DreamClock(long now,ConfigurationSection c){
        created=now;
        timeout=seconds(Math.clamp(c.getInt(L+"preparation-timeout-seconds",30),5,180));
        delay=seconds(Math.clamp(c.getInt(L+"stabilization-seconds",2),0,10));
        int duration=Math.clamp(c.getInt(L+"duration-seconds",180),2,300);
        length=seconds(duration);
        hunt=seconds(Math.clamp(c.getInt(L+"hunting.start-after-seconds",150),1,duration-1));
    }
    static long seconds(int n){return TimeUnit.SECONDS.toNanos(n);}
    synchronized void transferring(){phase=Phase.WAITING;}
    synchronized void sent(int id){if(phase==Phase.WAITING || phase==Phase.STABILIZING){expected=id;ack=false;phase=Phase.WAITING;}}
    synchronized void accepted(int id,long now){
        if(phase==Phase.WAITING && expected!=null && expected==id){
            if(!ack){
                ack=true;
                confirmed=now;
                if(loaded)phase=Phase.STABILIZING;
            }
        }
    }
    synchronized void ready(long now,boolean rotation){
        if(phase!=Phase.WAITING || expected==null || loaded)return;
        // A slow client may skip PLAYER_LOADED. Ignore the immediate teleport echo.
        if(rotation && (!ack || now-confirmed<seconds(3)))return;
        loaded=true;
        if(ack){confirmed=now;phase=Phase.STABILIZING;}
    }
    synchronized Phase advance(long now){
        if(phase==Phase.TIMEOUT || phase==Phase.WAKE) return phase;
        if(phase.ordinal()<Phase.EXPLORING.ordinal()){
            if(now-created>=timeout) return phase=Phase.TIMEOUT;
            if(phase!=Phase.STABILIZING || now-confirmed<delay) return phase;
            start=now;phase=Phase.EXPLORING;
        }
        if(now-start>=length) phase=Phase.WAKE;
        else if(now-start>=hunt) phase=Phase.CHASING;
        return phase;
    }
    long elapsed(long now){return now-start;}
}
