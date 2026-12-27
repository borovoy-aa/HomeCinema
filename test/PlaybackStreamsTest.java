package dev.hck.homecinema;
import java.io.*;
import java.util.concurrent.atomic.AtomicInteger;
public final class PlaybackStreamsTest {
    public static void main(String[] args)throws Exception{
        PlaybackStreams streams=new PlaybackStreams();
        AtomicInteger aborted=new AtomicInteger();
        var a=streams.acquire("a","s1",aborted::incrementAndGet);
        var b=streams.acquire("b","s2",aborted::incrementAndGet);
        assert a!=null&&b!=null&&streams.acquire("c","s3",aborted::incrementAndGet)==null;
        assert streams.acquire("a","s4",aborted::incrementAndGet)==null;
        streams.invalidate("a");assert !a.live()&&b.live()&&aborted.get()==1;
        var c=streams.acquire("a","s4",aborted::incrementAndGet);
        a.close();assert c.live()&&streams.acquire("a","s5",aborted::incrementAndGet)==null;
        try(InputStream in=c.wrap(new ByteArrayInputStream(new byte[1]))){assert in.read()==0;}
        assert !c.live();
        var d=streams.acquire("a","s5",aborted::incrementAndGet);
        streams.abortAll();assert !d.live()&&!b.live()&&aborted.get()==3;
        var e=streams.acquire("c","s6",aborted::incrementAndGet);assert e!=null;
        streams.close();assert !e.live()&&aborted.get()==4&&streams.acquire("a","s7",aborted::incrementAndGet)==null;
        System.out.println("Playback streams: global two, per-TV one, exact revoke, close and reuse PASS");
    }
}
