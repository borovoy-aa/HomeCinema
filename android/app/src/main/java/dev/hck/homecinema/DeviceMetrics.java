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
    Map<String,Object> sample(Context c){
        Map<String,Object> data=new HashMap<>();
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
            ProcSample proc=Hub.prefs(c).getBoolean("nativeMetrics",true)?NativeMetrics.collect(uid):null;
            data.put("metricsBackend",proc==null?"java":"rust");
            if(proc==null)proc=ProcSample.javaSample(new File("/proc"),uid);
            data.put("appProcessCount",proc.count());
            try{
                Long bytes=proc.rssBytes(Os.sysconf(OsConstants._SC_PAGESIZE));
                if(bytes!=null)data.put("appRssMb",bytes/1048576L);
            }catch(Exception ignored){}
            MetricsRate.Sample sample=rates.sample(SystemClock.elapsedRealtime(),proc.ticks,
                TrafficStats.getTotalRxBytes(),TrafficStats.getTotalTxBytes(),hz,Runtime.getRuntime().availableProcessors());
            if(sample.cpu!=null)data.put("appCpu",sample.cpu);
            if(sample.rxMbps!=null)data.put("rxMbps",sample.rxMbps);
            if(sample.txMbps!=null)data.put("txMbps",sample.txMbps);
        }catch(Exception ignored){}
        return data;
    }
}
