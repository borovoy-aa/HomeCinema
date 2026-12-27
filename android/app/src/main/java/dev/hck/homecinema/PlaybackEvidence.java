package dev.hck.homecinema;

import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;

/** Volatile, per-authenticated television proof of the fixed local synthetic clip.
 * No content identifiers, remote URLs or network traffic outside the local gateway. */
final class PlaybackEvidence {
    static final long RUN_MS=45000, FRESH_MS=150000;
    private static final SecureRandom RANDOM=new SecureRandom();
    final String key, token;
    final int height, profileRevision, networkEpoch;
    final boolean benchmark;
    private int firstFrameMs=-1,stallCount=-1,stallMs=-1,tvPssKb=-1;
    final int attemptId;
    final long started;
    private boolean manifest, segment;
    private int benchmarkSegments;
    private int outcome, frames;
    private long complete=-1;
    PlaybackEvidence(String key,int height,long now){this(key,height,now,0,0);}
    PlaybackEvidence(String key,int height,long now,int revision,int epoch){
        this(key,height,now,revision,epoch,false);
    }
    PlaybackEvidence(String key,int height,long now,int revision,int epoch,boolean benchmark){
        this.benchmark=benchmark;this.key=key;this.height=height;started=now;profileRevision=revision;networkEpoch=epoch;
        // Independent, report-safe label. Never export the command token or peer key.
        attemptId=RANDOM.nextInt(999999999)+1;
        byte[] bytes=new byte[16];RANDOM.nextBytes(bytes);
        StringBuilder hex=new StringBuilder(32);
        for(byte b:bytes)hex.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
        token=hex.toString();
    }
    boolean context(int revision,int epoch){return profileRevision==revision&&networkEpoch==epoch;}
    static boolean validHeight(int h){return h==360||h==1080||h==2160;}
    private boolean running(String k,String t,long now){
        return complete<0&&key.equals(k)&&token.equals(t)&&now>=started&&now-started<=RUN_MS;
    }
    synchronized boolean permits(String k,String t,String name,long now){
        return running(k,t,now)&&dev.hck.diag.DiagnosticMedia.allowed(name)
            &&dev.hck.diag.DiagnosticMedia.kind(name)==height;
    }
    synchronized void delivered(String k,String t,String name,long now){
        if(!permits(k,t,name,now))return;
        if(name.endsWith(".m3u8"))manifest=true;
        else {
            segment=true;
            if(benchmark&&name.matches("360_[0-5]\\.ts"))benchmarkSegments|=1<<(name.charAt(4)-'0');
        }
    }
    synchronized boolean finish(String k,String t,int code,int count,long now){
        if(benchmark&&code<=2)return false;
        if(!running(k,t,now)||code<1||code>5||count<0||count>10000)return false;
        // 1: distinct presented frames; 2: decoded counter + clock progressed.
        // Both require successful same-attempt manifest and segment transfer.
        if(code<=2&&(!manifest||!segment||count<2))return false;
        if(code>=3&&count!=0)return false;
        outcome=code;frames=count;complete=now;return true;
    }
    synchronized boolean finishBenchmark(String k,String t,int count,int first,int stalls,int wait,int pss,long now){
        // Full fixed six-second, 360p trial; only presented-frame callbacks.
        // Old quick-test reports cannot fabricate a full measurement.
        if(!benchmark||height!=360||!running(k,t,now)||!manifest||benchmarkSegments!=63||count<2||count>10000||
            first<0||first>32000||stalls<0||stalls>100||wait<0||wait>32000||
            (stalls==0&&wait!=0)||first+wait+5000L>now-started||pss<-1||pss==0||pss>16*1024*1024)return false;
        firstFrameMs=first;stallCount=stalls;stallMs=wait;tvPssKb=pss>0?pss:-1;
        outcome=1;frames=count;complete=now;return true;
    }
    synchronized boolean visible(String k,long now){
        if(!key.equals(k))return false;
        return complete<0?now>=started&&now-started<=RUN_MS:now>=complete&&now-complete<=FRESH_MS;
    }
    synchronized Map<String,Object> snapshot(String k,long now){
        if(!visible(k,now))return null;
        Map<String,Object> result=new LinkedHashMap<>();
        if(complete<0){
            if(now<started||now-started>RUN_MS)return null;
            result.put("status","checking");
        }else{
            if(now<complete||now-complete>FRESH_MS)return null;
            result.put("status",outcome==1?"presented":outcome==2?"decoded":outcome==3?"failed":outcome==4?"unverified":"cancelled");
            result.put("frames",frames);result.put("ageMs",now-complete);
        }
        if(benchmark){
            result.put("benchmarkVersion",1);
            if(firstFrameMs>=0){
                result.put("firstFrameMs",firstFrameMs);
                result.put("stallCount",stallCount);result.put("stallMs",stallMs);
                if(tvPssKb>0)result.put("tvPssKb",tvPssKb);
            }
        }
        result.put("height",height);
        result.put("schemaVersion",1);
        result.put("attemptId",attemptId);
        // A successful HTTP preparation is not proof of receipt; only the
        // authenticated player frame callback can establish local playback.
        result.put("manifestPrepared",manifest);
        result.put("segmentPrepared",segment);
        if(complete>=0)result.put("elapsedMs",complete-started);
        return result;
    }
}
