package it.gesy.herobrine;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.regex.Pattern;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Physical Anvil snapshot. The source is always opened read-only. */
final class RegionCopy {
    static final Pattern FILE=Pattern.compile("(r\\.-?\\d+\\.-?\\d+\\.mca|c\\.-?\\d+\\.-?\\d+\\.mcc)");
    static final String OWNER=".herobrinelegend-snapshot";
    record Result(int files,long bytes,int retries){}
    private static void check(java.util.function.BooleanSupplier abort)throws InterruptedIOException{
        if(abort.getAsBoolean() || Thread.currentThread().isInterrupted())
            throw new InterruptedIOException("Snapshot cancelled");
    }
    private static void pause(int millis,java.util.function.BooleanSupplier abort)throws InterruptedIOException{
        // Only the asynchronous region worker waits. Check cancellation every 50 ms.
        for(int left=millis;left>0;left-=50){
            check(abort);
            try{Thread.sleep(Math.min(left,50));}
            catch(InterruptedException ex){
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("Snapshot interrupted");
            }
        }
    }
    private static BasicFileAttributes stat(Path file)throws IOException{
        var attr=Files.readAttributes(file,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!attr.isRegularFile())throw new IOException("Invalid region file "+file);
        return attr;
    }
    private static boolean same(BasicFileAttributes a,BasicFileAttributes b){
        return a.size()==b.size() && a.lastModifiedTime().equals(b.lastModifiedTime())
                && Objects.equals(a.fileKey(),b.fileKey());
    }
    static Path source(Path dir) throws IOException {
        for(Path candidate:List.of(dir.resolve("dimensions/minecraft/overworld/region"),dir.resolve("region")))
            if(Files.isDirectory(candidate,NOFOLLOW_LINKS))return candidate.toRealPath();
        throw new IOException("Overworld region folder unavailable at "+dir);
    }
    static void validate(Path dir,String token)throws IOException{
        Path mark=dir.resolve(OWNER);
        if(!Files.isDirectory(dir,NOFOLLOW_LINKS) || !Files.isRegularFile(mark,NOFOLLOW_LINKS)
                || !Files.readString(mark).equals(token))throw new IOException("Unowned Limbo region directory");
    }
    static void clear(Path dir,String token)throws IOException{
        validate(dir,token);
        try(var files=Files.newDirectoryStream(dir)){
            for(Path file:files){
                String name=file.getFileName().toString();
                if((FILE.matcher(name).matches() || name.equals(".copy-part")) && Files.isRegularFile(file,NOFOLLOW_LINKS))
                    Files.delete(file);
            }
        }
    }
    static List<Path> list(Path source)throws IOException{
        var out=new ArrayList<Path>();
        try(var files=Files.newDirectoryStream(source)){
            for(Path file:files)if(FILE.matcher(file.getFileName().toString()).matches()){
                if(!Files.isRegularFile(file,NOFOLLOW_LINKS))throw new IOException("Invalid region file "+file);
                out.add(file);
            }
        }
        if(out.stream().noneMatch(f->f.toString().endsWith(".mca")))throw new IOException("No generated Anvil regions");
        return out;
    }
    static Result copy(Path source,Path dest,String token,java.util.function.BooleanSupplier abort)throws IOException{
        validate(dest,token);
        if(Files.isSameFile(source,dest))throw new IOException("Refusing to overwrite source");
        var files=list(source);
        long total=0;
        for(var f:files)total=Math.addExact(total,Files.size(f));
        if(Files.getFileStore(dest).getUsableSpace()-total<512L*1024*1024)
            throw new IOException("Insufficient space for "+total+" bytes plus 512 MiB reserve");
        var part=dest.resolve(".copy-part");
        byte[] buffer=new byte[256*1024];
        var pending=new ArrayList<>(files);
        int retries=0;
        long written=0;
        // A busy file goes to the next pass. Successful files stay in the private staging world.
        for(int pass=0;!pending.isEmpty();pass++){
            var probes=new HashMap<Path,BasicFileAttributes>();
            if(pass>0){
                if(pass>12)throw new IOException("Regions still busy after 12 delayed retries: "+pending.size()
                        +" (first: "+pending.getFirst().getFileName()+")");
                pause(Math.min(4000,250<<Math.min(pass-1,4))-150,abort);
                for(Path f:pending){check(abort);probes.put(f,stat(f));}
                pause(150,abort);
            }
            for(var it=pending.iterator();it.hasNext();){
                check(abort);
                Path f=it.next();
                var before=stat(f);
                if(pass>0){
                    retries++;
                    if(!same(probes.get(f),before))continue;
                }
                if(f.toString().endsWith(".mca") && before.size()!=0 && before.size()<8192)continue;
                boolean ownPart=false;
                try{
                    try(var in=Files.newInputStream(f,NOFOLLOW_LINKS);
                        var out=Files.newOutputStream(part,StandardOpenOption.CREATE_NEW)){
                        ownPart=true;
                        long remaining=before.size();
                        while(remaining>0){
                            check(abort);
                            int n=in.read(buffer,0,(int)Math.min(buffer.length,remaining));
                            if(n<0)break;
                            out.write(buffer,0,n);
                            remaining-=n;
                        }
                    }
                    check(abort);
                    if(!same(before,stat(f)) || Files.size(part)!=before.size())continue;
                    Files.move(part,dest.resolve(f.getFileName()));
                    ownPart=false;
                    it.remove();
                    written=Math.addExact(written,before.size());
                }finally{
                    if(ownPart)Files.deleteIfExists(part);
                }
            }
        }
        check(abort);
        return new Result(files.size(),written,retries);
    }
}
