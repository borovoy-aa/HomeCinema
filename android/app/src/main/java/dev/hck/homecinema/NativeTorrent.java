package dev.hck.homecinema;

// Same in-process Rust library as CPU sampler. No new process or dependency.
final class NativeTorrent {
    private static volatile boolean usable,enabled=true;
    static {
        try{System.loadLibrary("node_metrics");usable=true;}
        catch(LinkageError|SecurityException ignored){usable=false;}
    }
    static void setEnabled(boolean value){enabled=value;}
    private static native int[] scanNative(byte[] bytes);
    static int[] scan(byte[] bytes){
        if(!enabled||!usable||bytes.length==0||bytes.length>1024*1024)return null;
        try{return scanNative(bytes);}
        catch(LinkageError ignored){usable=false;return null;}
        catch(RuntimeException ignored){return null;}
    }
}
