package it.gesy.herobrine;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRotation;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.*;
import java.util.*;

/** One global encounter. Only visual packets change mob orientation, never AI or ownership. */
final class Possession {
    static final String KEY="possession.";
    static final Map<String,Object> DEFAULTS=Map.of("enabled",true,"min-fear",65,"max-fear",89,
            "radius",16,"max-mobs",6,"duration-seconds",8,"particles",true,"sounds",true);

    static boolean install(ConfigurationSection c) {
        boolean changed=false;
        for(var e:DEFAULTS.entrySet()) if(!c.contains(KEY+e.getKey())){
            c.set(KEY+e.getKey(),e.getValue());
            changed=true;
        }
        return changed;
    }

    static boolean selected(FearRoadmap plan,ConfigurationSection c) {
        return !plan.hunting() && !plan.mirror() && !plan.advanced() && !plan.aggressive()
            && c.getBoolean(KEY+"enabled",true) && plan.start()>=c.getInt(KEY+"min-fear",65)
            && plan.start()<=c.getInt(KEY+"max-fear",89);
    }

    static boolean allowed(String type,boolean animal) {
        return switch(type) {
            case "TADPOLE","AXOLOTL","TURTLE","DOLPHIN","SQUID","GLOW_SQUID","COD","SALMON","PUFFERFISH",
                 "TROPICAL_FISH","GUARDIAN","ELDER_GUARDIAN","NAUTILUS","ZOMBIE_NAUTILUS",
                 "HOGLIN","ZOGLIN","SKELETON_HORSE","ZOMBIE_HORSE","CAMEL_HUSK","RAVAGER" -> false;
            case "VILLAGER","WANDERING_TRADER","IRON_GOLEM","SNOW_GOLEM","COPPER_GOLEM",
                 "ALLAY","BAT","HAPPY_GHAST","STRIDER","FROG" -> true;
            default -> animal;
        };
    }

    private static boolean eligible(Mob m) {
        return m.isValid() && !m.isDead() && !m.isInsideVehicle() && m.getPassengers().isEmpty()
            && !(m instanceof WaterMob) && !(m instanceof Monster)
            && allowed(m.getType().name(),m instanceof Animals);
    }

    private final List<Mob> mobs;
    private final int duration,range;
    final boolean sounds;
    final boolean particles;
    private int age;

    Possession(Player p,ConfigurationSection c) {
        range=Math.clamp(c.getInt(KEY+"radius",16),2,32);
        duration=20*Math.clamp(c.getInt(KEY+"duration-seconds",8),1,30);
        sounds=c.getBoolean(KEY+"sounds",true);
        particles=c.getBoolean(KEY+"particles",true);
        Location origin=p.getLocation();
        mobs=new ArrayList<>(p.getNearbyEntities(range,range,range).stream()
            .filter(Mob.class::isInstance).map(Mob.class::cast).filter(Possession::eligible)
            .filter(m->m.getLocation().distanceSquared(origin)<=range*range && p.hasLineOfSight(m))
            .sorted(Comparator.comparingDouble(m->m.getLocation().distanceSquared(origin)))
            .limit(Math.clamp(c.getInt(KEY+"max-mobs",6),1,16)).toList());
    }

    boolean empty(){return mobs.isEmpty();}

    private static void look(Mob m,Location direction) {
        var sender=PacketEvents.getAPI().getPlayerManager();
        for(Player viewer:m.getTrackedBy()){
            if(!viewer.isOnline() || !viewer.canSee(m)) continue;
            sender.sendPacket(viewer,new WrapperPlayServerEntityRotation(m.getEntityId(),
                    direction.getYaw(),direction.getPitch(),m.isOnGround()));
            sender.sendPacket(viewer,new WrapperPlayServerEntityHeadLook(m.getEntityId(),direction.getYaw()));
        }
    }

    boolean advance(Player p) {
        if(++age>=duration) return false;
        if(age%2==0) return true;
        Location eye=p.getEyeLocation();
        for(var it=mobs.iterator();it.hasNext();){
            Mob m=it.next();
            if(!m.isValid() || m.isDead() || m.getWorld()!=p.getWorld()){ it.remove(); continue; }
            Location head=m.getEyeLocation();
            if(!eligible(m) || head.distanceSquared(eye)>(range+6)*(range+6)){
                it.remove();
                look(m,m.getLocation());
                continue;
            }
            var delta=eye.toVector().subtract(head.toVector());
            if(delta.lengthSquared()>.001) look(m,head.clone().setDirection(delta));
            if(particles && age%6==1) m.getWorld().spawnParticle(Particle.SMOKE,head,4,.17,.12,.17,.005);
        }
        if(!empty() && sounds && age==duration-19)
            p.playSound(mobs.getFirst().getLocation(),Sound.ENTITY_WARDEN_AMBIENT,.8f,.65f);
        return !empty();
    }

    void release(boolean finale) {
        for(Mob m:mobs) if(m.isValid() && !m.isDead()){
            look(m,m.getLocation());
            if(finale && particles){
                Location head=m.getEyeLocation();
                m.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME,head,10,.22,.2,.22,.02);
                m.getWorld().spawnParticle(Particle.END_ROD,head,6,.22,.2,.22,.02);
            }
        }
        mobs.clear();
    }
}
