package it.gesy.herobrine;

import java.awt.image.BufferedImage;
import java.io.IOException;
import static it.gesy.herobrine.MirrorReplay.*;

public final class MirrorChecks {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        for(int fear=0;fear<=100;fear++) {
            int hits=0;
            for(int i=0;i<100;i++) if (selected(fear,20,i)) hits++;
            check(hits==(fear>=30 && fear<100?20:0));
        }
        check(selected(95,100,99.99) && !selected(30,0,0));
        int frames=0;
        for(int tick=0;tick<END;tick++) if(replaying(tick)) check(tick==40+frames++);
        check(frames==200 && STOP==240 && CORRUPT==300 && REVEAL==320 && END==360);
        var config = new org.bukkit.configuration.file.YamlConfiguration();
        config.load(new java.io.File("src/main/resources/config.yml"));
        var standard = MirrorSkins.Layout.load(config).forPlayer("Any");
        check(standard.equals(new MirrorSkins.Eyes(2,2,4,1)));
        config.set("doppelganger.eye-rows.Other",3);
        config.set("skin-corruption.players.Alex.eye-height",1);
        config.set("skin-corruption.players.Other.eye-width",1);
        config.set("skin-corruption.players.Other.eye-column",2);
        var layout = MirrorSkins.Layout.load(config);
        check(layout.forPlayer("ALEX").equals(new MirrorSkins.Eyes(2,1,4,1)));
        check(layout.forPlayer("other").equals(new MirrorSkins.Eyes(1,2,3,2)));
        check(layout.forPlayer("unknown").equals(standard));
        for (int height : new int[]{32,64}) {
            BufferedImage src=new BufferedImage(64,height,BufferedImage.TYPE_INT_ARGB);
            for(int x=0;x<64;x++) for(int y=0;y<height;y++) src.setRGB(x,y,0xff445566);
            var original=MirrorSkins.read(MirrorSkins.png(src));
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
                    new MirrorSkins.Eyes(1,0,2,1))) {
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
        System.out.println("PASS: Fear thresholds, roll, replay, timeline, PNGs, signed response parser");
    }
}
