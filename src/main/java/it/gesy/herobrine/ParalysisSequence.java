package it.gesy.herobrine;

/** Frames scale with the dream duration. Keep the two visible pauses even on a late tick. */
final class ParalysisSequence {
    enum Cue { WATCH, ROAR, SMOKE, VANISH, WAIT, WAKE }
    private Cue stage=Cue.WATCH;
    private long since;

    static float pitch(int frame,float gaze){
        if(frame<310 || frame>=370)return gaze;
        float t=Math.min(1f,(frame-310)/40f);
        return gaze+(Math.max(gaze,72f)-gaze)*t*t*(3-2*t);
    }

    Cue advance(int frame,long now){
        if(stage==Cue.WATCH && frame>=370){
            since=now;
            stage=Cue.SMOKE;
            return Cue.ROAR;
        }
        if(stage==Cue.SMOKE && now-since>=1_000_000_000L){
            since=now;
            stage=Cue.WAIT;
            return Cue.VANISH;
        }
        if(stage==Cue.WAIT && frame>=400 && now-since>=500_000_000L)stage=Cue.WAKE;
        return stage;
    }
}
