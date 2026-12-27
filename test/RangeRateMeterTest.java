package dev.hck.diag;
public final class RangeRateMeterTest {
    public static void main(String[] args){
        RangeRateMeter meter=new RangeRateMeter();int full=512*1024;
        meter.complete(full-1,0,1200);assert meter.snapshot(1200).isEmpty();
        for(int i=0;i<12;i++)meter.complete(full,1000+i*400L,1300+i*400L);
        String snapshot=meter.snapshot(6100);
        assert snapshot.split(",").length==3:snapshot;
        for(String w:snapshot.split(","))assert w.startsWith("2097152:1200:"):w;
        assert meter.snapshot(70000).isEmpty();
        meter.complete(full,100000,100400);
        meter.complete(full,102000,102400); // long idle gap: not comparable
        meter.complete(full,102500,102900);
        assert meter.snapshot(103000).isEmpty();
        meter.complete(full,103000,103400);
        assert meter.snapshot(103400).startsWith("1572864:1200:");
        meter.complete(full,90000,90300); // clock went backwards
        // The finished window lies in future relative to the new clock.
        assert meter.snapshot(90300).isEmpty();
        RangeRateMeter dynamic=new RangeRateMeter();
        long now=1000;
        for(int i=0;i<12;i++){dynamic.complete(full,now,now+300);now+=400;}
        String stable=dynamic.snapshot(now);
        assert stable.split(",").length==3;
        for(int i=0;i<3;i++){dynamic.complete(full,now,now+1200);now+=1300;}
        String slow=dynamic.snapshot(now);
        assert slow.split(",").length==3;
        for(String w:slow.split(","))assert w.startsWith("524288:1200:"):w;
        for(int i=0;i<12;i++){dynamic.complete(full,now,now+300);now+=400;}
        String recovered=dynamic.snapshot(now);
        assert recovered.split(",").length==3;
        for(String w:recovered.split(","))assert w.startsWith("2097152:1200:"):w;
        System.out.println("Range meter: full payload only, bounded 3 windows, active transfer time, gap and stale handling PASS");
    }
}
