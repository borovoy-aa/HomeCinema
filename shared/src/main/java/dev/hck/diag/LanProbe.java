package dev.hck.diag;

import java.io.*;
import java.net.SocketTimeoutException;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** On-demand phone-to-TV transfer; no Internet, disk, media, polling or large allocation. */
public final class LanProbe {
    public static final int BYTES=8*1024*1024;
    public static final int TIMEOUT_MS=15000;
    private static final byte[] BLOCK=new byte[32768];
    static {new Random(0x4e4f44453031L).nextBytes(BLOCK);}
    private LanProbe(){}
    public static final class Gate {
        private final LongSupplier now;
        private boolean busy,started;
        private long last;
        public Gate(){this(System::nanoTime);}
        Gate(LongSupplier now){this.now=now;}
        public synchronized InputStream open(){
            long at=now.getAsLong();
            if(busy||started&&at-last<TimeUnit.SECONDS.toNanos(5))return null;
            busy=true;started=true;last=at;
            return new InputStream(){
                private int remaining=BYTES;
                private volatile boolean closed;
                private void checkDeadline()throws IOException{if(now.getAsLong()-at>=TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS))throw new SocketTimeoutException("LAN send deadline");}
                public int read()throws IOException{
                    if(closed)return -1;
                    if(remaining==0)return -1;
                    checkDeadline();
                    int v=BLOCK[(BYTES-remaining)%BLOCK.length]&255;remaining--;return v;
                }
                public int read(byte[] dst,int off,int len)throws IOException{
                    if(off<0||len<0||off>dst.length-len)throw new IndexOutOfBoundsException();
                    if(len==0)return 0;
                    if(closed||remaining==0)return -1;
                    checkDeadline();
                    int at=(BYTES-remaining)%BLOCK.length;
                    int n=Math.min(len,Math.min(remaining,BLOCK.length-at));
                    System.arraycopy(BLOCK,at,dst,off,n);remaining-=n;return n;
                }
                public void close(){
                    synchronized(Gate.this){if(!closed){closed=true;busy=false;}}
                }
            };
        }
    }
    public static final class Result {
        public final int bytes,transferMs,setupMs;
        private final double minimumWindowMbps;
        Result(int bytes,int transferMs,int setupMs,double minimumWindowMbps){this.bytes=bytes;this.transferMs=transferMs;this.setupMs=setupMs;this.minimumWindowMbps=minimumWindowMbps;}
        public double mbps(){return bytes*8.0/(transferMs*1000.0);}
        public double minimumWindowMbps(){return Math.min(mbps(),minimumWindowMbps);}
    }
    public static Result receive(InputStream input,long started,long bodyStarted)throws IOException{
        return receive(input,started,bodyStarted,System::nanoTime);
    }
    static Result receive(InputStream input,long started,long bodyStarted,LongSupplier now)throws IOException{
        long deadline=started+TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS);
        int total=0;byte[] buffer=new byte[32768];
        final int window=BYTES/4;
        int next=window;long windowStart=bodyStarted;double minimum=Double.POSITIVE_INFINITY;
        try(InputStream in=input){
            for(;;){
                if(Thread.currentThread().isInterrupted()||deadline-now.getAsLong()<=0)throw new SocketTimeoutException("LAN test deadline");
                int n=in.read(buffer,0,total==BYTES?buffer.length:Math.min(buffer.length,next-total));
                if(Thread.currentThread().isInterrupted()||deadline-now.getAsLong()<=0)throw new SocketTimeoutException("LAN test deadline");
                if(n==-1)break;
                if(n>BYTES-total)throw new IOException("Unexpected LAN response size");
                total+=n;
                if(total==next){
                    long at=now.getAsLong();
                    double ms=Math.max(1,(at-windowStart)/1_000_000.0);
                    minimum=Math.min(minimum,window*8.0/(ms*1000.0));
                    next+=window;windowStart=at;
                }
            }
            if(total!=BYTES)throw new EOFException("Incomplete LAN test");
            long ended=now.getAsLong();
            return new Result(total,(int)Math.max(1,TimeUnit.NANOSECONDS.toMillis(ended-bodyStarted)),(int)Math.max(0,TimeUnit.NANOSECONDS.toMillis(bodyStarted-started)),minimum);
        }
    }
}
