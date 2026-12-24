package dev.hck.homecinema;
import java.util.*;

// Group IDs are internal matching keys only. The published map has fixed
// service names, CPU % of all cores, observed process count and summed RSS.
final class ModuleMetrics {
    static final String[] NAMES={"torr","parser","online"};
    private final MetricsRate[] rates={new MetricsRate(),new MetricsRate(),new MetricsRate()};
    private final int[] last=new int[NAMES.length];

    Map<String,Map<String,Object>> sample(ProcSample proc,int[] groups,long now,long hz,int cores,long pageSize){
        if(groups.length!=NAMES.length)throw new IllegalArgumentException("groups");
        Map<String,Map<String,Object>> result=new LinkedHashMap<>();
        for(int i=0;i<NAMES.length;i++){
            int group=groups[i];
            boolean unique=group>0;
            for(int j=0;j<groups.length;j++)if(j!=i&&groups[j]==group)unique=false;
            ProcSample current=unique?proc.group(group):null;
            if(current==null||current.count()==0){
                if(last[i]!=0){last[i]=0;rates[i]=new MetricsRate();}continue;
            }
            if(last[i]!=group){last[i]=group;rates[i]=new MetricsRate();}
            MetricsRate.Sample rate=rates[i].stableGroupSample(now,current.ticks,hz,cores);
            Map<String,Object> record=new HashMap<>();
            record.put("count",current.count());
            Long rss=current.rssBytes(pageSize);
            if(rss!=null)record.put("rssMb",rss/1048576L);
            if(rate.cpu!=null)record.put("cpu",rate.cpu);
            result.put(NAMES[i],record);
        }
        return result;
    }
}
