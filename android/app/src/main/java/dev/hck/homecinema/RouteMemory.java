package dev.hck.homecinema;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.json.*;

/** Bounded local recommendation, never a route change or a background query.
 * Inputs are opaque, installation-keyed scope tokens. Raw Wi-Fi data, titles,
 * requests, credentials and source URLs are never stored here. */
final class RouteMemory {
    static final long TTL_MS=7L*24*60*60*1000;
    static final int MAX=24, MAX_TEXT=12*1024;
    interface Store {String read()throws IOException;void write(String raw)throws IOException;}
    private final Store store;
    RouteMemory(Store store){this.store=Objects.requireNonNull(store);}

    private static boolean token(String s){return s!=null&&s.matches("[a-f0-9]{64}");}
    private static String hmac(byte[] key,String... fields)throws GeneralSecurityException{
        if(key==null||key.length!=32)throw new GeneralSecurityException("Local key unavailable");
        Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(key,"HmacSHA256"));
        for(String field:fields){
            byte[] data=field.getBytes(StandardCharsets.UTF_8);
            mac.update(ByteBuffer.allocate(4).putInt(data.length).array());mac.update(data);
        }
        StringBuilder b=new StringBuilder(64);
        final char[] hex="0123456789abcdef".toCharArray();
        for(byte v:mac.doFinal())b.append(hex[(v&255)>>>4]).append(hex[v&15]);
        return b.toString();
    }
    /** Only a confirmed saved Wi-Fi identity qualifies; no guess from IP,
     * subnet, DNS or Android's transient Network handle. Caller must have
     * permission for the unredacted identity and confirm the current network. */
    static String wifiScope(byte[] key,boolean confirmed,String ssid,String bssid,int networkId){
        if(!confirmed||networkId<0||ssid==null||ssid.isEmpty()||ssid.getBytes(StandardCharsets.UTF_8).length>256||
            ssid.equalsIgnoreCase("<unknown ssid>")||ssid.equalsIgnoreCase("\"<unknown ssid>\"")||
            bssid==null||!bssid.matches("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}"))return null;
        String mac=bssid.toLowerCase(Locale.ROOT);
        if(mac.equals("02:00:00:00:00:00")||mac.equals("00:00:00:00:00:00")||
            (Integer.parseInt(mac.substring(0,2),16)&1)!=0)return null;
        try{return hmac(key,"node01-route-network-v1",ssid,mac,Integer.toString(networkId));}
        catch(GeneralSecurityException unavailable){return null;}
    }
    static final class Scope {
        final String network,source,config;
        Scope(String network,String source,String config){
            if(!token(network)||!token(source)||!token(config))throw new IllegalArgumentException("Unconfirmed scope");
            this.network=network;this.source=source;this.config=config;
        }
        boolean sameRecord(Scope other){return network.equals(other.network)&&source.equals(other.source);}
        boolean exact(Scope other){return sameRecord(other)&&config.equals(other.config);}
    }
    static Scope scope(byte[] key,String network,String sourceFingerprint,String configFingerprint){
        if(!token(network)||!token(sourceFingerprint)||!token(configFingerprint))return null;
        try{return new Scope(network,hmac(key,"node01-route-source-v1",sourceFingerprint),
            hmac(key,"node01-route-config-v1",configFingerprint));}
        catch(GeneralSecurityException unavailable){return null;}
    }
    static final class Entry {
        final Scope scope;final int profile;final long successAt;final boolean remembered;
        Entry(Scope scope,int profile,long successAt,boolean remembered){
            this.scope=scope;this.profile=profile;this.successAt=successAt;this.remembered=remembered;
        }
        boolean fresh(long now){return now>=successAt&&now-successAt<TTL_MS;}
        JSONObject encode()throws JSONException{return new JSONObject().put("network",scope.network).put("source",scope.source)
            .put("config",scope.config).put("profile",profile).put("successAt",successAt).put("remembered",remembered);}
        // No source/network token is needed by the UI. The bridge must recheck
        // its original scope and use exact local entry identity on changes.
        Map<String,Object> summary(long now){
            Map<String,Object> result=new LinkedHashMap<>();
            result.put("profile",profile);result.put("ageSeconds",Math.max(0,(now-successAt)/1000));
            result.put("remembered",remembered);result.put("remainingSeconds",Math.max(0,(TTL_MS-(now-successAt))/1000));
            return result;
        }
    }
    private static boolean profile(int n){return n==-1||n>=0&&n<=4||n==6||n==7;}
    private static long number(Object raw,long min,long max)throws IOException{
        if(!(raw instanceof Number))throw new IOException("Malformed history");
        Number n=(Number)raw;long v=n.longValue();
        if(n.doubleValue()!=v||v<min||v>max)throw new IOException("Malformed history");
        return v;
    }
    private List<Entry> read()throws IOException{
        try{
            String raw=store.read();
            if(raw==null||raw.isEmpty())return new ArrayList<>();
            if(raw.length()>MAX_TEXT)throw new IOException("History limit");
            JSONTokener input=new JSONTokener(raw);
            Object decoded=input.nextValue();
            if(!(decoded instanceof JSONObject)||input.nextClean()!=0)throw new IOException("Malformed history");
            JSONObject root=(JSONObject)decoded;
            if(root.length()!=2)throw new IOException("History schema");
            long version=number(root.opt("version"),1,2);
            // Old recommendations predate strict phone-selectability evidence.
            // Suppress, do not erase on read or on unsuccessful observations.
            if(version==1)return new ArrayList<>();
            JSONArray data=root.getJSONArray("entries");
            if(data.length()>MAX)throw new IOException("History limit");
            List<Entry> rows=new ArrayList<>();
            for(int i=0;i<data.length();i++){
                JSONObject row=data.getJSONObject(i);
                if(row.length()!=6||!(row.opt("remembered") instanceof Boolean))throw new IOException("History schema");
                Scope scope=new Scope(row.getString("network"),row.getString("source"),row.getString("config"));
                int n=(int)number(row.opt("profile"),-1,7);long at=number(row.opt("successAt"),1,Long.MAX_VALUE);
                if(!profile(n)||rows.stream().anyMatch(e->e.scope.sameRecord(scope)))throw new IOException("History conflict");
                rows.add(new Entry(scope,n,at,row.getBoolean("remembered")));
            }
            return rows;
        }catch(JSONException|IllegalArgumentException invalid){throw new IOException("History unreadable");}
    }
    private void write(List<Entry> rows)throws IOException{
        try{
            JSONArray data=new JSONArray();for(Entry e:rows)data.put(e.encode());
            String raw=new JSONObject().put("version",2).put("entries",data).toString();
            if(raw.length()>MAX_TEXT||rows.size()>MAX)throw new IOException("History limit");
            store.write(raw);
        }catch(JSONException invalid){throw new IOException("History unreadable");}
    }
    synchronized Entry recommend(Scope scope,long now)throws IOException{
        if(scope==null||now<=0)return null;
        for(Entry e:read())if(e.scope.exact(scope)&&e.fresh(now))return e;
        return null;
    }
    /** Called only after an explicitly authorized native search result has
     * passed the exact source, route and current-network gates. Empty or
     * unusable results may never erase the prior successful recommendation. */
    synchronized Entry observe(Scope scope,int sourceId,int profile,Map<String,Object> result,long now)throws IOException{
        if(scope==null||sourceId<=0||!profile(profile)||now<=0||result==null||!"ok".equals(result.get("status")))return null;
        try{
            if(number(result.get("sourceId"),1,Integer.MAX_VALUE)!=sourceId)return null;
            if(profile==-1?!"direct".equals(result.get("mode")):
                !"embedded".equals(result.get("mode"))||number(result.get("profile"),0,7)!=profile)return null;
            long count=number(result.get("count"),1,10000),inline=number(result.get("inlineCount"),1,10000);
            if(inline>count)return null;
        }catch(IOException malformed){return null;}
        List<Entry> rows=read();
        boolean remembered=false;
        for(Entry e:rows){
            if(e.scope.sameRecord(scope)&&now<e.successAt)return null; // clock regression
            if(e.scope.exact(scope)&&e.fresh(now)&&e.profile==profile)remembered=e.remembered;
        }
        rows.removeIf(e->e.scope.sameRecord(scope)||!e.fresh(now));
        Entry next=new Entry(scope,profile,now,remembered);rows.add(next);
        rows.sort(Comparator.comparingLong(e->e.successAt));
        while(rows.size()>MAX)rows.remove(0);
        write(rows);return next;
    }
    /** Local consent only, not authorization for an automatic external request.
     * A stale entry/replaced profile cannot gain permission. */
    synchronized boolean remember(Scope scope,int expectedProfile,long expectedAt,boolean wanted,long now)throws IOException{
        if(scope==null||!profile(expectedProfile)||now<=0)return false;
        List<Entry> rows=read();
        for(int i=0;i<rows.size();i++){
            Entry e=rows.get(i);
            if(e.scope.exact(scope)&&e.fresh(now)&&e.profile==expectedProfile&&e.successAt==expectedAt){
                if(e.remembered==wanted)return true;
                rows.set(i,new Entry(scope,e.profile,e.successAt,wanted));write(rows);return true;
            }
        }
        return false;
    }
    synchronized boolean forget(Scope scope)throws IOException{
        if(scope==null)return false;
        List<Entry> rows=read();
        if(!rows.removeIf(e->e.scope.sameRecord(scope)))return false;
        write(rows);return true;
    }
}
