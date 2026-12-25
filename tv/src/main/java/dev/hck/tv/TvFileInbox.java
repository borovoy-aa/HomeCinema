package dev.hck.tv;

import dev.hck.diag.TvFileFormat;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.function.*;

/** One app-private TV receipt; only commit after exact length and peer digest agreement. */
final class TvFileInbox {
    interface Confirm {boolean digest(String sha)throws Exception;}
    static final class NoSpace extends IOException {}
    static final class Busy extends IOException {}
    private final File dir,part;
    private final LongSupplier free;
    private boolean receiving,broken;
    TvFileInbox(File directory){this(directory,directory::getUsableSpace);}
    TvFileInbox(File directory,LongSupplier free){
        this.dir=directory;this.free=free;part=new File(dir,".receiving");
        try{
            Files.createDirectories(dir.toPath());
            if(!Files.isDirectory(dir.toPath(),LinkOption.NOFOLLOW_LINKS))throw new IOException();
            Files.deleteIfExists(part.toPath());
            File[] files=dir.listFiles();
            if(files==null||files.length>1||files.length==1&&!valid(files[0]))throw new IOException();
        }catch(IOException|RuntimeException bad){broken=true;}
    }
    private boolean valid(File f){return TvFileFormat.mime(f.getName())!=null&&TvFileFormat.size(f.length())&&Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS);}
    synchronized File receipt(){
        if(broken||receiving)return null;
        File[] entries=dir.listFiles();
        return entries!=null&&entries.length==1&&valid(entries[0])?entries[0]:null;
    }
    synchronized boolean available(){return !broken;}
    synchronized boolean delete(){
        File f=receipt();if(f==null)return false;try{Files.delete(f.toPath());return true;}catch(IOException|RuntimeException e){return false;}
    }
    synchronized long capacity(){return broken||receiving||receipt()!=null?0:TvFileFormat.capacity(free.getAsLong());}
    File receive(String name,long size,InputStream input,Confirm confirm,BooleanSupplier alive,LongConsumer progress)throws Exception{
        if(TvFileFormat.mime(name)==null||!TvFileFormat.size(size)||input==null||confirm==null||alive==null||progress==null)throw new IOException();
        synchronized(this){
            if(broken||receiving||receipt()!=null)throw new Busy();
            if(size>capacity())throw new NoSpace();receiving=true;
        }
        boolean created=false,committed=false;
        try{
            check(alive);Files.createFile(part.toPath());created=true;
            MessageDigest hash=TvFileFormat.sha256();
            byte[] block=new byte[TvFileFormat.BLOCK];int prefix=0;
            while(prefix<16){check(alive);int n=input.read(block,prefix,16-prefix);if(n<=0)throw new EOFException();prefix+=n;}
            if(!TvFileFormat.header(name,block))throw new IOException("Invalid file header");
            long total=0,sinceSpace=0;
            try(FileOutputStream out=new FileOutputStream(part)){
                check(alive);out.write(block,0,prefix);hash.update(block,0,prefix);total=prefix;progress.accept(total);
                while(total<size){
                    check(alive);int n=input.read(block,0,(int)Math.min(block.length,size-total));
                    if(n<=0)throw new EOFException();check(alive);
                    out.write(block,0,n);hash.update(block,0,n);total+=n;sinceSpace+=n;
                    if(sinceSpace>=1048576){if(free.getAsLong()<TvFileFormat.RESERVE)throw new NoSpace();sinceSpace=0;progress.accept(total);}
                }
                if(free.getAsLong()<TvFileFormat.RESERVE)throw new NoSpace();
                out.getFD().sync();
            }
            check(alive);
            // TLS transport authenticates bytes; the second exchange also catches
            // truncated/corrupt data and prevents committing a revoked offer.
            if(!confirm.digest(TvFileFormat.hex(hash.digest())))throw new IOException("TV file not confirmed");
            synchronized(this){
                check(alive);
                if(free.getAsLong()<TvFileFormat.RESERVE)throw new NoSpace();
                File dst=new File(dir,name);
                if(Files.exists(dst.toPath(),LinkOption.NOFOLLOW_LINKS))throw new Busy();
                Files.move(part.toPath(),dst.toPath());committed=true;progress.accept(size);return dst;
            }
        }finally{
            synchronized(this){
                if(created&&!committed)try{Files.deleteIfExists(part.toPath());}catch(IOException e){broken=true;}
                receiving=false;
            }
        }
    }
    private static void check(BooleanSupplier allowed)throws IOException{
        if(!allowed.getAsBoolean()||Thread.currentThread().isInterrupted())throw new InterruptedIOException("Cancelled");
    }
}
