package dev.hck.homecinema;

import java.io.IOException;
import java.util.*;
import java.util.function.LongSupplier;

/** Small, bounded projection of container/track metadata. No device capability
 * inference, file access, network, decoder or JNI. */
final class MediaDoctor {
    static final int MAX_TRACKS=16;
    static final long MAX_DURATION_US=7L*24*60*60*1_000_000;
    static final long READ_BYTES=4L*1024*1024;
    static final int READ_CALLS=512;
    static final long READ_TIME_NS=4_000_000_000L;
    // Use a switch, not Java 9 Map factories (minimum Android API 26).
    private static String codec(String mime){
        switch(mime){
            case "video/avc":return "H.264 / AVC";
            case "video/hevc":return "H.265 / HEVC";
            case "video/av01":return "AV1";
            case "video/x-vnd.on2.vp9":return "VP9";
            case "video/x-vnd.on2.vp8":return "VP8";
            case "video/mp4v-es":return "MPEG-4";
            case "video/mpeg2":return "MPEG-2";
            case "video/dolby-vision":return "Dolby Vision";
            case "audio/mp4a-latm":return "AAC";
            case "audio/ac3":return "AC-3";
            case "audio/eac3":return "E-AC-3";
            case "audio/eac3-joc":return "E-AC-3 JOC";
            case "audio/vnd.dts":return "DTS";
            case "audio/vnd.dts.hd":return "DTS-HD";
            case "audio/true-hd":return "TrueHD";
            case "audio/mpeg":return "MPEG Audio";
            case "audio/opus":return "Opus";
            case "audio/vorbis":return "Vorbis";
            case "audio/flac":return "FLAC";
            case "audio/raw":return "PCM";
            default:return "Не определён";
        }
    }
    static final class Track {
        final String mime;
        final int width,height,channels,rate;
        final double fps;
        final long durationUs;
        Track(String mime,int width,int height,int channels,int rate,double fps,long durationUs){
            this.mime=mime==null?"":mime;
            this.width=width;this.height=height;this.channels=channels;this.rate=rate;
            this.fps=fps;this.durationUs=durationUs;
        }
    }
    static Map<String,Object> status(String status){
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("status",status);
        // There is no measured decoder capability for the selected television.
        result.put("tvCompatibility","unknown");
        return result;
    }
    private static boolean validDuration(long us){return us>0&&us<=MAX_DURATION_US;}
    private static boolean video(Track t){return t.mime.startsWith("video/");}
    private static boolean audio(Track t){return t.mime.startsWith("audio/");}
    private static boolean positive(int v,int max){return v>0&&v<=max;}
    private static Map<String,Object> track(Track t){
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("codec",codec(t.mime));
        if(video(t)){
            if(positive(t.width,16384)&&positive(t.height,16384)){
                result.put("width",t.width);result.put("height",t.height);
            }
            if(Double.isFinite(t.fps)&&t.fps>0&&t.fps<=480)result.put("fps",t.fps);
        }else if(audio(t)){
            if(positive(t.channels,64))result.put("channels",t.channels);
            if(positive(t.rate,768000))result.put("sampleRate",t.rate);
        }
        return result;
    }
    static Map<String,Object> describe(List<Track> tracks,long bytes,boolean tracksTruncated){
        List<Map<String,Object>> videos=new ArrayList<>(),audio=new ArrayList<>();
        boolean complete=!tracksTruncated,missingDuration=false;
        long duration=0;
        int considered=0;
        for(Track t:tracks){
            if(considered++>=MAX_TRACKS){complete=false;break;}
            if(t==null){complete=false;continue;}
            if(!video(t)&&!audio(t))continue;
            if(video(t))videos.add(track(t));else audio.add(track(t));
            if(validDuration(t.durationUs))duration=Math.max(duration,t.durationUs);
            else missingDuration=true;
        }
        if(videos.isEmpty())return status(complete?"unavailable":"limited");
        Map<String,Object> result=status(complete?"ok":"partial");
        result.put("video",videos);result.put("audio",audio);
        result.put("tracksTruncated",!complete);
        if(bytes>0)result.put("bytes",bytes);
        // Whole-file average is an estimate based on the longest reported A/V
        // track, not measured throughput or peak bitrate. With incomplete
        // duration or track lists avoid a misleading estimate entirely.
        if(complete&&!missingDuration&&duration>=1_000_000){
            result.put("durationMs",duration/1000);
            if(bytes>0){
                double averageMbps=bytes*8.0/duration;
                if(Double.isFinite(averageMbps)&&averageMbps<=100_000)
                    result.put("averageMbps",averageMbps);
            }
        }
        return result;
    }

    /** A callback budget limits byte traffic, callback count and monotonic
     * elapsed time; it does not pretend to interrupt a native call in flight. */
    static final class Budget {
        private final LongSupplier now;
        private final long limitBytes,deadline;
        private final int limitCalls;
        private long used;
        private int calls;
        private boolean exhausted;
        Budget(){this(System::nanoTime,READ_BYTES,READ_CALLS,READ_TIME_NS);}
        Budget(LongSupplier now,long limitBytes,int limitCalls,long timeNs){
            this.now=now;this.limitBytes=limitBytes;this.limitCalls=limitCalls;deadline=now.getAsLong()+timeNs;
        }
        synchronized void check()throws IOException{
            if(exhausted||deadline-now.getAsLong()<=0||Thread.currentThread().isInterrupted()){
                exhausted=true;throw new IOException("Media inspection budget");
            }
        }
        synchronized void reserve(int bytes)throws IOException{
            check();
            if(bytes<0||bytes>limitBytes-used||calls>=limitCalls){
                exhausted=true;throw new IOException("Media inspection budget");
            }
            used+=bytes;calls++;
        }
        synchronized boolean exhausted(){return exhausted;}
    }
}
