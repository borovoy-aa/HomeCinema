package dev.hck.homecinema;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.util.HashMap;
import dev.hck.diag.LanProbe;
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
    private static final class LanSample {
        final String key;
        final long sequence,received;
        final int bytes,transfer,setup;
        LanSample(String key,long sequence,int bytes,int transfer,int setup){
            this.key=key;this.sequence=sequence;this.bytes=bytes;this.transfer=transfer;this.setup=setup;received=System.currentTimeMillis();
        }
    }
    private final ConcurrentHashMap<String,LanSample> lan=new ConcurrentHashMap<>();
    void recordLan(String id,String key,String row){
        try{
            String[] f=row.split("\\t",-1);
            if(f.length!=6||!"tv.lan_test".equals(f[2]))return;
            long sequence=Long.parseLong(f[1]);
            int bytes=Integer.parseInt(f[3]),transfer=Integer.parseInt(f[4]),setup=Integer.parseInt(f[5]);
            if(sequence<=0||bytes!=LanProbe.BYTES||transfer<1||setup<0||transfer+((long)setup)>LanProbe.TIMEOUT_MS)return;
            lan.compute(id,(k,old)->old!=null&&old.key.equals(key)&&old.sequence>=sequence?old:new LanSample(key,sequence,bytes,transfer,setup));
        }catch(RuntimeException ignored){}
    }
    Map<String,Object> lanResult(String id,String key){
        LanSample s=lan.get(id);
        if(s==null||!s.key.equals(key))return null;
        Map<String,Object> out=new HashMap<>();
        out.put("mbps",s.bytes*8.0/(s.transfer*1000.0));out.put("transferMs",s.transfer);out.put("setupMs",s.setup);out.put("received",s.received);
        return out;
    }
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
    void forget(String id){seen.remove(id);lan.remove(id);}
}
