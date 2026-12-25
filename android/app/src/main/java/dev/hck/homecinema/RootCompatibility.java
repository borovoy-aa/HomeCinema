package dev.hck.homecinema;

import java.util.LinkedHashMap;
import java.util.Map;

/** Explicit, unprivileged visibility hints. Never runs su, nfqws2-ctl or a shell. */
final class RootCompatibility {
    static final String CONTROLLER="/system/bin/nfqws2-ctl";
    static final String QUEUE="/proc/net/netfilter/nfnetlink_queue";
    private static final String[] SU_HINTS={"/system/bin/su","/system/xbin/su","/sbin/su"};

    enum Visibility {
        VISIBLE("visible"),NOT_VISIBLE("not_visible"),UNKNOWN("unknown");
        final String wire;
        Visibility(String wire){this.wire=wire;}
    }
    interface Probe { Visibility stat(String path); }

    private static Visibility read(Probe probe,String path){
        try{
            Visibility v=probe.stat(path);
            return v==null?Visibility.UNKNOWN:v;
        }catch(RuntimeException ignored){return Visibility.UNKNOWN;}
    }
    private static Visibility suHint(Probe probe){
        boolean unknown=false;
        for(String path:SU_HINTS){
            Visibility v=read(probe,path);
            if(v==Visibility.VISIBLE)return v;
            unknown|=v==Visibility.UNKNOWN;
        }
        return unknown?Visibility.UNKNOWN:Visibility.NOT_VISIBLE;
    }
    static Map<String,Object> inspect(int sdk,String[] abis,Probe probe){
        String abi="unknown";
        if(abis!=null)for(String candidate:abis){
            if("arm64-v8a".equals(candidate)||"armeabi-v7a".equals(candidate)
                ||"x86_64".equals(candidate)||"x86".equals(candidate)){abi=candidate;break;}
        }
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("sdk",sdk>0&&sdk<1000?sdk:0);
        out.put("abi",abi);
        out.put("controller",read(probe,CONTROLLER).wire);
        out.put("su",suHint(probe).wire);
        out.put("queue",read(probe,QUEUE).wire);
        // Existence in this app's mount namespace is not trust, root permission,
        // kernel compatibility, module enablement or proof of any traffic route.
        return out;
    }
}
