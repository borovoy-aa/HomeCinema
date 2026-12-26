package dev.hck.homecinema;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

/** Read-only alternate recommendation for an already saved public Cardigann.
 * Prowlarr 3.1.0.5799 PUT is full-resource, runs another remote Test and has
 * no compare-and-swap. A concurrent edit could be lost. Never PUT this resource.
 * The only payload tested is a new, unsaved, default catalog definition. */
final class SavedSourceAlternate {
    private static final Set<String> STANDARD=new HashSet<>(Arrays.asList(
        "definitionFile","baseUrl","baseSettings.queryLimit","baseSettings.grabLimit",
        "baseSettings.limitsUnit","baseSettings.queryTimeout",
        "torrentBaseSettings.appMinimumSeeders","torrentBaseSettings.seedRatio",
        "torrentBaseSettings.seedTime","torrentBaseSettings.packSeedTime","torrentBaseSettings.preferMagnetUrl"));
    final int source;final String primary,alternate,primaryHost,alternateHost,token;
    private final JSONObject schema;
    private SavedSourceAlternate(int source,String primary,String alternate,String primaryHost,String alternateHost,
                                 String token,JSONObject schema){
        this.source=source;this.primary=primary;this.alternate=alternate;
        this.primaryHost=primaryHost;this.alternateHost=alternateHost;this.token=token;this.schema=schema;
    }
    static SavedSourceAlternate prepare(JSONObject saved,JSONObject schema){
        try{
            int source=ScopedProxyRoute.positive(saved.opt("id"),Integer.MAX_VALUE);
            if(source==0||!saved.optBoolean("enable")||saved.optString("added").isEmpty()||
               !SourceSetup.supported(saved)||!SourceSetup.supported(schema)||
               !"Cardigann".equals(saved.optString("implementation"))||!"Cardigann".equals(schema.optString("implementation"))||
               !"CardigannSettings".equals(saved.optString("configContract"))||!"CardigannSettings".equals(schema.optString("configContract"))||
               !SourceSetup.id(saved).equals(SourceSetup.id(schema))||!emptyTags(saved)||
               schema.optJSONArray("tags")!=null&&schema.optJSONArray("tags").length()!=0||
               saved.optInt("downloadClientId",0)!=0)return null;
            // Reject *all* custom Cardigann fields, even if apparently empty,
            // because a public indexer may still have cookies/custom auth.
            Map<String,JSONObject> current=fields(saved),fresh=fields(schema);
            if(!current.keySet().equals(fresh.keySet())||!current.containsKey("baseUrl")||
               !current.containsKey("definitionFile"))return null;
            for(String field:current.keySet()){
                if(field.equals("baseUrl"))continue;
                if(!Objects.equals(canonical(current.get(field).opt("value")),canonical(fresh.get(field).opt("value"))))return null;
                Object v=fresh.get(field).opt("value");
                if("definitionFile".equals(field)){
                    if(!schema.optString("definitionName").equals(v))return null;
                }else if(v!=null&&v!=JSONObject.NULL&&!(v instanceof Number)&&!(v instanceof Boolean))return null;
            }
            JSONArray links=schema.optJSONArray("indexerUrls"),savedLinks=saved.optJSONArray("indexerUrls");
            if(links==null||links.length()==0||links.length()>64||savedLinks==null||savedLinks.length()!=links.length()||!canonical(links).equals(canonical(savedLinks)))return null;
            Object value=current.get("baseUrl").opt("value");
            if(value==null||JSONObject.NULL.equals(value))value=links.opt(0);
            if(!(value instanceof String)||!declared(links,(String)value))return null;
            String primary=(String)value,primaryHost=host(primary);
            if(primaryHost==null)return null;
            String alternate=null,alternateHost=null;
            for(int i=0;i<links.length();i++){
                Object raw=links.opt(i);if(!(raw instanceof String))continue;
                String h=host((String)raw);
                if(h!=null&&!primaryHost.equals(h)){alternate=(String)raw;alternateHost=h;break;}
            }
            if(alternate==null)return null;
            String token=digest(canonical(configuration(saved))+"\n"+canonical(configuration(schema))+"\n"+primary+"\n"+alternate);
            return new SavedSourceAlternate(source,primary,alternate,primaryHost,alternateHost,token,new JSONObject(schema.toString()));
        }catch(Exception malformed){return null;}
    }
    private static boolean emptyTags(JSONObject row){JSONArray a=row.optJSONArray("tags");return a!=null&&a.length()==0;}
    private static Map<String,JSONObject> fields(JSONObject row)throws Exception{
        JSONArray values=row.getJSONArray("fields");
        if(values.length()>STANDARD.size())throw new IllegalArgumentException();
        Map<String,JSONObject> out=new TreeMap<>();
        for(int i=0;i<values.length();i++){
            JSONObject field=values.getJSONObject(i);String name=field.optString("name");
            if(!STANDARD.contains(name)||out.put(name,field)!=null)throw new IllegalArgumentException();
        }
        return out;
    }
    private static boolean declared(JSONArray links,String value){
        for(int i=0;i<links.length();i++)if(value.equals(links.opt(i)))return true;
        return false;
    }
    private static String host(String address)throws Exception{
        if(address==null||address.length()>1024)return null;
        URI u=new URI(address);String h=u.getHost();
        if(!"https".equals(u.getScheme())||h==null||u.getRawUserInfo()!=null||u.getRawQuery()!=null||u.getRawFragment()!=null||
            u.getPort()!=-1&&u.getPort()!=443||!h.equals(h.toLowerCase(Locale.ROOT))||h.length()>253)return null;
        // Restrict to ordinary public DNS-shaped names, not an IP literal or local suffix.
        String[] labels=h.split("\\.",-1);if(labels.length<2||!labels[labels.length-1].matches("[a-z][a-z0-9-]*[a-z0-9]|[a-z]{2,}"))return null;
        for(String label:labels)if(!label.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"))return null;
        for(String suffix:new String[]{".localhost",".local",".lan",".internal",".home",".onion",".invalid",".test"})
            if(h.endsWith(suffix))return null;
        return h;
    }
    private static JSONObject configuration(JSONObject raw)throws Exception{
        JSONObject out=new JSONObject(raw.toString());
        // Volatile status/counters do not identify the resource. Full saved
        // settings, tag membership, ID, Added and all actual schema values do.
        out.remove("status");out.remove("presets");out.remove("added");
        if(ScopedProxyRoute.positive(raw.opt("id"),Integer.MAX_VALUE)>0)out.put("added",raw.get("added"));
        return out;
    }
    private static String canonical(Object v)throws Exception{
        if(v==null||v==JSONObject.NULL)return "null";
        if(v instanceof JSONObject){
            JSONObject o=(JSONObject)v;List<String> keys=new ArrayList<>();
            for(Iterator<String> it=o.keys();it.hasNext();)keys.add(it.next());Collections.sort(keys);
            StringBuilder b=new StringBuilder("{");for(String key:keys)b.append(JSONObject.quote(key)).append(':').append(canonical(o.get(key))).append(',');
            return b.append('}').toString();
        }
        if(v instanceof JSONArray){
            JSONArray a=(JSONArray)v;StringBuilder b=new StringBuilder("[");
            for(int i=0;i<a.length();i++)b.append(canonical(a.get(i))).append(',');
            return b.append(']').toString();
        }
        // Use the public Android org.json API, not desktop-only org.json helpers.
        if(v instanceof String)return JSONObject.quote((String)v);
        if(v instanceof Boolean)return v.toString();
        if(v instanceof Number)return JSONObject.numberToString((Number)v);
        throw new IllegalArgumentException("Unsupported JSON value");
    }
    private static String digest(String s)throws Exception{
        byte[] bytes=MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder b=new StringBuilder(64);for(byte value:bytes)b.append(String.format(Locale.ROOT,"%02x",value&255));return b.toString();
    }
    JSONObject testPayload(int appProfile)throws Exception{
        if(appProfile<=0)throw new IllegalArgumentException();
        // Never use or merge saved fields, app profile, download client, name,
        // redirect config, tags, cookies, or masked secrets.
        JSONObject candidate=new JSONObject(schema.toString());
        candidate.remove("id");candidate.remove("status");candidate.remove("presets");
        candidate.put("name","NODE01 check "+UUID.randomUUID().toString()).put("enable",true)
            .put("appProfileId",appProfile).put("downloadClientId",0).put("priority",25).put("tags",new JSONArray());
        fields(candidate).get("baseUrl").put("value",alternate);
        return candidate;
    }
}
