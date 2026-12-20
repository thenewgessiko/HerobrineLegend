package it.gesy.herobrine;

import com.google.gson.JsonParser;
import net.kyori.adventure.nbt.*;
import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.IOException;

/** Read-only, bounded player data lookup. No Bukkit entities or item APIs on this worker. */
final class OfflineGear {
    record Item(String id,boolean glint,int dye,String trim,String pattern) {}
    record Data(int selected,Map<Integer,Item> items,Path source) {}
    static UUID offlineId(String name){
        return UUID.nameUUIDFromBytes(("OfflinePlayer:"+name).getBytes(StandardCharsets.UTF_8));
    }
    static List<Path> directories(Path world){
        Path base=world.toAbsolutePath().normalize();
        if(base.endsWith("dimensions/minecraft/overworld")) base=base.getParent().getParent().getParent();
        return List.of(base.resolve("players/data"),base.resolve("playerdata"));
    }
    static Data find(Path world,Path cache,String name,boolean offline) throws IOException {
        ImpostorGear.key(name);
        Set<UUID> ids=new LinkedHashSet<>();
        if(offline) ids.add(offlineId(name));
        if(Files.isRegularFile(cache) && Files.size(cache)<16*1024*1024){
            try(var reader=Files.newBufferedReader(cache)){
                var entries=JsonParser.parseReader(reader).getAsJsonArray();
                for(var entry:entries){
                    if(!entry.isJsonObject()) continue;
                    var obj=entry.getAsJsonObject();
                    if(!obj.has("name") || !obj.has("uuid")) continue;
                    String actual=obj.get("name").getAsString();
                    if(!actual.equalsIgnoreCase(name)) continue;
                    if(offline) ids.add(offlineId(actual));
                    try{ids.add(UUID.fromString(obj.get("uuid").getAsString()));}
                    catch(IllegalArgumentException ignored){}
                }
            }catch(RuntimeException | IOException ignored){ /* still try exact offline UUID */ }
        }
        IOException error=null;
        for(UUID id:ids) for(Path dir:directories(world)){
            Path file=dir.resolve(id+".dat");
            if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) continue;
            try {
                if(Files.size(file)>16L*1024*1024) throw new IOException("Oversized save");
                var root=BinaryTagIO.reader(16L*1024*1024).read(file,BinaryTagIO.Compression.GZIP);
                String actual=root.getCompound("bukkit").getString("lastKnownName","");
                if(!actual.isBlank() && !actual.equalsIgnoreCase(name)) continue;
                return decode(root,file);
            } catch(IOException | RuntimeException bad) {
                error=new IOException("Cannot read "+file.getFileName()+": "+bad.getMessage(),bad);
            }
        }
        if(error!=null) throw error;
        return null;
    }

    private static String part(CompoundBinaryTag trim,String field){
        String key=trim.getString(field,"");
        return key.isEmpty()?trim.getCompound(field).getString("asset_name",""):key;
    }

    private static void put(Map<Integer,Item> slots,int slot,CompoundBinaryTag stack){
        String id=stack.getString("id","");
        if(id.isBlank() || id.equals("minecraft:air") || stack.getInt("count",1)<=0) return;
        var components=stack.getCompound("components");
        var old=stack.getCompound("tag");
        var trim=components.getCompound("minecraft:trim",old.getCompound("Trim"));
        boolean glint=components.getBoolean("minecraft:enchantment_glint_override",
                components.getCompound("minecraft:enchantments").size()>0 ||
                old.getList("Enchantments").size()>0);
        int color=components.getInt("minecraft:dyed_color",components.getCompound("minecraft:dyed_color")
                .getInt("rgb",old.getCompound("display").getInt("color",-1)));
        slots.put(slot,new Item(id,glint,color,part(trim,"material"),part(trim,"pattern")));
    }

    static Data decode(CompoundBinaryTag root,Path source) throws IOException {
        String field=root.get("Inventory")!=null?"Inventory":"inventory";
        if(!(root.get(field) instanceof ListBinaryTag) && !(root.get("equipment") instanceof CompoundBinaryTag))
            throw new IOException("No inventory or equipment");
        int held=root.getInt("SelectedItemSlot",root.getInt("selected_item_slot",0));
        if(held<0 || held>8) held=0;
        var slots=new HashMap<Integer,Item>();
        for(var value:root.getList(field)){
            if(!(value instanceof CompoundBinaryTag entry)) continue;
            int slot=entry.getInt("Slot",entry.getInt("slot",-999));
            if(slot==150) slot=-106;
            if(slot>=0 && slot<36 || slot>=100 && slot<=103 || slot==-106) put(slots,slot,entry);
        }
        var armor=root.getCompound("equipment");
        put(slots,100,armor.getCompound("feet"));
        put(slots,101,armor.getCompound("legs"));
        put(slots,102,armor.getCompound("chest"));
        put(slots,103,armor.getCompound("head"));
        put(slots,-106,armor.getCompound("offhand"));
        if(!slots.containsKey(held)) put(slots,held,armor.getCompound("mainhand"));
        return new Data(held,Map.copyOf(slots),source);
    }
}
