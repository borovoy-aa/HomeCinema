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
    final boolean tlsOnly;
    private SavedSourceAlternate(int source,String primary,String alternate,String primaryHost,String alternateHost,
                                 String token,JSONObject schema,boolean tlsOnly){
        this.source=source;this.primary=primary;this.alternate=alternate;
        this.primaryHost=primaryHost;this.alternateHost=alternateHost;this.token=token;this.schema=schema;this.tlsOnly=tlsOnly;
    }
    static SavedSourceAlternate prepare(JSONObject saved,JSONObject schema){return prepare(saved,schema,false);}
    // This second contract authorizes only a TLS socket to the confirmed catalog
    // hostname. In particular it cannot construct or dispatch a Prowlarr Test.
    static SavedSourceAlternate forCatalog(JSONObject saved,JSONObject schema){return prepare(saved,schema,true);}
    private static SavedSourceAlternate prepare(JSONObject saved,JSONObject schema,boolean permitTlsOnly){
        try{
            int source=ScopedProxyRoute.positive(saved.opt("id"),Integer.MAX_VALUE);
            if(source==0||!saved.optBoolean("enable")||saved.optString("added").isEmpty()||
               !SourceSetup.supported(saved)||!SourceSetup.supported(schema)||
               !"Cardigann".equals(saved.optString("implementation"))||!"Cardigann".equals(schema.optString("implementation"))||
               !"CardigannSettings".equals(saved.optString("configContract"))||!"CardigannSettings".equals(schema.optString("configContract"))||
               !SourceSetup.id(saved).equals(SourceSetup.id(schema))||!emptyTags(saved)||
               schema.optJSONArray("tags")!=null&&schema.optJSONArray("tags").length()!=0||
               saved.optInt("downloadClientId",0)!=0)return null;
            Map<String,JSONObject> current=fields(saved,permitTlsOnly),fresh=fields(schema,permitTlsOnly);
            boolean onlyTls=false;
            if(!current.keySet().equals(fresh.keySet())||!current.containsKey("baseUrl")||
               !current.containsKey("definitionFile"))return null;
            for(String field:current.keySet()){
                if(!STANDARD.contains(field)){
                    if(!permitTlsOnly||!safeDisplayControl(field,current.get(field),fresh.get(field)))return null;
                    onlyTls=true;continue;
                }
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
            if(onlyTls&&(saved.optBoolean("redirect")!=schema.optBoolean("redirect")))return null;
            String token=digest((onlyTls?"tls-only-v1\n":"")+canonical(configuration(saved))+"\n"+canonical(configuration(schema))+"\n"+primary+"\n"+alternate);
            return new SavedSourceAlternate(source,primary,alternate,primaryHost,alternateHost,token,onlyTls?null:new JSONObject(schema.toString()),onlyTls);
        }catch(Exception malformed){return null;}
    }
    private static boolean emptyTags(JSONObject row){JSONArray a=row.optJSONArray("tags");return a!=null&&a.length()==0;}
    private static Map<String,JSONObject> fields(JSONObject row,boolean extra)throws Exception{
        JSONArray values=row.getJSONArray("fields");
        if(values.length()>STANDARD.size()+(extra?5:0))throw new IllegalArgumentException();
        Map<String,JSONObject> out=new TreeMap<>();
        for(int i=0;i<values.length();i++){
            JSONObject field=values.getJSONObject(i);String name=field.optString("name");
            if((!extra&&!STANDARD.contains(name))||name.isEmpty()||out.put(name,field)!=null)throw new IllegalArgumentException();
        }
        return out;
    }
    // The pinned Cardigann mapper produces false booleans and numeric *option
    // indexes*, not the YAML option keys. Check both snapshots and precisely
    // known enum order/default. Never copy or display user field values.
    private static boolean safeDisplayControl(String name,JSONObject saved,JSONObject fresh)throws Exception{
        if(!canonical(saved).equals(canonical(fresh))||
            !("normal".equalsIgnoreCase(fresh.optString("privacy","normal"))))return false;
        String type=fresh.optString("type","");
        Object value=fresh.opt("value");
        if("stripcyrillic".equals(name)||"addrussiantotitle".equals(name))
            return "checkbox".equals(type)&&Boolean.FALSE.equals(value);
        if("info_category_8000".equals(name))
            return "info".equals(type)&&value instanceof String&&((String)value).length()<=2048;
        if(!"select".equals(type)||!(value instanceof Integer||value instanceof Long)||
            !("sort".equals(name)||"type".equals(name)))return false;
        JSONArray opts=fresh.optJSONArray("selectOptions");
        if(opts==null||opts.length()<2||opts.length()>8)return false;
        List<String> labels=new ArrayList<>();
        for(int i=0;i<opts.length();i++){
            JSONObject option=opts.getJSONObject(i);Object index=option.opt("value");
            if(!(index instanceof Integer||index instanceof Long)||((Number)index).longValue()!=i||
               !(option.opt("name") instanceof String))return false;
            labels.add(option.getString("name"));
        }
        long selected=((Number)value).longValue();
        if("type".equals(name))return selected==1&&labels.equals(Arrays.asList("asc","desc"));
        return selected==0&&(labels.equals(Arrays.asList("created desc","created asc","seeders desc","seeders asc","size desc","size asc","title desc","title asc"))||
            labels.equals(Arrays.asList("created","title","seeders","size"))||labels.equals(Arrays.asList("created","seeders","title","size")));
    }
    private static final class ProcessProof {
        static final javax.crypto.spec.SecretKeySpec KEY=key();
        private static javax.crypto.spec.SecretKeySpec key(){
            byte[] seed=new byte[32];new java.security.SecureRandom().nextBytes(seed);
            return new javax.crypto.spec.SecretKeySpec(seed,"HmacSHA256");
        }
    }
    private static byte[] proof(String domain,String data)throws Exception{
        javax.crypto.Mac mac=javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(ProcessProof.KEY);
        mac.update(domain.getBytes(StandardCharsets.US_ASCII));mac.update((byte)0);
        return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    }
    // Outside native code only this short-lived pseudorandom token is used.
    // Includes no source URL/query/credentials and intentionally expires on restart.
    static String scopedIdentity(String localIdentity)throws Exception{
        return Base64.getEncoder().encodeToString(proof("catalog-saved-id/v1",localIdentity));
    }
    static String resourceFingerprint(JSONObject saved)throws Exception{
        return scopedIdentity(Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256")
            .digest(saved.toString().getBytes(StandardCharsets.UTF_8))));
    }
    String selectionForEpoch(int epoch)throws Exception{
        if(!tlsOnly)return token;
        // Never expose or log the local network fingerprint. The token grants
        // no access by itself; re-read the live settings/route/epoch at action.
        return epoch>0?hex(proof("catalog-tls-consent/v1",token+"\n"+epoch)):null;
    }
    static int catalogHttpsHosts(JSONObject row){
        Set<String> names=new HashSet<>();JSONArray urls=row==null?null:row.optJSONArray("indexerUrls");
        if(urls==null||urls.length()>64)return 0;
        for(int i=0;i<urls.length();i++)try{Object s=urls.opt(i);String h=s instanceof String?host((String)s):null;if(h!=null)names.add(h);}catch(Exception invalid){/* not a usable catalog host */}
        return names.size();
    }
    static String reason(JSONObject saved,JSONObject schema,SavedSourceAlternate choice){
        try{
            if(saved==null)return "ambiguous_source";
            if(!saved.optBoolean("enable"))return "source_disabled";
            if(!SourceSetup.supported(saved)||!SourceSetup.id(saved).equals(SourceSetup.id(schema))||
               ScopedProxyRoute.positive(saved.opt("id"),Integer.MAX_VALUE)==0||saved.optString("added").isEmpty())
                return "identity_unverified";
            if(!canonical(saved.optJSONArray("indexerUrls")).equals(canonical(schema.optJSONArray("indexerUrls"))))
                return "catalog_addresses_changed";
            if(!emptyTags(saved)||saved.optInt("downloadClientId",0)!=0)return "custom_saved_settings";
            if(choice!=null)return "pinned_api_saved_id_only";
            Map<String,JSONObject> a=fields(saved,true),b=fields(schema,true);
            if(!a.keySet().equals(b.keySet()))return "requires_authorization_or_custom_settings";
            for(String n:a.keySet()){
                if(!STANDARD.contains(n)&&!safeDisplayControl(n,a.get(n),b.get(n)))
                    return safeDisplayControl(n,b.get(n),b.get(n))?"custom_saved_settings":"requires_authorization_or_custom_settings";
                if(!"baseUrl".equals(n)&&!canonical(a.get(n).opt("value")).equals(canonical(b.get(n).opt("value"))))return "custom_saved_settings";
            }
            JSONObject f=a.get("baseUrl");Object v=f==null?null:f.opt("value");
            if(v!=null&&v!=JSONObject.NULL&&(!(v instanceof String)||host((String)v)==null||
               !declared(schema.getJSONArray("indexerUrls"),(String)v)))return "unsafe_address";
            int hosts=catalogHttpsHosts(schema);
            return hosts==1?"no_catalog_alternate":hosts==0?"unsafe_address":"identity_unverified";
        }catch(Exception unverifiable){return "requires_authorization_or_custom_settings";}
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
        return hex(bytes);
    }
    private static String hex(byte[] bytes){
        char[] alphabet="0123456789abcdef".toCharArray(),out=new char[bytes.length*2];
        for(int i=0;i<bytes.length;i++){int v=bytes[i]&255;out[2*i]=alphabet[v>>>4];out[2*i+1]=alphabet[v&15];}
        return new String(out);
    }
    JSONObject testPayload(int appProfile)throws Exception{
        if(tlsOnly||appProfile<=0)throw new IllegalArgumentException();
        // Never use or merge saved fields, app profile, download client, name,
        // redirect config, tags, cookies, or masked secrets.
        JSONObject candidate=new JSONObject(schema.toString());
        candidate.remove("id");candidate.remove("status");candidate.remove("presets");
        candidate.put("name","NODE01 check "+UUID.randomUUID().toString()).put("enable",true)
            .put("appProfileId",appProfile).put("downloadClientId",0).put("priority",25).put("tags",new JSONArray());
        fields(candidate,false).get("baseUrl").put("value",alternate);
        return candidate;
    }
}
