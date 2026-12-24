package dev.hck.homecinema;

import java.util.*;

/** Pure decision boundary. Java fallback has exactly the Rust thresholds. */
final class HealthPolicy {
    static final int TEMP=1,THERMAL=2,RAM=4,DISK=8,BATTERY=16,CPU=32,MASK=63;
    private static volatile boolean usable;
    static {
        try{System.loadLibrary("node_metrics");usable=true;}
        catch(LinkageError|SecurityException ignored){usable=false;}
    }
    private static native int evaluateNative(int previous,int temp,int thermal,int ram,int low,int disk,int battery,int charging,int cpu);
    static final class Assessment {
        final int warning,critical,known;
        final String backend;
        Assessment(int packed,String backend){
            warning=packed&MASK;critical=(packed>>>8)&MASK;known=(packed>>>16)&MASK;this.backend=backend;
        }
        String severity(){return critical!=0?"critical":warning!=0?"warning":known==0?"unknown":known==MASK?"ok":"partial";}
        static Assessment unknown(){return new Assessment(0,"—");}
    }
    static Assessment evaluate(int previous,Map<String,Object> sample,boolean nativeEnabled){
        int[] values={number(sample,"batteryTemp",10),number(sample,"thermal",1),number(sample,"ramFreeMb",1),
            flag(sample,"lowMemory"),number(sample,"diskFreeMb",1),number(sample,"batteryPercent",1),
            flag(sample,"charging"),number(sample,"appCpu",10)};
        if(nativeEnabled&&usable){
            try{
                int p=evaluateNative(previous,values[0],values[1],values[2],values[3],values[4],values[5],values[6],values[7]);
                if((p&~0x3f3f3f)==0)return new Assessment(p,"rust");
            }catch(LinkageError e){usable=false;}catch(RuntimeException ignored){}
        }
        return new Assessment(fallback(previous,values),"java");
    }
    private static int number(Map<String,Object> sample,String key,int factor){
        Object raw=sample.get(key);
        if(!(raw instanceof Number))return -1;
        double d=((Number)raw).doubleValue()*factor;
        return Double.isFinite(d)&&d>=0&&d<=Integer.MAX_VALUE?(int)Math.round(d):-1;
    }
    private static int flag(Map<String,Object> sample,String key){
        Object b=sample.get(key);return b instanceof Boolean?(Boolean.TRUE.equals(b)?1:0):-1;
    }
    private static boolean in(int n,int max){return n>=0&&n<=max;}
    private static int bits(int flag,boolean known,boolean warn,boolean severe){
        return !known?0:(flag<<16)|(severe?flag<<8:warn?flag:0);
    }
    static int fallback(int prev,int[] v){
        int t=v[0],thermal=v[1],ram=v[2],low=v[3],disk=v[4],battery=v[5],charging=v[6],cpu=v[7];
        return bits(TEMP,in(t,1000),t>=400,t>=((prev&TEMP)!=0?430:450))
            |bits(THERMAL,in(thermal,6),thermal>=3,thermal>=((prev&THERMAL)!=0?3:4))
            |bits(RAM,ram>=0||in(low,1),low==1||in(ram,512),low==1||in(ram,(prev&RAM)!=0?384:256))
            |bits(DISK,disk>=0,in(disk,1024),in(disk,(prev&DISK)!=0?384:256))
            |bits(BATTERY,in(battery,100)&&in(charging,1),charging==0&&battery<=20,charging==0&&battery<=((prev&BATTERY)!=0?15:10))
            |bits(CPU,in(cpu,1000),cpu>=850,false);
    }
}
