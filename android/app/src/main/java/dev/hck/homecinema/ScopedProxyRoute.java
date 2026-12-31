package dev.hck.homecinema;

import dev.hck.diag.ReadBudget;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

/** One explicitly selected local SOCKS5 profile, owned by NODE01 via an
 * unpredictable tag and provider name. No global proxy or full indexer PUT.
 * All remote mutations are preceded by a durable intent and checked afterwards.
 * Prowlarr has no cross-request compare-and-swap: refuse unexpected ownership
 * or membership on readback, and never retry/overwrite another user's changes. */
final class ScopedProxyRoute {
    static final String VERSION="3.1.0.5799";
    private static final String PREFIX="node01-socks5-";
    private static final String V="/api/v1/";
    private static final String TAG=V+"tag",DETAIL=TAG+"/detail",INDEX=V+"indexer",PROXY=V+"indexerproxy";
    private static final String MARKER=PREFIX+"[0-9a-f]{32}";
    interface Api {
        String request(String method,String path,JSONObject body)throws Exception;
        // A host configuration snapshot is separate from indexer tags. Only
        // this three-state observation may leave the local API adapter.
        default void checkSearchAdmission()throws LocalHttpStatus{}
        default String globalProxyState(){return "unknown";}
        default SearchResults.LinkSummary links(JSONArray rows)throws Exception{return SearchResults.links(rows);}
    }
    interface Store {String read()throws Exception;void write(String value)throws Exception;}
    interface Inventory {List<String> readAll()throws Exception;}
    private final Inventory inventory;
    private final Api api;
    private final Store store;
    private final String binding;
    private final EmbeddedEngine engine;
    /** App-owned session credentials never cross the MethodChannel or journal. */
    static final class Lease {
        final int port,profile;
        final String username,password,host;
        Lease(int port,int profile,String username,String password,String host) {
            this.port=port;this.profile=profile;this.username=username;this.password=password;this.host=host;
        }
        boolean valid(){
            return port>=1&&port<=65535&&EmbeddedByeDpi.validScopedProfile(profile)&&username!=null&&username.matches("node01-[a-f0-9]{32}")&&
                password!=null&&password.matches("[a-f0-9]{64}")&&host!=null&&dnsHost(host);
        }
    }
    interface EmbeddedEngine {
        Lease start(int profile,String host)throws Exception;
        Lease current();
        default Lease usableForSearch(){return current();}
        void stop()throws Exception;
        // Existing fixture engines remain source-compatible; production uses
        // exact owned markers, never a representative lease from another slot.
        default Lease start(String marker,int profile,String host)throws Exception{return start(profile,host);}
        default Lease current(String marker)throws Exception{return current();}
        default Lease usableForSearch(String marker)throws Exception{return usableForSearch();}
        default Lease peek(String marker)throws Exception{return null;} // no fallback to potentially mutating current()
        default void stop(String marker)throws Exception{stop();}
    }
    ScopedProxyRoute(Api api,Store store,String parserKey)throws Exception{this(api,store,parserKey,null);}
    ScopedProxyRoute(Api api,Store store,String parserKey,EmbeddedEngine engine)throws Exception{
        this(api,store,parserKey,engine,null);
    }
    ScopedProxyRoute(Api api,Store store,String parserKey,EmbeddedEngine engine,Inventory inventory)throws Exception{
        this.api=api;this.store=store;this.engine=engine;this.inventory=inventory;binding=parserBinding(parserKey);
    }
    static String parserBinding(String parserKey)throws Exception{
        if(parserKey==null||!parserKey.matches("[0-9a-fA-F]{32}"))throw new IOException("Local API key");
        return hash(parserKey);
    }
    static ScopedRouteSlots.Identity slotIdentity(String raw)throws Exception{
        Journal j=Journal.parse(raw);
        return new ScopedRouteSlots.Identity(j.marker,j.binding,j.source,j.port,j.username,j.credentialHash,j.hostHash,j.profile);
    }
    static int positive(Object raw,int max){
        if(!(raw instanceof Number))return 0;
        Number value=(Number)raw;long n=value.longValue();
        return n>0&&n<=max&&value.doubleValue()==n?(int)n:0;
    }
    private static int id(JSONObject row)throws Exception{
        int id=positive(row.opt("id"),Integer.MAX_VALUE);
        if(id==0)throw new IOException("Invalid id");return id;
    }
    private static int boundInt(JSONObject row,String key,int max,boolean zeroAllowed)throws Exception{
        Object raw=row.opt(key);
        if(zeroAllowed&&raw instanceof Number&&((Number)raw).doubleValue()==0)return 0;
        int i=positive(raw,max);if(i==0)throw new IOException("Invalid "+key);return i;
    }
    private static String str(JSONObject o,String name,int max)throws Exception{
        Object value=o.opt(name);
        if(!(value instanceof String)||((String)value).length()>max)throw new IOException("Invalid string");
        return (String)value;
    }
    private static String hash(String value)throws Exception{
        byte[] data=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder out=new StringBuilder(64);for(byte b:data)out.append(String.format(Locale.ROOT,"%02x",b&255));
        return out.toString();
    }
    static final class Conflict extends IOException {Conflict(){super("Ownership conflict");}}
    static final class Refused extends IOException {Refused(){super("Scope refused");}}
    /** Status belongs to the loopback API, never to the remote source. */
    static final class LocalHttpStatus extends IOException {
        final int code,retry;final boolean locallyHeld;
        LocalHttpStatus(int code){this(code,0);}
        LocalHttpStatus(int code,int retry){this(code,retry,false);}
        LocalHttpStatus(int code,int retry,boolean held){super("Local API refused");this.code=code;this.retry=retry;this.locallyHeld=held;}
    }
    static final class PauseStatusUnavailable extends IOException {
        PauseStatusUnavailable(){super("Pause state unavailable");}
    }
    static final class SearchNotReady extends IOException {
        final String status;SearchNotReady(String status){super("Source not ready");this.status=status;}
    }

    /** Never accepts a caller-supplied proxy host or API destination. */
    static final class HttpApi implements Api {
        private final String base,key;
        private final long observationDeadline;
        HttpApi(String base,String key)throws Exception{this(base,key,0);}
        HttpApi(String base,String key,long observationDeadline)throws Exception{
            if(base==null||!base.matches("http://127\\.0\\.0\\.1:[1-9][0-9]{0,4}")||
                positive(new URI(base).getPort(),65535)==0||key==null||!key.matches("[0-9a-fA-F]{32}"))throw new IOException("Local API required");
            this.base=base;this.key=key;this.observationDeadline=observationDeadline;
        }
        @Override public void checkSearchAdmission()throws LocalHttpStatus{
            SearchResults.ResolverPause wait=SearchResults.WAITS.pending(base);
            if(wait!=null)throw new LocalHttpStatus(wait.code,wait.retry,true);
        }
        @Override public SearchResults.LinkSummary links(JSONArray rows)throws Exception{return SearchResults.links(rows,key,base);}
        @Override public String globalProxyState(){
            // Explicit inventory only. The official host config contains
            // secrets, so parse in-memory, return only the boolean category,
            // never pass the body through request() or a journal.
            if(observationDeadline!=0)return "unknown";
            HttpURLConnection c=null;
            try{
                c=(HttpURLConnection)new URL(base+V+"config/host/1").openConnection(Proxy.NO_PROXY);
                c.setConnectTimeout(700);c.setReadTimeout(1200);c.setInstanceFollowRedirects(false);
                c.setRequestMethod("GET");c.setRequestProperty("X-Api-Key",key);
                long deadline=ReadBudget.deadline(1200);
                if(c.getResponseCode()!=200)return "unknown";
                JSONObject config=new JSONObject(ReadBudget.text(c.getInputStream(),16*1024,deadline));
                Object enabled=config.opt("proxyEnabled");
                return Boolean.TRUE.equals(enabled)?"enabled":Boolean.FALSE.equals(enabled)?"disabled":"unknown";
            }catch(Exception ignored){return "unknown";}
            finally{if(c!=null)c.disconnect();}
        }
        @Override public String request(String method,String path,JSONObject body)throws Exception{
            boolean search=path.matches(V+"search\\?query=[A-Za-z0-9_.%*+\\-]{1,1800}&type=search&indexerIds=[1-9][0-9]{0,9}");
            int sourceId=search?Integer.parseInt(path.substring(path.lastIndexOf('=')+1)):0;
            boolean sharedRead="GET".equals(method)&&(path.equals(INDEX)||path.equals(V+"indexerstatus"));
            boolean routeRead="GET".equals(method)&&path.equals(PROXY);
            if(routeRead){SearchResults.ResolverPause held=SearchResults.ROUTE_WAITS.pending(base);
                if(held!=null)throw new LocalHttpStatus(held.code,held.retry,true);}
            if(search||sharedRead)checkSearchAdmission();
            if(search){
                SearchResults.ResolverPause held=SearchResults.WAITS.pending(base,sourceId);
                if(held!=null)throw new LocalHttpStatus(held.code,held.retry,true);
            }
            boolean failureLog=path.equals(ProwlarrFailureEvidence.PATH);
            boolean valid="GET".equals(method)&&(failureLog||path.equals(V+"system/status")||path.equals(TAG)||path.equals(DETAIL)||path.equals(INDEX)||path.equals(PROXY)||path.equals(V+"indexerstatus")||search)
                ||"POST".equals(method)&&(path.equals(TAG)||path.equals(PROXY)||path.equals(INDEX)||path.equals(INDEX+"/test"))
                ||"PUT".equals(method)&&path.equals(INDEX+"/bulk")
                ||"DELETE".equals(method)&&(path.matches(PROXY+"/[1-9][0-9]{0,9}")||path.matches(TAG+"/[1-9][0-9]{0,9}"));
            if(!valid||(("POST".equals(method)||"PUT".equals(method))!=(body!=null)))throw new IOException("Invalid local request");
            HttpURLConnection c=(HttpURLConnection)new URL(base+path).openConnection(java.net.Proxy.NO_PROXY);
            boolean mutate=!"GET".equals(method);int timeout=mutate?25000:search?17000:failureLog?1200:5000;
            int connect=failureLog?700:2000;
            if(observationDeadline!=0){
                if(mutate||search||failureLog||path.equals(V+"indexerstatus"))throw new IOException("Read-only inventory required");
                long remaining=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(observationDeadline-System.nanoTime());
                if(remaining<1)throw new SocketTimeoutException("Inventory deadline");
                timeout=(int)Math.min(remaining,600);connect=timeout;
            }
            c.setConnectTimeout(connect);c.setReadTimeout(timeout);c.setRequestMethod(method);
            c.setInstanceFollowRedirects(false);c.setRequestProperty("X-Api-Key",key);
            try{
                if(body!=null){
                    byte[] bytes=body.toString().getBytes(StandardCharsets.UTF_8);
                    if(bytes.length>((path.equals(INDEX)||path.equals(INDEX+"/test"))?65536:8192))throw new IOException("Request too large");
                    c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");c.setFixedLengthStreamingMode(bytes.length);
                    try(OutputStream out=c.getOutputStream()){out.write(bytes);}
                }
                int code;
                if(routeRead){synchronized(SearchResults.ROUTE_WAITS){
                    SearchResults.ResolverPause held=SearchResults.ROUTE_WAITS.pending(base);
                    if(held!=null)throw new LocalHttpStatus(held.code,held.retry,true);
                    code=c.getResponseCode();
                    if(code<200||code>=300)throw new LocalHttpStatus(code,SearchResults.ROUTE_WAITS.observe(base,null,code,c.getHeaderField("Retry-After")));
                }}else code=c.getResponseCode();
                if(code<200||code>=300)throw new LocalHttpStatus(code,!mutate?SearchResults.WAITS.observe(base,search?Collections.singleton(sourceId):null,code,c.getHeaderField("Retry-After")):
                    ((code==429||code==503)?SearchResults.retrySeconds(c.getHeaderField("Retry-After")):0));
                if(mutate){try(InputStream ignored=c.getInputStream()){}return "";} // authoritative readback only
                return ReadBudget.text(c.getInputStream(),observationDeadline!=0?1024*1024:search?4*1024*1024:failureLog?ProwlarrFailureEvidence.MAX_BYTES:8*1024*1024,
                    observationDeadline!=0?observationDeadline:ReadBudget.deadline(timeout));
            }finally{c.disconnect();}
        }
    }
    private static final class Journal {
        final String marker,binding;String sourceKey;
        int source;final int port;
        // v1 remains byte-compatible; only v2 records app-owned credentials by fingerprint.
        final String username,credentialHash,hostHash;
        final int profile;
        int tag,proxy;
        String phase;
        Journal(String marker,String sourceKey,String binding,int source,int port,int tag,int proxy,String phase,
                String username,String credentialHash,String hostHash,int profile){
            this.marker=marker;this.sourceKey=sourceKey;this.binding=binding;this.source=source;this.port=port;
            this.tag=tag;this.proxy=proxy;this.phase=phase;this.username=username;this.credentialHash=credentialHash;this.hostHash=hostHash;this.profile=profile;
        }
        boolean embedded(){return !username.isEmpty();}
        boolean matches(Lease lease)throws Exception{
            return embedded()&&lease!=null&&lease.valid()&&port==lease.port&&profile==lease.profile&&username.equals(lease.username)&&
                credentialHash.equals(hash(lease.password))&&hostHash.equals(hash(lease.host));
        }
        static Journal parse(String raw)throws Exception{
            if(raw==null||raw.length()>2048)throw new Conflict();
            JSONObject o=new JSONObject(raw);String marker=str(o,"marker",80),sourceKey=str(o,"sourceKey",64),
                binding=str(o,"binding",64),phase=str(o,"phase",12);
            int version=boundInt(o,"version",3,false);
            if(!marker.matches(MARKER)||!sourceKey.matches("[0-9a-f]{64}")||!binding.matches("[0-9a-f]{64}")||
                !Arrays.asList("apply","active","revert","preadd").contains(phase))throw new Conflict();
            String username="",credentialHash="",hostHash="";int profile=0;
            if(version>=2){
                if(!"embedded".equals(str(o,"kind",12)))throw new Conflict();
                username=str(o,"username",39);credentialHash=str(o,"credentialHash",64);hostHash=str(o,"hostHash",64);
                profile=boundInt(o,"profile",EmbeddedByeDpi.MAX_SCOPED_PROFILE,true);
                if(!EmbeddedByeDpi.validScopedProfile(profile))throw new Conflict();
                if(!username.matches("node01-[a-f0-9]{32}")||!credentialHash.matches("[a-f0-9]{64}")||!hostHash.matches("[a-f0-9]{64}"))throw new Conflict();
            }else if(o.has("username")||o.has("credentialHash")||o.has("hostHash")||o.has("kind")||o.has("profile"))throw new Conflict();
            int source=boundInt(o,"source",Integer.MAX_VALUE,version==3);
            if(version==3?(source!=0||!("preadd".equals(phase)||"revert".equals(phase))):"preadd".equals(phase))throw new Conflict();
            return new Journal(marker,sourceKey,binding,source,boundInt(o,"port",65535,false),
                boundInt(o,"tag",Integer.MAX_VALUE,true),boundInt(o,"proxy",Integer.MAX_VALUE,true),phase,username,credentialHash,hostHash,profile);
        }
        String encode()throws Exception{
            JSONObject o=new JSONObject().put("version",source==0?3:embedded()?2:1).put("marker",marker).put("sourceKey",sourceKey).put("binding",binding)
                .put("source",source).put("port",port).put("tag",tag).put("proxy",proxy).put("phase",phase);
            if(embedded())o.put("kind","embedded").put("username",username).put("credentialHash",credentialHash).put("hostHash",hostHash).put("profile",profile);
            return o.toString();
        }
    }
    private Journal journal()throws Exception{
        String value=store.read();if(value==null||value.isEmpty())return null;
        try{return Journal.parse(value);}catch(Exception malformed){throw new Conflict();}
    }
    private void persist(Journal j)throws Exception{store.write(j.encode());}
    private static Set<Integer> ids(JSONArray values)throws Exception{
        if(values==null||values.length()>512)throw new IOException("Missing or excessive membership");
        Set<Integer> result=new HashSet<>();
        for(int i=0;i<values.length();i++){int n=positive(values.get(i),Integer.MAX_VALUE);if(n==0||!result.add(n))throw new IOException("Invalid membership");}
        return result;
    }
    private static Set<Integer> tags(JSONObject o)throws Exception{return ids(o.optJSONArray("tags"));}
    private static Map<Integer,JSONObject> rows(JSONArray data)throws Exception{
        if(data.length()>512)throw new IOException("Too many rows");
        Map<Integer,JSONObject> result=new LinkedHashMap<>();
        for(int i=0;i<data.length();i++){JSONObject o=data.getJSONObject(i);if(result.put(id(o),o)!=null)throw new IOException("Duplicate id");}
        return result;
    }
    private static JSONObject find(Map<Integer,JSONObject> rows,String field,String name)throws Exception{
        JSONObject found=null;
        for(JSONObject row:rows.values())if(name.equalsIgnoreCase(str(row,field,256))){
            if(found!=null||!name.equals(row.optString(field)))throw new Conflict();found=row;
        }
        return found;
    }
    private static Set<Integer> uses(Map<Integer,JSONObject> data,int tag)throws Exception{
        Set<Integer> out=new HashSet<>();if(tag>0)for(JSONObject r:data.values())if(tags(r).contains(tag))out.add(id(r));return out;
    }
    private static String sourceKey(JSONObject row)throws Exception{
        String impl=str(row,"implementation",128),definition=str(row,"definitionName",256),added=str(row,"added",64);
        if(impl.isEmpty()||definition.isEmpty()||added.isEmpty())throw new Refused();
        return hash(id(row)+"\n"+impl+"\n"+definition+"\n"+added);
    }
    /** Stable ordering for JSON objects; arrays retain their exact order except
     * the unordered Prowlarr tag set. Only our proved own tag may be removed
     * when comparing pre- and post-assignment configuration. */
    private static String canonical(Object value,int depth)throws Exception{
        if(depth>32)throw new Refused();
        if(value instanceof JSONObject){
            JSONObject obj=(JSONObject)value;List<String> keys=new ArrayList<>();
            obj.keys().forEachRemaining(keys::add);Collections.sort(keys);
            StringBuilder out=new StringBuilder("{");
            for(String key:keys)out.append(JSONObject.quote(key)).append(':').append(canonical(obj.get(key),depth+1)).append(',');
            return out.append('}').toString();
        }
        if(value instanceof JSONArray){
            JSONArray array=(JSONArray)value;StringBuilder out=new StringBuilder("[");
            for(int i=0;i<array.length();i++)out.append(canonical(array.get(i),depth+1)).append(',');
            return out.append(']').toString();
        }
        return value instanceof String?JSONObject.quote((String)value):String.valueOf(value);
    }
    private String configFingerprint(JSONObject row,int ownTag)throws Exception{
        JSONObject copy=new JSONObject(row.toString());
        Set<Integer> raw=tags(row);raw.remove(ownTag);
        copy.put("tags",new JSONArray(new TreeSet<>(raw)));
        // Bind to the local Prowlarr installation too. Never return raw config.
        return hash(binding+"\n"+canonical(copy,0));
    }
    private String selection(JSONObject row)throws Exception{
        return hash(sourceKey(row)+"\n"+configFingerprint(row,0));
    }
    private static boolean dnsHost(String hostname){
        if(hostname==null||hostname.length()>253||!hostname.equals(hostname.toLowerCase(Locale.ROOT)))return false;
        String[] labels=hostname.split("\\.",-1);
        if(labels.length<2||!labels[labels.length-1].matches("[a-z][a-z0-9-]*[a-z0-9]|[a-z]{2,}"))return false;
        for(String label:labels)if(!label.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"))return false;
        return !(hostname.equals("localhost")||hostname.endsWith(".localhost")||hostname.endsWith(".local")||
            hostname.endsWith(".lan")||hostname.endsWith(".internal")||hostname.endsWith(".home")||hostname.endsWith(".onion")||
            hostname.endsWith(".invalid")||hostname.endsWith(".test"));
    }
    private static String httpsHost(String url)throws Exception{
        if(url==null||url.length()>1024)return null;
        URI u=new URI(url);
        if(!"https".equalsIgnoreCase(u.getScheme())||u.getRawUserInfo()!=null||u.getRawQuery()!=null||u.getRawFragment()!=null||
            u.getHost()==null||(u.getPort()!=-1&&u.getPort()!=443))return null;
        String host=u.getHost().toLowerCase(Locale.ROOT);return dnsHost(host)?host:null;
    }
    /** Read only the configured HTTPS baseUrl of the existing indexer. It must
     * name one of its pinned API-declared origins. Never accept a host from UI,
     * arbitrary fields, a legacy URL, a redirect or a username/password URI. */
    private static String embeddedHost(JSONObject row){
        return eligible(row)?originHost(row):null;
    }
    private static String originHost(JSONObject row){
        try{
            JSONArray fields=row.optJSONArray("fields"),urls=row.optJSONArray("indexerUrls");
            if(fields==null||fields.length()>256||urls==null||urls.length()==0||urls.length()>64)return null;
            String host=null;boolean found=false;
            for(int i=0;i<fields.length();i++){
                JSONObject f=fields.getJSONObject(i);
                if(!"baseUrl".equals(f.optString("name")))continue;
                if(found)return null;found=true;
                Object value=f.opt("value");
                if(value==null||JSONObject.NULL.equals(value)){
                    // Pinned CardigannBase.ResolveSiteLink uses Links.First only
                    // when BaseUrl is null. Pinned STJson omits null Field.Value;
                    // an existing baseUrl field without value is the same null.
                    // IndexerUrls is that ordered list.
                    // Do not assume this fallback for other implementations.
                    if(!"Cardigann".equals(row.optString("implementation")))return null;
                    Object first=urls.get(0);if(!(first instanceof String))return null;
                    host=httpsHost((String)first);
                }else if(value instanceof String)host=httpsHost((String)value);
                else return null;
            }
            if(host==null)return null;
            for(int i=0;i<urls.length();i++){
                Object url=urls.get(i);
                if(url instanceof String&&host.equals(httpsHost((String)url)))return host;
            }
        }catch(Exception ignored){}
        return null;
    }
    /** A catalog token does not include a saved ID or credentials. It binds
     * the user's selection to the declared source identity and HTTPS origin. */
    static String candidateToken(JSONObject row){
        try{
            if(row==null||!"Cardigann".equals(row.optString("implementation"))||
                !"public".equalsIgnoreCase(row.optString("privacy"))||!"torrent".equalsIgnoreCase(row.optString("protocol"))||
                !row.optBoolean("supportsSearch")||str(row,"definitionName",256).isEmpty()||str(row,"name",256).isEmpty())return null;
            String host=originHost(row);
            if(host==null)return null;
            return hash("preadd\n"+str(row,"implementation",128)+"\n"+str(row,"definitionName",256)+"\n"+str(row,"name",256)+"\n"+host);
        }catch(Exception e){return null;}
    }
    static String candidateOrigin(JSONObject row,String selection){
        return selection!=null&&selection.equals(candidateToken(row))?originHost(row):null;
    }
    private static boolean duplicateDefinition(Snapshot s,JSONObject candidate){
        for(JSONObject row:s.indexers.values())if(candidate.optString("implementation").equals(row.optString("implementation"))&&
            candidate.optString("definitionName").equals(row.optString("definitionName")))return true;
        return false;
    }
    private String embeddedSelection(JSONObject row,String host)throws Exception{
        return hash(selection(row)+"\nembedded\n"+host);
    }
    private static boolean eligible(JSONObject row){
        if(row==null||!row.optBoolean("enable")||!row.optBoolean("supportsSearch")||
            !"public".equalsIgnoreCase(row.optString("privacy"))||!"torrent".equalsIgnoreCase(row.optString("protocol")))return false;
        try{sourceKey(row);return !str(row,"name",256).isEmpty();}catch(Exception unsupported){return false;}
    }
    private static String name(JSONObject row){
        if(row==null)return "Сохранённый источник";
        String input=row.optString("name","Источник");StringBuilder out=new StringBuilder();
        for(int i=0,n=0;i<input.length()&&n<90;n++){int cp=input.codePointAt(i);i+=Character.charCount(cp);
            int type=Character.getType(cp);
            out.appendCodePoint(Character.isISOControl(cp)||type==Character.FORMAT||type==Character.SURROGATE?0xfffd:cp);}
        return out.length()==0?"Источник":out.toString();
    }
    private final class Snapshot {
        final Map<Integer,JSONObject> indexers,proxies,tags,details;
        final List<Journal> knownJournals;
        Snapshot()throws Exception{
            JSONObject about=new JSONObject(api.request("GET",V+"system/status",null));
            if(!"Prowlarr".equalsIgnoreCase(about.optString("appName"))||!VERSION.equals(about.optString("version")))throw new Refused();
            indexers=rows(new JSONArray(api.request("GET",INDEX,null)));proxies=rows(new JSONArray(api.request("GET",PROXY,null)));
            tags=rows(new JSONArray(api.request("GET",TAG,null)));details=rows(new JSONArray(api.request("GET",DETAIL,null)));
            for(JSONObject r:indexers.values())tags(r);for(JSONObject r:proxies.values())tags(r);
            knownJournals=inventory==null?Collections.emptyList():verifyInventory(this);
        }
        boolean hasMarker()throws Exception{
            if(inventory!=null)return false; // complete inventory already read and verified
            for(JSONObject r:tags.values())if(str(r,"label",256).toLowerCase(Locale.ROOT).matches(MARKER))return true;
            for(JSONObject r:proxies.values())if(str(r,"name",256).toLowerCase(Locale.ROOT).matches(MARKER))return true;
            return false;
        }
        boolean conflictingProxy(JSONObject source,int own)throws Exception{
            Set<Integer> sourceTags=tags(source);
            for(JSONObject proxy:proxies.values())if(id(proxy)!=own){
                Set<Integer> proxyTags=tags(proxy);
                if(proxyTags.isEmpty()||!Collections.disjoint(sourceTags,proxyTags))return true;
            }
            return false;
        }
    }
    /** All marked remote objects must belong to a validated durable slot; no
     * allowlisting by name prefix alone. Every known slot is independently
     * checked, including partial transactions and provisional recovery. */
    private List<Journal> verifyInventory(Snapshot snapshot)throws Exception{
        List<String> records=inventory.readAll();
        if(records==null||records.size()>ScopedRouteSlots.MAX)throw new Conflict();
        Set<String> markers=new HashSet<>();
        List<Journal> journals=new ArrayList<>();
        for(String raw:records){
            Journal j=Journal.parse(raw);verifyBinding(j);
            if(!markers.add(j.marker))throw new Conflict();
            new Owned(snapshot,j);journals.add(j);
        }
        for(JSONObject row:snapshot.tags.values()){
            String marker=str(row,"label",256);
            if(marker.toLowerCase(Locale.ROOT).matches(MARKER)&&!markers.contains(marker))throw new Conflict();
        }
        for(JSONObject row:snapshot.proxies.values()){
            String marker=str(row,"name",256);
            if(marker.toLowerCase(Locale.ROOT).matches(MARKER)&&!markers.contains(marker))throw new Conflict();
        }
        return journals;
    }
    /** Before new work or an external search, every previously assigned slot
     * must be active, exclusive and live; own partial mutations are verified
     * by readback, never treated as a usable route. */
    private void requireAllReady(Snapshot snapshot)throws Exception{requireOtherReady(snapshot,null);}
    private void requireOtherReady(Snapshot snapshot,String transactionMarker)throws Exception{
        if(inventory==null)return;
        for(Journal j:snapshot.knownJournals){
            if(j.marker.equals(transactionMarker))continue;
            Owned o=new Owned(snapshot,j);
            if(!"active".equals(j.phase)||!o.complete()||!eligible(o.source)||
                snapshot.conflictingProxy(o.source,o.proxyId)||
                j.embedded()&&(!embeddedLive(j,o.source)||!j.matches(engine.usableForSearch(j.marker))))
                throw new Conflict();
        }
    }

    /** A conservative read-only route proof. Unknown or non-owned proxy,
     * stale listener, pending transaction, changed origin or ambiguous ownership
     * yields no proof, with no recovery or mutation. Remote secret is masked;
     * this certifies inventory and live local listener, not upstream success. */
    String continuationProof()throws Exception{
        if(inventory==null||engine==null)throw new Conflict();
        Snapshot snapshot=new Snapshot();
        List<String> shape=new ArrayList<>();
        Set<Integer> owned=new HashSet<>();
        for(Journal j:snapshot.knownJournals){
            Owned o=new Owned(snapshot,j);
            String host=o.source==null?null:embeddedHost(o.source);
            if(!j.embedded()||!"active".equals(j.phase)||!o.complete()||!eligible(o.source)||
                j.source<=0||j.tag!=o.tagId||j.proxy!=o.proxyId||snapshot.conflictingProxy(o.source,o.proxyId)||
                host==null||!j.hostHash.equals(hash(host))||!j.matches(engine.peek(j.marker))||!owned.add(o.proxyId))
                throw new Conflict();
            // Selection includes the saved identity/name, journal binds the
            // exact origin, tag, proxy and lease. ParserSearch independently
            // checks all enabled indexer config fingerprints.
            shape.add(j.encode()+"\n"+selection(o.source));
        }
        if(shape.isEmpty()||!owned.equals(snapshot.proxies.keySet()))throw new Conflict();
        Collections.sort(shape);
        String proof=hash(String.join("\n",shape));
        // Verify no local slot changed while reading the remote snapshot.
        List<String> after=new ArrayList<>();
        for(String raw:inventory.readAll())after.add(Journal.parse(raw).encode());
        Collections.sort(after);
        List<String> expected=new ArrayList<>();
        for(Journal j:snapshot.knownJournals)expected.add(j.encode());
        Collections.sort(expected);
        if(!after.equals(expected))throw new Conflict();
        return proof;
    }

    /** Cheap per-candidate guard, no API read or cleanup. Caller pins raw
     * durable storage too. Unknown or foreign listener is never adopted. */
    boolean continuationListenersLive()throws Exception{
        if(inventory==null||engine==null)return false;
        List<String> records=inventory.readAll();
        if(records==null||records.isEmpty()||records.size()>ScopedRouteSlots.MAX)return false;
        for(String raw:records){
            Journal j=Journal.parse(raw);verifyBinding(j);
            if(!j.embedded()||!"active".equals(j.phase)||j.source<=0||j.tag<=0||j.proxy<=0||!j.matches(engine.peek(j.marker)))return false;
        }
        return true;
    }
    /** Identify solely journal-owned objects, never by a user-editable name or
     * tag alone: verify the unique marker, persisted IDs, settings, and all use. */
    private static final class Owned {
        final JSONObject source,tag,proxy;
        final int tagId,proxyId;
        final boolean attached;
        Owned(Snapshot s,Journal j)throws Exception{
            tag=find(s.tags,"label",j.marker);proxy=find(s.proxies,"name",j.marker);
            tagId=tag==null?0:id(tag);proxyId=proxy==null?0:id(proxy);
            if((j.tag>0&&tagId>0&&j.tag!=tagId)||(j.proxy>0&&proxyId>0&&j.proxy!=proxyId)||
                (tag==null&&j.tag>0&&s.tags.containsKey(j.tag))||(proxy==null&&j.proxy>0&&s.proxies.containsKey(j.proxy)))throw new Conflict();
            if(proxy!=null&&(tagId==0||!exactProxy(proxy,j,tagId)))throw new Conflict();
            int knownTag=tagId>0?tagId:j.tag;
            Set<Integer> indexUses=uses(s.indexers,knownTag),proxyUses=uses(s.proxies,knownTag);
            Set<Integer> expectedProxy=proxyId>0?Collections.singleton(proxyId):Collections.emptySet();
            if(!proxyUses.equals(expectedProxy))throw new Conflict();
            if(j.source==0){
                if(indexUses.size()>1)throw new Conflict();
                source=indexUses.isEmpty()?null:s.indexers.get(indexUses.iterator().next());
                if(source!=null&&(!j.sourceKey.equals(candidateToken(source))||!eligible(source)||
                    !j.hostHash.equals(hash(originHost(source)))||!tags(source).equals(Collections.singleton(knownTag))))throw new Conflict();
            }else{
                source=s.indexers.get(j.source);
                if(!indexUses.isEmpty()&&!indexUses.equals(Collections.singleton(j.source)))throw new Conflict();
                if(!indexUses.isEmpty()&&(source==null||!j.sourceKey.equals(sourceKey(source))))throw new Conflict();
            }
            attached=!indexUses.isEmpty();
            if(tagId==0){
                if(!indexUses.isEmpty()||!proxyUses.isEmpty()||knownTag>0&&s.details.containsKey(knownTag))throw new Conflict();
            }else{
                JSONObject d=s.details.get(tagId);
                if(d==null||!j.marker.equals(d.optString("label"))||
                    !ids(d.optJSONArray("indexerIds")).equals(indexUses)||
                    !ids(d.optJSONArray("indexerProxyIds")).equals(proxyUses)||
                    !ids(d.optJSONArray("notificationIds")).isEmpty()||
                    !ids(d.optJSONArray("applicationIds")).isEmpty())throw new Conflict();
            }
        }
        boolean complete(){return tagId>0&&proxyId>0&&attached;}
    }
    private static boolean exactProxy(JSONObject proxy,Journal journal,int tag)throws Exception{
        if(!"Socks5".equals(proxy.optString("implementation"))||!"Socks5Settings".equals(proxy.optString("configContract"))||
            !tags(proxy).equals(Collections.singleton(tag)))return false;
        JSONArray fields=proxy.optJSONArray("fields");if(fields==null||fields.length()!=4)return false;
        Map<String,Object> values=new HashMap<>();
        for(int i=0;i<fields.length();i++){JSONObject field=fields.getJSONObject(i);String n=str(field,"name",32);
            if(!field.has("value")||values.containsKey(n))return false;values.put(n,field.get("value"));}
        if(!"127.0.0.1".equals(values.get("host"))||positive(values.get("port"),65535)!=journal.port)return false;
        // Pinned Prowlarr SchemaBuilder masks every non-empty Password (but not Username).
        // Exact random username + existing IDs/tag + masked shape prove ownership,
        // not the undisclosed current password. Live session fingerprint is checked separately.
        return journal.embedded()?journal.username.equals(values.get("username"))&&"********".equals(values.get("password")):
            "".equals(values.get("username"))&&"".equals(values.get("password"));
    }
    private static JSONObject field(String name,Object value)throws Exception{return new JSONObject().put("name",name).put("value",value);}
    private static JSONObject proxyBody(Journal j,Lease lease)throws Exception{
        if(j.embedded()&&!j.matches(lease))throw new Conflict();
        return new JSONObject().put("name",j.marker).put("implementation","Socks5").put("configContract","Socks5Settings")
            .put("tags",new JSONArray().put(j.tag)).put("fields",new JSONArray().put(field("host","127.0.0.1"))
                .put(field("port",j.port)).put(field("username",j.username)).put(field("password",lease==null?"":lease.password)));
    }
    private static JSONObject change(Journal j,boolean add)throws Exception{
        // Pinned ApplyTags enum Add/Remove. No other indexer fields.
        return new JSONObject().put("ids",new JSONArray().put(j.source)).put("tags",new JSONArray().put(j.tag))
            .put("applyTags",add?"add":"remove");
    }
    private static Map<String,Object> report(String status,String message,Journal j,boolean revert){
        Map<String,Object> out=new LinkedHashMap<>();out.put("status",status);out.put("message",message);out.put("canRevert",revert);
        out.put("hasProfile",j!=null);if(j!=null){out.put("sourceId",j.source);out.put("port",j.port);out.put("mode",j.embedded()?"embedded":"external");if(j.embedded())out.put("profile",j.profile);}
        return out;
    }
    static Map<String,Object> unavailable(boolean pending){
        Map<String,Object> out=report("unavailable","Prowlarr недоступен. Запустите службу и обновите состояние.",null,false);
        out.put("hasProfile",pending);out.put("searchState","unavailable");return out;
    }
    private void verifyBinding(Journal j)throws Exception{if(!binding.equals(j.binding))throw new Conflict();}
    private Journal known(Journal j,Owned o)throws Exception{
        // Persist newly observed identifiers without ever switching ownership
        // when an identifier was already journaled.
        if(o.tagId>0)j.tag=o.tagId;if(o.proxyId>0)j.proxy=o.proxyId;
        if(j.source==0&&o.attached){
            j.source=id(o.source);j.sourceKey=sourceKey(o.source);
            if("preadd".equals(j.phase))j.phase="apply";
        }
        persist(j);return j;
    }
    private static int torrentCount(Snapshot s,boolean onlyEnabled){
        int count=0;
        for(JSONObject row:s.indexers.values())if("torrent".equalsIgnoreCase(row.optString("protocol"))&&(!onlyEnabled||row.optBoolean("enable")))count++;
        return count;
    }
    private static void sourceFacts(Map<String,Object> result,Snapshot s){
        result.put("sourcesTotal",torrentCount(s,false));result.put("sourcesEnabled",torrentCount(s,true));
    }
    private Map<String,Object> off(Snapshot s)throws Exception{
        if(s.hasMarker())throw new Conflict(); // orphan metadata is never adopted or removed
        List<Map<String,Object>> choices=new ArrayList<>();
        Map<Integer,Pause> pauses=null;
        try{pauses=pauseEvidence();}catch(Exception ignored){ } // Optional local status, not a search or retry.
        for(JSONObject row:s.indexers.values())if(eligible(row)){
            Map<String,Object> choice=new LinkedHashMap<>();choice.put("id",id(row));choice.put("name",name(row));
            boolean free=!s.conflictingProxy(row,0);choice.put("eligible",free);
            String selected=selection(row);choice.put("selection",selected);
            if(pauses!=null){
                choice.put("pauseChecked",true);
                Pause pause=pauses.get(id(row));
                if(pause!=null)putPause(choice,pause,id(row),"direct",free?selected:null,true);
            }
            String host=embeddedHost(row);choice.put("embeddedEligible",engine!=null&&free&&host!=null);
            choice.put("embeddedReason",engine==null?"engine_unavailable":!free?"route_conflict":host==null?"origin_unconfirmed":"ready");
            if(engine!=null&&free&&host!=null)choice.put("embeddedSelection",embeddedSelection(row,host));choices.add(choice);}
        Map<String,Object> out=report("off","Профиль NODE01 не назначен. Другие настройки сети не изменяются.",null,false);
        out.put("embeddedAvailable",engine!=null);out.put("sources",choices);
        sourceFacts(out,s);
        boolean selectable=false;
        for(Map<String,Object> choice:choices)if(Boolean.TRUE.equals(choice.get("eligible"))){selectable=true;break;}
        out.put("searchState",torrentCount(s,false)==0?"no_sources":torrentCount(s,true)==0?"no_enabled":
            choices.isEmpty()?"no_eligible":!selectable?"route_unconfirmed":"available");
        return out;
    }
    private boolean locallyPresent(){
        try{String value=store.read();return value!=null&&!value.isEmpty();}catch(Exception unavailable){return true;}
    }
    private Map<String,Object> statusLocked(){
        Journal j=null;
        try{
            j=journal();if(j!=null)verifyBinding(j);
            Snapshot s=new Snapshot();
            if(j==null)return off(s);
            Owned o=new Owned(s,j);
            if("revert".equals(j.phase)&&o.tag==null&&o.proxy==null&&!o.attached){
                if(inventory!=null&&j.embedded()){
                    boolean retired=false;
                    try{retired=engine!=null&&engine.current(j.marker)==null;}catch(Exception ignored){}
                    if(!retired){
                        Map<String,Object> pending=report("pending","Настройки сняты; остановка локального профиля не подтверждена.",j,true);
                        pending.put("sourceName",name(o.source));pending.put("revertSelection",activeSelection(j));
                        pending.put("searchState","route_unconfirmed");sourceFacts(pending,s);return pending;
                    }
                }
                store.write("");return off(s);
            }
            boolean live=!j.embedded()||embeddedLive(j,o.source);
            boolean complete=o.complete()&&eligible(o.source)&&!s.conflictingProxy(o.source,o.proxyId)&&live;
            if(complete&&!"revert".equals(j.phase)){
                if(!"active".equals(j.phase)||j.tag!=o.tagId||j.proxy!=o.proxyId){known(j,o);j.phase="active";persist(j);}
                Map<String,Object> out=report("active",j.embedded()?
                    "Встроенный локальный профиль назначен; сессия активна. Prowlarr скрывает пароль. Поиск источника и P2P отдельно не проверены.":
                    "Профиль назначен этому источнику. Доступность самого источника и P2P отдельно не проверена.",j,true);
                String selected=activeSearchSelection(j,o.source);
                out.put("sourceName",name(o.source));out.put("searchSelection",selected);
                // Read-only local status from the active route. No source
                // requests or log inference during inventory refresh.
                try{
                    Pause pause=pauseEvidence().get(j.source);
                    out.put("pauseChecked",true);
                    if(pause!=null)putPause(out,pause,j.source,j.embedded()?"embedded":"external",selected,true);
                }catch(Exception ignored){}
                if(inventory!=null)out.put("revertSelection",activeSelection(j));
                sourceFacts(out,s);out.put("searchState","available");return out;
            }
            Map<String,Object> out=report("pending",j.embedded()&&!live?
                "Встроенная сессия завершилась или настройка источника изменилась. Откатите только профиль NODE01 перед новым запуском.":
                "Профиль неполон, источник отключён или маршрут неоднозначен. Можно безопасно убрать только изменения NODE01.",j,true);
            out.put("sourceName",name(o.source));if(inventory!=null)out.put("revertSelection",activeSelection(j));
            sourceFacts(out,s);out.put("searchState","route_unconfirmed");return out;
        }catch(Conflict|Refused e){
            Map<String,Object> out=report("conflict","Версия Prowlarr или владение профилем не подтверждены. Изменения заблокированы; проверьте настройки вручную.",j,false);
            out.put("hasProfile",j!=null||locallyPresent());out.put("searchState","route_unconfirmed");return out;
        }catch(Exception e){
            Map<String,Object> out=report("unavailable","Не удалось проверить локальный API или журнал. Изменения не подтверждены.",j,false);
            out.put("hasProfile",j!=null||locallyPresent());out.put("searchState","unavailable");return out;
        }
    }
    /** Gate the actual TV/phone search, not just the settings-page check.
     * An expired owned route may be removed, never silently replaced with a
     * different path for the same request. A conflict preserves all records. */
    enum SearchGuard { READY, RESTORED, PENDING }
    SearchGuard beforeSearch(){
        synchronized(SourceSetup.MUTATION){
            try{
                Journal j=journal();
                if(j==null)return SearchGuard.READY;
                verifyBinding(j);
                Snapshot s=new Snapshot();Owned o=new Owned(s,j);
                if(j.embedded()&&(engine==null||!j.matches(engine.usableForSearch(j.marker)))){
                    Map<String,Object> restored=revert(true);
                    return "off".equals(restored.get("status"))?SearchGuard.RESTORED:SearchGuard.PENDING;
                }
                if(!"active".equals(j.phase)||!o.complete()||!eligible(o.source)||
                    s.conflictingProxy(o.source,o.proxyId)||j.embedded()&&!embeddedLive(j,o.source))
                    return SearchGuard.PENDING;
                return SearchGuard.READY;
            }catch(Exception e){return SearchGuard.PENDING;}
        }
    }
    private boolean embeddedLive(Journal j,JSONObject source)throws Exception{
        String host=embeddedHost(source);
        return host!=null&&j.hostHash.equals(hash(host))&&engine!=null&&j.matches(engine.current(j.marker));
    }
    private static String activeSelection(Journal j)throws Exception{
        return hash(j.marker+"\n"+j.sourceKey+"\n"+j.binding+"\n"+j.profile);
    }
    private String activeSearchSelection(Journal j,JSONObject row)throws Exception{
        return hash(activeSelection(j)+"\n"+configFingerprint(row,0));
    }
    private static String cleanQuery(String query)throws Exception{
        if(query==null||query.length()>120||query.isEmpty()||!query.equals(query.trim()))throw new Refused();
        for(int i=0;i<query.length();){int cp=query.codePointAt(i);
            if(Character.isISOControl(cp)||Character.getType(cp)==Character.FORMAT||Character.getType(cp)==Character.SURROGATE)
                throw new Refused();
            i+=Character.charCount(cp);
        }
        return query;
    }
    private static Map<String,Object> searchResult(String state,String detail,String scope,int source,int profile,int count,long start){
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("status",state);result.put("detail",detail);result.put("mode",scope);result.put("sourceId",source);
        // API rows and a route assignment are not a packet observation.
        // Cached responses, redirects and global proxy remain possible.
        result.put("externalRequestEvidence","unknown");
        if(profile>=0)result.put("profile",profile);
        if(count>=0)result.put("count",count);
        result.put("elapsedMs",java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start));
        return result;
    }
    /** Validate exact authorized source and route state both before and after a
     * count-only search. A direct baseline means no NODE01 proxy, not a claim
     * about the user's global proxy/VPN. No auto apply, reset or download. */
    static final class MemoryIdentity {
        final String source,config;
        MemoryIdentity(String source,String config){this.source=source;this.config=config;}
        boolean same(MemoryIdentity other){return other!=null&&source.equals(other.source)&&config.equals(other.config);}
    }
    interface MemoryObservation {
        void observed(MemoryIdentity identity,int source,int profile,Map<String,Object> result);
    }
    MemoryIdentity memoryIdentity(int source,String scope,String token)throws Exception{
        synchronized(SourceSetup.MUTATION){
            MemoryIdentity[] identity=new MemoryIdentity[1];
            checkRoute(source,scope,token,identity);
            return identity[0];
        }
    }
    private int checkRoute(int source,String scope,String token)throws Exception{
        return checkRoute(source,scope,token,null);
    }
    private int checkRoute(int source,String scope,String token,MemoryIdentity[] identity)throws Exception{
        return checkRoute(source,scope,token,identity,null);
    }
    private static ProwlarrFailureEvidence.Subject failureSubject(Snapshot snap,JSONObject subject){
        String name=subject.optString("name",""),host=originHost(subject);
        // Names are user-configurable. Only a unique, simple exact name can be
        // matched in the provider's terminal log template. For URL-only
        // messages, any unconfirmed/overlapping origin prevents attribution.
        if(name.isEmpty()||name.length()>256||name.codePoints().anyMatch(cp->Character.isISOControl(cp)))name=null;
        for(JSONObject other:snap.indexers.values())if(other!=subject){
            if(name!=null&&name.equalsIgnoreCase(other.optString("name","")))name=null;
            String otherHost=originHost(other);
            if(host!=null&&(otherHost==null||host.equals(otherHost)))host=null;
        }
        return new ProwlarrFailureEvidence.Subject(name,host);
    }
    private int checkRoute(int source,String scope,String token,MemoryIdentity[] identity,
                           ProwlarrFailureEvidence.Subject[] diagnostic)throws Exception{
        Journal j=journal();Snapshot snap=new Snapshot();requireAllReady(snap);JSONObject row=snap.indexers.get(source);
        if(torrentCount(snap,false)==0)throw new SearchNotReady("no_sources");
        if(torrentCount(snap,true)==0||row!=null&&!row.optBoolean("enable"))throw new SearchNotReady("source_disabled");
        if(row==null)throw new SearchNotReady("source_missing");
        if(!eligible(row))throw new Refused();
        if(diagnostic!=null)diagnostic[0]=failureSubject(snap,row);
        if("direct".equals(scope)){
            if(j!=null||snap.hasMarker()||snap.conflictingProxy(row,0)||!token.equals(selection(row)))throw new Conflict();
            if(identity!=null)identity[0]=new MemoryIdentity(sourceKey(row),configFingerprint(row,0));
            return -1;
        }
        if(j==null||j.source!=source||!"active".equals(j.phase)||!scope.equals(j.embedded()?"embedded":"external")||
            !token.equals(activeSearchSelection(j,row)))throw new Conflict();
        verifyBinding(j);Owned owned=new Owned(snap,j);
        if(!owned.complete()||snap.conflictingProxy(row,owned.proxyId)||j.embedded()&&(!embeddedLive(j,row)||!j.matches(engine.usableForSearch(j.marker))))throw new Conflict();
        if(identity!=null&&j.embedded())identity[0]=new MemoryIdentity(sourceKey(row),configFingerprint(row,owned.tagId));
        return j.embedded()?j.profile:-1;
    }
    /** Read the local indexer status once, never send an external query here.
     * An expired timestamp is historical; malformed future status stays unknown/paused. */
    private static final class Pause {
        final long retrySeconds;
        final java.time.Instant mostRecent,until;
        Pause(long retrySeconds,java.time.Instant mostRecent,java.time.Instant until){
            this.retrySeconds=retrySeconds;this.mostRecent=mostRecent;this.until=until;
        }
    }
    private Map<Integer,Pause> pauseEvidence()throws Exception{
        JSONArray rows=new JSONArray(api.request("GET",V+"indexerstatus",null));
        if(rows.length()>1024)throw new IOException("Status limit");
        Map<Integer,Pause> pauses=new HashMap<>();
        Set<Integer> seen=new HashSet<>(),duplicates=new HashSet<>();
        java.time.Instant now=java.time.Instant.now();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.getJSONObject(i);
            int indexer=positive(row.opt("indexerId"),Integer.MAX_VALUE);
            if(indexer==0)throw new IOException("Status shape");
            if(!seen.add(indexer))duplicates.add(indexer);
            // Pinned API omits nullable DisabledTill when it has no value.
            if(!row.isNull("disabledTill")){
                long seconds;java.time.Instant until=null;
                try{
                    until=java.time.Instant.parse(row.getString("disabledTill"));
                    if(!until.isAfter(now))continue;
                    seconds=Math.max(1,Math.min(604800,java.time.Duration.between(now,until).getSeconds()));
                }catch(Exception invalidTime){seconds=0;until=null;}
                Pause observed=new Pause(seconds,ProwlarrFailureEvidence.instant(row.opt("mostRecentFailure")),until);
                Pause existing=pauses.putIfAbsent(indexer,observed);
                if(existing!=null)pauses.put(indexer,new Pause(Math.max(existing.retrySeconds,seconds),null,null));
            }
        }
        // Even a duplicate omitted/expired row makes the identity ambiguous.
        for(Integer id:duplicates){
            Pause pause=pauses.get(id);
            if(pause!=null)pauses.put(id,new Pause(pause.retrySeconds,null,null));
        }
        return pauses;
    }
    /**
     * Opaque exact-pause identity, keyed by the parser installation binding
     * and the already verified source/route selection. Canonical timestamps,
     * not the changing displayed countdown. No raw timestamp or provider
     * metadata crosses the MethodChannel or private trace.
     */
    private String pauseIdentity(Pause pause,int source,String scope,String token){
        java.time.Instant now=java.time.Instant.now();
        if(pause==null||token==null||!token.matches("[0-9a-f]{64}")||pause.until==null||pause.mostRecent==null||
            !pause.until.isAfter(now)||!pause.mostRecent.isBefore(pause.until)||
            pause.mostRecent.isAfter(now.plusSeconds(2)))return null;
        try{return hash("pause-v1\n"+binding+"\n"+source+"\n"+scope+"\n"+token+"\n"+pause.mostRecent+"\n"+pause.until);}
        catch(Exception unavailable){return null;}
    }
    private void putPause(Map<String,Object> result,Pause pause,int source,String scope,String token,boolean inventory){
        if(inventory||pause.retrySeconds>0)result.put("retryAfterSeconds",pause.retrySeconds);
        String identity=pauseIdentity(pause,source,scope,token);
        if(identity!=null)result.put("pauseIdentity",identity);
    }
    /** -1 = not blocked; zero = blocked but remaining time not parsed. */
    private long searchBackoff(int source)throws Exception{
        Pause pause=pauseEvidence().get(source);
        return pause==null?-1L:pause.retrySeconds;
    }
    private Pause verifiedPause(int source)throws PauseStatusUnavailable,LocalHttpStatus{
        try{return pauseEvidence().get(source);}catch(LocalHttpStatus refused){
            if(refused.code==429||refused.code==503)throw refused;throw new PauseStatusUnavailable();
        }catch(Exception failed){throw new PauseStatusUnavailable();}
    }
    private static Map<String,Object> localFailure(String state,String detail,String scope,int source,int profile,long started,boolean dispatched,int http){
        Map<String,Object> report=withDispatch(searchResult(state,detail,scope,source,profile,-1,started),dispatched);
        report.put("failureEvidence","local_api");
        if(http>=100&&http<=599)report.put("localHttpStatus",http);
        return report;
    }
    private static Map<String,Object> withDispatch(Map<String,Object> result,boolean dispatched){
        result.put("searchDispatched",dispatched);
        return result;
    }
    private Map<String,Object> backoffResult(String detail,String scope,int source,int profile,Pause pause,long start,
            boolean dispatched,ProwlarrFailureEvidence.Subject subject,java.util.function.BooleanSupplier currentNetwork,String token){
        String observedIdentity=pauseIdentity(pause,source,scope,token);
        ProwlarrFailureEvidence.Category reason=ProwlarrFailureEvidence.Category.UNKNOWN;
        // Only an explicit selected-source check reaches this endpoint. No
        // repeated searches/retests, no log polling, no reset or new route.
        if(observedIdentity!=null&&subject!=null&&subject.available()&&currentNetwork.getAsBoolean()&&
            ProwlarrFailureEvidence.fresh(pause.mostRecent,java.time.Instant.now())){
            try{
                reason=ProwlarrFailureEvidence.classify(api.request("GET",ProwlarrFailureEvidence.PATH,null),
                    subject,pause.mostRecent,java.time.Instant.now());
            }catch(Exception ignored){ /* unavailable is not a diagnosis */ }
        }
        boolean stillSame=true;
        // The pause may change while the warning page is read. Confirm the
        // same local status again only for an attributed reason, not a search,
        // retry or background scan.
        if(reason!=ProwlarrFailureEvidence.Category.UNKNOWN&&currentNetwork.getAsBoolean()){
            try{
                Pause verified=pauseEvidence().get(source);
                stillSame=observedIdentity!=null&&observedIdentity.equals(pauseIdentity(verified,source,scope,token));
                if(stillSame)pause=verified;
            }catch(Exception unavailable){stillSame=false;}
        }
        if(!currentNetwork.getAsBoolean())return withDispatch(searchResult("network_changed","Сеть изменилась. Нужна новая проверка.",scope,source,profile,-1,start),dispatched);
        Map<String,Object> result=searchResult("backoff",detail,scope,source,profile,-1,start);
        // This is the LOCAL search API invocation, not proof of an external
        // dispatch: Prowlarr may still cache or suppress the request.
        result.put("searchDispatched",dispatched);
        if(stillSame)putPause(result,pause,source,scope,token,false);
        // If the pause elapsed while inspecting its warning, discard evidence.
        // A refresh may observe a different protected interval and must compare
        // the exact opaque token before retaining even a known category.
        if(!stillSame||!Objects.equals(observedIdentity,result.get("pauseIdentity")))reason=ProwlarrFailureEvidence.Category.UNKNOWN;
        reason.put(result);
        return result;
    }
    Map<String,Object> checkSearch(int source,String scope,String token,String query,boolean confirmed){
        return checkSearch(source,scope,token,query,confirmed,()->true);
    }
    /** Optional current-network predicate for explicit bounded batch requests. */
    Map<String,Object> checkSearch(int source,String scope,String token,String query,boolean confirmed,
                                   java.util.function.BooleanSupplier currentNetwork){
        return checkSearch(source,scope,token,query,confirmed,currentNetwork,null);
    }
    Map<String,Object> checkSearch(int source,String scope,String token,String query,boolean confirmed,
                                   java.util.function.BooleanSupplier currentNetwork,MemoryObservation memory){
        return checkSearch(source,scope,token,query,confirmed,currentNetwork,memory,false);
    }
    /** Optional diagnostic mode has no external query, even if the pause
     * expires while the user is opening/confirming the diagnosis. */
    Map<String,Object> checkSearch(int source,String scope,String token,String query,boolean confirmed,
                                   java.util.function.BooleanSupplier currentNetwork,MemoryObservation memory,boolean diagnosticOnly){
        synchronized(SourceSetup.MUTATION){
            long started=System.nanoTime();int profile=-1;boolean dispatched=false;
            if(!confirmed||source<=0||!Arrays.asList("direct","embedded","external").contains(scope)||
                    token==null||!token.matches("[0-9a-f]{64}"))
                return withDispatch(searchResult("refused","Выберите и подтвердите источник и запрос.","",0,-1,-1,started),dispatched);
            try{
                if(!currentNetwork.getAsBoolean())return withDispatch(searchResult("network_changed","Сеть изменилась. Нужна новая проверка.",scope,source,profile,-1,started),dispatched);
                if(!diagnosticOnly){cleanQuery(query);api.checkSearchAdmission();}
                MemoryIdentity[] identity=memory==null?null:new MemoryIdentity[1];
                ProwlarrFailureEvidence.Subject[] diagnostic=new ProwlarrFailureEvidence.Subject[1];
                profile=checkRoute(source,scope,token,identity,diagnostic);
                MemoryIdentity before=identity==null?null:identity[0];
                Pause pause=verifiedPause(source);
                if(pause!=null)return backoffResult("Prowlarr временно приостановил источник после ошибки. Новый запрос поиска не отправлен.",scope,source,profile,pause,started,false,diagnostic[0],currentNetwork,token);
                if(diagnosticOnly){
                    if(!currentNetwork.getAsBoolean())return withDispatch(searchResult("network_changed","Сеть изменилась. Нужна новая проверка.",scope,source,profile,-1,started),dispatched);
                    Map<String,Object> result=searchResult("pause_cleared","Пауза больше не наблюдается. Можно вручную проверить поиск; доступность источника ещё не подтверждена.",scope,source,profile,-1,started);
                    result.put("searchDispatched",false);
                    return result;
                }
                String path=V+"search?query="+URLEncoder.encode(query,"UTF-8")+"&type=search&indexerIds="+source;
                // Never resolve, fetch or return download links, titles, or query text.
                JSONArray rows;
                // Snapshot and backoff reads can take time. Gate again immediately
                // before the sole possible external dispatch, not only on worker entry.
                if(!currentNetwork.getAsBoolean())return withDispatch(searchResult("network_changed","Сеть изменилась. Нужна новая проверка.",scope,source,profile,-1,started),dispatched);
                dispatched=true;
                try{rows=new JSONArray(api.request("GET",path,null));}
                catch(Exception failure){
                    if(failure instanceof LocalHttpStatus){
                        int status=((LocalHttpStatus)failure).code;
                        if(status==401||status==403||status==429||status==503)throw failure;
                    }
                    // Prowlarr returns HTTP 400 when all selected sources are
                    // unavailable. Recheck health; do not read/log response body.
                    try{if(checkRoute(source,scope,token,null,diagnostic)==profile){
                        pause=verifiedPause(source);
                        if(pause!=null)return backoffResult("Во время проверки Prowlarr приостановил источник после ошибки.",scope,source,profile,pause,started,true,diagnostic[0],currentNetwork,token);
                    }}catch(PauseStatusUnavailable pauseUnknown){throw pauseUnknown;}catch(LocalHttpStatus refusal){if(refusal.code==429||refusal.code==503)throw refusal;}catch(Exception ignored){}
                    throw failure;
                }
                if(rows.length()>10000)throw new IOException("Search row limit");
                int count=0;
                for(int i=0;i<rows.length();i++){
                    JSONObject row=rows.getJSONObject(i);
                    if(positive(row.opt("indexerId"),Integer.MAX_VALUE)!=source||!"torrent".equalsIgnoreCase(row.optString("protocol")))
                        throw new IOException("Unexpected search scope");
                    count++;
                }
                if(!currentNetwork.getAsBoolean())return withDispatch(searchResult("network_changed","Сеть изменилась. Нужна новая проверка.",scope,source,profile,-1,started),dispatched);
                int after=checkRoute(source,scope,token,identity,diagnostic);
                if(after!=profile)throw new Conflict();
                pause=verifiedPause(source);
                if(pause!=null)return backoffResult("Во время проверки Prowlarr приостановил источник после ошибки.",scope,source,profile,pause,started,true,diagnostic[0],currentNetwork,token);
                if(!currentNetwork.getAsBoolean())return withDispatch(searchResult("network_changed","Сеть изменилась. Нужна новая проверка.",scope,source,profile,-1,started),dispatched);
                Map<String,Object> result=searchResult(count==0?"empty":"ok",count==0?
                    "Prowlarr вернул пустой ответ. Доступность самого источника не подтверждена.":
                    "Получены строки поиска. Воспроизведение отдельно не проверено.",scope,source,profile,count,started);
                SearchResults.LinkSummary links=api.links(rows);
                result.put("inlineCount",links.ready); // phone-selectable now, not a byte or frame
                result.put("linkCount",links.withLink);
                result.put("pendingLinkCount",links.pending);
                result.put("searchDispatched",true);
                // Observation uses the same two snapshots, not a new search or
                // background operation. Memory failures do not undo search.
                if(memory!=null&&before!=null&&before.same(identity[0])&&currentNetwork.getAsBoolean())
                    try{memory.observed(before,source,profile,result);}catch(RuntimeException ignored){}
                return result;
            }catch(SearchNotReady notReady){
                String detail="no_sources".equals(notReady.status)?"В Prowlarr нет настроенных торрент-источников.":
                    "source_disabled".equals(notReady.status)?"Выбранный источник выключен. Проверьте список источников.":"Выбранный источник удалён. Обновите список.";
                return withDispatch(searchResult(notReady.status,detail,scope,source,profile,-1,started),dispatched);
            }catch(PauseStatusUnavailable e){
                if(!currentNetwork.getAsBoolean())return withDispatch(searchResult("network_changed","Сеть изменилась. Нужна новая проверка.",scope,source,profile,-1,started),dispatched);
                return localFailure("pause_unknown",dispatched?
                    "После запроса статус паузы неизвестен. Результат не подтверждён; обновите состояние, не повторяйте поиск.":
                    "Статус паузы неизвестен. Запрос поиска не отправлен; обновите состояние источника.",scope,source,profile,started,dispatched,0);
            }catch(LocalHttpStatus e){
                String state,detail;
                switch(e.code){
                    case 401:state="local_auth";detail="Локальный API Prowlarr отклонил авторизацию (401). Проверьте настройки сервиса.";break;
                    case 403:state="local_access_denied";detail="Локальный API Prowlarr отклонил доступ (403). Проверьте настройки сервиса.";break;
                    case 429:state="local_rate_limit";detail="Локальный API Prowlarr ограничил частоту запросов (429). Повторите позже.";break;
                    default:state=e.code>=500&&e.code<=599?"local_service_unavailable":"local_http_rejected";
                        detail="Локальный API Prowlarr не подтвердил запрос. Причина ответа внешнего источника неизвестна.";
                }
                if(e.locallyHeld)dispatched=false;
                if(e.code==429||e.code==503)detail+=e.retry>0?" Повторить не раньше чем через "+e.retry+" сек.":" Срок повтора не указан.";
                Map<String,Object> failure=localFailure(state,detail,scope,source,profile,started,dispatched,e.code);
                if((e.code==429||e.code==503)&&e.retry>0)failure.put("retryAfterSeconds",e.retry);
                return failure;
            }catch(java.net.ConnectException|java.net.NoRouteToHostException e){
                return localFailure("unavailable","Локальный API Prowlarr не ответил.",scope,source,profile,started,dispatched,0);
            }catch(Conflict|Refused e){
                return withDispatch(searchResult("stale","Источник или маршрут не подтверждён. Обновите состояние и повторите вручную.",scope,source,profile,-1,started),dispatched);
            }catch(SocketTimeoutException e){
                return localFailure("timeout","Истекло ожидание локального API Prowlarr. Причина отказа внешнего источника не подтверждена.",scope,source,profile,started,dispatched,0);
            }catch(Exception e){
                return withDispatch(searchResult("error","Prowlarr не подтвердил корректный ответ поиска или состояние источника.",scope,source,profile,-1,started),dispatched);
            }
        }
    }
    Map<String,Object> status(){synchronized(SourceSetup.MUTATION){return statusLocked();}}
    Map<String,Object> explicitStatus(){
        synchronized(SourceSetup.MUTATION){
            Map<String,Object> result=statusLocked();
            result.put("globalProxyState",globalProxyState(api));
            return result;
        }
    }
    static String globalProxyState(Api api){
        try{
            String state=api.globalProxyState();
            return "enabled".equals(state)||"disabled".equals(state)?state:"unknown";
        }catch(Exception ignored){return "unknown";}
    }
    private Map<String,Object> failed(boolean rollback){
        Map<String,Object> out=statusLocked();
        String status=String.valueOf(out.get("status"));
        String notice=rollback&&"off".equals(status)?"Откат подтверждён повторным чтением."
            :!rollback&&"active".equals(status)?"Назначение подтверждено повторным чтением."
            :rollback?"Откат не подтверждён. Повторите проверку; не удаляйте чужие теги."
            :"off".equals(status)?"Профиль не применён. Проверьте выбранный источник и локальный прокси."
            :"Применение не подтверждено. Если профиль остался незавершённым, отмените его в NODE01.";
        out.put("notice",notice);return out;
    }
    Map<String,Object> apply(int source,int port,String expected,boolean confirmed){
        return apply(source,port,expected,confirmed,()->true);
    }
    Map<String,Object> apply(int source,int port,String expected,boolean confirmed,java.util.function.BooleanSupplier current){
        synchronized(SourceSetup.MUTATION){return applyLocked(source,port,expected,confirmed,null,null,current);}
    }
    String existingOrigin(int source,String token)throws Exception{
        synchronized(SourceSetup.MUTATION){
            if(source<=0||token==null||journal()!=null)throw new Refused();
            Snapshot s=new Snapshot();requireAllReady(s);JSONObject row=s.indexers.get(source);
            String host=embeddedHost(row);
            if(s.hasMarker()||host==null||!token.equals(embeddedSelection(row,host))||s.conflictingProxy(row,0)||searchBackoff(source)>=0)
                throw new Refused();
            return host;
        }
    }
    /** Revalidate the same source after a successful direct preflight. */
    String existingDirectSelection(int source,String token,String expectedHost)throws Exception{
        synchronized(SourceSetup.MUTATION){
            if(!expectedHost.equals(existingOrigin(source,token)))throw new Refused();
            Snapshot s=new Snapshot();requireAllReady(s);JSONObject row=s.indexers.get(source);
            if(s.hasMarker()||!expectedHost.equals(embeddedHost(row))||
                    !token.equals(embeddedSelection(row,expectedHost))||s.conflictingProxy(row,0))
                throw new Refused();
            return selection(row);
        }
    }
    /** Unsaved standard Test must be direct, even when other sources own
     * independent routes. Only exact verified managed proxy/tag pairs may
     * coexist; a global or unknown proxy is not proven independent. */
    void verifySavedAlternate(int source)throws Exception{
        synchronized(SourceSetup.MUTATION){
            if(journal()!=null)throw new Conflict();
            Snapshot snapshot=new Snapshot();requireAllReady(snapshot);
            JSONObject row=snapshot.indexers.get(source);
            if(!eligible(row)||!tags(row).isEmpty()||snapshot.hasMarker()||snapshot.conflictingProxy(row,0))throw new Conflict();
            Set<Integer> managedProxies=new HashSet<>();
            for(Journal j:snapshot.knownJournals){
                Owned owned=new Owned(snapshot,j);
                if(owned.proxyId==0||!managedProxies.add(owned.proxyId))throw new Conflict();
            }
            if(!managedProxies.equals(snapshot.proxies.keySet()))throw new Conflict();
        }
    }
    /** Read-only gate for a fresh catalog entry. All existing managed slots
     * must be live and exclusively owned, and an untagged candidate must not
     * inherit an unscoped proxy. No search, recovery or mutation. */
    boolean candidateCapacity(JSONObject candidate,String token)throws Exception{
        synchronized(SourceSetup.MUTATION){
            if(candidate==null||candidateOrigin(candidate,token)==null||candidate.has("id")||
                !candidate.optBoolean("enable")||candidate.optJSONArray("tags")==null||
                candidate.optJSONArray("tags").length()!=0||journal()!=null)throw new Refused();
            Snapshot snapshot=new Snapshot();requireAllReady(snapshot);
            if(snapshot.hasMarker()||duplicateDefinition(snapshot,candidate))throw new Conflict();
            for(JSONObject proxy:snapshot.proxies.values())if(tags(proxy).isEmpty())throw new Conflict();
            return snapshot.knownJournals.size()<ScopedRouteSlots.MAX;
        }
    }

    /** Local inventory reads can outlast the network on which Test was approved.
     * A full registry still permits a direct connection. */
    void verifyDirectCandidate(JSONObject candidate,String token,java.util.function.BooleanSupplier current)throws Exception{
        if(!current.getAsBoolean())throw new Refused();
        candidateCapacity(candidate,token);
        if(!current.getAsBoolean())throw new Refused();
    }

    /** Add only a fresh, explicitly selected official catalog definition, using
     * Prowlarr's standard Test and Save. A provisional v3 journal has source=0
     * until a single owned tag proves the assigned ID. Recovery never deletes
     * an indexer, and never retries a lost Save response blindly. */
    Map<String,Object> addEmbedded(JSONObject candidate,int profile,String token,boolean confirmed){
        return addEmbedded(candidate,profile,token,confirmed,()->true);
    }
    Map<String,Object> addEmbedded(JSONObject candidate,int profile,String token,boolean confirmed,
                                  java.util.function.BooleanSupplier current){
        synchronized(SourceSetup.MUTATION){
            Lease lease=null;Journal j=null;
            String marker=PREFIX+UUID.randomUUID().toString().replace("-","");
            try{
                if(!confirmed||!current.getAsBoolean()||engine==null||!EmbeddedByeDpi.validScopedProfile(profile)||token==null||
                    !token.equals(candidateToken(candidate))||!candidate.optBoolean("enable")||candidate.has("id")||
                    candidate.optJSONArray("tags")==null||candidate.optJSONArray("tags").length()!=0||journal()!=null)
                    return failed(false);
                if(!candidateCapacity(candidate,token)||inventory==null&&engine.current()!=null)return failed(false);
                Snapshot s;
                if(!current.getAsBoolean())return failed(false);
                String host=originHost(candidate);
                if(!current.getAsBoolean())throw new Refused();
                lease=engine.start(marker,profile,host);
                if(lease==null||!lease.valid()||lease.profile!=profile||!host.equals(lease.host))throw new Refused();
                j=new Journal(marker,token,binding,0,lease.port,0,0,"preadd",lease.username,hash(lease.password),hash(lease.host),profile);
                persist(j);
                if(!current.getAsBoolean())throw new Refused();
                api.request("POST",TAG,new JSONObject().put("label",marker));
                s=new Snapshot();requireOtherReady(s,marker);Owned o=new Owned(s,j);
                if(o.tagId==0||o.proxy!=null||o.attached||duplicateDefinition(s,candidate)||!j.matches(engine.current(j.marker)))throw new Conflict();
                known(j,o);
                if(!current.getAsBoolean())throw new Refused();
                api.request("POST",PROXY,proxyBody(j,lease));
                s=new Snapshot();requireOtherReady(s,marker);o=new Owned(s,j);
                if(o.proxyId==0||o.attached||duplicateDefinition(s,candidate)||!j.matches(engine.current(j.marker)))throw new Conflict();
                known(j,o);
                JSONObject selected=new JSONObject(candidate.toString()).put("tags",new JSONArray().put(j.tag));
                if(!current.getAsBoolean())throw new Refused();
                api.request("POST",INDEX+"/test",selected);
                s=new Snapshot();requireOtherReady(s,marker);o=new Owned(s,j);
                if(o.proxyId==0||o.attached||duplicateDefinition(s,candidate)||!j.matches(engine.usableForSearch(j.marker)))throw new Conflict();
                known(j,o); // durable and re-read before the one ordinary Save
                if(!current.getAsBoolean())throw new Refused();
                api.request("POST",INDEX,selected);
                s=new Snapshot();requireOtherReady(s,marker);o=new Owned(s,j);
                if(!o.complete()||!embeddedLive(j,o.source)||s.conflictingProxy(o.source,o.proxyId))throw new Conflict();
                known(j,o);j.phase="active";persist(j);
                return statusLocked();
            }catch(Exception failure){
                // A lost save response may already be an owned, verified source.
                // No repeat Save and no deletion of the source in any state.
                if(j!=null){
                    try{
                        Journal actual=journal();
                        if(actual==null||!j.marker.equals(actual.marker)||!binding.equals(actual.binding)){
                            stopLease(marker,lease);return failed(false);
                        }
                    }catch(Exception unavailable){
                        stopLease(marker,lease);return failed(false);
                    }
                    Map<String,Object> state=statusLocked();
                    if("active".equals(state.get("status")))return state;
                    stopLease(marker,lease);
                    Map<String,Object> rolled=revert(true);
                    rolled.put("notice","Добавление не подтверждено. Откат касается только собственного профиля NODE01.");
                    return rolled;
                }
                stopLease(marker,lease);return failed(false);
            }
        }
    }
    Map<String,Object> applyEmbedded(int source,int profile,String expected,boolean confirmed){
        return applyEmbedded(source,profile,expected,confirmed,()->true);
    }
    Map<String,Object> applyEmbedded(int source,int profile,String expected,boolean confirmed,java.util.function.BooleanSupplier current){
        synchronized(SourceSetup.MUTATION){
            if(engine==null||!confirmed||!current.getAsBoolean()||source<=0||!EmbeddedByeDpi.validScopedProfile(profile)||expected==null||!expected.matches("[0-9a-f]{64}"))
                return failed(false);
            Lease lease=null;
            String marker=PREFIX+UUID.randomUUID().toString().replace("-","");
            try{
                if(journal()!=null)return failed(false);
                Snapshot snap=new Snapshot();requireAllReady(snap);JSONObject target=snap.indexers.get(source);
                String host=embeddedHost(target);
                if(snap.hasMarker()||host==null||!expected.equals(embeddedSelection(target,host))||snap.conflictingProxy(target,0))
                    throw new Refused();
                // Do not replace a neutral test/another lease; the user stops it explicitly.
                if(inventory==null&&engine.current()!=null){
                    Map<String,Object> out=statusLocked();out.put("notice","Сначала остановите текущую встроенную сессию.");return out;
                }
                if(!current.getAsBoolean())throw new Refused();
                lease=engine.start(marker,profile,host);
                if(lease==null||!lease.valid()||lease.profile!=profile||!host.equals(lease.host))throw new Refused();
                Map<String,Object> out=applyLocked(source,lease.port,expected,true,lease,marker,current);
                if(!"active".equals(out.get("status"))){stopLease(marker,lease);out=statusLocked();out.put("notice","Назначение не подтверждено. Встроенная сессия остановлена; при необходимости откатите профиль.");}
                return out;
            }catch(Exception failed){
                stopLease(marker,lease);return failed(false);
            }
        }
    }
    private void stopLease(String marker,Lease lease){
        try{
            if(engine==null||lease==null)return;Lease current=engine.current(marker);
            if(current!=null&&lease.port==current.port&&lease.username.equals(current.username))engine.stop(marker);
        }catch(Exception ignored){}
    }
    private Map<String,Object> applyLocked(int source,int port,String expected,boolean confirmed,Lease lease,String reservedMarker,java.util.function.BooleanSupplier current){
        if(!confirmed||!current.getAsBoolean()||source<=0||port<1||port>65535||expected==null||!expected.matches("[0-9a-f]{64}"))return failed(false);
        try{
            if(journal()!=null){
                Map<String,Object> out=statusLocked();
                out.put("notice","Сначала уберите существующий профиль NODE01.");return out;
            }
            Snapshot s=new Snapshot();requireAllReady(s);JSONObject target=s.indexers.get(source);
            String host=lease==null?null:embeddedHost(target);
            if(s.hasMarker()||!eligible(target)||s.conflictingProxy(target,0)||
                (lease==null?!expected.equals(selection(target)):
                 host==null||!host.equals(lease.host)||!expected.equals(embeddedSelection(target,host))))throw new Refused();
            String original=configFingerprint(target,0);
            if(!current.getAsBoolean())throw new Refused();
            String marker=reservedMarker==null?PREFIX+UUID.randomUUID().toString().replace("-",""):reservedMarker;
            if(!marker.matches(MARKER))throw new Refused();
            if(find(s.tags,"label",marker)!=null||find(s.proxies,"name",marker)!=null)throw new Conflict();
            Journal j=new Journal(marker,sourceKey(target),binding,source,port,0,0,"apply",
                lease==null?"":lease.username,lease==null?"":hash(lease.password),lease==null?"":hash(lease.host),lease==null?0:lease.profile);
            persist(j);
            if(!current.getAsBoolean())throw new Refused();
            api.request("POST",TAG,new JSONObject().put("label",marker));
            s=new Snapshot();requireOtherReady(s,marker);Owned o=new Owned(s,j);
            if(o.tagId<=0||o.proxy!=null||o.attached||!eligible(o.source)||!original.equals(configFingerprint(o.source,0))||s.conflictingProxy(o.source,0))throw new Conflict();
            known(j,o); // durable before creation of the enabled tagged proxy
            if(j.embedded()&&(!embeddedLive(j,o.source)||!expected.equals(embeddedSelection(o.source,embeddedHost(o.source)))))throw new Conflict();
            if(!current.getAsBoolean())throw new Refused();
            api.request("POST",PROXY,proxyBody(j,lease)); // Prowlarr's own validation, no forceSave
            s=new Snapshot();requireOtherReady(s,marker);o=new Owned(s,j);
            if(o.proxyId<=0||o.attached||!eligible(o.source)||!j.sourceKey.equals(sourceKey(o.source))||!original.equals(configFingerprint(o.source,0))||
                s.conflictingProxy(o.source,o.proxyId)||j.embedded()&&(!embeddedLive(j,o.source)||
                !expected.equals(embeddedSelection(o.source,embeddedHost(o.source)))))throw new Conflict();
            known(j,o); // durable before the single-source bulk Add
            if(!current.getAsBoolean())throw new Refused();
            api.request("PUT",INDEX+"/bulk",change(j,true));
            s=new Snapshot();requireOtherReady(s,marker);o=new Owned(s,j);
            if(!o.complete()||!eligible(o.source)||!original.equals(configFingerprint(o.source,o.tagId))||s.conflictingProxy(o.source,o.proxyId)||j.embedded()&&!embeddedLive(j,o.source))throw new Conflict();
            j.phase="active";known(j,o);
            return statusLocked();
        }catch(Exception e){return failed(false);}
    }
    /** Explicit stop never leaves a listener running merely because rollback failed.
     * Only an embedded profile is reverted here; external profiles are untouched.
     * A failed rollback leaves the durable journal/owned route visibly pending. */
    Map<String,Object> stopEmbedded(boolean confirmed){
        synchronized(SourceSetup.MUTATION){
            if(!confirmed)return failed(true);
            boolean stopped=true;
            // Read only local durable intent before stopping. When the exact
            // managed marker is known, do not touch another engine.
            Journal owned=null;
            try{owned=journal();if(owned!=null)verifyBinding(owned);}catch(Exception ignored){owned=null;}
            final String marker=owned!=null&&owned.embedded()?owned.marker:null;
            // Process first; local API may be unavailable or take many seconds.
            try{if(engine!=null){if(marker==null)engine.stop();else engine.stop(marker);}}catch(Exception e){stopped=false;}
            try{if(engine!=null&&(marker==null?engine.current():engine.current(marker))!=null)stopped=false;}catch(Exception e){stopped=false;}
            try{Journal j=journal();if(j!=null&&j.embedded())revert(true);}catch(Exception ignored){}
            Map<String,Object> out=statusLocked();
            out.put("engineStopped",stopped);
            if(!stopped)out.put("notice","Остановка встроенного процесса не подтверждена.");
            else if(Boolean.TRUE.equals(out.get("hasProfile"))&&!"external".equals(out.get("mode")))
                out.put("notice","Встроенный процесс остановлен; откат профиля не подтверждён. Проверьте журнал и удалите только профиль NODE01.");
            return out;
        }
    }
    Map<String,Object> revert(boolean confirmed){
        synchronized(SourceSetup.MUTATION){
            if(!confirmed)return failed(true);
            Journal target=null;Lease ownedLease=null;
            try{
                Journal j=journal();if(j==null)return statusLocked();verifyBinding(j);
                target=j;
                if(j.embedded()&&engine!=null){Lease l=engine.current(j.marker);if(j.matches(l))ownedLease=l;}
                Snapshot s=new Snapshot();Owned o=new Owned(s,j);
                j.phase="revert";known(j,o); // persist intent before every deletion/removal
                if(o.attached){
                    api.request("PUT",INDEX+"/bulk",change(j,false));
                    s=new Snapshot();o=new Owned(s,j);if(o.attached)throw new Conflict();known(j,o);
                }
                if(o.proxyId>0){
                    api.request("DELETE",PROXY+"/"+o.proxyId,null);
                    s=new Snapshot();o=new Owned(s,j);if(o.proxy!=null||o.attached)throw new Conflict();known(j,o);
                }
                if(o.tagId>0){
                    if(o.attached||o.proxy!=null)throw new Conflict();
                    api.request("DELETE",TAG+"/"+o.tagId,null);
                    s=new Snapshot();o=new Owned(s,j);if(o.tag!=null||o.proxy!=null||o.attached)throw new Conflict();
                }
                // With durable multi-slot ownership, do not discard the
                // exact recovery record until its managed listener is also
                // positively retired. A failed stop leaves phase=revert.
                if(inventory!=null&&j.embedded()){
                    if(engine==null)throw new Conflict();
                    engine.stop(j.marker);
                    if(engine.current(j.marker)!=null)throw new Conflict();
                }
                store.write("");return statusLocked();
            }catch(Exception e){return failed(true);}
            finally{
                if(inventory==null&&target!=null&&target.embedded()&&ownedLease!=null&&!locallyPresent())stopLease(target.marker,ownedLease);
            }
        }
    }
}
