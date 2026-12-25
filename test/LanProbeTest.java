package dev.hck.diag;

import java.io.*;
import java.net.SocketTimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public final class LanProbeTest {
    public static void main(String[] args)throws Exception{
        AtomicLong nanos=new AtomicLong();
        LanProbe.Gate gate=new LanProbe.Gate(nanos::get);
        try(InputStream first=gate.open()){
            assert first!=null&&gate.open()==null;
            nanos.set(TimeUnit.MILLISECONDS.toNanos(10));
            byte[] buffer=new byte[32768];int total=0;
            for(int n;(n=first.read(buffer))!=-1;)total+=n;
            assert total==LanProbe.BYTES;
        }
        assert gate.open()==null;
        nanos.set(TimeUnit.SECONDS.toNanos(5));
        try(InputStream second=gate.open()){
            assert second!=null;
            nanos.addAndGet(TimeUnit.SECONDS.toNanos(15));
            try{second.read();throw new AssertionError("sender timeout");}catch(SocketTimeoutException expected){}
        }
        nanos.set(TimeUnit.SECONDS.toNanos(30));
        try(InputStream source=gate.open()){
            long started=nanos.get(),body=started+TimeUnit.MILLISECONDS.toNanos(10);
            nanos.set(body+TimeUnit.MILLISECONDS.toNanos(200));
            LanProbe.Result result=LanProbe.receive(source,started,body,nanos::get);
            assert result.bytes==LanProbe.BYTES&&result.transferMs==200&&result.setupMs==10;
            assert Math.abs(result.mbps()-335.54432)<0.001;
            assert result.minimumWindowMbps()>0 && result.minimumWindowMbps()<=result.mbps();
        }
        long measured=nanos.get();
        InputStream varying=new InputStream(){
            int remaining=LanProbe.BYTES,copied=0,quarter=0;
            final int[] times={100,100,200,400};
            public int read(){throw new AssertionError("buffered reads only");}
            @Override public int read(byte[] data,int off,int len){
                if(remaining==0)return -1;
                int n=Math.min(len,remaining);remaining-=n;copied+=n;
                if(copied==LanProbe.BYTES/4){nanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(times[quarter++]));copied=0;}
                return n;
            }
        };
        LanProbe.Result variable=LanProbe.receive(varying,measured,measured,nanos::get);
        assert variable.transferMs==800;
        assert Math.abs(variable.mbps()-83.88608)<0.01;
        assert Math.abs(variable.minimumWindowMbps()-41.94304)<0.01;
        long start=nanos.get();
        try{LanProbe.receive(new ByteArrayInputStream(new byte[1]),start,start,nanos::get);throw new AssertionError("partial accepted");}
        catch(EOFException expected){}
        try{LanProbe.receive(new ByteArrayInputStream(new byte[LanProbe.BYTES+1]),start,start,nanos::get);throw new AssertionError("oversize accepted");}
        catch(IOException expected){}
        InputStream stuck=new InputStream(){
            public int read(){nanos.addAndGet(TimeUnit.SECONDS.toNanos(16));return 1;}
        };
        try{LanProbe.receive(stuck,start,start,nanos::get);throw new AssertionError("timeout accepted");}
        catch(SocketTimeoutException expected){}
        java.util.concurrent.CountDownLatch aborted=new java.util.concurrent.CountDownLatch(1);
        try(InputStream watched=new LanProbe.Gate().open(aborted::countDown,()->true,100)){
            assert watched!=null&&aborted.await(2,TimeUnit.SECONDS);
        }
        java.util.concurrent.atomic.AtomicBoolean allowed=new java.util.concurrent.atomic.AtomicBoolean(true);
        java.util.concurrent.CountDownLatch canceledWatchdog=new java.util.concurrent.CountDownLatch(1);
        try(InputStream watched=new LanProbe.Gate().open(canceledWatchdog::countDown,allowed::get,300)){
            assert watched.read()>=0;
            allowed.set(false);
            try{watched.read();throw new AssertionError("revoked transfer accepted");}catch(InterruptedIOException expected){}
        }
        assert !canceledWatchdog.await(500,TimeUnit.MILLISECONDS):"closed response left watchdog";
        System.out.println("LAN probe: fixed 8 MiB, bounded sender/receiver, cooldown, exact bytes and speed calculation");
    }
}
