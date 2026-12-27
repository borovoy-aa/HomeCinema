package dev.hck.homecinema;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
public final class MediaRangeTest {
    static void equal(String header,long total,long start,long len,String contentRange){
        var range=MediaRange.parse(header,total);assert range!=null;
        assert range.start==start&&range.length==len&&Objects.equals(range.contentRange(),contentRange);
    }
    static final class Tracked extends ByteArrayInputStream{
        boolean closed;int max;
        Tracked(byte[] bytes){super(bytes);}
        @Override public synchronized int read(byte[] b,int off,int len){max=Math.max(max,len);return super.read(b,off,len);}
        @Override public void close(){closed=true;}
    }
    public static void main(String[] args)throws Exception{
        equal(null,100,0,100,null);
        equal("bytes=10-20",100,10,11,"bytes 10-20/100");
        equal("bytes=98-",100,98,2,"bytes 98-99/100");
        equal("bytes=-200",100,0,100,"bytes 0-99/100");
        equal("bytes=98-500",100,98,2,"bytes 98-99/100");
        equal("bytes=0-",Long.MAX_VALUE,0,Long.MAX_VALUE,"bytes 0-9223372036854775806/9223372036854775807");
        for(String h:new String[]{"bytes=100-","bytes=-0","bytes=22-21","bytes=1-2,3-4","bytes= 0-","bytes=9223372036854775808-","bytes=--","bytes=-","range=0-1"})
            assert MediaRange.parse(h,100)==null:h;
        AtomicBoolean allowed=new AtomicBoolean(true);
        byte[] data=new byte[100000];Arrays.fill(data,(byte)42);
        Tracked stream=new Tracked(data);
        var body=MediaRange.parse(null,data.length).guard(stream,allowed::get);
        byte[] b=new byte[100000];assert body.read(b)==32768;assert stream.max==32768;
        allowed.set(false);
        try{body.read(b);throw new AssertionError("revoked delivered");}catch(IOException expected){}
        assert stream.closed;
        allowed.set(true);
        var truncated=new Tracked(new byte[]{1,2});
        var shortBody=MediaRange.parse(null,3).guard(truncated,allowed::get);
        assert shortBody.read(b)==2;
        try{shortBody.read(b);throw new AssertionError("truncated accepted");}catch(IOException expected){}
        assert truncated.closed;
        var complete=new Tracked(new byte[]{1,2,3,4});
        var exact=MediaRange.parse("bytes=0-1",4).guard(complete,allowed::get);
        assert exact.read(b)==2&&exact.read(b)==-1&&complete.closed;
        var race=new Tracked(new byte[]{1,2,3});
        java.util.concurrent.atomic.AtomicInteger checks=new java.util.concurrent.atomic.AtomicInteger();
        var raceBody=MediaRange.parse(null,3).guard(race,()->checks.incrementAndGet()==1);
        Arrays.fill(b,(byte)99);
        try{raceBody.read(b);throw new AssertionError("late revoke leaked");}catch(IOException expected){}
        assert b[0]==0&&b[1]==0&&b[2]==0&&race.closed;
        System.out.println("Media range: strict single range, overflow, bounded 32 KiB, exact EOF, revocation before/after read PASS");
    }
}
