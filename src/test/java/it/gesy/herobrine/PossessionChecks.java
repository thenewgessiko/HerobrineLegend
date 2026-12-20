package it.gesy.herobrine;

import org.bukkit.configuration.file.YamlConfiguration;
import java.io.File;
import java.util.List;

public final class PossessionChecks {
    static void check(boolean condition){if(!condition) throw new AssertionError();}
    public static void main(String[] args) throws Exception {
        for(int tick=0;tick<160;tick++){
            check(Possession.largeSmoke(tick)==List.of(0,5,10,15).contains(tick));
            check(Possession.smallSmoke(tick)==(tick%6==0));
        }
        var c=new YamlConfiguration();
        c.load(new File("src/main/resources/config.yml"));
        check(!Possession.install(c));
        for(int i=0;i<=200;i++) {
            var plan=FearRoadmap.choose(i,i==200,c);
            check(Possession.selected(plan,c)==(i>=65 && i<=89 && i!=80));
            if(i==80) check(plan.mirror());
        }
        check(!Possession.selected(FearRoadmap.choose(65,true,c),c));
        c.set("possession.enabled",false);
        check(!Possession.selected(FearRoadmap.choose(65,false,c),c));
        var old=new YamlConfiguration();
        old.set("possession.radius",12);
        old.set("possession.max-mobs",6);
        old.set("fear.max-level",200);
        check(Possession.install(old) && !Possession.install(old));
        check(old.getInt("possession.radius")==12 && old.getInt("possession.duration-seconds")==8);
        check(old.getInt("fear.max-level")==200 && !old.contains("possession.max-mobs"));
        for(String t:List.of("CAT","OCELOT","IRON_GOLEM","VILLAGER","SNOW_GOLEM","WANDERING_TRADER","ALLAY","BAT"))
            check(Possession.allowed(t,false));
        for(String t:List.of("PIG","COW","FOX","WOLF","HORSE","CHICKEN")) check(Possession.allowed(t,true));
        for(String t:List.of("AXOLOTL","TURTLE","DOLPHIN","NAUTILUS","SQUID","COD","HOGLIN"))
            check(!Possession.allowed(t,true));
        check(!Possession.allowed("ZOMBIE",false));
        System.out.println("PASS: possession routing 0-200, priority, opt-out, defaults, species filter");
    }
}
