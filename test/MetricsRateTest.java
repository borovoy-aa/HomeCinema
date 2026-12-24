package dev.hck.homecinema;
import java.util.*;
public class MetricsRateTest {
    public static void main(String[] args){
        MetricsRate rates=new MetricsRate();
        assert rates.sample(1000,Map.of("1:a",100L),1000,2000,100,8).cpu==null;
        MetricsRate.Sample next=rates.sample(2000,Map.of("1:a",500L,"2:b",10000L),1001000,502000,100,8);
        assert Math.abs(next.cpu-50)<0.001;
        assert Math.abs(next.rxMbps-8)<0.001&&Math.abs(next.txMbps-4)<0.001;
        MetricsRate.Sample reset=rates.sample(3000,Map.of("1:new",1L),10,-1,100,8);
        assert reset.cpu==null&&reset.rxMbps==null&&reset.txMbps==null;
        assert rates.sample(100000,Map.of("1:new",1000L),100,200,100,8).cpu==null;
        System.out.println("Metrics sample: first/reset/stale unknown, PID reuse excluded, CPU/network rates verified");
    }
}
