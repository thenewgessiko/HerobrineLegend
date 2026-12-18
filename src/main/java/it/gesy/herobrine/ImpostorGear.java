package it.gesy.herobrine;

import java.io.File;
import java.util.*;
import it.gesy.herobrine.WandererWork.Tool;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;

/** One visual snapshot per identity. Never persist full inventories or nested item data. */
final class ImpostorGear {
    private final HerobrineLegendPlugin plugin;
    private Snapshot current;
    private MirrorReplay.Gear shown;
    private String identity;
    private boolean failed;

    ImpostorGear(HerobrineLegendPlugin plugin){this.plugin=plugin;}

    static String key(String name){
        if(!name.matches("[a-zA-Z0-9_]{1,16}")) throw new IllegalArgumentException("Invalid skin identity");
        return name.toLowerCase(Locale.ROOT);
    }

    private File file(String name){
        return new File(new File(plugin.getDataFolder(),"impostor-gear"),key(name)+".yml");
    }

    static boolean digging(Impostor.Act act,int time){
        return act==Impostor.Act.WANDERER && time>=100 && time<200;
    }

    static Map<Tool,Integer> toolSlots(int held,int size,java.util.function.IntFunction<Tool> type){
        var slots=new EnumMap<Tool,Integer>(Tool.class);
        for(int i=0;i<size;i++){
            Tool tool=type.apply(i);
            if(tool!=Tool.HAND && (i==held || !slots.containsKey(tool))) slots.put(tool,i);
        }
        return slots;
    }

    // Rebuild visible properties on a fresh stack. Excludes books, container contents,
    // lodestone positions, custom plugin tags, lore and item counts.
    private static ItemStack visual(ItemStack item){
        if(item==null || item.getType().isAir()) return new ItemStack(Material.AIR);
        var result=new ItemStack(item.getType());
        if(!item.hasItemMeta()) return result;
        var source=item.getItemMeta();
        var dest=result.getItemMeta();
        if(source==null || dest==null) return result;
        if(source instanceof ArmorMeta armor && dest instanceof ArmorMeta copy && armor.hasTrim())
            copy.setTrim(armor.getTrim());
        if(source instanceof LeatherArmorMeta leather && dest instanceof LeatherArmorMeta copy)
            copy.setColor(leather.getColor());
        if(source.hasEnchantmentGlintOverride()) dest.setEnchantmentGlintOverride(source.getEnchantmentGlintOverride());
        else if(source.hasEnchants()) dest.setEnchantmentGlintOverride(true);
        result.setItemMeta(dest);
        return result;
    }

    record Snapshot(MirrorReplay.Gear gear,Map<Tool,ItemStack> tools) {
        static Snapshot capture(Player player){
            var inv=player.getInventory();
            var slots=toolSlots(inv.getHeldItemSlot(),36,i->{
                var item=inv.getItem(i);
                return item==null ? Tool.HAND : Tool.item(item.getType().name());
            });
            var gear=new MirrorReplay.Gear(visual(inv.getItemInMainHand()),visual(inv.getItemInOffHand()),
                    visual(inv.getHelmet()),visual(inv.getChestplate()),visual(inv.getLeggings()),visual(inv.getBoots()));
            var tools=new EnumMap<Tool,ItemStack>(Tool.class);
            slots.forEach((type,index)->tools.put(type,visual(inv.getItem(index))));
            return new Snapshot(gear,tools);
        }
        MirrorReplay.Gear display(Tool tool){
            if(tool==null) return gear;
            var hand=tools.get(tool);
            if(hand==null) hand=new ItemStack(Material.AIR);
            return new MirrorReplay.Gear(hand,gear.off(),gear.head(),gear.chest(),gear.legs(),gear.feet());
        }
        YamlConfiguration encode(){
            var out=new YamlConfiguration();
            out.set("main",gear.main()); out.set("off",gear.off());
            out.set("helmet",gear.head()); out.set("chest",gear.chest());
            out.set("legs",gear.legs()); out.set("boots",gear.feet());
            tools.forEach((type,item)->out.set(type.name().toLowerCase(Locale.ROOT),item));
            return out;
        }
        static Snapshot read(File file) throws Exception {
            if(!file.isFile()) return null;
            var in=new YamlConfiguration();
            in.load(file);
            var tools=new EnumMap<Tool,ItemStack>(Tool.class);
            for(Tool type:Tool.values()){
                ItemStack item=in.getItemStack(type.name().toLowerCase(Locale.ROOT));
                if(type!=Tool.HAND && item!=null && Tool.item(item.getType().name())==type)
                    tools.put(type,visual(item));
            }
            return new Snapshot(new MirrorReplay.Gear(visual(in.getItemStack("main")),visual(in.getItemStack("off")),
                visual(in.getItemStack("helmet")),visual(in.getItemStack("chest")),visual(in.getItemStack("legs")),
                visual(in.getItemStack("boots"))),tools);
        }
    }

    void remember(Player player){
        if(!plugin.getConfig().getBoolean("impostor.equipment",true)) return;
        try {
            Snapshot snapshot=Snapshot.capture(player);
            if(player.getName().equalsIgnoreCase(identity)) current=snapshot;
            snapshot.encode().save(file(player.getName()));
        } catch(Exception e){
            plugin.getLogger().warning("Could not save visual gear for "+player.getName()+": "+e);
        }
    }

    void clear(){ identity=null; current=null; shown=null; failed=false; }

    void sync(Impostor event,PacketAvatar avatar,int tick,boolean newViewer){
        if(failed || !plugin.getConfig().getBoolean("impostor.equipment",true)) return;
        try {
            boolean first=identity==null;
            if(first) identity=event.name;
            if(first || tick%10==0){
                Player source=Bukkit.getPlayerExact(identity);
                if(source!=null && source.isOnline() && identity.equalsIgnoreCase(source.getName()))
                    current=Snapshot.capture(source);
                else if(first) current=Snapshot.read(file(identity));
            }
            if(current==null) return;
            var display=current.display(event.work==null?null:event.work.tool());
            if(newViewer || !display.equals(shown)){
                display.apply(avatar);
                shown=display;
            }
        } catch(Exception e){
            failed=true;
            plugin.getLogger().warning("Skipping equipment for "+event.name+" this encounter: "+e);
        }
    }
}
