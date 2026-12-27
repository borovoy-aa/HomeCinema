package dev.hck.homecinema;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Debug;
import java.io.InputStream;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** On-demand only: no external request, extra worker, recurring sampler or upload. */
final class AfterUpdateSnapshot {
    private static String hex(byte[] bytes){
        StringBuilder out=new StringBuilder(bytes.length*2);
        for(byte b:bytes)out.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
        return out.toString();
    }
    private static String clip(Context c)throws Exception{
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        byte[] buffer=new byte[8192];
        String[] parts={"360.m3u8","360_0.ts","360_1.ts","360_2.ts","360_3.ts","360_4.ts","360_5.ts"};
        for(String name:parts){
            digest.update(name.getBytes(StandardCharsets.US_ASCII));digest.update((byte)0);
            try(InputStream in=c.getAssets().open("diagnostic-media/"+name)){
                int n,total=0;
                MessageDigest file=MessageDigest.getInstance("SHA-256");
                while((n=in.read(buffer))!=-1){total+=n;if(total>262144)throw new IllegalStateException();file.update(buffer,0,n);}
                if(total==0)throw new IllegalStateException();
                digest.update(file.digest());
            }
        }
        return hex(digest.digest());
    }
    static Map<String,Object> read(Context c,String tv,boolean capture){
        try{
            SharedPreferences p=Hub.prefs(c);
            if(tv==null||!tv.matches("[a-f0-9]{32}"))return Collections.singletonMap("status","choose_tv");
            String key=p.getString("key."+tv,"");
            if(!key.matches("[a-f0-9]{64}"))return Collections.singletonMap("status","unavailable");
            Map<String,Object> state=ViewingCheckSnapshot.read(c,tv,false);
            if(!"ok".equals(state.get("status"))||!Boolean.TRUE.equals(state.get("serverReady"))||
                !Boolean.TRUE.equals(state.get("tvRecent"))||!"confirmed".equals(state.get("profileState"))||
                !(state.get("tvCode") instanceof Number)||!key.equals(p.getString("key."+tv,"")))
                return Collections.singletonMap("status","unavailable");
            Map<String,Object> out=new LinkedHashMap<>();
            out.put("status","ok");
            // Per-install comparison identity, not a MAC/address/device name or binding token.
            out.put("identity",hex(MessageDigest.getInstance("SHA-256").digest(("after-update-v1:"+tv+":"+key).getBytes(StandardCharsets.US_ASCII))));
            out.put("clip",clip(c));
            for(String name:new String[]{"phoneCode","tvCode","networkEpoch","profileRevision","gatewayGeneration"})out.put(name,state.get(name));
            if(state.get("localPlayback") instanceof Map)out.put("localPlayback",state.get("localPlayback"));
            if(capture)try{
                Debug.MemoryInfo mem=new Debug.MemoryInfo();Debug.getMemoryInfo(mem);int pss=mem.getTotalPss();
                if(pss>0)out.put("phonePssKb",pss);
            }catch(RuntimeException ignored){}
            if(!key.equals(p.getString("key."+tv,""))||!state.get("networkEpoch").equals(NetworkDoctor.stamp(c))||
                !state.get("gatewayGeneration").equals(Hub.snapshot().gatewayGeneration)||
                !state.get("profileRevision").equals(Hub.profileReads.header(p.getString("config","{}")).revision))return Collections.singletonMap("status","changed");
            return out;
        }catch(Exception unavailable){return Collections.singletonMap("status","unavailable");}
    }
    // Separate bounded local store: no profile/history export or diagnostic log.
    static SharedPreferences storage(Context c){return c.getSharedPreferences("after_update_local_v1",Context.MODE_PRIVATE);}
}
