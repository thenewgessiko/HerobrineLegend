package it.gesy.herobrine;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Global encounter schedule and independent, temporary exclusions after nightmares. */
final class EncounterCooldown {
    private long next,midpoint=-1;
    private final Map<UUID,Long> wakeUntil=new HashMap<>();

    void woke(UUID id,long tick){
        wakeUntil.put(id,tick+600L);
    }
    boolean eligible(UUID id,long tick){
        return tick>=wakeUntil.getOrDefault(id,0L);
    }
    void expire(long tick){
        if(!wakeUntil.isEmpty())wakeUntil.values().removeIf(until->until<=tick);
    }
    void restart(long tick){
        next=tick+600;
        midpoint=tick+300;
    }
    void clear(){next=0;midpoint=-1;wakeUntil.clear();}
    boolean ready(long tick){return tick>=next;}
    boolean takeMidpoint(long tick){
        if(midpoint<0 || tick<midpoint)return false;
        midpoint=-1;
        return tick<next;
    }
}
