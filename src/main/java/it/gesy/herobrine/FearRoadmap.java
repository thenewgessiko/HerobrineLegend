package it.gesy.herobrine;

import org.bukkit.configuration.ConfigurationSection;
import java.util.List;
import java.util.Map;

/** The phase is decided before this appearance earns Fear. */
record FearRoadmap(int start, boolean hunting, boolean mirror, boolean aggressive, boolean advanced) {
    static final String ADV="herobrine.stalking.advanced.";
    static final String AGG="herobrine.stalking.eye-jumpscare.";
    static int maximum(ConfigurationSection c) { return Math.max(1,c.getInt("fear.max-level",200)); }

    static boolean upgrade(ConfigurationSection c) {
        if (c.getInt("fear.roadmap-version",0)>=2) return false;
        int max=maximum(c);
        if(max==100) max=200;
        c.set("fear.max-level",max);
        c.set("horror.fear.max-level",max);
        c.set("combat.fear.activate-at",max);
        c.set("herobrine.combat.hostile-at-fear",max);
        if(c.getInt(AGG+"min-fear",65)==65) c.set(AGG+"min-fear",145);
        if(c.getInt(AGG+"max-fear",99)==99) c.set(AGG+"max-fear",max-1);
        if(c.getIntegerList("doppelganger.fear-levels").equals(List.of(40,75,90)))
            c.set("doppelganger.fear-levels",MirrorReplay.DEFAULT_LEVELS);
        Map.of("min-fear",90,"max-fear",119,"walk-seconds",15,"follow-seconds",12,
            "shake-seconds",2,"roam-radius",12).forEach((key,value)->{
                if(!c.contains(ADV+key)) c.set(ADV+key,value);
            });
        c.set("fear.roadmap-version",2);
        return true;
    }

    static FearRoadmap choose(int fear, boolean hunting, ConfigurationSection config) {
        boolean mirror = !hunting && MirrorReplay.selected(fear,config);
        boolean aggressive = !hunting && fear>=config.getInt(AGG+"min-fear",145)
                && fear<=config.getInt(AGG+"max-fear",199);
        boolean advanced = !hunting && !aggressive && fear>=config.getInt(ADV+"min-fear",90)
                && fear<=config.getInt(ADV+"max-fear",119);
        return new FearRoadmap(fear,hunting,mirror,aggressive,advanced);
    }
}
