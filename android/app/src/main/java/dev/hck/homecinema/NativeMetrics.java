package dev.hck.homecinema;
import java.util.*;

// Rust replaces Java parsing, never runs alongside it. Null = use old path;
// empty sample = valid scan with no visible process counters.
final class NativeMetrics {
    private static volatile boolean usable;
    static {
        try{System.loadLibrary("node_metrics");usable=true;}
        catch(LinkageError|SecurityException ignored){usable=false;}
    }
    private static native long[] collectNative(int uid);
    static ProcSample collect(int uid){
        if(!usable)return null;
        try{
            return ProcSample.decode(collectNative(uid));
        }catch(LinkageError ignored){usable=false;return null;}
        catch(RuntimeException ignored){return null;}
    }
}
