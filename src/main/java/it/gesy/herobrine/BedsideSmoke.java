package it.gesy.herobrine;

/** Independent of the configured dream length. A delayed tick never replays missed bursts. */
final class BedsideSmoke {
    private static final int[] COUNTS={40,14,9,7,5,4,3,3,2,2};
    private long start;
    private int last;
    private boolean active,roar;
    void start(long now,boolean roar){start=now;last=-1;active=true;this.roar=roar;}
    interface Puff { void emit(double x,double y,double z,double speed); }

    void pulse(long now,Runnable feet,Puff puff){
        long elapsed=now-start;
        if(!active || elapsed<0)return;
        if(elapsed>=(roar?1_000_000_000L:2_000_000_000L)){active=false;return;}
        int slot=(int)(elapsed/100_000_000L);
        if(slot<=last)return;
        last=slot;
        if(!roar){feet.run();return;}
        // Golden-angle distribution on a sphere. Hard initial impulse, then a thinning wake.
        int count=COUNTS[slot];
        for(int i=0;i<count;i++){
            double y=1-2*(i+.5)/count;
            double radius=Math.sqrt(1-y*y);
            double angle=2.399963229728653*i+slot*1.41;
            double speed=(.29-.025*slot)*(.82+.06*(i%4));
            puff.emit(radius*Math.cos(angle),y,radius*Math.sin(angle),speed);
        }
    }
}
