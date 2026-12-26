package dev.hck.homecinema;

import dev.hck.diag.ContentPlaybackReport;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;

/** One current authenticated player attempt per TV/gateway, with no external
 * URL, title, source credential or device identifier in exported evidence. */
final class ContentPlaybackEvidence {
    private static final SecureRandom RANDOM=new SecureRandom();
    static final long RUN_MS=50000,FRESH_MS=150000;
    final String token,key;
    final int attemptId,revision,epoch,engine,format;
    final long started;
    private long complete=-1;
    private int outcome,mask,frames,width,height,failure,http,elapsed;
    ContentPlaybackEvidence(String key,int revision,int epoch,int engine,int format,long started){
        this.key=key;this.revision=revision;this.epoch=epoch;this.engine=engine;this.format=format;this.started=started;
        byte[] bytes=new byte[16];RANDOM.nextBytes(bytes);StringBuilder text=new StringBuilder(32);
        for(byte b:bytes)text.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
        token=text.toString();attemptId=RANDOM.nextInt(999999999)+1;
    }
    boolean scope(String key,int revision,int epoch){return this.key.equals(key)&&this.revision==revision&&this.epoch==epoch;}
    synchronized boolean finish(String key,String token,int revision,int epoch,int outcome,int mask,int frames,int width,int height,int failure,int http,int elapsed,long now){
        if(complete>=0||!this.token.equals(token)||!scope(key,revision,epoch)||now<started||now-started>RUN_MS||
            !ContentPlaybackReport.result(format,outcome,mask,frames,width,height,failure,http,elapsed))return false;
        this.outcome=outcome;this.mask=mask;this.frames=frames;this.width=width;this.height=height;
        this.failure=failure;this.http=http;this.elapsed=elapsed;complete=now;return true;
    }
    synchronized boolean visible(String key,long now){return this.key.equals(key)&&(complete<0?now>=started&&now-started<=RUN_MS:now>=complete&&now-complete<=FRESH_MS);}
    synchronized Map<String,Object> snapshot(String key,int revision,int epoch,long now){
        if(!scope(key,revision,epoch)||!visible(key,now))return null;
        Map<String,Object> result=new LinkedHashMap<>();result.put("schemaVersion",1);result.put("attemptId",attemptId);
        result.put("format",format);result.put("engine",engine);
        result.put("status",complete<0?"checking":outcome==1?"player_frames":outcome==2?"decoded":outcome==3?"failed":outcome==4?"unverified":"cancelled");
        if(complete>=0){result.put("stageMask",mask);result.put("frames",frames);result.put("width",width);result.put("height",height);
            result.put("failure",failure);result.put("http",http);result.put("elapsedMs",elapsed);}
        return result;
    }
}
