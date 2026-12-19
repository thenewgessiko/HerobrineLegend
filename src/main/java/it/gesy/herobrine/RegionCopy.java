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
    record Result(int files,long bytes){}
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
        for(Path f:files){
            Path to=dest.resolve(f.getFileName());
            for(int attempt=0;;attempt++){
                if(abort.getAsBoolean())throw new InterruptedIOException("Snapshot cancelled");
                var before=Files.readAttributes(f,BasicFileAttributes.class,NOFOLLOW_LINKS);
                if(f.toString().endsWith(".mca") && before.size()!=0 && before.size()<8192)
                    throw new IOException("Invalid region header "+f);
                try(var in=Files.newInputStream(f,NOFOLLOW_LINKS);
                    var out=Files.newOutputStream(part,StandardOpenOption.CREATE_NEW)){
                    for(int n;(n=in.read(buffer))!=-1;){
                        if(abort.getAsBoolean())throw new InterruptedIOException("Snapshot cancelled");
                        out.write(buffer,0,n);
                    }
                }
                var after=Files.readAttributes(f,BasicFileAttributes.class,NOFOLLOW_LINKS);
                if(before.lastModifiedTime().equals(after.lastModifiedTime()) && before.size()==after.size()
                        && after.size()==Files.size(part) && Objects.equals(before.fileKey(),after.fileKey())){
                    Files.move(part,to);
                    break;
                }
                Files.delete(part);
                if(attempt>=3)throw new IOException("Region kept changing: "+f.getFileName());
            }
        }
        return new Result(files.size(),total);
    }
}
