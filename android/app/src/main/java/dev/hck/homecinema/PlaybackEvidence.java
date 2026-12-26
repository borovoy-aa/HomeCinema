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
    final int height;
    final long started;
    private boolean manifest, segment;
    private int outcome, frames;
    private long complete=-1;
    PlaybackEvidence(String key,int height,long now){
        this.key=key;this.height=height;started=now;
        byte[] bytes=new byte[16];RANDOM.nextBytes(bytes);
        StringBuilder hex=new StringBuilder(32);
        for(byte b:bytes)hex.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
        token=hex.toString();
    }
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
        else segment=true;
    }
    synchronized boolean finish(String k,String t,int code,int count,long now){
        if(!running(k,t,now)||code<1||code>5||count<0||count>10000)return false;
        // 1: distinct presented frames; 2: decoded counter + clock progressed.
        // Both require successful same-attempt manifest and segment transfer.
        if(code<=2&&(!manifest||!segment||count<2))return false;
        if(code>=3&&count!=0)return false;
        outcome=code;frames=count;complete=now;return true;
    }
    synchronized Map<String,Object> snapshot(String k,long now){
        if(!key.equals(k))return null;
        Map<String,Object> result=new LinkedHashMap<>();
        if(complete<0){
            if(now<started||now-started>RUN_MS)return null;
            result.put("status","checking");
        }else{
            if(now<complete||now-complete>FRESH_MS)return null;
            result.put("status",outcome==1?"presented":outcome==2?"decoded":outcome==3?"failed":outcome==4?"unverified":"cancelled");
            result.put("frames",frames);result.put("ageMs",now-complete);
        }
        result.put("height",height);
        return result;
    }
}
