package dev.hck.tv;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.*;
public final class PlaybackReadCacheTest {
    public static void main(String[] args)throws Exception{
        byte[] body=new byte[PlaybackReadCache.BLOCK*2+7];new Random(8).nextBytes(body);
        AtomicInteger fetches=new AtomicInteger(),cancels=new AtomicInteger();AtomicBoolean bound=new AtomicBoolean(true);
        PlaybackReadCache cache=new PlaybackReadCache(body.length,new PlaybackReadCache.Reader(){
            public byte[] range(long start,int count){fetches.incrementAndGet();return Arrays.copyOfRange(body,(int)start,(int)start+count);}
            public void cancel(){cancels.incrementAndGet();}
        },bound::get);
        byte[] result=new byte[1000];
        assert cache.readAt(0,result,0,1000)==1000&&fetches.get()==1&&Arrays.equals(result,Arrays.copyOf(body,1000));
        assert cache.readAt(4000,result,0,1000)==1000&&fetches.get()==1;
        assert cache.readAt(PlaybackReadCache.BLOCK-4,result,0,1000)==4;
        assert cache.readAt(PlaybackReadCache.BLOCK,result,0,1000)==1000&&fetches.get()==2;
        assert cache.readAt(body.length-3,result,0,1000)==3&&fetches.get()==3;
        assert cache.readAt(body.length,result,0,1000)==-1;
        bound.set(false);try{cache.readAt(body.length-3,result,0,3);throw new AssertionError();}catch(IOException expected){}
        cache.close();assert cancels.get()==1;
        AtomicBoolean current=new AtomicBoolean(true);
        PlaybackReadCache race=new PlaybackReadCache(3,new PlaybackReadCache.Reader(){
            public byte[] range(long start,int count){current.set(false);return new byte[]{1,2,3};}
            public void cancel(){}
        },current::get);
        Arrays.fill(result,(byte)99);
        try{race.readAt(0,result,0,3);throw new AssertionError();}catch(IOException expected){}
        assert result[0]==99;
        System.out.println("TV playback range cache: 512KiB reuse, seeks, EOF, binding revoke and late fetch PASS");
    }
}
