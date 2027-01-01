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
    @FunctionalInterface private interface OpenSource {InputStream open(BooleanSupplier alive)throws IOException;}
    /** A capability, not a user path. Legacy receipts and SAF use the same offer,
     * one-use ticket and verified receiver. The expensive SAF check is bounded. */
    private static final class Source {
        final String name,mime;final long size;final boolean personal;
        final BooleanSupplier valid,fresh;final OpenSource opener;
        Source(String name,long size,boolean personal,BooleanSupplier valid,BooleanSupplier fresh,OpenSource opener){
            this.name=name;this.mime=TvFileFormat.mime(name);this.size=size;this.personal=personal;
            this.valid=valid;this.fresh=fresh;this.opener=opener;
        }
        boolean valid(){try{return valid.getAsBoolean();}catch(RuntimeException revoked){return false;}}
        boolean fresh(){try{return valid()&&fresh.getAsBoolean();}catch(RuntimeException revoked){return false;}}
        InputStream checkedOpen(BooleanSupplier allowed)throws IOException{
            if(!allowed.getAsBoolean())throw new IOException("TV file unavailable");
            PushbackInputStream input=new PushbackInputStream(opener.open(allowed),16);
            try{
                byte[] prefix=new byte[16];int offset=0;
                while(offset<prefix.length){int n=input.read(prefix,offset,prefix.length-offset);if(n<=0)throw new EOFException();offset+=n;}
                if(!TvFileFormat.header(name,prefix)||!allowed.getAsBoolean())throw new IOException("TV file unavailable");
                input.unread(prefix);return input;
            }catch(IOException|RuntimeException denied){try{input.close();}catch(IOException ignored){}throw denied;}
        }
    }
    static final class Offer {
        final String id,key,token,name,mime;
        final Source source;final long size,expires;
        Offer(String i,String k,String t,Source s,long e){
            id=i;key=k;token=t;source=s;size=s.size;expires=e;name=s.name;mime=s.mime;
        }
        boolean same(String i,String k){return id.equals(i)&&TvFileFormat.equal(key,k);}
        boolean valid(){return source.valid();}
        boolean fresh(){return source.fresh();}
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
    /** Last operation state, not a fresh availability/permission assertion.
     * The steady dashboard path must not run provider IO or acquire the
     * transfer monitor. Only actual offer/open/body/verify authorizes bytes. */
    private static final class StatusSnapshot {
        final String state,target;final long deadline;final boolean expires;
        StatusSnapshot(String state,String target,long deadline,boolean expires){
            this.state=state;this.target=target;this.deadline=deadline;this.expires=expires;
        }
    }
    private volatile StatusSnapshot status=new StatusSnapshot("idle",null,0,false);
    /** Caller owns the transfer monitor. Never publish a Source or ticket. */
    private void publishStatus(){
        boolean expires=current!=null&&active==null&&("offered".equals(state)||"verifying".equals(state));
        long deadline=expires?("offered".equals(state)?current.expires:confirmUntil):0;
        status=new StatusSnapshot(state,current==null?null:current.id,deadline,expires);
    }
    TvFileShare(){this(System::nanoTime);}
    TvFileShare(LongSupplier mono){this.mono=mono;}
    synchronized boolean issue(String id,String key,File file,BooleanSupplier allowed){
        if(file==null||allowed==null)return false;
        long size=file.length();
        BooleanSupplier valid=()->allowed.getAsBoolean()&&file.length()==size&&Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS);
        return issueSource(id,key,new Source(file.getName(),size,false,valid,valid,alive->new FileInputStream(file)));
    }
    synchronized boolean issueCopy(String id,String key,String name,PlaybackContent content,BooleanSupplier current,BooleanSupplier route){
        if(content==null||current==null||route==null)return false;
        long size=content.size();String mime=TvFileFormat.mime(name);
        if(mime==null||!mime.startsWith("video/")||!mime.equals(content.mime()))return false;
        return issueSource(id,key,new Source(name,size,true,()->current.getAsBoolean()&&content.size()==size,
            ()->route.getAsBoolean()&&content.permitted(),
            alive->content.open(MediaRange.parse(null,size),alive)));
    }
    private boolean issueSource(String id,String key,Source source){
        expire();
        if(current!=null||active!=null||id==null||!id.matches("[0-9a-f]{32}")||key==null||!key.matches("[0-9a-f]{64}")
            ||source.mime==null||!TvFileFormat.size(source.size)||!source.fresh())return false;
        try(InputStream prefix=source.checkedOpen(source::valid)){
            if(!source.fresh())return false;
        }catch(IOException|RuntimeException e){return false;}
        byte[] nonce=new byte[32];random.nextBytes(nonce);
        current=new Offer(id,key,Base64.getUrlEncoder().withoutPadding().encodeToString(nonce),source,mono.getAsLong()+OFFER_NS);
        state="offered";publishStatus();return true;
    }
    Map<String,Object> info(){
        StatusSnapshot snapshot=status;
        // Display expiry using the same monotonic clock; authoritative expiry
        // is still enforced synchronously on every subsequent network action.
        boolean expired=snapshot.expires&&snapshot.deadline-mono.getAsLong()<=0;
        Map<String,Object> m=new LinkedHashMap<>();
        m.put("tvFileState",expired?"expired":snapshot.state);
        if(!expired&&snapshot.target!=null)m.put("tvFileTarget",snapshot.target);
        return m;
    }
    synchronized Map<String,Object> offer(String id,String key){
        expire();Map<String,Object> result=new LinkedHashMap<>();
        if(current!=null&&"offered".equals(state)&&current.same(id,key)&&current.fresh()){
            result.put("name",current.name);result.put("size",current.size);result.put("mime",current.mime);result.put("ticket",current.token);
        }
        return result;
    }
    synchronized Open open(String id,String key,String token,Runnable abort)throws IOException{
        expire();
        if(current==null||active!=null||!"offered".equals(state)||!current.same(id,key)||!TvFileFormat.token(token)
            ||!TvFileFormat.equal(current.token,token)||!current.fresh()||abort==null)return null;
        // Consume the offer before a data source is opened. No replay on failure.
        state="sending";publishStatus();
        try{
            Body body=new Body(current,current.source.checkedOpen(current.source::valid),abort);
            active=body;body.schedule();return new Open(body,current.size,current.mime);
        }catch(IOException|RuntimeException e){current=null;state="failed";publishStatus();throw e;}
    }
    synchronized boolean verify(String id,String key,String token,String digest){
        expire();
        if(current==null||!"verifying".equals(state)||!current.same(id,key)||!TvFileFormat.equal(current.token,token)
            ||!TvFileFormat.digest(digest)||!current.fresh())return false;
        boolean match=TvFileFormat.equal(receivedHash,digest);
        current=null;receivedHash=null;confirmUntil=0;state=match?"verified":"failed";publishStatus();
        return match;
    }
    private enum CancelScope { ALL, PERSONAL, RECEIPT }
    void cancel(){cancel(CancelScope.ALL);}
    void cancelPersonal(){cancel(CancelScope.PERSONAL);}
    void cancelReceipt(){cancel(CancelScope.RECEIPT);}
    private void cancel(CancelScope scope){
        Body body;
        synchronized(this){
            if(scope!=CancelScope.ALL&&(current==null||current.source.personal!=(scope==CancelScope.PERSONAL)))return;
            body=active;active=null;current=null;receivedHash=null;confirmUntil=0;state="idle";publishStatus();
        }
        if(body!=null)body.abort();
    }
    private void expire(){
        if(current!=null&&active==null&&("offered".equals(state)&&current.expires-mono.getAsLong()<=0
            ||"verifying".equals(state)&&confirmUntil-mono.getAsLong()<=0||!current.fresh())){
            current=null;receivedHash=null;confirmUntil=0;state="expired";publishStatus();
        }
    }
    private final class Body extends InputStream {
        final Offer offer;final InputStream input;final Runnable socketAbort;
        final MessageDigest hash=TvFileFormat.sha256();
        final long until;
        volatile long last;
        long count,checked;
        boolean closed;
        ScheduledFuture<?> timer;
        Body(Offer o,InputStream in,Runnable abort){
            offer=o;input=in;socketAbort=abort;last=mono.getAsLong();checked=last;
            until=last+TimeUnit.MILLISECONDS.toNanos(NodeDrop.transferMillis(o.size));
        }
        void schedule(){timer=WATCH.schedule(this::watch,IDLE_NS,TimeUnit.NANOSECONDS);}
        void watch(){
            boolean stop;
            synchronized(TvFileShare.this){
                if(active!=this)return;
                long now=mono.getAsLong();
                stop=now-last>=IDLE_NS||until-now<=0||!offer.fresh()||current!=offer&&!"verified".equals(state);
                if(stop){active=null;current=null;receivedHash=null;state="failed";publishStatus();}
                else schedule();
            }
            if(stop)abort();
        }
        void abort(){
            socketAbort.run();
            try{close();}catch(IOException ignored){}
        }
        private boolean live(){
            if(!offer.valid())return false;
            if(!offer.source.personal)return true;
            long now=mono.getAsLong();
            if(now<checked||now-checked>=TimeUnit.MILLISECONDS.toNanos(250)){
                if(!offer.fresh())return false;checked=now;
            }
            return true;
        }
        @Override public int read()throws IOException{byte[] b=new byte[1];int n=read(b,0,1);return n<0?-1:b[0]&255;}
        @Override public int read(byte[] b,int off,int len)throws IOException{
            if(len==0)return 0;
            synchronized(TvFileShare.this){
                if(closed||active!=this||!live()||until-mono.getAsLong()<=0)throw new InterruptedIOException("TV file closed");
                if(count==offer.size)return -1;
            }
            int n=input.read(b,off,(int)Math.min(Math.min(len,TvFileFormat.BLOCK),offer.size-count));
            if(n<=0)throw new EOFException("TV file truncated");
            synchronized(TvFileShare.this){
                if(closed||active!=this||current!=offer||!live())throw new InterruptedIOException("TV file revoked");
                hash.update(b,off,n);count+=n;last=mono.getAsLong();
                if(count==offer.size){
                    receivedHash=TvFileFormat.hex(hash.digest());confirmUntil=last+CONFIRM_NS;state="verifying";publishStatus();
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
                    publishStatus();
                }
            }
            input.close();
        }
    }
}
