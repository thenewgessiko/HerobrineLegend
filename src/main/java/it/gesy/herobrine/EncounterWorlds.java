package it.gesy.herobrine;

import java.util.List;
import java.util.Set;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

final class EncounterWorlds {
    static final String LIST="herobrine.blacklisted-worlds";
    static final String VERSION="herobrine.dimension-policy-version";
    static boolean install(ConfigurationSection c){
        if(c.getInt(VERSION,0)>=1)return false;
        var old=c.getStringList(LIST);
        if(!c.contains(LIST) || (old.size()==2 && old.containsAll(Set.of("world_the_end","world_nether"))))
            c.set(LIST,List.of());
        c.set(VERSION,1);
        return true;
    }
    static boolean allowed(boolean anchor, World.Environment environment,boolean privateWorld,boolean excluded){
        return !privateWorld && !excluded && (anchor || environment==World.Environment.NETHER
                || environment==World.Environment.THE_END);
    }
}
