package it.gesy.herobrine;

import java.io.*;
import java.util.*;
import java.nio.file.*;
import org.bukkit.World.Environment;
import org.bukkit.configuration.file.YamlConfiguration;
import static it.gesy.herobrine.EncounterWorlds.*;

public class DimensionChecks {
    static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        var c=new YamlConfiguration();
        c.set(LIST,List.of("world_the_end","world_nether"));
        check(install(c) && c.getStringList(LIST).isEmpty());
        c.set(LIST,List.of("world_the_end","world_nether"));
        check(!install(c) && c.getStringList(LIST).size()==2);
        c.set(VERSION,null);
        c.set(LIST,List.of("private","world_nether"));
        check(install(c) && c.getStringList(LIST).size()==2);
        for(Environment env:List.of(Environment.NORMAL,Environment.NETHER,Environment.THE_END)){
            check(allowed(true,env,false,false));
            check(allowed(false,env,false,false)==(env!=Environment.NORMAL));
            check(!allowed(true,env,true,false) && !allowed(true,env,false,true));
        }
        check(SleepVote.unanimous(1,1) && SleepVote.unanimous(4,4));
        check(!SleepVote.unanimous(0,0) && !SleepVote.unanimous(2,1) && !SleepVote.unanimous(12,11));
        check(SleepVote.untilDawn(6000)==0 && SleepVote.untilDawn(24000)==0);
        check(SleepVote.untilDawn(42000)==6000 && SleepVote.untilDawn(23999)==1);
        var cells=new HashSet<String>();
        LimboFog.cells(-2,3,-64,320,(x,y,z)->{
            check(x>=-32 && x< -16 && y>=-64 && y<320 && z>=48 && z<64);
            check(cells.add((x>>2)+","+(y>>2)+","+(z>>2)));
        });
        check(cells.size()==1536);
        DreamClock.install(c);
        check(c.getBoolean(DreamClock.L+"nether-fog"));
        c.set(DreamClock.L+"nether-fog",false);
        DreamClock.install(c);
        check(!c.getBoolean(DreamClock.L+"nether-fog"));
        System.out.println("PASS: Limbo fog biome coverage, negative chunks, full height, config opt-out");
        var center=new org.bukkit.Location(null,10.5,65,-10.5);
        for(int[] dir:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
            var ideal=center.clone().add(dir[0]*2,0,dir[1]*2);
            var spot=BedsideFloor.choose(center,dir[0],dir[1],(x,z,y)->y,loc->true);
            check(spot.equals(ideal));
            var front=BedsideFloor.choose(center,dir[0],dir[1],(x,z,y)->y,loc->true,true);
            check(front.equals(center.clone().add(dir[0]*3,0,dir[1]*3)));
            check(BedsideFloor.choose(center,dir[0],dir[1],(x,z,y)->y,loc->!loc.equals(front),true).equals(ideal));
            check(BedsideFloor.choose(center,dir[0],dir[1],(x,z,y)->y,
                    loc->(loc.getX()-center.getX())*dir[0]+(loc.getZ()-center.getZ())*dir[1]<2,true)==null);
            var side=BedsideFloor.choose(center,dir[0],dir[1],(x,z,y)->y-.5,loc->loc.getBlockX()!=ideal.getBlockX() || loc.getBlockZ()!=ideal.getBlockZ());
            check(side!=null && side.getY()==64.5);
        }
        check(BedsideFloor.surface(center,(x,z,y)->x>10.6?Double.NaN:y)==null);
        check(BedsideFloor.surface(center,(x,z,y)->x>10.6?y-.5:y)==null);
        check(BedsideFloor.choose(center,1,0,(x,z,y)->Double.NaN,at->true)==null);
        check(BedsideFloor.choose(center,1,0,(x,z,y)->y,at->false)==null);
        System.out.println("PASS: Bedside positions, four orientations, slabs, missing support, uneven edges, blocked room");
        var head=new org.bukkit.Location(null,-9.5,65,41.5);
        for(int[] dir:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
            var landing=BedLanding.choose(head,dir[0],dir[1],.5625,l->true);
            check(landing.getY()==65.5625 && BedLanding.reached(landing,landing.clone()));
            check(!BedLanding.reached(landing,landing.clone().add(0,4,0)));
            var foot=head.clone().add(dir[0],.5625,dir[1]);
            check(BedLanding.choose(head,dir[0],dir[1],.5625,foot::equals).equals(foot));
            var low=BedLanding.choose(head,dir[0],dir[1],.5625,l->l.getY()+1.8<67 && l.getX()!=head.getX());
            check(low!=null && low.getY()==65);
            check(BedLanding.choose(head,dir[0],dir[1],.5625,l->l.getY()>67)==null);
        }
        System.out.println("PASS: bed head, foot, low ceiling, all orientations, negative coordinates and roof rejection");
        Path tmp=Files.createTempDirectory("limbo-check");
        try{
            Path src=Files.createDirectories(tmp.resolve("dimensions/minecraft/overworld/region"));
            check(RegionCopy.source(tmp).equals(src.toRealPath()));
            check(RegionCopy.source(src.getParent()).equals(src.toRealPath()));
            Path dest=Files.createDirectory(tmp.resolve("copy"));
            Files.writeString(dest.resolve(RegionCopy.OWNER),"demo");
            var data=new byte[16384];
            new Random(7).nextBytes(data);
            for(String file:List.of("r.0.0.mca","r.-2000.187.mca","c.-64000.5984.mcc","level.dat","session.lock"))
                Files.write(src.resolve(file),data);
            var outcome=RegionCopy.copy(src,dest,"demo",()->false);
            check(outcome.files()==3 && outcome.bytes()==3*data.length);
            for(Path file:RegionCopy.list(src))check(Files.mismatch(file,dest.resolve(file.getFileName()))==-1);
            check(!Files.exists(dest.resolve("level.dat")) && !Files.exists(dest.resolve("session.lock")));
            try{RegionCopy.clear(dest,"wrong");throw new AssertionError();}catch(IOException ok){}
            try{RegionCopy.clear(src,"demo");throw new AssertionError();}catch(IOException ok){}
            try{RegionCopy.copy(dest,dest,"demo",()->false);throw new AssertionError();}catch(IOException ok){}
            Files.writeString(dest.resolve("untouched.txt"),"keep");
            RegionCopy.clear(dest,"demo");
            check(Files.exists(dest.resolve("untouched.txt")) && !Files.exists(dest.resolve("r.0.0.mca")));
            try{RegionCopy.copy(src,dest,"demo",()->true);throw new AssertionError();}catch(InterruptedIOException ok){}
            check(RegionCopy.list(src).size()==3);
            for(Path file:RegionCopy.list(src))check(Arrays.equals(data,Files.readAllBytes(file)));
            // Force a real append while the first region is being read.
            Path busy=Files.createDirectory(tmp.resolve("busy"));
            Path hot=Files.write(busy.resolve("r.-3.7.mca"),data);
            Path part=dest.resolve(".copy-part");
            boolean[] changed={false};
            var recovered=RegionCopy.copy(busy,dest,"demo",()->{
                if(!changed[0] && Files.exists(part)){
                    try{Files.write(hot,data,StandardOpenOption.APPEND);}
                    catch(IOException e){throw new UncheckedIOException(e);}
                    changed[0]=true;
                }
                return false;
            });
            check(changed[0] && recovered.retries()==1 && recovered.bytes()==2*data.length);
            check(Files.mismatch(hot,dest.resolve(hot.getFileName()))==-1 && !Files.exists(part));
            RegionCopy.clear(dest,"demo");
            // Cancellation while a staging file exists must never publish a partial copy.
            try{RegionCopy.copy(busy,dest,"demo",()->Files.exists(part));throw new AssertionError();}
            catch(InterruptedIOException ok){}
            check(!Files.exists(part) && !Files.exists(dest.resolve(hot.getFileName())));
            // A same-size edit with a changed timestamp is also deferred. Cancel in backoff.
            changed[0]=false;
            try{
                RegionCopy.copy(busy,dest,"demo",()->{
                    if(!changed[0] && Files.exists(part)){
                        try{Files.setLastModifiedTime(hot,java.nio.file.attribute.FileTime.fromMillis(1234567890000L));}
                        catch(IOException err){throw new UncheckedIOException(err);}
                        changed[0]=true;
                    }
                    return changed[0] && !Files.exists(part);
                });
                throw new AssertionError();
            }catch(InterruptedIOException ok){}
            check(changed[0] && !Files.exists(part) && !Files.exists(dest.resolve(hot.getFileName())));
            System.out.println("PASS: active region append, delayed retry, exact bytes, cancellation during write and backoff");
        }finally{
            try(var stream=Files.walk(tmp)){for(Path p:stream.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("PASS: dimensions, private isolation, blacklist migration, solo/unanimous dawn, physical copy, distant regions, cancellation and ownership checks");
    }
}
