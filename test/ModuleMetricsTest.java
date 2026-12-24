package dev.hck.homecinema;
import java.util.*;
public class ModuleMetricsTest {
    static ProcSample data(long t){
        return ProcSample.decode(new long[]{
            1,101,100+t,25600,10, 2,102,200+t,12800,10,
            3,103,50+t,51200,20, 4,104,5000+t,102400,99,
            5,105,50+t,-1,30
        });
    }
    static Map<String,Object> row(Map<String,Map<String,Object>> m,String k){return m.get(k);}
    public static void main(String[] args){
        ModuleMetrics metrics=new ModuleMetrics();
        ProcSample proc=data(0);
        assert proc.count()==5&&proc.rssBytes(4096)==null; // one observed RSS missing
        assert proc.group(10).count()==2&&proc.group(10).rssBytes(4096)==150L*1048576L;
        Map<String,Map<String,Object>> first=metrics.sample(proc,new int[]{10,20,30},1000,100,8,4096);
        assert first.size()==3&&row(first,"torr").get("rssMb").equals(150L);
        assert row(first,"torr").get("count").equals(2)&&!row(first,"torr").containsKey("cpu");
        assert !row(first,"online").containsKey("rssMb");
        Map<String,Map<String,Object>> second=metrics.sample(data(200),new int[]{10,20,30},2000,100,8,4096);
        assert Math.abs((double)row(second,"torr").get("cpu")-50.0)<0.001;
        assert Math.abs((double)row(second,"parser").get("cpu")-25.0)<0.001;
        ProcSample changed=ProcSample.decode(new long[]{1,101,900,25600,10});
        assert !row(metrics.sample(changed,new int[]{10,0,0},2500,100,8,4096),"torr").containsKey("cpu");
        Map<String,Map<String,Object>> collision=metrics.sample(data(400),new int[]{10,10,0},3000,100,8,4096);
        assert collision.isEmpty(); // neither service can claim the same group
        Map<String,Map<String,Object>> restarted=metrics.sample(data(600),new int[]{20,0,999},4000,100,8,4096);
        assert restarted.size()==1&&!row(restarted,"torr").containsKey("cpu");
        assert row(restarted,"torr").get("rssMb").equals(200L);
        assert !restarted.toString().contains("101")&&!restarted.toString().contains("5000");
        System.out.println("Module metrics: observed group RSS, CPU delta, duplicate/missing groups rejected, no raw identifiers");
    }
}
