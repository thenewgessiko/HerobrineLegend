package it.gesy.herobrine;

/** A dream counts once, even when its owner is currently in another dimension. */
final class SleepVote {
    static boolean paralysisRoar(int previous,int frame){return previous<370 && frame>=370;}
    static boolean unanimous(int online,int asleep){return online>0 && asleep==online;}
    static long untilDawn(long time){
        long day=Math.floorMod(time,24000L);
        return day>=12542 && day<24000?24000-day:0;
    }
}
