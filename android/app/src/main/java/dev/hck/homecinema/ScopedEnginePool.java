package dev.hck.homecinema;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.function.IntSupplier;

/** Bounded per-marker managed relay lifetime, separate from temporary checks.
 * A failed stop consumes the slot until it is positively retired. No reuse,
 * background start, eviction, or cross-source session selection. */
final class ScopedEnginePool<T extends ScopedEnginePool.Session> {
    static final int MAX_SESSIONS = 3;
    static final int MAX_CONNECTIONS = 4;
    interface Session {
        boolean live(); // current network and listener
        default boolean peekLive(){return live();} // passive observation, no retirement
        void stop() throws IOException; // positive cleanup or exception
    }
    interface Factory<T> {
        T create(Semaphore connectionBudget) throws IOException;
    }
    static final class Entry<T> {
        final String marker;
        final int epoch;
        final IntSupplier currentEpoch;
        final T session;
        volatile boolean stopping;
        Entry(String marker,int epoch,IntSupplier currentEpoch,T session) {
            this.marker=marker;this.epoch=epoch;this.currentEpoch=currentEpoch;this.session=session;
        }
    }
    private final Map<String,Entry<T>> sessions = new LinkedHashMap<>();
    private final Semaphore connections = new Semaphore(MAX_CONNECTIONS, true);
    private volatile List<Entry<T>> snapshot = Collections.emptyList();

    private static void valid(String marker) throws IOException {
        if(marker==null||!marker.matches("node01-socks5-[a-f0-9]{32}"))
            throw new IOException("Managed marker");
    }
    private void publish() {
        snapshot=Collections.unmodifiableList(new ArrayList<>(sessions.values()));
    }
    List<Entry<T>> snapshot() { return snapshot; }
    Semaphore connectionBudget() { return connections; }
    synchronized T start(String marker,int epoch,IntSupplier current,Factory<T> factory)throws IOException{
        valid(marker);
        if(current==null||factory==null||epoch<=0||epoch!=current.getAsInt())
            throw new IOException("Network changed");
        if(sessions.containsKey(marker)||sessions.size()>=MAX_SESSIONS)
            throw new IOException("Managed capacity or duplicate marker");
        for(Entry<T> existing:sessions.values())if(existing.stopping||existing.epoch!=epoch||
            existing.currentEpoch.getAsInt()!=epoch||!existing.session.live())
            throw new IOException("Existing managed cleanup pending");
        T session=factory.create(connections);
        if(session==null)throw new IOException("Managed session unavailable");
        Entry<T> entry=new Entry<>(marker,epoch,current,session);
        sessions.put(marker,entry);publish();
        // If the network changes while creating the listener, retain the
        // entry until confirmed cleanup; the caller never receives its lease.
        if(epoch!=current.getAsInt()||!session.live()){
            stop(marker);throw new IOException("Network or listener changed");
        }
        return session;
    }
    /** Passive observation: never retires a stale or stopping listener. */
    T peek(String marker)throws IOException{
        valid(marker);
        for(Entry<T> entry:snapshot)if(entry.marker.equals(marker))
            return !entry.stopping&&entry.epoch==entry.currentEpoch.getAsInt()&&entry.session.peekLive()&&!entry.stopping?entry.session:null;
        return null;
    }
    synchronized T current(String marker)throws IOException{
        valid(marker);Entry<T> entry=sessions.get(marker);
        if(entry==null)return null;
        if(entry.stopping||entry.epoch!=entry.currentEpoch.getAsInt()||!entry.session.live()){
            stop(marker);return null;
        }
        return entry.session;
    }
    synchronized void stop(String marker)throws IOException{
        valid(marker);Entry<T> entry=sessions.get(marker);
        if(entry==null)return;
        entry.stopping=true;
        // Do not drop the record on a failed close. A later explicit stop may
        // finish cleanup; meanwhile no caller can receive this session.
        entry.session.stop();
        if(entry.session.live())throw new IOException("Managed stop unconfirmed");
        sessions.remove(marker);publish();
    }
    synchronized void stopAll()throws IOException{
        IOException failure=null;
        for(String marker:new ArrayList<>(sessions.keySet())){
            try{stop(marker);}catch(IOException|RuntimeException e){
                IOException error=e instanceof IOException?(IOException)e:new IOException("Managed stop failed",e);
                if(failure==null)failure=error;else failure.addSuppressed(error);
            }
        }
        if(failure!=null)throw failure;
    }
}
