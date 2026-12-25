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
    static final long MAX_BYTES=8L*1024*1024*1024;
    static final long RESERVE_BYTES=512L*1024*1024;
    static final long WINDOW_NS=TimeUnit.MINUTES.toNanos(2);
    static final long TICKET_NS=TimeUnit.SECONDS.toNanos(45);
    static final long MAX_TRANSFER_MS=TimeUnit.HOURS.toMillis(2);
    static final int IDLE_MS=20000;
    private static final long MIN_TRANSFER_MS=TimeUnit.MINUTES.toMillis(5);
    // Two minutes setup margin plus time for 0.5 MiB/s, bounded to two hours.
    static long transferMillis(long size){
        if(size<16||size>MAX_BYTES)return 0;
        return Math.min(MAX_TRANSFER_MS,Math.max(MIN_TRANSFER_MS,
            TimeUnit.MINUTES.toMillis(2)+((size+524287)/524288)*1000));
    }
    static long capacity(long available){
        return available<=RESERVE_BYTES?0:Math.min(MAX_BYTES,available-RESERVE_BYTES);
    }
    static long parseSize(String value){
        if(value==null||!value.matches("[0-9]{1,10}"))return -1;
        try{long size=Long.parseLong(value);return size>=16&&size<=MAX_BYTES?size:-1;}
        catch(NumberFormatException invalid){return -1;}
    }
    private static final byte[] PNG={(byte)137,80,78,71,13,10,26,10};
    private static final ScheduledThreadPoolExecutor DEADLINES=new ScheduledThreadPoolExecutor(1,r->{
        Thread t=new Thread(r,"node01-drop-deadline");t.setDaemon(true);return t;
    });
    static {DEADLINES.setRemoveOnCancelPolicy(true);DEADLINES.setKeepAliveTime(1,TimeUnit.SECONDS);DEADLINES.allowCoreThreadTimeOut(true);}
    enum Outcome { OK, REJECTED, BAD_FILE, LIMIT, NO_SPACE, BUSY, FAILED }
    static final class Consent {
        final String code;final long limit;
        Consent(String c,long l){code=c;limit=l;}
        Map<String,Object> values(){Map<String,Object> m=new HashMap<>();m.put("code",code);m.put("limit",limit);return m;}
    }
    static final class Prepared {
        final Outcome outcome;final String ticket;final long timeoutMs;
        Prepared(Outcome o,String t,long ms){outcome=o;ticket=t;timeoutMs=ms;}
        static Prepared denied(Outcome o){return new Prepared(o,"",0);}
    }
    private static final class Ticket {
        final byte[] hash;final String session,name;final long count,until;
        Ticket(byte[] h,String s,String n,long c,long u){hash=h;session=s;name=n;count=c;until=u;}
    }
    private static final class Transfer {
        final long deadline,count;final String name;final Runnable abort;
        volatile long written;boolean cancelled;
        Transfer(long d,long c,String n,Runnable a){deadline=d;count=c;name=n;abort=a;}
    }
    private final File directory,part;
    private final LongSupplier mono,free,activeBudgetMs;
    private final SecureRandom random=new SecureRandom();
    private boolean broken;
    private File received;
    private byte[] codeHash;
    private long deadline,limit;
    private int attempts;
    private Ticket pending;
    private Transfer active;

    NodeDrop(File dir){this(dir,System::nanoTime,dir::getUsableSpace);}
    NodeDrop(File dir,LongSupplier mono,LongSupplier free){this(dir,mono,free,()->0);}
    // Optional fixed short active budget is test-only; production computes by count.
    NodeDrop(File dir,LongSupplier mono,LongSupplier free,LongSupplier activeBudgetMs){
        directory=dir;part=new File(dir,".incoming");this.mono=mono;this.free=free;this.activeBudgetMs=activeBudgetMs;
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
    synchronized Consent issue(long requested){
        expire();
        long cap=Math.min(requested,capacity(free.getAsLong()));
        if(broken||received!=null||active!=null||pending!=null||requested<16||requested>MAX_BYTES||cap<16)return null;
        String code=String.format(Locale.ROOT,"%08d",random.nextInt(100000000));
        codeHash=hash(code);deadline=mono.getAsLong()+WINDOW_NS;attempts=0;limit=cap;
        return new Consent(code,cap);
    }
    void cancel(){
        Runnable abort=null;
        synchronized(this){clear();pending=null;if(active!=null){active.cancelled=true;abort=active.abort;}}
        if(abort!=null)abort.run();
    }
    synchronized Map<String,Object> info(){
        expire();
        Map<String,Object> map=new HashMap<>();
        map.put("dropState",broken?"unavailable":active!=null?"receiving":received!=null?"received":codeHash!=null||pending!=null?"waiting":"idle");
        map.put("dropCapacity",broken||received!=null||active!=null?0L:capacity(free.getAsLong()));
        if(codeHash!=null)map.put("dropLimit",limit);
        if(pending!=null)map.put("dropLimit",pending.count);
        if(active!=null){map.put("dropTotalBytes",active.count);map.put("dropProgressBytes",active.written);}
        if(received!=null){map.put("dropName",received.getName());map.put("dropBytes",received.length());}
        return map;
    }
    /** Browser gets only an available capacity / approved limit, never name, code or ticket. */
    synchronized Map<String,Object> browserInfo(){
        expire();
        long capacity=broken||received!=null||active!=null?0L:capacity(free.getAsLong());
        long approved=codeHash!=null?Math.min(limit,capacity):0L;
        Map<String,Object> m=new HashMap<>();m.put("dropCapacity",capacity);m.put("dropLimit",approved);return m;
    }
    synchronized boolean transferActive(){return active!=null;}
    synchronized File receipt(){return received!=null&&Files.isRegularFile(received.toPath(),LinkOption.NOFOLLOW_LINKS)?received:null;}
    synchronized boolean deleteReceipt(){
        if(active!=null||received==null)return false;
        try{Files.delete(received.toPath());received=null;return true;}catch(IOException|RuntimeException failure){return false;}
    }
    synchronized Prepared prepare(String code,String encodedName,long count,String session,BooleanSupplier allowed){
        String name=decodeName(encodedName);expire();
        if(name==null||count<16||count>MAX_BYTES)return Prepared.denied(Outcome.BAD_FILE);
        if(broken||received!=null||active!=null||pending!=null||codeHash==null||session==null||!allowed.getAsBoolean())
            return Prepared.denied(Outcome.REJECTED);
        if(code==null||!code.matches("[0-9]{8}")||!MessageDigest.isEqual(codeHash,hash(code))){
            if(++attempts>=5)clear();
            return Prepared.denied(Outcome.REJECTED);
        }
        // Capacity failures do not send a data body or consume consent; pick a smaller file.
        if(count>limit)return Prepared.denied(Outcome.LIMIT);
        if(count>capacity(free.getAsLong()))return Prepared.denied(Outcome.NO_SPACE);
        byte[] secret=new byte[32];random.nextBytes(secret);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        pending=new Ticket(hash(token),session,name,count,mono.getAsLong()+TICKET_NS);
        clear(); // matching code is consumed before any upload starts
        return new Prepared(Outcome.OK,token,transferMillis(count));
    }
    private synchronized Transfer claim(String token,String session,long count,Runnable abort,BooleanSupplier allowed){
        expire();
        Ticket ticket=pending;
        if(broken||received!=null||active!=null||ticket==null||abort==null||session==null||!allowed.getAsBoolean()
            ||token==null||!token.matches("[A-Za-z0-9_-]{43}")||!session.equals(ticket.session)
            ||count!=ticket.count||!MessageDigest.isEqual(ticket.hash,hash(token)))return null;
        pending=null;
        long budget=activeBudgetMs.getAsLong();
        if(budget<=0)budget=transferMillis(count);
        return active=new Transfer(mono.getAsLong()+TimeUnit.MILLISECONDS.toNanos(budget),count,ticket.name,abort);
    }
    Outcome receive(String token,String session,long count,InputStream input,Runnable abort,BooleanSupplier allowed){
        if(count<16||count>MAX_BYTES||input==null)return Outcome.BAD_FILE;
        Transfer transfer=claim(token,session,count,abort,allowed);
        if(transfer==null)return Outcome.REJECTED;
        String name=transfer.name;
        ScheduledFuture<?> timer=null;
        boolean created=false,committed=false;
        try{
            check(transfer,allowed);
            if(count>capacity(free.getAsLong()))return Outcome.NO_SPACE;
            timer=DEADLINES.schedule(()->timeout(transfer),Math.max(1,transfer.deadline-mono.getAsLong()),TimeUnit.NANOSECONDS);
            Files.createFile(part.toPath());created=true;
            try(FileOutputStream out=new FileOutputStream(part)){
                byte[] block=new byte[32768];
                int prefix=0;
                while(prefix<16){check(transfer,allowed);int n=input.read(block,prefix,16-prefix);if(n<=0)throw new EOFException();prefix+=n;}
                if(!header(name,block))return Outcome.BAD_FILE;
                out.write(block,0,prefix);transfer.written=prefix;
                long remaining=count-prefix, sinceSpaceCheck=0;
                while(remaining>0){
                    check(transfer,allowed);
                    int n=input.read(block,0,(int)Math.min(block.length,remaining));
                    if(n<=0)throw new EOFException();
                    check(transfer,allowed);
                    out.write(block,0,n);remaining-=n;sinceSpaceCheck+=n;transfer.written=count-remaining;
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
    private void clear(){codeHash=null;deadline=0;limit=0;attempts=0;}
    private void expire(){long now=mono.getAsLong();if(codeHash!=null&&deadline-now<=0)clear();if(pending!=null&&pending.until-now<=0)pending=null;}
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
