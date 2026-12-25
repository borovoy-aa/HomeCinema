package dev.hck.homecinema;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

public final class MediaDoctorTest {
    private static MediaDoctor.Track v(String mime,int w,int h,double fps,long duration){
        return new MediaDoctor.Track(mime,w,h,0,0,fps,duration);
    }
    private static MediaDoctor.Track a(String mime,int channels,int rate,long duration){
        return new MediaDoctor.Track(mime,0,0,channels,rate,0,duration);
    }
    private static Map first(Map<String,Object> row,String key){return (Map)((List<?>)row.get(key)).get(0);}
    private static void rejected(MediaDoctor.Budget budget,int bytes)throws Exception{
        boolean failed=false;try{budget.reserve(bytes);}catch(IOException e){failed=true;}
        assert failed&&budget.exhausted();
    }
    public static void main(String[] args)throws Exception{
        Map<String,Object> basic=MediaDoctor.describe(Arrays.asList(
            v("video/hevc",3840,2160,23.976,120_000_000),
            a("audio/eac3",6,48_000,120_000_000)),600_000_000,false);
        assert basic.get("status").equals("ok")&&basic.get("tvCompatibility").equals("unknown");
        assert basic.get("durationMs").equals(120_000L);
        assert basic.get("averageMbps").equals(40.0);
        assert first(basic,"video").get("width").equals(3840);
        assert first(basic,"video").get("codec").equals("H.265 / HEVC");
        assert first(basic,"audio").get("channels").equals(6);
        // Invalid format values cannot be presented as measured resolution or
        // directly expose arbitrary metadata. No duration estimate if unknown.
        Map<String,Object> unknown=MediaDoctor.describe(Arrays.asList(
            v("video/arbitrary\nprivate",Integer.MAX_VALUE,1080,Double.NaN,0),
            a("audio/private",1000,-1,0)),Long.MAX_VALUE,false);
        assert !first(unknown,"video").containsKey("width");
        assert !first(unknown,"video").containsKey("fps");
        assert first(unknown,"video").get("codec").equals("Не определён");
        assert !first(unknown,"audio").containsKey("channels");
        assert !unknown.containsKey("averageMbps");
        Map<String,Object> noVideo=MediaDoctor.describe(Collections.singletonList(
            a("audio/opus",2,48_000,60_000_000)),1,false);
        assert noVideo.get("status").equals("unavailable");
        List<MediaDoctor.Track> lots=new ArrayList<>();
        for(int i=0;i<100;i++)lots.add(v("video/avc",1920,1080,24,10_000_000));
        Map<String,Object> partial=MediaDoctor.describe(lots,100_000,false);
        assert partial.get("status").equals("partial");
        assert ((List<?>)partial.get("video")).size()==MediaDoctor.MAX_TRACKS;
        assert !partial.containsKey("averageMbps");
        assert !MediaDoctor.describe(Collections.singletonList(v("video/avc",1920,1080,24,10_000_000)),200,true)
            .containsKey("durationMs");
        Map<String,Object> noAudioDuration=MediaDoctor.describe(Arrays.asList(
            v("video/avc",1280,720,24,10_000_000),a("audio/opus",2,48000,0)),500,false);
        assert !noAudioDuration.containsKey("averageMbps");
        AtomicLong now=new AtomicLong(10);
        MediaDoctor.Budget bytes=new MediaDoctor.Budget(now::get,6,10,10);
        bytes.reserve(2);bytes.reserve(4);rejected(bytes,1);
        MediaDoctor.Budget calls=new MediaDoctor.Budget(now::get,100,2,10);
        calls.reserve(1);calls.reserve(1);rejected(calls,1);
        MediaDoctor.Budget timeout=new MediaDoctor.Budget(now::get,100,2,10);
        now.set(20);rejected(timeout,1);
        System.out.println("Media Doctor: bounded track projection, file-average calculation, unknown TV compatibility, read budgets");
    }
}
