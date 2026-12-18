package it.gesy.herobrine;

import org.bukkit.configuration.ConfigurationSection;

final class AdvancedStalking {
    enum Phase { WALK, FOLLOW, NO, DONE }
    Phase phase=Phase.WALK;
    int ticks;
    final int walk,follow,shake;
    final double radius;
    AdvancedStalking(ConfigurationSection config) {
        walk=duration(config,"walk",15);
        follow=duration(config,"follow",12);
        shake=duration(config,"shake",2);
        radius=Math.clamp(config.getInt(FearRoadmap.ADV+"roam-radius",12),4,32);
    }
    private static int duration(ConfigurationSection c,String key,int fallback) {
        return 20*Math.clamp(c.getInt(FearRoadmap.ADV+key+"-seconds",fallback),1,120);
    }
    void advance(boolean seen,boolean reached) {
        ticks++;
        switch(phase) {
            case WALK -> {
                if(seen) { phase=Phase.FOLLOW; ticks=0; }
                else if(ticks>=walk) phase=Phase.DONE;
            }
            case FOLLOW -> {
                if(reached) { phase=Phase.NO; ticks=0; }
                else if(ticks>=follow) phase=Phase.DONE;
            }
            case NO -> { if(ticks>=shake) phase=Phase.DONE; }
            case DONE -> {}
        }
    }
    float headOffset() { return (float)(32.0*Math.sin(4*Math.PI*ticks/shake)); }
}
