package dev.hck.homecinema;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.*;

/** One claimed queue item, fixed buffer, digest, private temporary file,
 * atomic no-overwrite receipt. The caller owns socket timeout and abort. */
final class DropQueueWriter {
    enum Result { OK, CANCELLED, NO_SPACE, CONFLICT, BAD_FILE, FAILED }
    static Result write(DropQueuePlan plan,DropQueuePlan.Grant g,Path directory,InputStream input,
                        LongSupplier free,BooleanSupplier allowed){
        if(!plan.writing(g))return Result.CANCELLED;
        Path part=null;
        boolean committed=false;
        try{
            if(!Files.isDirectory(directory,LinkOption.NOFOLLOW_LINKS))return Result.FAILED;
            Path target=directory.resolve(g.entry.name);
            if(Files.exists(target,LinkOption.NOFOLLOW_LINKS))return Result.CONFLICT;
            if(g.entry.bytes>DropQueuePlan.capacity(free.getAsLong()))return Result.NO_SPACE;
            if(!allowed.getAsBoolean())return Result.CANCELLED;
            part=Files.createTempFile(directory,".queue-",".part");
            byte[] block=new byte[32768];
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            long remaining=g.entry.bytes,checkpoint=0;
            try(FileOutputStream out=new FileOutputStream(part.toFile())){
                int prefix=0;
                while(prefix<16){
                    if(!plan.writing(g)||!allowed.getAsBoolean())return Result.CANCELLED;
                    int n=input.read(block,prefix,16-prefix);if(n<1)return Result.BAD_FILE;prefix+=n;
                }
                if(!header(g.entry.mime,block))return Result.BAD_FILE;
                out.write(block,0,16);digest.update(block,0,16);remaining-=16;
                while(remaining>0){
                    if(!plan.writing(g)||!allowed.getAsBoolean())return Result.CANCELLED;
                    int n=input.read(block,0,(int)Math.min(block.length,remaining));
                    if(n<1)return Result.BAD_FILE;
                    if(!plan.writing(g)||!allowed.getAsBoolean())return Result.CANCELLED;
                    out.write(block,0,n);digest.update(block,0,n);remaining-=n;checkpoint+=n;
                    if(checkpoint>=1024*1024){if(free.getAsLong()<DropQueuePlan.RESERVE)return Result.NO_SPACE;checkpoint=0;}
                }
                out.getFD().sync();
            }
            if(Files.size(part)!=g.entry.bytes||!MessageDigest.isEqual(digest.digest(),hex(g.sha256)))return Result.BAD_FILE;
            if(free.getAsLong()<DropQueuePlan.RESERVE)return Result.NO_SPACE;
            final Path staged=part;
            committed=plan.commit(g,()->{
                if(!allowed.getAsBoolean()||free.getAsLong()<DropQueuePlan.RESERVE)return false;
                try{
                    // Same private filesystem: atomic appearance of a new name,
                    // never replace an existing receipt (including symlinks).
                    Files.createLink(target,staged);return true;
                }catch(IOException|UnsupportedOperationException failure){return false;}
            });
            if(committed)return Result.OK;
            if(Files.exists(target,LinkOption.NOFOLLOW_LINKS))return Result.CONFLICT;
            return plan.writing(g)&&allowed.getAsBoolean()?Result.FAILED:Result.CANCELLED;
        }catch(IOException|GeneralSecurityException|RuntimeException failed){return Result.FAILED;}
        finally{
            if(part!=null)try{Files.deleteIfExists(part);}catch(IOException ignored){
                // Do not present an incomplete file as a receipt; the owner
                // excludes .queue-* entries and handles cleanup on startup.
            }
            if(!committed)plan.failed(g);
        }
    }
    private static byte[] hex(String value){
        byte[] bytes=new byte[32];for(int i=0;i<32;i++)bytes[i]=(byte)Integer.parseInt(value.substring(i*2,i*2+2),16);return bytes;
    }
    // Same recognized container headers as the existing one-file inbox.
    private static boolean header(String mime,byte[] b){
        switch(mime){
            case "image/png": return Arrays.equals(Arrays.copyOf(b,8),new byte[]{(byte)137,80,78,71,13,10,26,10});
            case "image/jpeg": return (b[0]&255)==255&&(b[1]&255)==216&&(b[2]&255)==255;
            case "application/pdf": return b[0]=='%'&&b[1]=='P'&&b[2]=='D'&&b[3]=='F'&&b[4]=='-';
            case "video/mp4":case "video/quicktime":return b[4]=='f'&&b[5]=='t'&&b[6]=='y'&&b[7]=='p';
            case "video/webm":case "video/x-matroska":return b[0]==0x1a&&b[1]==0x45&&(b[2]&255)==0xdf&&(b[3]&255)==0xa3;
            default:return false;
        }
    }
}
