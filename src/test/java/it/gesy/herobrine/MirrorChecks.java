package it.gesy.herobrine;

import java.awt.image.BufferedImage;
import java.io.IOException;
import static it.gesy.herobrine.MirrorReplay.*;

public final class MirrorChecks {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        var origin = new org.bukkit.Location(null,0,0,0);
        for (int yaw=-180; yaw<180; yaw+=5) {
            double radians = Math.toRadians(yaw);
            var forward = new org.bukkit.util.Vector(-Math.sin(radians),0,Math.cos(radians));
            var right = new org.bukkit.util.Vector(-forward.getZ(),0,forward.getX());
            var plane = Plane.between(origin,origin.clone().add(forward.clone().multiply(6)));
            check(plane.reflect(forward).dot(forward)<-0.99999);
            check(plane.reflect(forward.clone().multiply(-1)).dot(forward)>0.99999);
            check(plane.reflect(right).distance(right)<1e-6);
            check(plane.reflect(new org.bukkit.util.Vector(0,0.42,0)).getY()==0.42);
            check(Math.abs(Math.IEEEremainder(plane.reflectYaw(yaw)-yaw-180,360))<.001);
            check(Math.abs(Math.IEEEremainder(plane.reflectYaw(yaw+35)-yaw-145,360))<.001);
        }
        check(!Plane.canMove(origin.clone().add(0,0,1.3),origin.clone().add(0,0,1.1),origin));
        check(Plane.canMove(origin.clone().add(0,0,.7),origin.clone().add(0,0,.9),origin));
        check(skinIndex(772,772)==17);
        check(skinIndex(773,773)==16);
        check(skinIndex(774,774)==16);
        check(skinIndex(775,775)==16);
        check(skinIndex(772,773)==-1 && skinIndex(774,772)==-1);
        check(skinIndex(-1,-1)==-1 && skinIndex(778,778)==-1);
        check(skinIndex(776,776)==16 && skinIndex(777,777)==16);
        check(skinIndex(777,772)==-1 && skinIndex(772,777)==-1);
        check(skinIndex(777,774)==16 && skinIndex(775,777)==16);
        check(skinIndex(777,-1)==-1 && skinIndex(-1,777)==-1);
        for (int server=767;server<=780;server++)
            for (int client=767;client<=780;client++)
                if (server>=773 || client>=773) check(skinIndex(server,client)!=17);
        for(int delay=1;delay<STOP;delay++) {
            var queue=new java.util.ArrayDeque<Integer>();
            queue.add(0);
            int frames=0;
            for(int tick=1;tick<=END;tick++) {
                if(recording(tick,delay)) queue.add(tick);
                if(replaying(tick,delay)) {
                    check(tick-queue.removeFirst()==delay);
                    frames++;
                }
            }
            check(queue.isEmpty() && frames==STOP-delay);
        }
        check(STOP==240 && CORRUPT==300 && REVEAL==320 && SNAP==360 && END==400);
        int smoke=0;
        for(int tick=0;tick<=END;tick++) {
            if(smokeAt(tick)) {check(tick>=320 && tick<360); smoke++;}
            for(float start:new float[]{-20,0,20}) {
                float angle=pitchAt(tick,start,-12);
                if(tick<300 || tick>=360) check(angle==-12);
                else if(tick>=320) check(angle==35);
                else check(angle>=start && angle<=35 && angle<=pitchAt(tick+1,start,-12));
            }
        }
        check(smoke==8 && smokeAt(320) && !smokeAt(360));
        var config = new org.bukkit.configuration.file.YamlConfiguration();
        config.load(new java.io.File("src/main/resources/config.yml"));
        String smokeKey="herobrine.appearance.manifestation-smoke.duration-seconds";
        for(int tick=0;tick<=END;tick++) {
            check(HerobrineController.manifestationDue(config,false,tick)==(tick>0 && tick<=60 && tick%2==0));
            check(HerobrineController.manifestationDue(config,true,tick)==(tick>0 && tick<=20 && tick%2==0));
        }
        config.set(smokeKey,0);
        check(!HerobrineController.manifestationDue(config,false,2));
        config.set(smokeKey,4);
        check(HerobrineController.manifestationDue(config,false,80));
        check(!HerobrineController.manifestationDue(config,false,82));
        config.set(smokeKey,3);
        String uploadKey = "doppelganger.upload-to-mineskin";
        check(config.getBoolean(uploadKey) && !migrate(config));
        var existing = new org.bukkit.configuration.file.YamlConfiguration();
        existing.set("doppelganger.enabled",true);
        check(migrate(existing) && existing.getBoolean(uploadKey));
        check(config.getInt(DELAY_KEY)==1 && readDelay(config)==20);
        check(existing.getInt(DELAY_KEY)==1);
        existing.set(DELAY_KEY,0.5);
        check(readDelay(existing)==10 && !migrate(existing));
        existing.set(DELAY_KEY,0);
        check(readDelay(existing)==1);
        existing.set(DELAY_KEY,12);
        check(readDelay(existing)==239);
        existing.set(DELAY_KEY,2);
        existing.set(uploadKey,false);
        existing.set("doppelganger.chance-percent",20);
        check(migrate(existing) && !existing.getBoolean(uploadKey) && !migrate(existing));
        for(int fear=0;fear<=200;fear++) {
            check(selected(fear,config)==java.util.List.of(40,80,110,140,170,190).contains(fear));
        }
        check(readDelay(existing)==40);
        var old = new org.bukkit.configuration.file.YamlConfiguration();
        old.loadFromString("doppelganger:\n  chance-percent: 100\n  upload-to-mineskin: true\nskin-corruption:\n  eye-height: 1\n");
        check(migrate(old) && !migrate(old));
        check(!old.contains("doppelganger.chance-percent") && old.getBoolean("doppelganger.upload-to-mineskin"));
        check(old.getInt("skin-corruption.eye-height")==1);
        for(int cycle=0;cycle<2;cycle++) {
            int mirrors=0, normal=0, aggressive=0, advanced=0;
            for(int start=30;start<200;start+=5) {
                var plan = FearRoadmap.choose(start,false,old);
                int after = start + 5;
                check(!plan.hunting() && plan.start()==start);
                if (plan.mirror()) mirrors++;
                else if (plan.advanced()) advanced++;
                else if (plan.aggressive()) aggressive++;
                else normal++;
                if (after==145) check(!plan.aggressive());
                if (after==200) {
                    check(plan.aggressive() && !plan.mirror());
                    var hunt = FearRoadmap.choose(after,true,old);
                    check(hunt.hunting() && !hunt.mirror());
                }
            }
            check(mirrors==6 && normal==14 && advanced==5 && aggressive==9);
        }
        old.set("doppelganger.fear-levels",java.util.List.of(10,55,200));
        check(!selected(10,old) && selected(55,old) && !selected(40,old) && !selected(200,old));
        old.set("doppelganger.enabled",false);
        check(!selected(55,old));
        var migrated=new org.bukkit.configuration.file.YamlConfiguration();
        migrated.loadFromString("fear: {max-level: 100}\ndoppelganger: {fear-levels: [40,75,90]}\nherobrine: {stalking: {eye-jumpscare: {min-fear: 65, max-fear: 99}}}");
        check(FearRoadmap.upgrade(migrated) && !FearRoadmap.upgrade(migrated));
        check(FearRoadmap.maximum(migrated)==200 && migrated.getInt("horror.fear.max-level")==200);
        check(!FearRoadmap.upgrade(config));
        for(int i=0;i<=200;i++) {
            var phase=FearRoadmap.choose(i,i==200,migrated);
            check(phase.equals(FearRoadmap.choose(i,i==200,config)));
            check(phase.advanced()==(i>=90 && i<120));
            check(phase.aggressive()==(i>=145 && i<200));
        }
        var a=new AdvancedStalking(config);
        for(int i=0;i<299;i++) a.advance(false,true);
        check(a.phase==AdvancedStalking.Phase.WALK);
        a.advance(true,false);
        check(a.phase==AdvancedStalking.Phase.FOLLOW);
        for(int i=0;i<50;i++) a.advance(false,false);
        a.advance(false,true);
        for(int i=0;i<40;i++){
            check(a.phase==AdvancedStalking.Phase.NO);
            if(i==5 || i==25) check(a.headOffset()>31);
            if(i==15 || i==35) check(a.headOffset()<-31);
            a.advance(true,true);
        }
        check(a.phase==AdvancedStalking.Phase.DONE);
        for(boolean seen:new boolean[]{true,false}){
            a=new AdvancedStalking(config);
            for(int i=0;i<300;i++) a.advance(seen,false);
            check(a.phase==AdvancedStalking.Phase.DONE);
        }
        System.out.println("PASS: Fear 0-200, migration, advanced walk, pursuit, two head shakes and timeouts");
        var pair = new MirrorSkins.Pair(new MirrorSkins.Signed("normal","a"),new MirrorSkins.Signed("white","b"));
        var ids = new java.util.HashSet<java.util.UUID>();
        var names = new java.util.HashSet<String>();
        for(int i=0;i<100;i++) {
            var signed=pair.texture(i%2==1);
            check(signed.equals(i%2==1?pair.corrupted():pair.normal()));
            var profile=HerobrineController.freshProfile(signed.value(),signed.signature());
            check(ids.add(profile.getUUID()) && profile.getUUID().version()==4);
            check(names.add(profile.getName()) && profile.getName().matches("HB[0-9a-f]{12}"));
            var property=profile.getTextureProperties().getFirst();
            check(property.getValue().equals(signed.value()) && property.getSignature().equals(signed.signature()));
        }
        var standard = MirrorSkins.Layout.load(config).forPlayer("Any");
        check(standard.equals(new MirrorSkins.Eyes(2,2,4,1)));
        config.set("doppelganger.eye-rows.Other",3);
        config.set("skin-corruption.players.Alex.eye-height",1);
        config.set("skin-corruption.players.Other.eye-width",1);
        config.set("skin-corruption.players.Other.eye-column",2);
        config.set("skin-corruption.players.Tall.eye-height",3);
        config.set("skin-corruption.players.Tall.eye-row",3);
        var layout = MirrorSkins.Layout.load(config);
        check(layout.forPlayer("ALEX").equals(new MirrorSkins.Eyes(2,1,4,1)));
        check(layout.forPlayer("other").equals(new MirrorSkins.Eyes(1,2,3,2)));
        check(layout.forPlayer("unknown").equals(standard));
        for (int height : new int[]{32,64}) {
            BufferedImage src=new BufferedImage(64,height,BufferedImage.TYPE_INT_ARGB);
            for(int x=0;x<64;x++) for(int y=0;y<height;y++) src.setRGB(x,y,0xff445566);
            var original=MirrorSkins.read(MirrorSkins.png(src));
            check(layout.resolve(original,"unknown").equals(standard));
            for(int rows=1;rows<=3;rows++) for(int top : new int[]{3,4}) {
                var sample=MirrorSkins.read(MirrorSkins.png(original));
                for (int x=8;x<16;x++) sample.setRGB(x,10,0xff121212);
                for (int y=top;y<top+rows;y++) {
                    for (int x:new int[]{9,14}) sample.setRGB(x,8+y,0xffeeeeee);
                    for (int x:new int[]{10,13}) sample.setRGB(x,8+y,0xff071018);
                }
                check(layout.resolve(sample,"unknown").equals(new MirrorSkins.Eyes(2,Math.min(rows,2),top+(rows==3?1:0),1)));
                check(layout.resolve(sample,"alex").height()==1);
                var eye=layout.resolve(sample,"unknown");
                for(int y=0;y<16;y++) for(int x=32;x<64;x++) sample.setRGB(x,y,0);
                sample.setRGB(40,8,0xff123456);
                var flat=MirrorSkins.read(MirrorSkins.png(MirrorSkins.corrupt(sample,eye)));
                for(int y=0;y<height;y++) for(int x=0;x<64;x++) {
                    boolean white=y>=8+top+(rows==3?1:0) && y<8+top+rows && java.util.Set.of(9,10,13,14).contains(x%32);
                    check(flat.getRGB(x,y)==(white?(x<32?-1:0):sample.getRGB(x,y)));
                }
                var manual=new MirrorSkins.Layout(standard,java.util.Map.of(),false);
                check(manual.resolve(sample,"unknown").equals(standard));
            }
            var tall = MirrorSkins.read(MirrorSkins.png(MirrorSkins.corrupt(original,layout.forPlayer("tall"))));
            for(int x=0;x<64;x++) for(int y=0;y<height;y++) {
                boolean eye = y>=12 && y<=13 && java.util.Set.of(9,10,13,14).contains(x%32);
                check(tall.getRGB(x,y)==(eye?(x<32?-1:0):0xff445566));
            }
            for (String name : new String[]{"Any","Alex","Other"}) {
            var changed=MirrorSkins.read(MirrorSkins.png(MirrorSkins.corrupt(original,layout.forPlayer(name))));
            for(int x=0;x<64;x++) for(int y=0;y<height;y++) {
                check(original.getRGB(x,y)==0xff445566);
                boolean eye = name.equals("Other")
                        ? (y==11 || y==12) && (x%32==10 || x%32==13)
                        : (y==12 || (y==13 && name.equals("Any"))) && java.util.Set.of(9,10,13,14).contains(x%32);
                check(changed.getRGB(x,y)==(eye?(x<32?-1:0):0xff445566));
            }
            }
            for (var invalid : java.util.List.of(new MirrorSkins.Eyes(2,2,7,1),new MirrorSkins.Eyes(4,2,4,1),
                    new MirrorSkins.Eyes(3,2,3,1),new MirrorSkins.Eyes(2,4,3,1),new MirrorSkins.Eyes(1,0,2,1))) {
                try { MirrorSkins.corrupt(original,invalid); throw new AssertionError(); }
                catch (IllegalArgumentException expected) {}
            }
        }
        try {
            MirrorSkins.read(MirrorSkins.png(new BufferedImage(128,128,2)));
            throw new AssertionError();
        } catch(IOException expected) { }
        check(MirrorSkins.parse("{\"skin\":{\"texture\":{\"data\":{\"value\":\"A\",\"signature\":\"B\"}}}}")
                .equals(new MirrorSkins.Signed("A","B")));
        System.out.println("PASS: 72 mirror headings, spacing, automatic eye heights, metadata, fixed Fear levels, migration, two cycles, replay, timeline, PNGs, signed response parser");
    }
}
