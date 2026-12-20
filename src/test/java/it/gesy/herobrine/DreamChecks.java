package it.gesy.herobrine;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import org.bukkit.configuration.file.YamlConfiguration;
import java.io.File;
import static org.bukkit.event.block.Action.*;
import static it.gesy.herobrine.DreamClock.Phase.*;
import static it.gesy.herobrine.DreamClock.seconds;
import static it.gesy.herobrine.LimboSequence.Action.*;

public final class DreamChecks {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    enum LegacyReason {NIGHT_SKIP,COMMAND}
    enum ClockReason {NIGHT_SKIP,CUSTOM}
    public record Legacy(LegacyReason reason){public LegacyReason getSkipReason(){return reason;}}
    public record Modern(ClockReason reason){public ClockReason getSkipReason(){return reason;}}
    public static void main(String[] args)throws Exception{
        check(NightSkip.sleep(new Legacy(LegacyReason.NIGHT_SKIP)));
        check(NightSkip.sleep(new Modern(ClockReason.NIGHT_SKIP)));
        check(!NightSkip.sleep(new Modern(ClockReason.CUSTOM)) && !NightSkip.sleep(new Legacy(LegacyReason.COMMAND)));
        check(!NightSkip.sleep(new Object()));
        try(var in=Nightmares.class.getResourceAsStream("Nightmares.class")){
            check(!new String(in.readAllBytes(),java.nio.charset.StandardCharsets.ISO_8859_1).contains("TimeSkipEvent$SkipReason"));
        }
        System.out.println("PASS: legacy and clock skip reasons, commands ignored, no stale enum reference");
        var smoke=new BedsideSmoke();
        int[] feet={0},puffs={0},octants={0};
        Runnable ground=()->feet[0]++;
        BedsideSmoke.Puff burst=(x,y,z,speed)->{
            check(Math.abs(x*x+y*y+z*z-1)<1e-8 && speed>0 && speed<=.30);
            octants[0]|=1<<((x>0?1:0)+(y>0?2:0)+(z>0?4:0));
            puffs[0]++;
        };
        for(int tick=0;tick<=300;tick++){
            long now=tick*50_000_000L;
            if(tick==160 || tick==260)smoke.start(now,tick==260);
            int before=feet[0],previous=puffs[0];
            smoke.pulse(now,ground,burst);
            check((feet[0]>before)==(tick>=160 && tick<200 && tick%2==0));
            check((puffs[0]>previous)==(tick>=260 && tick<280 && tick%2==0));
            if(tick==260)check(puffs[0]==40 && octants[0]==255);
            int emitted=feet[0]+puffs[0];
            smoke.pulse(now,ground,burst);
            check(emitted==feet[0]+puffs[0]);
        }
        check(feet[0]==20 && puffs[0]==89);
        System.out.println("PASS: Bedside ground smoke 2s, immediate radial roar in all octants, 1s decay, no duplicates");
        var cache=new LimboStandby<String>();
        var removed=new java.util.ArrayList<String>();
        check(cache.due(0));
        cache.begin("A",0);
        check(!cache.due(seconds(1200)) && cache.expired(seconds(600),600));
        cache.publish(seconds(5),removed::add);
        check(!cache.due(seconds(904)) && !cache.due(seconds(905)) && !cache.due(seconds(86400)));
        cache.begin("B",seconds(905));
        check("A".equals(cache.take()));
        cache.publish(seconds(910),removed::add);
        check(removed.isEmpty());
        cache.begin("C",seconds(1810));
        cache.failed(seconds(1811));
        check(!cache.due(seconds(1870)) && cache.due(seconds(1871)));
        check("B".equals(cache.take()) && cache.take()==null);
        cache.begin("D",seconds(1872));
        check("D".equals(cache.take()) && cache.take()==null);
        cache.begin("E",seconds(1880));
        cache.publish(seconds(1882),removed::add);
        cache.begin("F",seconds(2782));
        cache.publish(seconds(2783),removed::add);
        check(removed.equals(java.util.List.of("E")));
        cache.begin("G",seconds(4000));
        cache.reset(removed::add);
        check(removed.equals(java.util.List.of("E","F","G")) && cache.take()==null);
        var preloadConfig=new YamlConfiguration();
        preloadConfig.set(DreamClock.L+"duration-seconds",120);
        check(DreamClock.install(preloadConfig) && preloadConfig.getBoolean(DreamClock.L+"preload")
                && !preloadConfig.contains(DreamClock.L+"refresh-minutes"));
        preloadConfig.set(DreamClock.L+"refresh-minutes",27);
        preloadConfig.set(DreamClock.L+"preload",false);
        check(DreamClock.install(preloadConfig) && !preloadConfig.getBoolean(DreamClock.L+"preload")
                && !preloadConfig.contains(DreamClock.L+"refresh-minutes"));
        check(!DreamClock.install(preloadConfig));
        for(String command:java.util.List.of("save-all","/save-all","minecraft:save-all flush","/minecraft:save-all","save-all flush"))
            check(LimboTerrain.command(command));
        for(String command:java.util.List.of("save-on","save-all foo","say save-all","save-allx","/save-off"))
            check(!LimboTerrain.command(command));
        terrainChecks();
        System.out.println("PASS: startup, no periodic refresh, save-all commands, frozen terrain, failed refresh, private isolation, migration");
        // The build API still exposes this method, but the 26.3 runtime does not.
        try(var in=Limbo.class.getResourceAsStream("Limbo$Area.class")){
            var bytecode=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.ISO_8859_1);
            check(!bytecode.contains("keepSpawnInMemory") && bytecode.contains("createWorld"));
            for(String forbidden:new String[]{"setTime","setFullTime","getTime","getFullTime","doDaylightCycle"})
                check(!bytecode.contains(forbidden));
        }
        var c=new YamlConfiguration();
        c.load(new File("src/main/resources/config.yml"));
        check(!DreamClock.install(c));
        for(int i=0;i<=200;i++){
            check(DreamClock.select(i,c)==(i<65||i==200?null:DreamClock.Kind.values()[i<100?0:i<135?1:i<170?2:3]));
        }
        var config=new YamlConfiguration();
        config.set(DreamClock.L+"copy-radius",36);
        check(DreamClock.install(config) && !DreamClock.install(config));
        check(!config.contains(DreamClock.L+"copy-radius") && config.getInt(DreamClock.L+"copy-timeout-seconds")==600);
        var old=new YamlConfiguration();
        old.set(DreamClock.L+"duration-seconds",60);
        old.set(DreamClock.L+"hunting.start-after-seconds",30);
        check(DreamClock.install(old));
        var migrated=new DreamClock(0,old);
        check(migrated.length==seconds(180) && migrated.hunt==seconds(150));
        old.set(DreamClock.L+"duration-seconds",60);
        old.set(DreamClock.L+"hunting.start-after-seconds",30);
        check(!DreamClock.install(old) && new DreamClock(0,old).length==seconds(60));
        old.set(DreamClock.L+"timing-version",null);
        old.set(DreamClock.L+"duration-seconds",80);
        check(DreamClock.install(old) && new DreamClock(0,old).length==seconds(80));
        var dev20=new YamlConfiguration();
        dev20.set(DreamClock.L+"timing-version",2);
        dev20.set(DreamClock.L+"duration-seconds",120);
        dev20.set(DreamClock.L+"hunting.start-after-seconds",90);
        check(DreamClock.install(dev20) && !DreamClock.install(dev20));
        var limbo=new DreamClock(0,dev20);
        check(limbo.length==seconds(180) && limbo.hunt==seconds(150));
        var seq=new LimboSequence(dev20,limbo);
        check(seq.step(1199,true,true,0)==WAIT);
        check(seq.step(1200,true,true,0)==SPAWN);
        seq.spawned(1200);
        check(seq.step(1201,false,true,5)==LOOK);
        check(seq.step(1202,true,true,5)==STARE);
        check(seq.step(1203,true,true,5)==WAIT);
        check(seq.step(2399,false,true,0)==WAIT);
        check(seq.step(2400,false,true,0)==SPAWN);
        seq.spawned(2400);
        check(seq.step(2401,true,true,6)==SCARE);
        check(seq.step(2420,false,true,1)==LOOK);
        check(seq.step(2421,false,true,1)==STARE);
        check(seq.step(2422,true,true,1)==WAIT);
        check(seq.step(3000,false,true,0)==SPAWN);
        seq.spawned(3000);
        check(seq.step(3019,true,true,1)==LOOK);
        check(seq.step(3020,true,true,16)==RUN);
        check(seq.step(3021,false,true,17)==RELOCATE && seq.second());
        check(seq.step(3022,false,true,0)==SPAWN);
        seq.spawned(3022);
        check(seq.step(3041,false,true,3)==LOOK);
        check(seq.step(3042,false,true,3)==RUN);
        check(seq.step(3043,false,false,5)==RUN);
        check(seq.step(3082,false,false,5)==RUN);
        check(seq.step(3083,false,false,5)==ESCAPED);
        for(int frame=3084;frame<3600;frame++)check(seq.step(frame,true,true,18)==WAIT);
        var timed=new LimboSequence(dev20,limbo);
        for(int f:new int[]{1200,2400}){
            check(timed.step(f,false,true,6)==SPAWN);
            timed.spawned(f);
            check(timed.step(f+299,false,true,6)==LOOK);
            check(timed.step(f+300,false,true,6)==VANISH);
        }
        var late=new LimboSequence(dev20,limbo);
        check(late.step(2400,false,true,6)==SPAWN);
        check(late.step(2409,false,true,6)==WAIT);
        check(late.step(2410,false,true,6)==SPAWN);
        late.spawned(2410);
        check(late.step(2699,true,true,6)==SCARE);
        check(late.step(2700,false,true,1)==LOOK);
        check(late.step(2719,false,true,1)==STARE);
        System.out.println("PASS: Dev20 upgrade, private stalks, gaze, timeouts, last-second scare, windup, relocation and final escape");
        var gate=new EncounterCooldown();
        check(gate.ready(0));
        var sleeper=java.util.UUID.randomUUID();
        var awake=java.util.UUID.randomUUID();
        // Wake 10 seconds into an existing cooldown. The other player still gets
        // the original midpoint at 15s and is eligible for the encounter at 30s.
        gate.restart(0);
        gate.woke(sleeper,200);
        for(int tick=200;tick<800;tick++){
            if(tick%20==0)gate.expire(tick);
            check(!gate.eligible(sleeper,tick) && gate.eligible(awake,tick));
            check(gate.takeMidpoint(tick)==(tick==300));
            check(gate.ready(tick)==(tick>=600));
        }
        check(gate.eligible(sleeper,800));
        // Expired global timer, staggered wakeups and a later real disappearance.
        gate.woke(sleeper,900);
        check(gate.ready(900) && gate.eligible(awake,900) && !gate.eligible(sleeper,900));
        gate.woke(awake,1000);
        gate.restart(1100);
        check(gate.eligible(sleeper,1500) && !gate.eligible(awake,1500));
        check(gate.eligible(awake,1600) && !gate.ready(1600) && gate.ready(1700));
        gate.woke(sleeper,1800);
        gate.clear();
        check(gate.ready(1800) && gate.eligible(sleeper,1800));
        gate.restart(0);
        check(gate.ready(2400));
        gate.restart(2400);
        for(int i=0;i<600;i++){
            check(!gate.ready(2400+i));
            check(gate.takeMidpoint(2400+i)==(i==300));
        }
        check(gate.ready(3000));
        gate.restart(3000);
        gate.restart(3100);
        check(!gate.takeMidpoint(3300) && gate.takeMidpoint(3400) && !gate.takeMidpoint(3401));
        check(!gate.ready(3600) && gate.ready(3700));
        gate.clear();
        check(gate.ready(0) && !gate.takeMidpoint(4000));
        for(String t:new String[]{"OAK_DOOR","WAXED_COPPER_DOOR","BIRCH_TRAPDOOR","BAMBOO_FENCE_GATE","LEVER","STONE_BUTTON"}){
            check(LimboControls.permitted(t,RIGHT_CLICK_BLOCK) && LimboControls.circuit(t));
            check(!LimboControls.permitted(t,LEFT_CLICK_BLOCK));
        }
        for(String t:new String[]{"STONE_PRESSURE_PLATE","HEAVY_WEIGHTED_PRESSURE_PLATE","TRIPWIRE"})
            check(LimboControls.permitted(t,PHYSICAL) && LimboControls.circuit(t));
        for(String t:new String[]{"IRON_DOOR","IRON_TRAPDOOR","REDSTONE_WIRE","REPEATER"})
            check(!LimboControls.permitted(t,RIGHT_CLICK_BLOCK) && LimboControls.circuit(t));
        for(String t:new String[]{"RED_BED","CHEST","TNT","DISPENSER","PISTON","DIRT","RESPAWN_ANCHOR","FARMLAND"}){
            check(!LimboControls.circuit(t));
            for(var action:org.bukkit.event.block.Action.values())check(!LimboControls.permitted(t,action));
        }
        var a=new DreamClock(0,c);
        var b=new DreamClock(0,c);
        a.transferring();a.sent(18);a.accepted(17,seconds(7));
        check(a.advance(seconds(10))==WAITING);
        a.accepted(18,seconds(11));a.sent(19);
        check(a.advance(seconds(13))==WAITING);
        a.accepted(19,seconds(13));
        a.ready(seconds(13),true);
        check(a.advance(seconds(14))==WAITING);
        a.ready(seconds(14),false);
        check(a.advance(seconds(16)-1)==STABILIZING);
        check(a.advance(seconds(16))==EXPLORING);
        check(b.advance(seconds(30))==TIMEOUT);
        check(a.advance(seconds(166)-1)==EXPLORING);
        check(a.advance(seconds(166))==CHASING);
        check(a.advance(seconds(196)-1)==CHASING);
        check(a.advance(seconds(196))==WAKE);
        for(int i=0;i<200;i++){
            var clock=new DreamClock(0,c);
            clock.transferring();clock.sent(i);clock.accepted(i,seconds(i%25));
            clock.ready(seconds(i%25),false);
            long start=seconds(i%25+2)+i*300000L;
            check(clock.advance(start)==EXPLORING);
            check(clock.elapsed(start)==0 && clock.advance(start+seconds(181))==WAKE);
        }
        var slow=new DreamClock(0,c);
        slow.transferring();slow.sent(2);slow.accepted(2,seconds(3));
        check(slow.advance(seconds(12))==WAITING);
        slow.ready(seconds(13),true);
        check(slow.advance(seconds(14))==STABILIZING && slow.advance(seconds(15))==EXPLORING);
        var api=new AvatarChecks();
        PacketEvents.setAPI(api);
        var guard=new DreamPackets();
        var leaveBed=com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientEntityAction.Action.LEAVE_BED;
        check(!guard.blocked(sleeper,leaveBed));
        guard.paralysis.add(sleeper);
        check(guard.blocked(sleeper,leaveBed) && !guard.blocked(awake,leaveBed));
        for(var action:com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientEntityAction.Action.values())
            check(guard.blocked(sleeper,action)==(action==leaveBed));
        guard.paralysis.remove(sleeper);
        check(!guard.blocked(sleeper,leaveBed));
        var scene=new ParalysisSequence();
        for(int frame=0;frame<=400;frame++){
            var expected=frame<370?ParalysisSequence.Cue.WATCH:
                frame==370?ParalysisSequence.Cue.ROAR:frame<390?ParalysisSequence.Cue.SMOKE:
                frame==390?ParalysisSequence.Cue.VANISH:frame<400?ParalysisSequence.Cue.WAIT:ParalysisSequence.Cue.WAKE;
            check(scene.advance(frame,frame*50_000_000L)==expected);
            float pitch=ParalysisSequence.pitch(frame,23f);
            if(frame<=310 || frame>=370)check(pitch==23f);
            else if(frame>=350)check(pitch==72f);
            else check(pitch>ParalysisSequence.pitch(frame-1,23f));
        }
        var delayed=new ParalysisSequence();
        check(delayed.advance(369,0)==ParalysisSequence.Cue.WATCH);
        check(delayed.advance(375,1)==ParalysisSequence.Cue.ROAR);
        check(delayed.advance(375,2)==ParalysisSequence.Cue.SMOKE);
        check(delayed.advance(400,1_300_000_000L)==ParalysisSequence.Cue.VANISH);
        check(delayed.advance(400,1_799_999_999L)==ParalysisSequence.Cue.WAIT);
        check(delayed.advance(400,1_800_000_000L)==ParalysisSequence.Cue.WAKE);
        System.out.println("PASS: paralysis bed guard, bow, snap, roar, smoke, vanish and delayed wake including late ticks");
        var clone=new PacketAvatar(HerobrineController.freshProfile("normal","signature"),15);
        clone.sleeping(new Object(),"player",new org.bukkit.Location(null,-.5,65,41.5));
        var meta=((WrapperPlayServerEntityMetadata)api.sent.getLast()).getEntityMetadata();
        check(meta.stream().anyMatch(d->d.getIndex()==14 && d.getType()==EntityDataTypes.OPTIONAL_BLOCK_POSITION));
        check(meta.stream().anyMatch(d->d.getIndex()==6 && d.getValue().toString().equals("SLEEPING")));
        clone.despawnAll();
        check(clone.getChannels().isEmpty());
        System.out.println("PASS: nightmare boundaries, migration, independent clocks, stale confirmations, 150/180s, global cooldown, two-player wake protection, controls and sleeper metadata");
    }
    static void terrainChecks() throws Exception {
        var root=java.nio.file.Files.createTempDirectory("limbo-save");
        try {
            var world=root.resolve("world");
            var live=java.nio.file.Files.createDirectories(world.resolve("region")).resolve("r.0.0.mca");
            var snapshot=new LimboTerrain(root.resolve("cache"));
            var data=new byte[8192];
            data[0]=1;
            java.nio.file.Files.write(live,data);
            snapshot.capture(world,()->false);
            data[0]=2;
            java.nio.file.Files.write(live,data);
            for(int n=0;n<4;n++){
                if(n==1){
                    snapshot=new LimboTerrain(root.resolve("cache"));
                    try{snapshot.capture(world,()->true);throw new AssertionError();}
                    catch(java.io.IOException expected){}
                    check(snapshot.available());
                }
                if(n==2)snapshot.capture(world,()->false);
                var dir=java.nio.file.Files.createDirectory(root.resolve("private"+n));
                java.nio.file.Files.writeString(dir.resolve(RegionCopy.OWNER),"private");
                snapshot.cloneInto(dir,"private",()->false);
                var copy=dir.resolve(live.getFileName());
                check(java.nio.file.Files.readAllBytes(copy)[0]==(n<2?1:2));
                java.nio.file.Files.write(copy,new byte[8192]);
                check(java.nio.file.Files.readAllBytes(live)[0]==2);
            }
        }finally{
            try(var paths=java.nio.file.Files.walk(root)){
                for(var path:paths.sorted(java.util.Comparator.reverseOrder()).toList())java.nio.file.Files.delete(path);
            }
        }
    }
}
