package io.github.seancheung.airplayer.service;
public final class MediaLimitsTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args){
        check(MediaLimits.dimensions(1920,1080)&&MediaLimits.dimensions(1080,1920)&&MediaLimits.dimensions(1920,1088));
        check(!MediaLimits.dimensions(3840,2160)&&!MediaLimits.dimensions(1920,1089)&&!MediaLimits.dimensions(0,1080));
        check(!MediaLimits.dimensions(Float.NaN,100)&&!MediaLimits.dimensions(Float.POSITIVE_INFINITY,100));
        check(!MediaLimits.dimensions(100.5f,100)&&!MediaLimits.dimensions(16,Float.MAX_VALUE));
        check(MediaLimits.video(1024*1024)&&!MediaLimits.video(1024*1024+1)&&!MediaLimits.video(0));
        check(MediaLimits.audio(256*1024)&&!MediaLimits.audio(256*1024+1));
        System.out.println("Media limits: 1080p/rotation, finite bounded dimensions, bounded access units");
    }
}
