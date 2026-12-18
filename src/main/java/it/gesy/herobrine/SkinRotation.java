package it.gesy.herobrine;

import java.util.*;

/** Draw uniformly over distinct eligible PNGs. Only remember the last successful spawn per target. */
final class SkinRotation {
    private final Map<String,String> lastByTarget=new HashMap<>();

    String draw(Map<String,String> ready,String target,Random random){
        String own=ready.entrySet().stream().filter(e->e.getKey().equalsIgnoreCase(target))
                .map(Map.Entry::getValue).findFirst().orElse(null);
        Map<String,List<String>> groups=new HashMap<>();
        ready.forEach((name,hash)->{
            if(!name.equalsIgnoreCase(target) && !hash.equals(own))
                groups.computeIfAbsent(hash,k->new ArrayList<>()).add(name);
        });
        if(groups.isEmpty()) return null;
        if(groups.size()>1) groups.remove(lastByTarget.get(target.toLowerCase(Locale.ROOT)));
        var choices=new ArrayList<>(groups.values());
        var aliases=choices.get(random.nextInt(choices.size()));
        return aliases.get(random.nextInt(aliases.size()));
    }

    void commit(String target,String hash){
        lastByTarget.put(target.toLowerCase(Locale.ROOT),hash);
    }
}
