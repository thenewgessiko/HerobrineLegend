package it.gesy.herobrine;

/** A one-second burst, independent of the configured length of the dream. */
final class BedsideSmoke {
    private long start;
    private int last=10;
    void start(long now){start=now;last=-1;}
    boolean due(long now){
        long elapsed=now-start;
        if(last==10 || elapsed<0)return false;
        if(elapsed>=1_000_000_000L){last=10;return false;}
        int slot=(int)(elapsed/100_000_000L);
        if(slot<=last)return false;
        last=slot;
        return true;
    }
}
