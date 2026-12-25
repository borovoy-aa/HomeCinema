package dev.hck.homecinema;

import java.io.*;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** A phone-authorized, single-file receive window. No permanent listener, queue, or scan. */
final class NodeDrop {
    static final int MAX_BYTES=64*1024*1024;
    static final long RESERVE_BYTES=128L*1024*1024;
    static final long WINDOW_NS=TimeUnit.MINUTES.toNanos(2);
    private static final byte[] PNG={(byte)137,80,78,71,13,10,26,10};
    private static final ScheduledThreadPoolExecutor DEADLINES=new ScheduledThreadPoolExecutor(1,r->{
        Thread t=new Thread(r,"node01-drop-deadline");t.setDaemon(true);return t;
    });
    static {DEADLINES.setRemoveOnCancelPolicy(true);DEADLINES.setKeepAliveTime(1,TimeUnit.SECONDS);DEADLINES.allowCoreThreadTimeOut(true);}
    enum Outcome { OK, REJECTED, BAD_FILE, NO_SPACE, BUSY, FAILED }
    private static final class Transfer {
        final long deadline;final Runnable abort;
        boolean cancelled;
        Transfer(long d,Runnable a){deadline=d;abort=a;}
    }
    private final File directory,part;
    private final LongSupplier mono,free;
    private final SecureRandom random=new SecureRandom();
    private boolean broken;
    private File received;
    private byte[] codeHash;
    private long deadline;
    private int attempts;
    private Transfer active;

    NodeDrop(File dir){this(dir,System::nanoTime,dir::getUsableSpace);}
    NodeDrop(File dir,LongSupplier mono,LongSupplier free){
        directory=dir;part=new File(dir,".incoming");this.mono=mono;this.free=free;
        try{
            Files.createDirectories(dir.toPath());
            if(!Files.isDirectory(dir.toPath(),LinkOption.NOFOLLOW_LINKS))throw new IOException();
            // The only possible incomplete file is ours; it is not a receipt.
            Files.deleteIfExists(part.toPath());
            File[] entries=dir.listFiles();
            if(entries==null||entries.length>1)throw new IOException();
            if(entries.length==1){
                File f=entries[0];
                if(!validName(f.getName())||!Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS)||f.length()<=0||f.length()>MAX_BYTES)
                    throw new IOException();
                received=f;
            }
        }catch(IOException|RuntimeException failure){broken=true;}
    }
    synchronized String issue(){
        expire();
        if(broken||received!=null||active!=null||free.getAsLong()<RESERVE_BYTES+1)return null;
        String code=String.format(Locale.ROOT,"%08d",random.nextInt(100000000));
        codeHash=hash(code);deadline=mono.getAsLong()+WINDOW_NS;attempts=0;
        return code;
    }
    void cancel(){
        Runnable abort=null;
        synchronized(this){clear();if(active!=null){active.cancelled=true;abort=active.abort;}}
        if(abort!=null)abort.run();
    }
    synchronized Map<String,Object> info(){
        expire();
        Map<String,Object> map=new HashMap<>();
        map.put("dropState",broken?"unavailable":active!=null?"receiving":received!=null?"received":codeHash!=null?"waiting":"idle");
        if(received!=null){map.put("dropName",received.getName());map.put("dropBytes",received.length());}
        return map;
    }
    synchronized File receipt(){return received!=null&&Files.isRegularFile(received.toPath(),LinkOption.NOFOLLOW_LINKS)?received:null;}
    synchronized boolean deleteReceipt(){
        if(active!=null||received==null)return false;
        try{Files.delete(received.toPath());received=null;return true;}catch(IOException|RuntimeException failure){return false;}
    }
    private synchronized Transfer claim(String code,Runnable abort,BooleanSupplier allowed){
        expire();
        if(broken||received!=null||active!=null||codeHash==null||abort==null||!allowed.getAsBoolean())return null;
        if(code==null||!code.matches("[0-9]{8}")||!MessageDigest.isEqual(codeHash,hash(code))){
            if(++attempts>=5)clear();
            return null;
        }
        // A correct code is irrevocably consumed, even if later disk/format checks fail.
        long until=deadline;clear();
        return active=new Transfer(until,abort);
    }
    Outcome receive(String code,String encodedName,long count,InputStream input,Runnable abort,BooleanSupplier allowed){
        String name=decodeName(encodedName);
        if(name==null||count<16||count>MAX_BYTES||input==null)return Outcome.BAD_FILE;
        Transfer transfer=claim(code,abort,allowed);
        if(transfer==null)return Outcome.REJECTED;
        ScheduledFuture<?> timer=null;
        boolean created=false,committed=false;
        try{
            check(transfer,allowed);
            if(free.getAsLong()<RESERVE_BYTES+count)return Outcome.NO_SPACE;
            timer=DEADLINES.schedule(()->timeout(transfer),Math.max(1,transfer.deadline-mono.getAsLong()),TimeUnit.NANOSECONDS);
            Files.createFile(part.toPath());created=true;
            try(FileOutputStream out=new FileOutputStream(part)){
                byte[] block=new byte[32768];
                int prefix=0;
                while(prefix<16){check(transfer,allowed);int n=input.read(block,prefix,16-prefix);if(n<=0)throw new EOFException();prefix+=n;}
                if(!header(name,block))return Outcome.BAD_FILE;
                out.write(block,0,prefix);
                long remaining=count-prefix, sinceSpaceCheck=0;
                while(remaining>0){
                    check(transfer,allowed);
                    int n=input.read(block,0,(int)Math.min(block.length,remaining));
                    if(n<=0)throw new EOFException();
                    check(transfer,allowed);
                    out.write(block,0,n);remaining-=n;sinceSpaceCheck+=n;
                    if(sinceSpaceCheck>=1024*1024){if(free.getAsLong()<RESERVE_BYTES)return Outcome.NO_SPACE;sinceSpaceCheck=0;}
                }
                out.getFD().sync();
            }
            synchronized(this){
                check(transfer,allowed);
                if(free.getAsLong()<RESERVE_BYTES)return Outcome.NO_SPACE;
                File dst=new File(directory,name);
                if(received!=null||Files.exists(dst.toPath(),LinkOption.NOFOLLOW_LINKS))return Outcome.BUSY;
                Files.move(part.toPath(),dst.toPath());
                received=dst;committed=true;
            }
            return Outcome.OK;
        }catch(IOException|RuntimeException failed){return Outcome.FAILED;}
        finally{
            if(timer!=null)timer.cancel(false);
            synchronized(this){
                if(created&&!committed){try{Files.deleteIfExists(part.toPath());}catch(IOException|RuntimeException failure){broken=true;}}
                if(active==transfer)active=null;
            }
        }
    }
    private void timeout(Transfer expected){
        Runnable abort=null;
        synchronized(this){if(active==expected){active.cancelled=true;abort=active.abort;}}
        if(abort!=null)abort.run();
    }
    private synchronized void check(Transfer expected,BooleanSupplier allowed)throws IOException{
        if(active!=expected||expected.cancelled||expected.deadline-mono.getAsLong()<=0||!allowed.getAsBoolean()||Thread.currentThread().isInterrupted())
            throw new InterruptedIOException("Receive closed");
    }
    private void clear(){codeHash=null;deadline=0;attempts=0;}
    private void expire(){if(codeHash!=null&&deadline-mono.getAsLong()<=0)clear();}
    private static byte[] hash(String code){
        try{return MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.US_ASCII));}
        catch(Exception impossible){throw new IllegalStateException(impossible);}
    }
    static String decodeName(String encoded){
        if(encoded==null||encoded.length()>900)return null;
        try{String name=URLDecoder.decode(encoded,"UTF-8");return validName(name)?name:null;}catch(Exception failure){return null;}
    }
    static boolean validName(String name){
        if(name==null||name.length()<3||name.length()>100||name.getBytes(StandardCharsets.UTF_8).length>150
                ||name.startsWith(".")||name.startsWith(" ")||name.endsWith(".")||name.endsWith(" "))return false;
        for(int i=0;i<name.length();i++){
            char c=name.charAt(i);
            if(!Character.isLetterOrDigit(c)&&" ._()-".indexOf(c)<0)return false;
        }
        return mime(name)!=null;
    }
    static String mime(String name){
        int dot=name.lastIndexOf('.');if(dot<1)return null;
        switch(name.substring(dot+1).toLowerCase(Locale.ROOT)){
            case "png":return "image/png";case "jpg":case "jpeg":return "image/jpeg";
            case "pdf":return "application/pdf";case "mp4":return "video/mp4";
            case "mov":return "video/quicktime";case "mkv":return "video/x-matroska";case "webm":return "video/webm";
            default:return null;
        }
    }
    private static boolean header(String name,byte[] bytes){
        switch(mime(name)){
            case "image/png":return Arrays.equals(PNG,Arrays.copyOf(bytes,8));
            case "image/jpeg":return (bytes[0]&255)==255&&(bytes[1]&255)==216&&(bytes[2]&255)==255;
            case "application/pdf":return bytes[0]=='%'&&bytes[1]=='P'&&bytes[2]=='D'&&bytes[3]=='F'&&bytes[4]=='-';
            case "video/mp4":case "video/quicktime":return bytes[4]=='f'&&bytes[5]=='t'&&bytes[6]=='y'&&bytes[7]=='p';
            case "video/webm":case "video/x-matroska":return bytes[0]==0x1a&&bytes[1]==0x45&&(bytes[2]&255)==0xdf&&(bytes[3]&255)==0xa3;
            default:return false;
        }
    }
}
