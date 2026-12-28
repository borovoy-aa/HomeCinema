package dev.hck.homecinema;
import java.io.*;
import java.nio.file.*;
import java.util.*;

// Host-side smoke through real JNI, followed by a non-gating timing comparison.
// Physical Mi 8 metrics are the eventual acceptance criterion.
public class NativeMetricsTest {
    static ProcSample reference(int uid){return ProcSample.javaSample(new File("/proc"),uid);}
    static void fixtures()throws Exception{
        ProcSample sample=ProcSample.decode(new long[]{1,100,20,500,11,2,200,40,1000,22});
        assert sample!=null&&sample.count()==2&&sample.ticks.get("1:100")==20L;
        assert sample.rssBytes(4096)==1500L*4096&&sample.rssBytes(16384)==1500L*16384;
        assert ProcSample.decode(new long[]{1,100,20,-1,0}).rssBytes(4096)==null;
        assert ProcSample.decode(new long[0]).rssBytes(4096)==null;
        assert ProcSample.decode(new long[]{1,100,20,Long.MAX_VALUE,0}).rssBytes(4096)==null;
        assert ProcSample.decode(new long[]{1,100,20,5,11,1,100,20,6,11})==null;
        Path root=Files.createTempDirectory("node01-proc-java");
        try{
            for(int i=1;i<=3;i++){
                Path dir=Files.createDirectory(root.resolve(""+i));
                Files.writeString(dir.resolve("status"),"Uid:\t"+(i==3?66:55)+"\t0\n");
                String[] f=new String[22];Arrays.fill(f,"0");f[0]="S";f[2]="77";f[11]="10";f[12]="11";f[19]="100";f[21]=""+(i*500);
                Files.writeString(dir.resolve("stat"),i+" (test (x)) "+String.join(" ",f));
            }
            ProcSample java=ProcSample.javaSample(root.toFile(),55);
            assert java.count()==2&&java.rssBytes(4096)==1500L*4096&&java.group(77).count()==2;
            assert java.ticks.get("1:100")==21L&&java.ticks.get("2:100")==21L;
            assert ProcSample.javaSample(root.toFile(),999).rssBytes(4096)==null;
        }finally{
            try(java.util.stream.Stream<Path> all=Files.walk(root)){
                for(Path path:all.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
    }
    // Three paired populations, alternating order and warm-up. Measure the
    // real Java/JNI entry points, not just parsing one preloaded string.
    // Host results are not an Android resource acceptance measurement.
    private static long[] measure(int uid,boolean rust,int n){
        long[] times=new long[n];
        for(int i=0;i<n;i++){
            long start=System.nanoTime();
            ProcSample sample=rust?NativeMetrics.collect(uid):reference(uid);
            times[i]=System.nanoTime()-start;
            if(sample==null||sample.count()==0)throw new AssertionError("Missing sample");
        }
        Arrays.sort(times);
        return times;
    }
    private static double millis(long[] sorted,double quantile){
        return sorted[Math.max(0,(int)Math.ceil(sorted.length*quantile)-1)]/1e6;
    }
    private static void pairedBenchmark(int uid){
        final int n=128;
        measure(uid,false,32);measure(uid,true,32);
        for(int pair=0;pair<3;pair++){
            long[] javaTimes,rustTimes;
            if(pair%2==0){javaTimes=measure(uid,false,n);rustTimes=measure(uid,true,n);}
            else{rustTimes=measure(uid,true,n);javaTimes=measure(uid,false,n);}
            System.out.printf(Locale.ROOT,"P2_HOST pair=%d n=%d java_p50_ms=%.4f java_p95_ms=%.4f rust_p50_ms=%.4f rust_p95_ms=%.4f%n",
              pair+1,n,millis(javaTimes,.5),millis(javaTimes,.95),millis(rustTimes,.5),millis(rustTimes,.95));
        }
    }
    public static void main(String[] args)throws Exception{
        fixtures();
        int uid=Integer.parseInt(args[0]);boolean available=args.length>1;
        ProcSample nativeSample=NativeMetrics.collect(uid);
        if(!available){assert nativeSample==null;System.out.println("Missing native library: safe Java fallback");return;}
        assert nativeSample!=null;
        String prefix=ProcessHandle.current().pid()+":";
        assert nativeSample.ticks.keySet().stream().anyMatch(s->s.startsWith(prefix));
        ProcSample javaSample=reference(uid);
        assert javaSample.ticks.keySet().stream().anyMatch(s->s.startsWith(prefix));
        for(String k:nativeSample.ticks.keySet())if(javaSample.ticks.containsKey(k))assert javaSample.ticks.get(k)>=nativeSample.ticks.get(k);
        assert nativeSample.count()>0;
        Long nativeRss=nativeSample.rssBytes(4096),javaRss=javaSample.rssBytes(4096);
        assert nativeRss!=null&&nativeRss>0&&javaRss!=null&&javaRss>0;
        pairedBenchmark(uid);
        System.out.println("JNI Rust CPU/RSS sampler passed: paired host latency only; physical resource acceptance remains open");
    }
}
