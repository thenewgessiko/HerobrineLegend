package it.gesy.herobrine;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import org.bukkit.configuration.file.YamlConfiguration;
import java.io.File;
import static it.gesy.herobrine.DreamClock.Phase.*;
import static it.gesy.herobrine.DreamClock.seconds;

public final class DreamChecks {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        // The build API still exposes this method, but the 26.3 runtime does not.
        try(var in=Limbo.class.getResourceAsStream("Limbo.class")){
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
        check(config.getInt(DreamClock.L+"copy-radius")==36);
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
        check(a.advance(seconds(46)-1)==EXPLORING);
        check(a.advance(seconds(46))==CHASING);
        check(a.advance(seconds(76)-1)==CHASING);
        check(a.advance(seconds(76))==WAKE);
        for(int i=0;i<200;i++){
            var clock=new DreamClock(0,c);
            clock.transferring();clock.sent(i);clock.accepted(i,seconds(i%25));
            clock.ready(seconds(i%25),false);
            long start=seconds(i%25+2)+i*300000L;
            check(clock.advance(start)==EXPLORING);
            check(clock.elapsed(start)==0 && clock.advance(start+seconds(61))==WAKE);
        }
        var slow=new DreamClock(0,c);
        slow.transferring();slow.sent(2);slow.accepted(2,seconds(3));
        check(slow.advance(seconds(12))==WAITING);
        slow.ready(seconds(13),true);
        check(slow.advance(seconds(14))==STABILIZING && slow.advance(seconds(15))==EXPLORING);
        var api=new AvatarChecks();
        PacketEvents.setAPI(api);
        var clone=new PacketAvatar(HerobrineController.freshProfile("normal","signature"),15);
        clone.sleeping(new Object(),"player",new org.bukkit.Location(null,-.5,65,41.5));
        var meta=((WrapperPlayServerEntityMetadata)api.sent.getLast()).getEntityMetadata();
        check(meta.stream().anyMatch(d->d.getIndex()==14 && d.getType()==EntityDataTypes.OPTIONAL_BLOCK_POSITION));
        check(meta.stream().anyMatch(d->d.getIndex()==6 && d.getValue().toString().equals("SLEEPING")));
        clone.despawnAll();
        check(clone.getChannels().isEmpty());
        System.out.println("PASS: nightmare boundaries, migration, independent clocks, stale confirmations, 30/60s and sleeper metadata");
    }
}
