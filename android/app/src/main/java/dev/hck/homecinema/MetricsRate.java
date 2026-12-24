package dev.hck.homecinema;
import java.util.*;

// Samples are scoped to visible same-UID processes; the first sample and
// counter resets are unknown rather than fake zero load.
final class MetricsRate {
    static final class Sample {
        final Double cpu,rxMbps,txMbps;
        Sample(Double c,Double r,Double t){cpu=c;rxMbps=r;txMbps=t;}
    }
    private long time=-1,rx=-1,tx=-1;
    private Map<String,Long> ticks=Collections.emptyMap();
    // Group CPU is omitted when group membership changes between samples.
    synchronized Sample stableGroupSample(long now,Map<String,Long> current,long hz,int cores){
        if(!ticks.keySet().equals(current.keySet()))time=-1;
        return sample(now,current,-1,-1,hz,cores);
    }
    synchronized Sample sample(long now,Map<String,Long> current,long recv,long sent,long hz,int cores){
        long dt=now-time;Double c=null,r=null,t=null;
        if(time>=0&&dt>=1000&&dt<=60000){
            long sum=0;int matched=0;
            for(Map.Entry<String,Long> en:current.entrySet()){
                Long old=ticks.get(en.getKey());if(old!=null&&en.getValue()>=old){sum+=en.getValue()-old;matched++;}
            }
            if(matched>0&&hz>0&&cores>0)c=Math.min(100.0,sum*100000.0/hz/dt/cores);
            if(rx>=0&&recv>=rx)r=(recv-rx)*0.008/dt;
            if(tx>=0&&sent>=tx)t=(sent-tx)*0.008/dt;
        }
        time=now;ticks=new HashMap<>(current);rx=recv;tx=sent;
        return new Sample(c,r,t);
    }
}
