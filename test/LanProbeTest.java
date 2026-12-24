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
        }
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
        System.out.println("LAN probe: fixed 8 MiB, bounded sender/receiver, cooldown, exact bytes and speed calculation");
    }
}
