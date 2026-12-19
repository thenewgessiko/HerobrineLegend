package it.gesy.herobrine;

import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Bed;
import java.util.function.Predicate;

/** Only the two bed halves and nearby floor tiles are candidates. Never scan upwards. */
final class BedLanding {
    static boolean reached(Location wanted,Location actual){
        return wanted.getWorld()==actual.getWorld()
                && Math.abs(actual.getY()-wanted.getY())<.12
                && Math.abs(actual.getX()-wanted.getX())<.3
                && Math.abs(actual.getZ()-wanted.getZ())<.3;
    }
    static Location choose(Location head,int dx,int dz,double top,Predicate<Location> valid){
        if(top>0 && top<=1){
            for(int half=0;half<2;half++){
                Location at=head.clone().add(dx*half,top,dz*half);
                if(valid.test(at))return at;
            }
        }
        for(int r=0;r<=2;r++)for(int half=0;half<2;half++)
            for(int x=-r;x<=r;x++)for(int z=-r;z<=r;z++){
                if(Math.max(Math.abs(x),Math.abs(z))!=r)continue;
                Location at=head.clone().add(dx*half+x,0,dz*half+z);
                if(valid.test(at))return at;
            }
        return null;
    }
    private static boolean hazard(Block b){
        return b.isLiquid() || switch(b.getType().name()){
            case "FIRE","SOUL_FIRE","LAVA","MAGMA_BLOCK","CACTUS","CAMPFIRE","SOUL_CAMPFIRE",
                "POWDER_SNOW","SWEET_BERRY_BUSH","WITHER_ROSE","NETHER_PORTAL","END_PORTAL","END_GATEWAY" -> true;
            default -> false;
        };
    }
    static Location resolve(Location head){
        var w=head.getWorld();
        Block b=head.getBlock();
        Bed bed=b.getBlockData() instanceof Bed data?data:null;
        int dx=bed==null?0:-bed.getFacing().getModX();
        int dz=bed==null?0:-bed.getFacing().getModZ();
        double top=bed==null?0:b.getBoundingBox().getMaxY()-b.getY();
        return choose(head,dx,dz,top,at->{
            if(!w.getWorldBorder().isInside(at) || at.getY()+1.81>w.getMaxHeight())return false;
            Block support=at.clone().subtract(0,.01,0).getBlock();
            if(hazard(support) || Math.abs(support.getBoundingBox().getMaxY()-at.getY())>.005)return false;
            if(at.getY()>head.getY()){
                if(!(support.getBlockData() instanceof Bed))return false;
            }else if(!support.getType().isSolid())return false;
            for(int y=at.getBlockY();y<=Math.floor(at.getY()+1.80);y++){
                Block test=w.getBlockAt(at.getBlockX(),y,at.getBlockZ());
                if(test.equals(support))continue;
                if(!test.isPassable() || hazard(test))return false;
            }
            var eye=head.clone().add(0,1.1,0);
            var ray=at.toVector().setY(eye.getY()).subtract(eye.toVector());
            double len=ray.length();
            return len<.01 || w.rayTraceBlocks(eye,ray.normalize(),len,org.bukkit.FluidCollisionMode.NEVER,true)==null;
        });
    }
}
