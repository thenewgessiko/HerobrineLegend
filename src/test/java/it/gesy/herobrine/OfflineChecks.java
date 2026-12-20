package it.gesy.herobrine;

import net.kyori.adventure.nbt.*;
import java.util.*;
import java.nio.file.*;

final class OfflineChecks {
    static void check(boolean value){ if(!value) throw new AssertionError(); }
    static CompoundBinaryTag stack(String id,int slot){
        return CompoundBinaryTag.builder().putString("id","minecraft:"+id).putByte("Slot",(byte)slot).build();
    }
    static void write(Path path,CompoundBinaryTag tag)throws Exception{
        Files.createDirectories(path.getParent());
        BinaryTagIO.writer().write(tag,path,BinaryTagIO.Compression.GZIP);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("hl-offline-");
        try{
            var cache=dir.resolve("usercache.json");
            var uuid=OfflineGear.offlineId("AleCafone");
            check(OfflineGear.offlineId("Notch").toString().equals("b50ad385-829d-3141-a216-7e7d7539ba7f"));
            Path modern=dir.resolve("players/data/"+uuid+".dat"), legacy=dir.resolve("playerdata/"+uuid+".dat");
            var inv=ListBinaryTag.builder(BinaryTagTypes.COMPOUND)
                .add(stack("diamond_axe",3)).add(stack("iron_pickaxe",35)).add(stack("stone_shovel",2))
                .add(stack("wooden_hoe",1)).add(stack("shield",-106)).add(stack("iron_helmet",103))
                .add(stack("iron_chestplate",102)).add(stack("iron_leggings",101)).add(stack("iron_boots",100)).build();
            var root=CompoundBinaryTag.builder().putInt("SelectedItemSlot",3).put("Inventory",inv).build();
            write(legacy,root);
            var data=OfflineGear.find(dir,cache,"AleCafone",true);
            check(data.source().equals(legacy) && data.items().size()==9 && data.selected()==3);
            check(data.items().get(-106).id().endsWith("shield") && data.items().get(103).id().endsWith("helmet"));
            var comp=CompoundBinaryTag.builder().putInt("minecraft:dyed_color",12345)
                .putBoolean("minecraft:enchantment_glint_override",true)
                .put("minecraft:trim",CompoundBinaryTag.builder().putString("material","minecraft:gold").putString("pattern","minecraft:eye").build()).build();
            var head=stack("leather_helmet",0).put("components",comp);
            var eq=CompoundBinaryTag.builder().put("head",head).put("offhand",stack("torch",0))
                .put("feet",stack("golden_boots",0)).put("legs",stack("chainmail_leggings",0))
                .put("chest",stack("elytra",0)).build();
            write(modern,root.put("equipment",eq));
            byte[] original=Files.readAllBytes(modern);
            var newData=OfflineGear.find(dir.resolve("dimensions/minecraft/overworld"),cache,"AleCafone",true);
            var slots=newData.items();
            check(newData.source().equals(modern) && slots.get(-106).id().endsWith("torch"));
            check(slots.get(103).glint() && slots.get(103).dye()==12345 && slots.get(103).pattern().equals("minecraft:eye"));
            check(slots.get(35).id().endsWith("iron_pickaxe") && slots.get(102).id().endsWith("elytra"));
            check(OfflineGear.find(dir,cache,"OtherPlayer",true)==null);
            check(OfflineGear.find(dir,cache,"AleCafone",false)==null);
            Files.writeString(cache,"[{\"name\":\"AleCafone\",\"uuid\":\""+uuid+"\"}]");
            check(OfflineGear.find(dir,cache,"alecafone",false).source().equals(modern));
            check(OfflineGear.find(dir,cache,"alecafone",true).source().equals(modern));
            check(Arrays.equals(original,Files.readAllBytes(modern)));
            Files.writeString(modern,"not gzip");
            check(OfflineGear.find(dir,cache,"AleCafone",true).source().equals(legacy));
            Files.delete(legacy);
            try { OfflineGear.find(dir,cache,"AleCafone",true); throw new AssertionError(); }
            catch(java.io.IOException expected){}
            write(modern,root.put("bukkit",CompoundBinaryTag.builder().putString("lastKnownName","SomeoneElse").build()));
            check(OfflineGear.find(dir,cache,"AleCafone",true)==null);
            System.out.println("PASS: GZIP NBT fixtures, both layouts, offline UUID, cached name case, selected slot, tools, armor, glint, dye, trim, offhand, wrong identity, damaged save, unchanged bytes");
        } finally{
            try(var paths=Files.walk(dir)){
                for(var path:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }
}
