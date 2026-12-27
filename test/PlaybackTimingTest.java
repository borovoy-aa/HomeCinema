package dev.hck.diag;
public final class PlaybackTimingTest {
    public static void main(String[] args){
        PlaybackTiming t=new PlaybackTiming(0);
        t.bufferingStart(100);t.bufferingEnd(500);t.firstFrame(1000);
        assert t.snapshot(1000).firstFrameMs==1000;
        assert t.snapshot(1000).stallCount==0;
        t.bufferingStart(2000);t.bufferingStart(2100);assert t.snapshot(2500).stallMs==500;
        t.bufferingEnd(3000);t.bufferingStart(4000);t.bufferingEnd(5000);
        var bad=t.snapshot(5000);assert bad.stallCount==2&&bad.stallMs==2000&&bad.advice.equals("lower");
        t.pause(6000);t.bufferingStart(7000);t.bufferingEnd(8000);assert t.snapshot(8000).stallCount==2;
        t.resume(10000);assert t.snapshot(130000).advice.equals("stable");
        t.seek(131000);t.bufferingStart(132000);t.bufferingEnd(133000);
        assert t.snapshot(134000).stableMs==0&&t.snapshot(134000).stallCount==2;
        var decoded=PlaybackTiming.Snapshot.parse(t.snapshot(134000).wire());assert decoded!=null&&decoded.stallMs==2000;
        assert PlaybackTiming.Snapshot.parse("-1:1:0:0:0:0")==null;
        assert PlaybackTiming.Snapshot.parse("1:1:0:2:0:0")==null;
        assert PlaybackTiming.Snapshot.parse("1:1:0:1:20:1")==null;
        System.out.println("Playback timing: first frame, duplicate callback, actual stalls, explicit pause/seek exclusion, stable recovery, strict wire PASS");
    }
}
