package dev.hck.homecinema;
import java.util.*;

// Rust replaces Java parsing, never runs alongside it. Null = use old path;
// empty map = valid sample with no visible process counters.
final class NativeMetrics {
    private static volatile boolean usable;
    static {
        try{System.loadLibrary("node_metrics");usable=true;}
        catch(LinkageError|SecurityException ignored){usable=false;}
    }
    private static native long[] collectNative(int uid);
    static Map<String,Long> collect(int uid){
        if(!usable)return null;
        try{
            long[] rows=collectNative(uid);
            if(rows==null||rows.length%3!=0||rows.length>1536)return null;
            Map<String,Long> result=new HashMap<>();
            for(int i=0;i<rows.length;i+=3){
                if(rows[i]<=0||rows[i+1]<0||rows[i+2]<0)return null;
                result.put(rows[i]+":"+rows[i+1],rows[i+2]);
            }
            return result;
        }catch(LinkageError ignored){usable=false;return null;}
        catch(RuntimeException ignored){return null;}
    }
}
