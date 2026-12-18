package it.gesy.herobrine;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRotation;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.*;
import java.util.*;

/** One global encounter. Temporary AI locks are marked for recovery on chunk load. */
final class Possession {
    static final String KEY="possession.";
    static final Map<String,Object> DEFAULTS=Map.of("enabled",true,"min-fear",65,"max-fear",89,
            "radius",16,"duration-seconds",8,"particles",true,"sounds",true);

    static boolean install(ConfigurationSection c) {
        boolean changed=c.contains(KEY+"max-mobs");
        if(changed) c.set(KEY+"max-mobs",null);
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
            case "CAT","OCELOT","VILLAGER","WANDERING_TRADER","IRON_GOLEM","SNOW_GOLEM","COPPER_GOLEM",
                 "ALLAY","BAT","HAPPY_GHAST","STRIDER","FROG" -> true;
            default -> animal;
        };
    }

    private static boolean eligible(Mob m) {
        return m.isValid() && !m.isDead() && !m.isInsideVehicle() && m.getPassengers().isEmpty()
            && !(m instanceof WaterMob) && !(m instanceof Monster)
            && allowed(m.getType().name(),m instanceof Animals);
    }

    private static final NamespacedKey LOCK=new NamespacedKey("herobrinelegend","possession_ai");
    private final Map<Mob,Float> mobs=new LinkedHashMap<>();
    private final int duration,range;
    final boolean sounds;
    private final boolean particles;
    private int age;

    Possession(Player p,ConfigurationSection c) {
        range=Math.clamp(c.getInt(KEY+"radius",16),2,32);
        duration=20*Math.clamp(c.getInt(KEY+"duration-seconds",8),1,30);
        sounds=c.getBoolean(KEY+"sounds",true);
        particles=c.getBoolean(KEY+"particles",true);
        collect(p);
    }

    boolean empty(){return mobs.isEmpty();}

    private void collect(Player p) {
        Location origin=p.getLocation();
        for(Entity e:p.getNearbyEntities(range,range,range)) {
            if(!(e instanceof Mob m) || mobs.containsKey(m) || !eligible(m)) continue;
            Location at=m.getLocation();
            if(at.distanceSquared(origin)>range*range) continue;
            var delta=origin.toVector().subtract(at.toVector());
            mobs.put(m,delta.lengthSquared()<.001 ? at.getYaw() : at.setDirection(delta).getYaw());
        }
    }

    // Only mark mobs whose AI we actually disabled. Preserve pre-existing NoAI.
    private static void freeze(Mob m) {
        if(m.hasAI()){
            m.getPersistentDataContainer().set(LOCK,PersistentDataType.BYTE,(byte)1);
            m.setAI(false);
        }
        m.setVelocity(new org.bukkit.util.Vector());
    }

    private static void unlock(Mob m) {
        var data=m.getPersistentDataContainer();
        if(data.has(LOCK,PersistentDataType.BYTE)){
            m.setAI(true);
            data.remove(LOCK);
        }
    }

    static void recover(Collection<? extends Entity> entities) {
        for(Entity e:entities) if(e instanceof Mob m) restore(m);
    }

    private static void restore(Mob m) {
        try { unlock(m); }
        catch(RuntimeException failure){
            org.bukkit.Bukkit.getLogger().warning("Possession restore failed for "+m.getUniqueId()+": "+failure);
        }
    }

    void detach(Collection<? extends Entity> entities) {
        for(Entity e:entities) if(e instanceof Mob m && mobs.remove(m)!=null) restore(m);
    }

    private static void look(Mob m,float body,Location direction) {
        var sender=PacketEvents.getAPI().getPlayerManager();
        for(Player viewer:m.getTrackedBy()){
            if(!viewer.isOnline() || !viewer.canSee(m)) continue;
            sender.sendPacket(viewer,new WrapperPlayServerEntityRotation(m.getEntityId(),
                    body,direction.getPitch(),m.isOnGround()));
            sender.sendPacket(viewer,new WrapperPlayServerEntityHeadLook(m.getEntityId(),direction.getYaw()));
        }
    }

    static boolean largeSmoke(int tick) { return tick>=0 && tick<20 && tick%5==0; }
    static boolean smallSmoke(int tick) { return tick>=0 && tick%6==0; }

    void begin(Player p) { update(p); }

    boolean advance(Player p) {
        if(++age>=duration) return false;
        if(age%10==0) collect(p);
        update(p);
        if(!empty() && sounds && age==duration-19)
            p.playSound(mobs.keySet().iterator().next().getLocation(),Sound.ENTITY_WARDEN_AMBIENT,.8f,.65f);
        return !empty();
    }

    private void update(Player p) {
        Location eye=p.getEyeLocation(),origin=p.getLocation();
        for(var it=mobs.entrySet().iterator();it.hasNext();){
            var entry=it.next();
            Mob m=entry.getKey();
            if(!eligible(m) || m.getWorld()!=p.getWorld() || m.getLocation().distanceSquared(origin)>range*range){
                it.remove();
                restore(m);
                if(m.isValid()) look(m,m.getLocation().getYaw(),m.getLocation());
                continue;
            }
            freeze(m);
            Location head=m.getEyeLocation();
            if(particles && smallSmoke(age))
                m.getWorld().spawnParticle(org.bukkit.Particle.SMOKE,head,4,.17,.12,.17,.005);
            if(particles && largeSmoke(age))
                HerobrineController.possessionSmoke(m.getLocation().add(0,m.getHeight()*.5,0));
            if(age%2!=0) continue;
            var delta=eye.toVector().subtract(head.toVector());
            if(delta.lengthSquared()>.001) look(m,entry.getValue(),head.clone().setDirection(delta));
        }
    }

    void release(boolean finale) {
        // Restore the entire group before sending any optional packets or effects.
        for(Mob m:mobs.keySet()) restore(m);
        for(Mob m:mobs.keySet()) if(m.isValid() && !m.isDead()){
            Location loc=m.getLocation();
            look(m,loc.getYaw(),loc);
            if(finale && particles) HerobrineController.possessionFinale(loc.add(0,m.getHeight()*.5,0));
        }
        mobs.clear();
    }
}
