package dev.hck.homecinema;

import android.app.ActivityManager;
import android.content.*;
import android.net.TrafficStats;
import android.os.*;
import android.system.Os;
import android.system.OsConstants;
import java.io.*;
import java.util.*;

// Measurement approach follows HomeDroid v2.0.0 Metrics.kt / Device.kt.
// Read only own UID process counters; Android often hides system-wide stats.
// Existing foreground/background sampling only; no identifiers or network addresses in output.
final class DeviceMetrics {
    private final MetricsRate rates=new MetricsRate();
    private final ModuleMetrics modules=new ModuleMetrics();
    private static int[] liveGroups(OwnedProcess[] processes){
        int[] groups=new int[processes.length];
        for(int i=0;i<processes.length;i++){
            OwnedProcess p=processes[i];
            if(p!=null&&p.group>0&&p.alive())groups[i]=p.group;
        }
        return groups;
    }
    Map<String,Object> sample(Context c){return sample(c,false);}
    Map<String,Object> sample(Context c,boolean visibleMonitor){
        Map<String,Object> data=new HashMap<>();
        data.put("sampleMs",SystemClock.elapsedRealtime());
        // PSS is the Android process only, not the visible UID process sum.
        // Avoid Debug's extra work on the service/background sampler.
        if(visibleMonitor)try{
            Debug.MemoryInfo m=new Debug.MemoryInfo();
            Debug.getMemoryInfo(m);
            int pss=m.getTotalPss();
            if(pss>0)data.put("appPssMb",pss/1024.0);
        }catch(Exception ignored){}
        try{
            ActivityManager.MemoryInfo m=new ActivityManager.MemoryInfo();
            c.getSystemService(ActivityManager.class).getMemoryInfo(m);
            data.put("ramFreeMb",m.availMem/1048576);data.put("ramTotalMb",m.totalMem/1048576);
            data.put("lowMemory",m.lowMemory);
        }catch(Exception ignored){}
        data.put("diskFreeMb",c.getFilesDir().getUsableSpace()/1048576);
        data.put("diskTotalMb",c.getFilesDir().getTotalSpace()/1048576);
        try{
            Intent b=c.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if(b!=null){
                int level=b.getIntExtra(BatteryManager.EXTRA_LEVEL,-1),scale=b.getIntExtra(BatteryManager.EXTRA_SCALE,-1);
                if(level>=0&&scale>0)data.put("batteryPercent",level*100/scale);
                int temp=b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE);
                if(temp>0&&temp<1000)data.put("batteryTemp",temp/10.0);
                data.put("charging",b.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0);
            }
        }catch(Exception ignored){}
        try{
            if(Build.VERSION.SDK_INT>=29)data.put("thermal",c.getSystemService(PowerManager.class).getCurrentThermalStatus());
        }catch(Exception ignored){}
        try{
            long hz=Os.sysconf(OsConstants._SC_CLK_TCK);
            int uid=android.os.Process.myUid();
            OwnedProcess[] before=Hub.moduleProcesses();
            int[] groups=liveGroups(before);
            ProcSample proc=Hub.prefs(c).getBoolean("nativeMetrics",true)?NativeMetrics.collect(uid):null;
            data.put("metricsBackend",proc==null?"java":"rust");
            if(proc==null)proc=ProcSample.javaSample(new File("/proc"),uid);
            OwnedProcess[] after=Hub.moduleProcesses();
            for(int i=0;i<groups.length;i++)if(before[i]!=after[i]||after[i]==null||!after[i].alive())groups[i]=0;
            data.put("appProcessCount",proc.count());
            long pageSize=-1;
            try{
                pageSize=Os.sysconf(OsConstants._SC_PAGESIZE);
                Long bytes=proc.rssBytes(pageSize);
                if(bytes!=null)data.put("appRssMb",bytes/1048576L);
            }catch(Exception ignored){}
            long now=SystemClock.elapsedRealtime();int cores=Runtime.getRuntime().availableProcessors();
            data.put("moduleMetrics",modules.sample(proc,groups,now,hz,cores,pageSize));
            MetricsRate.Sample sample=rates.sample(now,proc.ticks,
                TrafficStats.getTotalRxBytes(),TrafficStats.getTotalTxBytes(),hz,cores);
            if(sample.cpu!=null)data.put("appCpu",sample.cpu);
            if(sample.rxMbps!=null)data.put("rxMbps",sample.rxMbps);
            if(sample.txMbps!=null)data.put("txMbps",sample.txMbps);
        }catch(Exception ignored){}
        return data;
    }
}
