package dev.hck.homecinema;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.*;
import android.net.wifi.*;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Private, opt-in memory for one confirmed home Wi-Fi. Never starts a search,
 * assigns a profile, or changes the system network. All I/O on UI worker. */
final class RouteMemoryBridge {
    private static final String PREFS="node01_route_memory";
    private static final String KEY="localKey",HOME="network",ENTRIES="entries";
    private RouteMemoryBridge(){}
    private static SharedPreferences prefs(Context c){return c.getApplicationContext().getSharedPreferences(PREFS,Context.MODE_PRIVATE);}
    static boolean permitted(Context c){return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;}
    private static byte[] key(SharedPreferences p,boolean create)throws IOException{
        String existing=p.getString(KEY,"");
        if(existing.isEmpty()&&create){
            byte[] key=new byte[32];new SecureRandom().nextBytes(key);
            if(!p.edit().putString(KEY,android.util.Base64.encodeToString(key,android.util.Base64.NO_WRAP)).commit())throw new IOException("Memory not saved");
            return key;
        }
        try{byte[] bytes=android.util.Base64.decode(existing,android.util.Base64.NO_WRAP);return bytes.length==32?bytes:null;}
        catch(IllegalArgumentException invalid){return null;}
    }
    /** Legacy WifiManager returns the internet-providing WifiInfo. Require one
     * unambiguous default Wi-Fi, check the same snapshot on both sides, and
     * reject redacted identities. No SSID/BSSID is ever persisted or logged. */
    @SuppressWarnings("deprecation")
    private static String current(Context c,byte[] key){
        if(key==null||!permitted(c))return null;
        try{
            NetworkSnapshot before=NetworkSnapshot.read(c);
            if(before.network==null||(before.flags&16)==0||(before.flags&(1|4|32|64))!=0)return null;
            ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
            int wifi=0;
            for(Network n:cm.getAllNetworks()){
                NetworkCapabilities cap=cm.getNetworkCapabilities(n);
                if(cap!=null&&cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))wifi++;
            }
            if(wifi!=1)return null;
            WifiManager wm=c.getApplicationContext().getSystemService(WifiManager.class);
            WifiInfo info=wm==null?null:wm.getConnectionInfo();
            if(info==null||info.getSupplicantState()!=SupplicantState.COMPLETED)return null;
            String opaque=RouteMemory.wifiScope(key,true,info.getSSID(),info.getBSSID(),info.getNetworkId());
            return before.same(NetworkSnapshot.read(c))?opaque:null;
        }catch(Exception unavailable){return null;}
    }
    private static RouteMemory history(SharedPreferences p){
        return new RouteMemory(new RouteMemory.Store(){
            public String read(){return p.getString(ENTRIES,"");}
            public void write(String raw)throws IOException{
                if(!p.edit().putString(ENTRIES,raw).commit())throw new IOException("Memory not saved");
            }
        });
    }
    static synchronized boolean confirmHome(Context c,BooleanSupplier allowed)throws IOException{
        if(!allowed.getAsBoolean())return false;
        SharedPreferences p=prefs(c);String scope=current(c,key(p,true));
        if(scope==null||!allowed.getAsBoolean())return false;
        // A different home network must not inherit any prior permissions.
        if(scope.equals(p.getString(HOME,"")))return true;
        return p.edit().putString(HOME,scope).remove(ENTRIES).commit();
    }
    static synchronized boolean forgetHome(Context c){
        // Remove all scoped consent, recommendation and installation key.
        return prefs(c).edit().clear().commit();
    }
    private static final class Session {
        final SharedPreferences preferences;final byte[] key;final String network;
        Session(SharedPreferences p,byte[] key,String network){this.preferences=p;this.key=key;this.network=network;}
        RouteMemory.Scope scope(ScopedProxyRoute.MemoryIdentity identity){
            return identity==null?null:RouteMemory.scope(key,network,identity.source,identity.config);
        }
        boolean same(Context c){return network.equals(preferences.getString(HOME,""))&&network.equals(current(c,key));}
    }
    private static Session session(Context c)throws IOException{
        SharedPreferences p=prefs(c);String confirmed=p.getString(HOME,"");
        if(confirmed.isEmpty())return null;
        byte[] key=key(p,false);String network=current(c,key);
        return network!=null&&network.equals(confirmed)?new Session(p,key,network):null;
    }
    static synchronized ScopedProxyRoute.MemoryObservation observe(Context c,BooleanSupplier allowed){
        try{
            Session s=session(c);if(s==null||!allowed.getAsBoolean())return null;
            return (identity,source,profile,result)->{
                synchronized(RouteMemoryBridge.class){
                    try{
                        if(allowed.getAsBoolean()&&s.same(c)&&allowed.getAsBoolean())
                            history(s.preferences).observe(s.scope(identity),source,profile,result,System.currentTimeMillis());
                    }catch(Exception ignored){}
                }
            };
        }catch(Exception ignored){return null;}
    }
    static synchronized Map<String,Object> base(Context c){
        Map<String,Object> result=new LinkedHashMap<>();
        try{result.put("enabled",!prefs(c).getString(HOME,"").isEmpty());}catch(Exception corrupted){result.put("enabled",false);}
        result.put("permission",permitted(c));
        try{result.put("current",session(c)!=null);}catch(Exception invalid){result.put("current",false);}
        return result;
    }
    static Map<String,Object> inspect(Context c,ScopedProxyRoute route,int source,String scope,String selection,
                                                    BooleanSupplier allowed,String action,int profile,long at)throws Exception{
        synchronized(SourceSetup.MUTATION){synchronized(RouteMemoryBridge.class){
        Map<String,Object> result=base(c);
        Session s=session(c);if(s==null||!allowed.getAsBoolean())return result;
        ScopedProxyRoute.MemoryIdentity identity=route.memoryIdentity(source,scope,selection);
        if(identity==null||!allowed.getAsBoolean()||!s.same(c))return result;
        RouteMemory.Scope exact=s.scope(identity);RouteMemory store=history(s.preferences);
        long now=System.currentTimeMillis();
        if("forget".equals(action))store.forget(exact);
        if("remember".equals(action)||"revoke".equals(action))
            result.put("changed",store.remember(exact,profile,at,"remember".equals(action),now));
        RouteMemory.Entry row=store.recommend(exact,now);
        if(row!=null&&allowed.getAsBoolean()&&s.same(c)){
            Map<String,Object> summary=row.summary(now);summary.put("successAt",row.successAt);
            result.put("recommendation",summary);
        }
        return result;
        }}
    }
}
