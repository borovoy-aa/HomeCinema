package dev.hck.homecinema;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** One gateway owns at most two opt-in searches. Tokens are never put in URLs.
 * Registry locks do not cover parser I/O (or wait for an in-flight projection). */
final class SearchContinuationRegistry implements AutoCloseable {
    static final int MAX_ROWS_BYTES=1024*1024;
    private final List<Lease> leases=new ArrayList<>(2);
    private final ScheduledThreadPoolExecutor timer=new ScheduledThreadPoolExecutor(1,r->{
        Thread t=new Thread(r,"hc-search-expiry");t.setDaemon(true);return t;
    });
    private boolean closed;
    SearchContinuationRegistry(){
        timer.setRemoveOnCancelPolicy(true);
        timer.setKeepAliveTime(1,TimeUnit.SECONDS);
        timer.allowCoreThreadTimeOut(true);
    }
    static final class Lease {
        final String device,group;
        final BooleanSupplier context;
        volatile boolean valid=true;
        volatile long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);
        volatile String token="";
        volatile ParserSearch.Continuation pending;
        ScheduledFuture<?> expires;
        Lease(String device,String group,BooleanSupplier context){
            this.device=device;this.group=group;this.context=context;
        }
        boolean current(){
            try{return valid&&System.nanoTime()-deadline<0&&context.getAsBoolean()&&valid;}catch(RuntimeException unavailable){return false;}
        }
    }
    synchronized void supersede(String device,String group){
        for(Lease l:new ArrayList<>(leases)){
            if(!l.current()||l.device.equals(device)&&!l.group.equals(group))remove(l);
        }
    }
    synchronized Lease begin(String device,String group,BooleanSupplier context){
        supersede(device,group);
        if(closed||leases.size()>=2||!context.getAsBoolean())return null;
        Lease lease=new Lease(device,group,context);
        leases.add(lease);
        // Includes the initial search; the parser continuation has its own
        // strictly shorter 45s TTL from completion of projection.
        lease.expires=timer.schedule(()->expire(lease),60,TimeUnit.SECONDS);
        return lease;
    }
    synchronized String offer(Lease lease,ParserSearch.Result result){
        if(!leases.contains(lease)||!lease.current()||result.continuation==null||
            result.continuation.remaining()==0||result.rows.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>MAX_ROWS_BYTES){
            remove(lease);return "";
        }
        if(lease.pending==null){
            // Clamp to a single expiry from initial projection, never extend
            // the lifetime on subsequent continuation requests.
            lease.deadline=Math.min(lease.deadline,System.nanoTime()+TimeUnit.SECONDS.toNanos(45));
            lease.expires.cancel(false);
            lease.expires=timer.schedule(()->expire(lease),Math.max(0,lease.deadline-System.nanoTime()),TimeUnit.NANOSECONDS);
        }
        lease.pending=result.continuation;
        lease.token=Identity.token().substring(0,32);
        return lease.token;
    }
    synchronized Lease take(String device,String token){return take(device,null,token);}
    synchronized Lease take(String device,String group,String token){
        if(token==null||!token.matches("[0-9a-f]{32}"))return null;
        for(Lease l:new ArrayList<>(leases)){
            if(!l.current()){remove(l);continue;}
            if(l.device.equals(device)&&(group==null||l.group.equals(group))&&l.token.equals(token)&&l.pending!=null){
                l.token=""; // consumed before I/O, including failures
                return l;
            }
        }
        return null;
    }
    synchronized void cancelGroup(String device,String group){
        for(Lease l:new ArrayList<>(leases))if(l.device.equals(device)&&l.group.equals(group))remove(l);
    }
    synchronized void cancelDevice(String device){
        for(Lease l:new ArrayList<>(leases))if(l.device.equals(device))remove(l);
    }
    synchronized void remove(Lease lease){
        if(lease==null)return;
        lease.valid=false;lease.token="";lease.pending=null;
        if(lease.expires!=null)lease.expires.cancel(false);
        leases.remove(lease);
        // No blocking discard; removal drops the last registry reference.
        // Any in-flight operation checks current() before each resolver.
    }
    private void expire(Lease lease){remove(lease);}
    @Override public synchronized void close(){
        closed=true;
        for(Lease l:new ArrayList<>(leases))remove(l);
        timer.shutdownNow();
    }
}
