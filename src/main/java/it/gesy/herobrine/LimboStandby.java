package it.gesy.herobrine;

import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Server-thread only. A reserved copy is never refreshed, shared or returned to the pool. */
final class LimboStandby<T> {
    private T available,building;
    private long last;
    private boolean backoff;
    boolean due(long now,int minutes){
        if(building!=null)return false;
        if(backoff)return now-last>=TimeUnit.MINUTES.toNanos(1);
        return available==null || now-last>=TimeUnit.MINUTES.toNanos(Math.max(1,minutes));
    }
    void begin(T copy,long now){building=copy;last=now;backoff=false;}
    boolean hasReady(){return available!=null;}
    T building(){return building;}
    boolean expired(long now,int timeout){return building!=null && now-last>=TimeUnit.SECONDS.toNanos(timeout);}
    void failed(long now){building=null;last=now;backoff=true;}
    void publish(long now,Consumer<T> release){
        if(building==null)throw new IllegalStateException("Missing Limbo snapshot");
        T old=available;
        available=building;building=null;last=now;backoff=false;
        if(old!=null)release.accept(old);
    }
    T take(){
        T copy=available;
        if(copy!=null)available=null;
        else {copy=building;building=null;}
        return copy;
    }
    void reset(Consumer<T> release){
        if(available!=null)release.accept(available);
        if(building!=null)release.accept(building);
        available=building=null;backoff=false;
    }
}
