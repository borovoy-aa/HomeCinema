package io.github.seancheung.airplayer.service;
/** GPL-3.0-or-later. Initial measured-device gate: bounded 1080p geometry and access units. */
public final class MediaLimits {
    public static final int MAX_VIDEO_BYTES=1024*1024, MAX_AUDIO_BYTES=256*1024, LONG=1920, SHORT=1088, FPS=30;
    private MediaLimits(){}
    public static boolean dimensions(float w,float h){
        if(!Float.isFinite(w)||!Float.isFinite(h)||w<16||h<16||w!=(int)w||h!=(int)h)return false;
        return Math.max(w,h)<=LONG&&Math.min(w,h)<=SHORT;
    }
    public static boolean video(int bytes){return bytes>0&&bytes<=MAX_VIDEO_BYTES;}
    public static boolean audio(int bytes){return bytes>0&&bytes<=MAX_AUDIO_BYTES;}
}
