package dev.hck.homecinema;

import java.util.*;

/** Cross-language parity and safety invariants, run with and without JNI. */
public final class HealthPolicyTest {
    static Map<String,Object> sample(int[] v){
        Map<String,Object> m=new HashMap<>();
        if(v[0]>=0)m.put("batteryTemp",v[0]/10.0);
        if(v[1]>=0)m.put("thermal",v[1]);
        if(v[2]>=0)m.put("ramFreeMb",v[2]);
        if(v[3]>=0)m.put("lowMemory",v[3]==1);
        if(v[4]>=0)m.put("diskFreeMb",v[4]);
        if(v[5]>=0)m.put("batteryPercent",v[5]);
        if(v[6]>=0)m.put("charging",v[6]==1);
        if(v[7]>=0)m.put("appCpu",v[7]/10.0);
        return m;
    }
    static int packed(HealthPolicy.Assessment a){return a.warning|(a.critical<<8)|(a.known<<16);}
    public static void main(String[] args){
        boolean nativeExpected=args.length>0;
        Random random=new Random(19);
        int[][] choices={{-1,299,399,400,429,430,449,450,500,1001},{-1,0,2,3,4,6,7},{-1,0,255,256,384,385,512,513,4000},{-1,0,1},{-1,0,256,384,385,1024,1025},{-1,0,10,11,15,16,20,21,100,101},{-1,0,1},{-1,0,849,850,1000,1001}};
        for(int i=0;i<10000;i++){
            int[] v=new int[choices.length];
            for(int j=0;j<v.length;j++)v[j]=choices[j][random.nextInt(choices[j].length)];
            int prev=random.nextInt(64);Map<String,Object> m=sample(v);
            HealthPolicy.Assessment a=HealthPolicy.evaluate(prev,m,true);
            assert a.backend.equals(nativeExpected?"rust":"java"):a.backend;
            assert packed(a)==HealthPolicy.fallback(prev,v):Arrays.toString(v);
            assert (a.warning&a.critical)==0;
            assert ((a.warning|a.critical)&~a.known)==0;
            assert (a.critical&HealthPolicy.CPU)==0;
        }
        HealthGuard g=new HealthGuard();
        assert !g.defers(0,true)&&g.info(0,true).get("severity").equals("unknown");
        g.update(1000,Map.of("batteryTemp",45.0),true);
        assert g.defers(1000,true)&&!g.defers(1000,false);
        assert g.info(1000,true).get("deferred").equals(true);
        g.update(49000,Map.of("batteryTemp",44.0),true);
        assert g.defers(49000,true);
        g.update(97000,Map.of("batteryTemp",42.0),true);
        assert !g.defers(97000,true)&&g.info(97000,true).get("severity").equals("warning");
        g.update(145000,Map.of("ramFreeMb",100,"lowMemory",true),true);
        assert g.defers(145000,true)&&!g.defers(241000,true)&&!g.defers(144999,true);
        assert g.info(241000,true).get("severity").equals("unknown");
        g.update(241000,Map.of(),true);
        assert !g.defers(241000,true);
        assert HealthPolicy.evaluate(0,Map.of("appCpu",Double.NaN,"batteryTemp",Double.POSITIVE_INFINITY),true).known==0;
        System.out.println("Health policy: 10000 parity fixtures, hysteresis, missing sensors, stale expiry, opt-in gate ("+(nativeExpected?"Rust":"Java")+")");
    }
}
