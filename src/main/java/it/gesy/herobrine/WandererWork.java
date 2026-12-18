package it.gesy.herobrine;

import org.bukkit.Location;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.Material;
import org.bukkit.FluidCollisionMode;

/** A visible block within reach of the avatar. Never change server blocks. */
record WandererWork(Block block, Material material, Tool tool, Location aim) {
    enum Tool {
        AXE, SHOVEL, PICKAXE, HOE, HAND;
        static Tool item(String name){
            if(name.endsWith("_PICKAXE")) return PICKAXE;
            if(name.endsWith("_AXE")) return AXE;
            if(name.endsWith("_SHOVEL")) return SHOVEL;
            if(name.endsWith("_HOE")) return HOE;
            return HAND;
        }
    }

    static Tool forBlock(Material type){
        if(Tag.MINEABLE_AXE.isTagged(type)) return Tool.AXE;
        if(Tag.MINEABLE_SHOVEL.isTagged(type)) return Tool.SHOVEL;
        if(Tag.MINEABLE_PICKAXE.isTagged(type)) return Tool.PICKAXE;
        if(Tag.MINEABLE_HOE.isTagged(type)) return Tool.HOE;
        return Tool.HAND;
    }

    static double rank(Tool tool,boolean ore,boolean raised,double range,double facing){
        double priority=ore?0:raised && tool==Tool.AXE?1:raised && tool==Tool.PICKAXE?2:3;
        return priority*10 + range + (1-facing)*.45;
    }

    static WandererWork find(Location feet){
        Location eye=feet.clone().add(0,1.62,0);
        var world=eye.getWorld();
        var facing=eye.getDirection().setY(0);
        double best=Double.POSITIVE_INFINITY;
        WandererWork chosen=null;
        for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++){
            int bx=feet.getBlockX()+x,bz=feet.getBlockZ()+z;
            if(!world.isChunkLoaded(bx>>4,bz>>4)) continue;
            for(int y=-1;y<=2;y++){
                int by=feet.getBlockY()+y;
                if(by<world.getMinHeight() || by>=world.getMaxHeight()) continue;
                Block block=world.getBlockAt(bx,by,bz);
                Material type=block.getType();
                if(type.isAir() || !type.isSolid() || type.getHardness()<0) continue;
                Tool tool=forBlock(type);
                if(tool==Tool.HAND) continue;
                Location center=block.getLocation().add(.5,.5,.5);
                var delta=center.toVector().subtract(eye.toVector());
                double range=delta.length();
                if(range<.05 || range>3.5) continue;
                delta.normalize();
                boolean ore=type.name().endsWith("_ORE") || type==Material.ANCIENT_DEBRIS;
                double score=rank(tool,ore,y>=0,range,delta.dot(facing));
                if(score>=best) continue;
                var hit=world.rayTraceBlocks(eye,delta,range+.05,FluidCollisionMode.NEVER,true);
                if(hit==null || !block.equals(hit.getHitBlock())) continue;
                best=score;
                chosen=new WandererWork(block,type,tool,hit.getHitPosition().toLocation(world));
            }
        }
        return chosen;
    }
    boolean valid(Location feet){
        if(block.getWorld()!=feet.getWorld() || block.getType()!=material) return false;
        Location eye=feet.clone().add(0,1.62,0);
        var ray=aim.toVector().subtract(eye.toVector());
        double length=ray.length();
        if(length<.01 || length>3.5) return false;
        var hit=eye.getWorld().rayTraceBlocks(eye,ray.normalize(),length+.05,FluidCollisionMode.NEVER,true);
        return hit!=null && block.equals(hit.getHitBlock());
    }
}
