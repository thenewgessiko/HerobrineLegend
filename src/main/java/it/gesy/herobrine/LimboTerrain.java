package it.gesy.herobrine;

import java.io.IOException;
import java.nio.file.*;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** All disk operations run on the single Limbo worker, including private copies.
 * Only startup and confirmed save-all commands may read the live regions. */
final class LimboTerrain {
    private final Path root;
    private Path current;
    LimboTerrain(Path root){this.root=root;}

    boolean available(){return current!=null;}
    private void restore(){
        Path pointer=root.resolve("current");
        if(current!=null || !Files.isRegularFile(pointer,LinkOption.NOFOLLOW_LINKS))return;
        try{
            String token=UUID.fromString(Files.readString(pointer)).toString();
            Path old=root.resolve(token);
            RegionCopy.validate(old,token);
            RegionCopy.list(old);
            current=old;
        }catch(IOException|IllegalArgumentException ignored){}
    }
    private void remove(Path dir)throws IOException{
        String token=UUID.fromString(dir.getFileName().toString()).toString();
        RegionCopy.clear(dir,token);
        Files.delete(dir.resolve(RegionCopy.OWNER));
        Files.delete(dir);
    }
    void capture(Path world,BooleanSupplier cancelled)throws IOException{
        Files.createDirectories(root);
        if(Files.isSymbolicLink(root))throw new IOException("Linked Limbo cache directory");
        restore();
        Path src=RegionCopy.source(world);
        String token=UUID.randomUUID().toString();
        Path staged=Files.createDirectory(root.resolve(token));
        Files.writeString(staged.resolve(RegionCopy.OWNER),token,StandardOpenOption.CREATE_NEW);
        Path pointer=root.resolve(token+".tmp");
        try{
            RegionCopy.copy(src,staged,token,cancelled);
            if(cancelled.getAsBoolean())throw new IOException("Limbo capture cancelled");
            Files.writeString(pointer,token,StandardOpenOption.CREATE_NEW);
            Files.move(pointer,root.resolve("current"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }catch(IOException|RuntimeException ex){
            try{Files.deleteIfExists(pointer);}catch(IOException cleanup){ex.addSuppressed(cleanup);}
            try{remove(staged);}catch(IOException cleanup){ex.addSuppressed(cleanup);}
            throw ex;
        }
        current=staged;
        // Reclaim only marked, private generations after a successful replacement.
        try(var dirs=Files.newDirectoryStream(root)){
            for(Path path:dirs)if(!path.equals(current) && Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS)){
                try{remove(path);}catch(IOException|IllegalArgumentException ignored){}
            }
        }catch(IOException ignored){}
    }
    RegionCopy.Result cloneInto(Path dest,String token,BooleanSupplier cancel)throws IOException{
        if(current==null)throw new IOException("No saved Limbo terrain. Run save-all.");
        RegionCopy.validate(current,current.getFileName().toString());
        return RegionCopy.copy(current,dest,token,cancel);
    }
    static boolean command(String text){
        return text!=null && text.strip().matches("/?(?:minecraft:)?save-all(?: +flush)?");
    }
}
