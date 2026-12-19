package it.gesy.herobrine;

import org.bukkit.configuration.ConfigurationSection;
import static it.gesy.herobrine.DreamClock.L;

/** Absolute frames from confirmed arrival. Each window can issue one actor only. */
final class LimboSequence {
    enum Stage { QUIET, CLASSIC, AGGRESSIVE, HUNT }
    enum Action { WAIT, SPAWN, LOOK, SCARE, VANISH, STARE, RUN, RELOCATE, ESCAPED }
    final int classic,aggressive,life,hunt;
    final double distance;
    private Stage current=Stage.QUIET;
    private int appeared=-1,scared=-1,hidden=-1,search;
    private boolean done,second;
    LimboSequence(ConfigurationSection config,DreamClock clock){
        hunt=(int)(clock.hunt/50_000_000L);
        classic=20*Math.clamp(config.getInt(L+"stalking.start-after-seconds",60),1,300);
        aggressive=20*Math.clamp(config.getInt(L+"stalking.aggressive-after-seconds",120),1,300);
        life=20*Math.clamp(config.getInt(L+"stalking.duration-seconds",15),1,300);
        distance=Math.clamp(config.getDouble(L+"hunting.escape-distance",16),8,128);
    }
    Stage at(int f){
        if(f>=hunt)return Stage.HUNT;
        if(f>=aggressive)return f<aggressive+life?Stage.AGGRESSIVE:Stage.QUIET;
        return f>=classic && f<classic+life?Stage.CLASSIC:Stage.QUIET;
    }
    boolean second(){return second;}
    boolean hunting(){return current==Stage.HUNT;}
    int age(int f){return f-appeared;}
    void spawned(int f){appeared=f;hidden=-1;}
    Action step(int f,boolean eyes,boolean visible,double gap){
        Stage stage=at(f);
        // Keep a last-moment face-to-face scare visible for one second.
        if(scared>=0 && f-scared<20 && stage!=Stage.HUNT)return Action.LOOK;
        if(current!=stage){
            boolean remove=appeared>=0;
            boolean stared=scared>=0;
            current=stage;
            done=false;appeared=scared=hidden=-1;search=f;
            if(remove)return stared?Action.STARE:Action.VANISH;
        }
        if(done || current==Stage.QUIET)return Action.WAIT;
        if(appeared<0){
            if(f<search)return Action.WAIT;
            search=f+10;
            return Action.SPAWN;
        }
        if(!hunting()){
            if(scared<0 && !eyes)return Action.LOOK;
            if(current==Stage.AGGRESSIVE && scared<0){scared=f;return Action.SCARE;}
            done=true;appeared=scared=-1;
            return Action.STARE;
        }
        if(age(f)<20)return Action.LOOK;
        if(visible)hidden=-1;
        else if(hidden<0)hidden=f;
        if(gap>distance || (hidden>=0 && f-hidden>=40)){
            appeared=-1;
            if(second){done=true;return Action.ESCAPED;}
            second=true;search=f+1;
            return Action.RELOCATE;
        }
        return Action.RUN;
    }
}
