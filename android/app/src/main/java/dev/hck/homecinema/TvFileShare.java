package dev.hck.homecinema;

import dev.hck.diag.TvFileFormat;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/** An explicit single-receipt offer, scoped to one already paired TV and current gateway.
 * No new listener, cache of media, background worker or external storage access. */
final class TvFileShare {
    private static final long OFFER_NS=TimeUnit.MINUTES.toNanos(5), CONFIRM_NS=TimeUnit.MINUTES.toNanos(2);
    private static final long IDLE_NS=TimeUnit.SECONDS.toNanos(20);
    private static final ScheduledThreadPoolExecutor WATCH=new ScheduledThreadPoolExecutor(1,r->{
        Thread t=new Thread(r,"node01-tv-file-deadline");t.setDaemon(true);return t;
    });
    static {WATCH.setRemoveOnCancelPolicy(true);WATCH.setKeepAliveTime(1,TimeUnit.SECONDS);WATCH.allowCoreThreadTimeOut(true);}
    static final class Offer {
        final String id,key,token,name,mime;
        final File file;final long size,expires;
        final BooleanSupplier allowed;
        Offer(String i,String k,String t,File f,long n,long e,BooleanSupplier a){
            id=i;key=k;token=t;file=f;size=n;expires=e;allowed=a;name=f.getName();mime=TvFileFormat.mime(name);
        }
        boolean same(String i,String k){return id.equals(i)&&TvFileFormat.equal(key,k);}
        boolean valid(){return allowed.getAsBoolean()&&file.length()==size&&Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS);}
    }
    static final class Open {
        final InputStream body;final long size;final String mime;
        Open(InputStream b,long n,String m){body=b;size=n;mime=m;}
    }
    private final LongSupplier mono;
    private final SecureRandom random=new SecureRandom();
    private Offer current;
    private Body active;
    private String receivedHash,state="idle";
    private long confirmUntil;
    TvFileShare(){this(System::nanoTime);}
    TvFileShare(LongSupplier mono){this.mono=mono;}
    synchronized boolean issue(String id,String key,File file,BooleanSupplier allowed){
        expire();
        if(current!=null||active!=null||id==null||!id.matches("[0-9a-f]{32}")||key==null||!key.matches("[0-9a-f]{64}")
            ||file==null||!allowed.getAsBoolean()||TvFileFormat.mime(file.getName())==null||!TvFileFormat.size(file.length())
            ||!Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS))return false;
        try(InputStream prefix=new FileInputStream(file)){
            byte[] b=new byte[16];int offset=0;while(offset<b.length){int n=prefix.read(b,offset,b.length-offset);if(n<=0)return false;offset+=n;}
            if(!TvFileFormat.header(file.getName(),b))return false;
        }catch(IOException e){return false;}
        byte[] nonce=new byte[32];random.nextBytes(nonce);
        current=new Offer(id,key,Base64.getUrlEncoder().withoutPadding().encodeToString(nonce),file,file.length(),mono.getAsLong()+OFFER_NS,allowed);
        state="offered";return true;
    }
    synchronized Map<String,Object> info(){
        expire();Map<String,Object> m=new LinkedHashMap<>();
        m.put("tvFileState",state);
        if(current!=null)m.put("tvFileTarget",current.id);
        return m;
    }
    synchronized Map<String,Object> offer(String id,String key){
        expire();Map<String,Object> result=new LinkedHashMap<>();
        if(current!=null&&"offered".equals(state)&&current.same(id,key)&&current.valid()){
            result.put("name",current.name);result.put("size",current.size);result.put("mime",current.mime);result.put("ticket",current.token);
        }
        return result;
    }
    synchronized Open open(String id,String key,String token,Runnable abort)throws IOException{
        expire();
        if(current==null||active!=null||!"offered".equals(state)||!current.same(id,key)||!TvFileFormat.token(token)
            ||!TvFileFormat.equal(current.token,token)||!current.valid()||abort==null)return null;
        // Consume the offer before a data source is opened. No replay on failure.
        state="sending";
        try{
            Body body=new Body(current,new FileInputStream(current.file),abort);
            active=body;body.schedule();return new Open(body,current.size,current.mime);
        }catch(IOException|RuntimeException e){current=null;state="failed";throw e;}
    }
    synchronized boolean verify(String id,String key,String token,String digest){
        expire();
        if(current==null||!"verifying".equals(state)||!current.same(id,key)||!TvFileFormat.equal(current.token,token)
            ||!TvFileFormat.digest(digest)||!current.valid())return false;
        boolean match=TvFileFormat.equal(receivedHash,digest);
        current=null;receivedHash=null;confirmUntil=0;state=match?"verified":"failed";
        return match;
    }
    void cancel(){
        Body body;
        synchronized(this){body=active;active=null;current=null;receivedHash=null;confirmUntil=0;state="idle";}
        if(body!=null)body.abort();
    }
    private void expire(){
        if(current!=null&&active==null&&(!current.valid()||"offered".equals(state)&&current.expires-mono.getAsLong()<=0
            ||"verifying".equals(state)&&confirmUntil-mono.getAsLong()<=0)){
            current=null;receivedHash=null;confirmUntil=0;state="expired";
        }
    }
    private final class Body extends InputStream {
        final Offer offer;final InputStream input;final Runnable socketAbort;
        final MessageDigest hash=TvFileFormat.sha256();
        final long until;
        volatile long last;
        long count;
        boolean closed;
        ScheduledFuture<?> timer;
        Body(Offer o,InputStream in,Runnable abort){
            offer=o;input=in;socketAbort=abort;last=mono.getAsLong();
            until=last+TimeUnit.MILLISECONDS.toNanos(NodeDrop.transferMillis(o.size));
        }
        void schedule(){timer=WATCH.schedule(this::watch,IDLE_NS,TimeUnit.NANOSECONDS);}
        void watch(){
            boolean stop;
            synchronized(TvFileShare.this){
                if(active!=this)return;
                long now=mono.getAsLong();
                stop=now-last>=IDLE_NS||until-now<=0||!offer.valid()||current!=offer&&!"verified".equals(state);
                if(stop){active=null;current=null;receivedHash=null;state="failed";}
                else schedule();
            }
            if(stop)abort();
        }
        void abort(){
            socketAbort.run();
            try{close();}catch(IOException ignored){}
        }
        @Override public int read()throws IOException{byte[] b=new byte[1];int n=read(b,0,1);return n<0?-1:b[0]&255;}
        @Override public int read(byte[] b,int off,int len)throws IOException{
            if(len==0)return 0;
            synchronized(TvFileShare.this){
                if(closed||active!=this||!offer.valid()||until-mono.getAsLong()<=0)throw new InterruptedIOException("TV file closed");
                if(count==offer.size)return -1;
            }
            int n=input.read(b,off,(int)Math.min(Math.min(len,TvFileFormat.BLOCK),offer.size-count));
            if(n<=0)throw new EOFException("TV file truncated");
            synchronized(TvFileShare.this){
                if(closed||active!=this||current!=offer||!offer.valid())throw new InterruptedIOException("TV file revoked");
                hash.update(b,off,n);count+=n;last=mono.getAsLong();
                if(count==offer.size){
                    receivedHash=TvFileFormat.hex(hash.digest());confirmUntil=last+CONFIRM_NS;state="verifying";
                }
            }
            return n;
        }
        @Override public void close()throws IOException{
            synchronized(TvFileShare.this){
                if(closed)return;closed=true;if(timer!=null)timer.cancel(false);
                if(active==this){
                    active=null;
                    if(count!=offer.size&&current==offer){current=null;receivedHash=null;state="failed";}
                }
            }
            input.close();
        }
    }
}
