package dev.hck.homecinema;
import java.io.*;
import java.nio.file.*;
import java.util.*;

// Host-side smoke through real JNI, followed by a non-gating timing comparison.
// Physical Mi 8 metrics are the eventual acceptance criterion.
public class NativeMetricsTest {
    static Map<String,Long> reference(int uid){
        Map<String,Long> result=new HashMap<>();
        File[] dirs=new File("/proc").listFiles();if(dirs==null)return result;
        for(File p:dirs){
            String pid=p.getName();if(!pid.matches("[0-9]+"))continue;
            try{
                String status=Files.readString(new File(p,"status").toPath()),own=null;
                for(String line:status.split("\\R"))if(line.startsWith("Uid:")){own=line.substring(4).trim().split("\\s+")[0];break;}
                if(!Integer.toString(uid).equals(own))continue;
                String stat=Files.readString(new File(p,"stat").toPath());
                String[] f=stat.substring(stat.lastIndexOf(')')+1).trim().split("\\s+");
                if(f.length>19)result.put(pid+":"+f[19],Long.parseLong(f[11])+Long.parseLong(f[12]));
            }catch(Exception ignored){}
        }
        return result;
    }
    public static void main(String[] args){
        int uid=Integer.parseInt(args[0]);boolean available=args.length>1;
        Map<String,Long> nativeSample=NativeMetrics.collect(uid);
        if(!available){assert nativeSample==null;System.out.println("Missing native library: safe Java fallback");return;}
        assert nativeSample!=null;
        String prefix=ProcessHandle.current().pid()+":";
        assert nativeSample.keySet().stream().anyMatch(s->s.startsWith(prefix));
        Map<String,Long> javaSample=reference(uid);
        assert javaSample.keySet().stream().anyMatch(s->s.startsWith(prefix));
        for(String k:nativeSample.keySet())if(javaSample.containsKey(k))assert javaSample.get(k)>=nativeSample.get(k);
        int n=50;long t=System.nanoTime();for(int i=0;i<n;i++)reference(uid);long javaTime=System.nanoTime()-t;
        t=System.nanoTime();for(int i=0;i<n;i++)NativeMetrics.collect(uid);long rustTime=System.nanoTime()-t;
        System.out.printf(Locale.ROOT,"JNI Rust sampler passed; Java %.3f ms/sample vs Rust %.3f ms/sample (host only)%n",javaTime/1e6/n,rustTime/1e6/n);
    }
}
