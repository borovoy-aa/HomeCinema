package dev.hck.tv;

import android.content.*;
import java.net.*;
import org.json.*;

public class Enroll extends BroadcastReceiver {
    private static final java.util.concurrent.atomic.AtomicBoolean PROBING=new java.util.concurrent.atomic.AtomicBoolean();
    @Override public void onReceive(Context c,Intent intent){
        if(!"dev.hck.tv.ENROLL".equals(intent.getAction()))return;
        try{
            JSONObject cfg=new JSONObject();
            String host=intent.getStringExtra("host");
            if(!host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")||!InetAddress.getByName(host).isSiteLocalAddress())return;
            cfg.put("host",host);
            for(String k:new String[]{"id","ticket","pin"}){
                String v=intent.getStringExtra(k);
                if(!v.matches(k.equals("id")?"[0-9a-f]{32}":"[0-9a-f]{64}"))return;
                cfg.put(k,v);
            }
            synchronized(Link.ENROLL_LOCK){
                if(!c.getSharedPreferences("hc",0).edit().putString("request",cfg.toString())
                    .putLong("requestAt",System.currentTimeMillis()).commit())return;
                setResultCode(dev.hck.diag.EnrollProbe.STORED);
            }
            // One explicit ADB operation, no background probe loop.
            if(!PROBING.compareAndSet(false,true))return;
            PendingResult pending=goAsync();
            if(pending==null){PROBING.set(false);return;}
            Runnable probe=()->{
                int result=dev.hck.diag.EnrollProbe.UNKNOWN;
                try{
                    result=Link.enrollmentProbe(cfg);
                    if(result==dev.hck.diag.EnrollProbe.PINNED&&Cinema.refreshIfVisible())
                        result=dev.hck.diag.EnrollProbe.REFRESHED;
                }finally{
                    pending.setResultCode(result);
                    pending.finish();PROBING.set(false);
                }
            };
            try{new Thread(probe,"node01-enroll-probe").start();}
            catch(RuntimeException failure){pending.finish();PROBING.set(false);}
        }catch(Exception ignored){}
    }
}
