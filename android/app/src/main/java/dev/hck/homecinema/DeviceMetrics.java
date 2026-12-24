package dev.hck.homecinema;

import android.app.ActivityManager;
import android.content.*;
import android.net.TrafficStats;
import android.os.*;
import android.system.Os;
import android.system.OsConstants;
import java.io.*;
import java.nio.file.Files;
import java.util.*;

// Measurement approach follows HomeDroid v2.0.0 Metrics.kt / Device.kt.
// Read only own UID process counters; Android often hides system-wide stats.
// No continuous history, no background polling, no identifiers or network addresses.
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
            Map<String,Long> ticks=Hub.prefs(c).getBoolean("nativeMetrics",true)?NativeMetrics.collect(android.os.Process.myUid()):null;
            data.put("metricsBackend",ticks==null?"java":"rust");
            if(ticks==null)ticks=cpuTicks();
            MetricsRate.Sample sample=rates.sample(SystemClock.elapsedRealtime(),ticks,
                TrafficStats.getTotalRxBytes(),TrafficStats.getTotalTxBytes(),hz,Runtime.getRuntime().availableProcessors());
            if(sample.cpu!=null)data.put("appCpu",sample.cpu);
            if(sample.rxMbps!=null)data.put("rxMbps",sample.rxMbps);
            if(sample.txMbps!=null)data.put("txMbps",sample.txMbps);
        }catch(Exception ignored){}
        return data;
    }
    private static Map<String,Long> cpuTicks(){
        Map<String,Long> counts=new HashMap<>();
        File[] dirs=new File("/proc").listFiles();if(dirs==null)return counts;
        String uid=Integer.toString(android.os.Process.myUid());
        for(File p:dirs){
            String pid=p.getName();if(!pid.matches("[0-9]+"))continue;
            try{
                String status=new String(Files.readAllBytes(new File(p,"status").toPath()),java.nio.charset.StandardCharsets.UTF_8);
                String own=null;
                for(String line:status.split("\\R"))if(line.startsWith("Uid:")){own=line.substring(4).trim().split("\\s+")[0];break;}
                if(!uid.equals(own))continue;
                String stat=new String(Files.readAllBytes(new File(p,"stat").toPath()),java.nio.charset.StandardCharsets.UTF_8);
                String[] f=stat.substring(stat.lastIndexOf(')')+1).trim().split("\\s+");
                if(f.length>19)counts.put(pid+":"+f[19],Long.parseLong(f[11])+Long.parseLong(f[12]));
            }catch(Exception ignored){}
        }
        return counts;
    }
}
