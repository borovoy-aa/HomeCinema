package dev.hck.homecinema;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Single foreground remote lease, one key at a time, no replay after ambiguous dispatch. */
final class TvRemoteSession<R,K> {
    static final long IDLE_MS=20000;
    interface Link<K> {
        void connect() throws Exception;
        boolean ready();
        void press(K key)throws Exception;
        void close()throws Exception;
    }
    // One cold connection per Installer. The TCP probe, handshake and help
    // command can race screen dismissal. Never wait for I/O under the gate.
    static final class Dial {
        private final AutoCloseable cleanup;
        private boolean opening,closed;
        Dial(AutoCloseable cleanup){this.cleanup=cleanup;}
        boolean open(java.util.concurrent.Callable<Boolean> connect)throws Exception{
            synchronized(this){
                if(closed||opening)throw invalid();
                opening=true;
            }
            boolean ok;
            try{ok=connect.call();}
            finally{
                boolean release;
                synchronized(this){opening=false;release=closed;}
                if(release)cleanup.close();
            }
            synchronized(this){if(closed)throw invalid();}
            return ok;
        }
        void cancel()throws Exception{
            synchronized(this){
                if(closed)return;
                closed=true;
                if(opening)return; // connection owner will release it in finally
            }
            cleanup.close();
        }
    }
    interface Factory<K>{Link<K> create()throws Exception;}
    interface Guard{boolean current();}
    private static final class Lease<R,K>{
        final String token;final R route;
        Link<K> link;boolean busy;long lastUse;
        Lease(String token,R route,long at){this.token=token;this.route=route;lastUse=at;}
    }
    private final BiPredicate<R,R> same;
    private final LongSupplier clock;
    private final Consumer<Link<K>> closer;
    private Lease<R,K> active;

    TvRemoteSession(BiPredicate<R,R> same,LongSupplier clock,Consumer<Link<K>> closer){
        this.same=same;this.clock=clock;this.closer=closer;
    }
    private static IOException invalid(){return new IOException("Сеанс пульта закрыт либо изменился телевизор или сеть. Откройте пульт снова.");}
    private static <R,K> Link<K> detach(Lease<R,K> lease){
        if(lease==null)return null;
        Link<K> previous=lease.link;lease.link=null;return previous;
    }
    private void release(Link<K> link){if(link!=null)closer.accept(link);}
    static void closeQuietly(Link<?> link){if(link!=null)try{link.close();}catch(Exception ignored){}}
    void begin(String token,R route){
        if(token==null||token.isEmpty()||route==null)throw new IllegalArgumentException();
        Link<K> previous;
        synchronized(this){previous=detach(active);active=new Lease<>(token,route,clock.getAsLong());}
        release(previous);
    }
    boolean end(String token){
        Link<K> previous;
        synchronized(this){
            if(active==null||!active.token.equals(token))return false;
            previous=detach(active);active=null;
        }
        release(previous);return true;
    }
    void endAll(){
        Link<K> previous;
        synchronized(this){previous=detach(active);active=null;}
        release(previous);
    }
    void invalidateIdle(){
        Link<K> previous=null;
        synchronized(this){if(active!=null&&!active.busy)previous=detach(active);}
        release(previous);
    }
    void expire(String token){
        Link<K> previous=null;
        synchronized(this){
            if(active!=null&&active.token.equals(token)&&!active.busy
                &&clock.getAsLong()-active.lastUse>=IDLE_MS)previous=detach(active);
        }
        release(previous);
    }
    private synchronized void requireOwner(Lease<R,K> lease)throws IOException{
        if(active!=lease||Thread.currentThread().isInterrupted())throw invalid();
    }
    private void require(Lease<R,K> lease,Guard guard)throws IOException{
        requireOwner(lease);
        // The target/network check may enter Binder. Never hold the lease lock
        // across that call: screen dismissal and a new TV choice must remain immediate.
        if(!guard.current())throw invalid();
        requireOwner(lease);
    }
    Map<String,Object> send(String token,R route,K key,Factory<K> factory,Guard guard)throws Exception{
        final long start=clock.getAsLong();
        final Lease<R,K> lease;
        Link<K> link,expired=null;
        synchronized(this){
            lease=active;
            if(lease==null||!lease.token.equals(token)||!same.test(lease.route,route))throw invalid();
            if(lease.busy)throw new IOException("Дождитесь предыдущей кнопки");
            lease.busy=true;
            if(clock.getAsLong()-lease.lastUse>=IDLE_MS)expired=detach(lease);
            link=lease.link;
        }
        boolean success=false,warm=false;
        long connectMs=0,commandMs=0;
        try{
            release(expired);
            require(lease,guard);
            if(link!=null){
                boolean ready;
                try{ready=link.ready();}catch(RuntimeException ignored){ready=false;}
                if(!ready){
                    Link<K> stale;
                    synchronized(this){stale=active==lease?detach(lease):null;}
                    release(stale);link=null;
                }
            }
            if(link==null){
                final long connectionStart=clock.getAsLong();
                require(lease,guard);
                link=factory.create();
                boolean attached;
                synchronized(this){attached=active==lease;if(attached)lease.link=link;}
                if(!attached){release(link);throw invalid();}
                require(lease,guard);
                link.connect();
                connectMs=Math.max(0,clock.getAsLong()-connectionStart);
            }else warm=true;
            require(lease,guard);
            final long commandStart=clock.getAsLong();
            // Do not retry after this line. An exception/timeout may mean the TV
            // injected the key but did not return its completion frame.
            link.press(key);
            commandMs=Math.max(0,clock.getAsLong()-commandStart);
            require(lease,guard);
            success=true;
            Map<String,Object> reply=new LinkedHashMap<>();
            reply.put("sent",true);reply.put("warm",warm);
            reply.put("connectMs",connectMs);reply.put("commandMs",commandMs);
            reply.put("elapsedMs",Math.max(0,clock.getAsLong()-start));
            return reply;
        }finally{
            Link<K> failed=null;
            synchronized(this){
                if(active==lease){
                    lease.busy=false;lease.lastUse=clock.getAsLong();
                    if(!success)failed=detach(lease);
                }
            }
            release(failed);
        }
    }
}
