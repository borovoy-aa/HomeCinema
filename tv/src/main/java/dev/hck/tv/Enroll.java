package dev.hck.tv;

import android.content.*;
import java.net.*;
import org.json.*;

public class Enroll extends BroadcastReceiver {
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
                if(c.getSharedPreferences("hc",0).edit().putString("request",cfg.toString())
                    .putLong("requestAt",System.currentTimeMillis()).commit())setResultCode(42);
            }
        }catch(Exception ignored){}
    }
}
