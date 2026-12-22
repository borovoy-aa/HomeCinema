package dev.hck.homecinema;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

// Session-local evidence only. A persisted ACK is never proof of live connectivity.
final class Presence {
    static final long TTL_MS=150000;
    private static final class Seen {
        final String key,ip;
        final long at;
        Seen(String key,String ip,long at){this.key=key;this.ip=ip;this.at=at;}
    }
    private final ConcurrentHashMap<String,Seen> seen=new ConcurrentHashMap<>();
    static long now(){return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());}
    void record(String id,String key,String ip){seen.put(id,new Seen(key,ip,now()));}
    long age(String id,String key){
        Seen s=seen.get(id);
        return s!=null&&s.key.equals(key)?Math.max(0,now()-s.at):-1;
    }
    String peer(String id,String key){
        Seen s=seen.get(id);
        return s!=null&&s.key.equals(key)?s.ip:"";
    }
    void forget(String id){seen.remove(id);}
}
