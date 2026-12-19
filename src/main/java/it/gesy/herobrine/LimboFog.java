package it.gesy.herobrine;

import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.block.Biome;
import java.util.logging.Logger;

/** Keep the Overworld section layout, including basements below Y=0. */
final class LimboFog {
    interface Cell { void set(int x,int y,int z); }

    static void cells(int cx,int cz,int low,int high,Cell sink){
        // One sample per 4x4x4 biome cell, before the chunk goes to the client.
        for(int x=0;x<16;x+=4)for(int z=0;z<16;z+=4)
            for(int y=low;y<high;y+=4)sink.set((cx<<4)+x,y,(cz<<4)+z);
    }

    static void paint(World world,Chunk chunk){
        cells(chunk.getX(),chunk.getZ(),world.getMinHeight(),world.getMaxHeight(),
              (x,y,z)->world.setBiome(x,y,z,Biome.NETHER_WASTES));
    }

    static void limitView(World world,Logger logger){
        // The per-world setter is optional on Spigot. Never change server-wide settings.
        try{
            int current=world.getViewDistance();
            if(current>6)world.getClass().getMethod("setViewDistance",int.class).invoke(world,6);
        }catch(ReflectiveOperationException | RuntimeException | LinkageError ex){
            logger.warning("Limbo uses Nether biome tint with default view distance: "+ex);
        }
    }
}
