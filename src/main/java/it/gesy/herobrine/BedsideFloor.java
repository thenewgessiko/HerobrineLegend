package it.gesy.herobrine;

import org.bukkit.Location;
import org.bukkit.FluidCollisionMode;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Bed;
import org.bukkit.util.Vector;

/** Choose a flat, unobstructed footprint at bed level, including partial-height floors. */
final class BedsideFloor {
    private static final double[][] SAMPLES={{0,0},{-.29,-.29},{-.29,.29},{.29,-.29},{.29,.29}};
    private static final int[][] PLACES={{2,0},{2,1},{2,-1},{1,1},{1,-1},{0,1},{0,-1},
            {3,0},{3,1},{3,-1},{2,2},{2,-2},{1,2},{1,-2},{0,2},{0,-2}};
    private static final int[][] FRONT={{3,0},{2,0},{4,0},{5,0},{3,1},{3,-1},{4,1},{4,-1},{2,1},{2,-1}};
    interface Probe { double height(double x,double z,double level); }

    static Location surface(Location center,Probe probe){
        double y=Double.NaN;
        for(var offset:SAMPLES){
            double h=probe.height(center.getX()+offset[0],center.getZ()+offset[1],center.getY());
            if(!Double.isFinite(h) || h<center.getY()-1.001 || h>center.getY()+.501)return null;
            if(Double.isNaN(y))y=h;
            else if(Math.abs(h-y)>.001)return null;
        }
        var result=center.clone();
        result.setY(y);
        return result;
    }
    static Location choose(Location head,int dx,int dz,Probe probe,java.util.function.Predicate<Location> visible){
        return choose(head,dx,dz,probe,visible,false);
    }
    static Location choose(Location head,int dx,int dz,Probe probe,java.util.function.Predicate<Location> visible,boolean front){
        for(var place:front?FRONT:PLACES){
            var center=head.clone().add(place[0]*dx-place[1]*dz,0,place[0]*dz+place[1]*dx);
            var feet=surface(center,probe);
            if(feet!=null && visible.test(feet))return feet;
        }
        return null;
    }
    private static Probe floor(Location head){
        var world=head.getWorld();
        return (x,z,level)->{
            Location start=new Location(world,x,level+.55,z);
            if(!world.isChunkLoaded(start.getBlockX()>>4,start.getBlockZ()>>4))return Double.NaN;
            var hit=world.rayTraceBlocks(start,new Vector(0,-1,0),1.56,FluidCollisionMode.NEVER,true);
            if(hit==null || hit.getHitBlockFace()!=BlockFace.UP || hit.getHitBlock()==null
                    || hit.getHitBlock().getBlockData() instanceof Bed)return Double.NaN;
            double y=hit.getHitPosition().getY();
            Location feet=new Location(world,x,y+.002,z);
            if(feet.getBlock().isLiquid() || feet.clone().add(0,1,0).getBlock().isLiquid())return Double.NaN;
            return world.rayTraceBlocks(feet,new Vector(0,1,0),1.80,FluidCollisionMode.NEVER,true)==null?y:Double.NaN;
        };
    }
    static Location find(Location head,Location eye,boolean front){
        if(!(head.getBlock().getBlockData() instanceof Bed data))return null;
        var foot=data.getFacing().getOppositeFace();
        return choose(head,foot.getModX(),foot.getModZ(),floor(head),at->{
            if(Math.hypot(eye.getX()-at.getX(),eye.getZ()-at.getZ())<.85)return false;
            Vector ray=at.clone().add(0,1.58,0).toVector().subtract(eye.toVector());
            double length=ray.length();
            return head.getWorld().rayTraceBlocks(eye,ray.normalize(),length,FluidCollisionMode.NEVER,true)==null;
        },front);
    }
    static boolean supported(Location head,Location at){
        var center=at.clone();
        center.setY(head.getY());
        var floor=surface(center,floor(head));
        return floor!=null && Math.abs(floor.getY()-at.getY())<.001;
    }
}
