package dev.hck.homecinema;

import org.json.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import dev.hck.diag.ReadBudget;
import java.util.function.BooleanSupplier;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

final class ParserSearch {
    private static final Semaphore SEARCHES=new Semaphore(2);
    // Prowlarr's interactive /search awaits every selected indexer. Split it
    // into a fixed number of independent groups so slow sources don't discard
    // completed responses. Never add, enable, retry or bypass an indexer.
    private static final int MAX_GROUPS=4, QUERY_MS=17000, MAX_SOURCES=128, MAX_REPLY_BYTES=4*1024*1024;
    private static final ThreadPoolExecutor WORKERS=new ThreadPoolExecutor(MAX_GROUPS*2,MAX_GROUPS*2,
        15,TimeUnit.SECONDS,new SynchronousQueue<>(),r->{Thread t=new Thread(r,"hc-search-source");t.setDaemon(true);return t;});
    static {WORKERS.allowCoreThreadTimeOut(true);}

    static final class Sources {
        final int total, enabled, paused;
        final List<Integer> ids;
        final Map<Integer,String> identities;
        Sources(int t,int e){this(t,e,Collections.emptyList());}
        Sources(int t,int e,List<Integer> ids){this(t,e,ids,-1);}
        private Sources(int t,int e,List<Integer> ids,int paused){
            this(t,e,ids,paused,Collections.emptyMap());
        }
        private Sources(int t,int e,List<Integer> ids,int paused,Map<Integer,String> identities){
            total=t;enabled=e;this.ids=Collections.unmodifiableList(new ArrayList<>(ids));this.paused=paused;
            this.identities=Collections.unmodifiableMap(new HashMap<>(identities));
        }
        String label(){
            if(total<0)return "Источники: не проверены";
            if(total==0)return "Нет индексаторов · добавьте источник";
            if(enabled==0)return "Нет включённых индексаторов";
            return "Индексаторы: "+enabled+" из "+total+" включено";
        }
    }
    static Sources sources(String base,String key)throws Exception{return sources(base,key,false);}
    private static String identity(JSONObject row)throws Exception{return fingerprint(row.toString());}
    static String fingerprint(String value)throws Exception{
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(digest);
    }
    private static Sources sources(String base,String key,boolean retainIdentity)throws Exception{
        long deadline=ReadBudget.deadline(2500);
        HttpURLConnection c=open(base+"/api/v1/indexer",key,2500);
        try{
            int status=c.getResponseCode();
            if(status==401||status==403)throw new ApiAuthorization();
            if(status!=200)throw new IOException();
            JSONArray rows;
            try{rows=new JSONArray(ReadBudget.text(c.getInputStream(),2*1024*1024,deadline));}
            catch(JSONException invalid){throw new ApiMalformed();}
            int total=0,enabled=0;
            List<Integer> ids=new ArrayList<>();Map<Integer,String> identities=new HashMap<>();
            for(int i=0;i<rows.length();i++){
                JSONObject r=rows.optJSONObject(i);
                if(r==null||!"torrent".equalsIgnoreCase(r.optString("protocol")))continue;
                total++;
                if(r.optBoolean("enable")){
                    enabled++;
                    int id=r.optInt("id",-1);
                    if(id>0&&!ids.contains(id)){ids.add(id);if(retainIdentity)identities.put(id,identity(r));}
                }
            }
            return new Sources(total,enabled,ids,-1,identities);
        }finally{c.disconnect();}
    }
    /** Local startup/readiness snapshot: two bounded API reads, no source
     * request. A missing health response remains unknown, not zero pauses. */
    static Sources localStatus(String base,String key)throws Exception{
        Sources listed=sources(base,key);
        if(listed.enabled==0)return new Sources(listed.total,0,listed.ids,0);
        if(listed.ids.size()!=listed.enabled||listed.enabled>MAX_SOURCES)return listed;
        Set<Integer> paused=blocked(base,key,listed,0);
        return new Sources(listed.total,listed.enabled,listed.ids,paused==null?-1:paused.size());
    }
    static final class Result {
        final JSONArray rows;
        final String status;
        final int groups,responded,timedOut,authFailures,malformed,enabledSources,pausedSources;
        final SearchResults.Projection accounting;
        final Continuation continuation;
        Result(JSONArray r,String s,int g,int ok,int timedOut,int authFailures,int malformed,SearchResults.Projection accounting,Continuation continuation,int enabledSources,int pausedSources){
            rows=r;status=s;groups=g;responded=ok;this.timedOut=timedOut;this.authFailures=authFailures;this.malformed=malformed;this.accounting=accounting;this.continuation=continuation;this.enabledSources=enabledSources;this.pausedSources=pausedSources;
        }
        boolean partial(){return responded<groups;}
    }
    static final class Busy extends IOException {}
    static final class NoSources extends IOException {
        final Sources sources;
        NoSources(Sources sources){this.sources=sources;}
    }
    static final class ApiTimeout extends SocketTimeoutException {}
    static final class ApiError extends IOException {}
    static final class ApiAuthorization extends IOException {}
    static final class ApiMalformed extends IOException {}
    static final class SourcesTimeout extends SocketTimeoutException {
        final int groups,timedOut;
        SourcesTimeout(int groups,int timedOut){this.groups=groups;this.timedOut=timedOut;}
    }
    static final class SourceBackoff extends IOException {
        final int enabled,blocked;
        SourceBackoff(int enabled,int blocked){this.enabled=enabled;this.blocked=blocked;}
        String label(){return "Prowlarr временно приостановил "+blocked+" из "+enabled+
            " источников после ошибок. Проверьте их состояние в Prowlarr.";}
    }
    static final class SearchError extends IOException {
        final int groups;
        SearchError(int groups){this.groups=groups;}
    }
    static Result search(String base,String key,String query,String type,List<String> cats)throws Exception{
        return search(base,key,query,type,cats,QUERY_MS,0,null);
    }
    static Result searchTraced(String base,String key,String query,String type,List<String> cats,int trace)throws Exception{
        return search(base,key,query,type,cats,QUERY_MS,trace,null);
    }
    // A shorter budget is injected only by the synthetic loopback tests.
    static Result search(String base,String key,String query,String type,List<String> cats,int queryMs)throws Exception{
        return search(base,key,query,type,cats,queryMs,0,null);
    }
    static Result searchRetained(String base,String key,String query,String type,List<String> cats,int queryMs,int trace)throws Exception{
        return search(base,key,query,type,cats,queryMs,trace,directPolicy(()->true));
    }
    static Result searchRetained(String base,String key,String query,String type,List<String> cats,int trace)throws Exception{
        return searchRetained(base,key,query,type,cats,QUERY_MS,trace);
    }
    interface RoutePolicy {
        // Local read-only validation, opaque token; null is unavailable.
        String snapshot(String base,String key);
        // Cheap local context only: never perform network I/O under registry lock.
        boolean live();
    }
    static RoutePolicy directPolicy(BooleanSupplier live){
        return new RoutePolicy(){
            public boolean live(){return live.getAsBoolean();}
            public String snapshot(String base,String key){return live()&&directInventory(base,key)&&live()?"direct":null;}
        };
    }
    static Result searchRetained(String base,String key,String query,String type,List<String> cats,int trace,RoutePolicy route)throws Exception{
        return search(base,key,query,type,cats,QUERY_MS,trace,route);
    }
    private static String routeSnapshot(RoutePolicy route,String base,String key){
        try{return route!=null&&route.live()?route.snapshot(base,key):null;}catch(Exception unavailable){return null;}
    }
    // Direct-only proof; any foreign or unknown proxy fails closed.
    private static boolean directInventory(String base,String key){
        HttpURLConnection c=null;
        try{
            long deadline=ReadBudget.deadline(600);
            c=open(base+"/api/v1/indexerproxy",key,600);
            if(c.getResponseCode()!=200)return false;
            JSONArray rows=new JSONArray(ReadBudget.text(c.getInputStream(),128*1024,deadline));
            return rows.length()==0;
        }catch(Exception unavailable){return false;}
        finally{if(c!=null)c.disconnect();}
    }
    private static Result search(String base,String key,String query,String type,List<String> cats,int queryMs,int trace,RoutePolicy route)throws Exception{
        if(!SEARCHES.tryAcquire())throw new Busy();
        final int correlation=trace>0&&trace<=999999999?trace:ThreadLocalRandom.current().nextInt(1,1000000000);
        try{
            // Unknown/proxied route falls back to the original search, not an
            // error or a second external search.
            String proof=routeSnapshot(route,base,key);
            boolean retain=proof!=null;
            Sources sources;
            try{sources=sources(base,key,retain);}
            catch(SocketTimeoutException e){throw new ApiTimeout();}
            catch(ApiAuthorization|ApiMalformed e){throw e;}
            catch(Exception e){throw new ApiError();}
            if(sources.enabled==0)throw new NoSources(sources);
            if(sources.ids.size()!=sources.enabled||sources.enabled>MAX_SOURCES)throw new ApiError();
            // Match the exact health predicate used by pinned Prowlarr's
            // IndexerFactory.Enabled(): enabled does not mean available.
            Set<Integer> blocked=blocked(base,key,sources,1);
            if(blocked!=null&&blocked.size()==sources.enabled)
                throw new SourceBackoff(sources.enabled,blocked.size());
            List<Integer> usable=new ArrayList<>(sources.ids);
            if(blocked!=null)usable.removeAll(blocked);
            return perform(base,key,query,type,cats,sources,usable,blocked,queryMs,correlation,route,proof);
        }finally{SEARCHES.release();}
    }
    // Prowlarr v3.1.0.5799 GET /api/v1/indexerstatus returns blocked
    // providers; pinned status service filters IsDisabled() before mapping.
    // The API omits null fields; timestamps can expire during the HTTP request.
    // Respect that state. Do not modify source config, retest, or retry.
    private static Set<Integer> blocked(String base,String key,Sources sources,int stage){
        Set<Integer> result=null;
        HttpURLConnection c=null;
        try{
            long deadline=ReadBudget.deadline(900);
            c=open(base+"/api/v1/indexerstatus",key,900);
            if(c.getResponseCode()!=200)throw new IOException();
            JSONArray rows=new JSONArray(ReadBudget.text(c.getInputStream(),128*1024,deadline));
            if(rows.length()>1024)throw new IOException();
            Set<Integer> found=new HashSet<>();
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.optJSONObject(i);
                if(row==null||!row.has("indexerId"))throw new IOException();
                int id=row.optInt("indexerId",-1);
                if(id<=0)throw new IOException();
                if(!row.isNull("disabledTill")&&sources.ids.contains(id)){
                    boolean active=true;
                    try{active=java.time.Instant.parse(row.getString("disabledTill")).isAfter(java.time.Instant.now());}
                    catch(Exception invalid){ /* Unknown expiry, respect pause. */ }
                    if(active)found.add(id);
                }
            }
            result=found;
        }catch(Exception unavailable){/* Unknown is not zero blocked. */}
        finally{if(c!=null)c.disconnect();}
        PhoneTrace.log("phone.search_health",sources.enabled,result==null?-1:result.size(),stage);
        return result;
    }
    static List<List<Integer>> groups(List<Integer> ids){
        List<List<Integer>> groups=new ArrayList<>();
        int n=Math.min(MAX_GROUPS,ids.size());
        for(int i=0;i<n;i++)groups.add(new ArrayList<>());
        for(int i=0;i<ids.size();i++)groups.get(i%n).add(ids.get(i));
        return groups;
    }
    private static final class Batch {
        final int index;
        final JSONArray rows;
        Batch(int index,JSONArray rows){this.index=index;this.rows=rows;}
    }
    private static JSONArray request(String url,String key,long deadline,int size,int ordinal)throws Exception{
        int remaining=(int)TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());
        if(remaining<=0)throw new SocketTimeoutException();
        long started=System.nanoTime();
        int status=0;HttpURLConnection c=null;
        try{
            c=open(url,key,remaining);status=c.getResponseCode();
            if(status==401||status==403)throw new ApiAuthorization();
            if(status!=200)throw new IOException("Search API rejected request");
            try{return new JSONArray(ReadBudget.text(c.getInputStream(),size,deadline));}
            catch(JSONException invalid){throw new ApiMalformed();}
        }finally{
            if(c!=null)c.disconnect();
            PhoneTrace.log("phone.search_http",ordinal,status>=100&&status<=599?status:0,
                Math.min(100000,TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started)));
        }
    }
    private static Result perform(String base,String key,String query,String type,List<String> cats,
        Sources sources,List<Integer> ids,Set<Integer> before,int queryMs,int correlation,RoutePolicy route,String proof)throws Exception{
        boolean retain=proof!=null;
        String url=base+"/api/v1/search?query="+URLEncoder.encode(query,"UTF-8");
        if("tvsearch".equals(type)||"search".equals(type))url+="&type="+type;
        for(String group:cats)for(String cat:group.split(","))if(cat.matches("[0-9]{1,6}"))url+="&categories="+cat;
        List<List<Integer>> groups=groups(ids);
        int n=groups.size(),completed=0,responded=0,timedOut=0,authFailures=0,malformed=0;
        long requestDeadline=ReadBudget.deadline(queryMs);
        int size=MAX_REPLY_BYTES/n;
        CompletionService<Batch> results=new ExecutorCompletionService<>(WORKERS);
        List<Future<Batch>> futures=new ArrayList<>();
        JSONArray[] batches=new JSONArray[n];
        try{
            for(int i=0;i<n;i++){
                StringBuilder address=new StringBuilder(url);
                for(int id:groups.get(i))address.append("&indexerIds=").append(id);
                final int index=i;final String endpoint=address.toString();
                try{futures.add(results.submit(()->new Batch(index,request(endpoint,key,requestDeadline,size,index+1))));}
                catch(RejectedExecutionException e){/* no queue: report a partial response, or Busy if none started */}
            }
            if(futures.isEmpty())throw new Busy();
            while(completed<futures.size()){
                long remaining=requestDeadline-System.nanoTime();
                Future<Batch> future=remaining<=0?results.poll():results.poll(remaining,TimeUnit.NANOSECONDS);
                if(future==null)break;
                completed++;
                try{Batch batch=future.get();batches[batch.index]=batch.rows;responded++;}
                catch(ExecutionException e){
                    if(e.getCause() instanceof SocketTimeoutException)timedOut++;
                    else if(e.getCause() instanceof ApiAuthorization)authFailures++;
                    else if(e.getCause() instanceof ApiMalformed)malformed++;
                }
            }
            // The common deadline is authoritative even if an HTTP peer never
            // finishes headers. Lingering socket reads hold a bounded worker;
            // cancellation does not start new work or automatically retry.
            timedOut+=futures.size()-completed;
        }finally{
            for(Future<Batch> future:futures)if(!future.isDone())future.cancel(true);
        }
        if(responded==0){
            if(authFailures==n)throw new ApiAuthorization();
            if(malformed==n)throw new ApiMalformed();
            Set<Integer> after=blocked(base,key,sources,2);
            if(after!=null&&after.size()==sources.enabled)throw new SourceBackoff(sources.enabled,after.size());
            if(timedOut>0)throw new SourcesTimeout(n,timedOut);
            throw new SearchError(n);
        }
        JSONArray src=new JSONArray();
        for(JSONArray batch:batches)if(batch!=null)for(int i=0;i<batch.length();i++)src.put(batch.get(i));
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
        SearchResults.Projection accounting=SearchResults.project(src,key,link->eligibleDownload(base,link),
            (link,end)->resolve(base,key,link,end),4,deadline,System::nanoTime,row->retain&&before!=null&&
                ids.contains(row.optInt("indexerId",-1))&&sources.identities.containsKey(row.optInt("indexerId",-1)));
        int torrents=accounting.torrents;
        JSONArray safe=accounting.rows();
        // Each numeric aggregate has the same short-lived correlation label,
        // even if two independent requests finish concurrently.
        int[] counts={accounting.input,accounting.inline,accounting.converted,
            accounting.duplicates(),accounting.invalid,accounting.failed,accounting.skipped,accounting.attempted};
        for(int i=0;i<counts.length;i++)PhoneTrace.log("phone.search_projection",correlation,i+1,counts[i]);
        Set<Integer> after=before;
        if(torrents==0){
            after=blocked(base,key,sources,2);
            if(accounting.input==0&&after!=null&&after.size()==sources.enabled)throw new SourceBackoff(sources.enabled,after.size());
        }
        String status=torrents==0?"Ответ API: результатов нет":
            "Найдено "+torrents+" · передано "+safe.length();
        if(accounting.input!=torrents)status+=" · строк API "+accounting.input;
        if(accounting.duplicates()>0)status+=" · дублей "+accounting.duplicates();
        if(accounting.invalid>0)status+=" · непригодных "+accounting.invalid;
        if(accounting.failed>0)status+=" · преобразование не удалось "+accounting.failed;
        if(accounting.skipped>0)status+=" · не проверены по лимиту "+accounting.skipped;
        if(after!=null&&!after.isEmpty())status+=" · временно приостановлено "+after.size()+" из "+sources.enabled+" источников";
        if(torrents==0&&after==null)status+=" · состояние источников не проверено";
        if(n>1)status+=" · ответ API от "+responded+" из "+n+" групп";
        if(responded<n)status+=" · тайм-ауты "+timedOut+" · ошибки/занято "+(n-responded-timedOut);
        if(authFailures>0)status+=" · доступ отклонён в группах "+authFailures;
        if(malformed>0)status+=" · неверный формат в группах "+malformed;
        if(accounting.remaining()>0&&!Objects.equals(proof,routeSnapshot(route,base,key)))accounting.discardPending();
        Continuation continuation=accounting.remaining()>0?new Continuation(base,key,sources,accounting,correlation,n,responded,timedOut,authFailures,malformed,route,proof):null;
        return new Result(safe,status,n,responded,timedOut,authFailures,malformed,accounting,continuation,sources.enabled,after==null?-1:after.size());
    }
    /** A single bounded in-memory projection. Never serialise it, persist it
     * or offer it to a different request owner. The gateway will own that
     * binding when the user-visible continuation is integrated. */
    static final class Continuation {
        private final String base,keyFingerprint,routeProof;
        private final RoutePolicy route;
        private final Sources original;
        private final SearchResults.Projection projection;
        private final int correlation,groups,responded,timedOut,authFailures,malformed;
        private final long created=System.nanoTime();
        private static final long TTL=TimeUnit.SECONDS.toNanos(45);
        private boolean closed;
        Continuation(String base,String key,Sources original,SearchResults.Projection projection,int correlation,
                     int groups,int responded,int timedOut,int authFailures,int malformed,RoutePolicy route,String routeProof)throws Exception{
            this.route=route;this.routeProof=routeProof;
            this.base=base;this.keyFingerprint=fingerprint(key);this.original=original;this.projection=projection;this.correlation=correlation;
            this.groups=groups;this.responded=responded;this.timedOut=timedOut;this.authFailures=authFailures;this.malformed=malformed;
        }
        synchronized int remaining(){return closed?0:projection.remaining();}
        synchronized void discard(){closed=true;projection.discardPending();}
        private boolean current(BooleanSupplier allowed){return !closed&&System.nanoTime()-created<TTL&&allowed.getAsBoolean()&&route.live();}
        synchronized Result resume(String currentBase,String currentKey,BooleanSupplier allowed)throws Exception{
            if(!base.equals(currentBase)||!keyFingerprint.equals(fingerprint(currentKey))||!current(allowed)||remaining()==0){discard();throw new ApiError();}
            if(!SEARCHES.tryAcquire())throw new Busy();
            try{
                // Only the local configuration and cooldown API may be read.
                // Unknown health or source mutation is not permission to retry.
                if(!Objects.equals(routeProof,routeSnapshot(route,base,currentKey))){discard();throw new ApiError();}
                Sources now=sources(base,currentKey,true);
                Set<Integer> blocked=blocked(base,currentKey,now,2);
                Set<Integer> candidates=projection.pendingSources();
                if(blocked==null||!now.ids.equals(original.ids)||!now.identities.equals(original.identities)||
                   candidates.stream().anyMatch(id->blocked.contains(id)||!now.identities.containsKey(id))||!current(allowed)){
                    discard();throw new ApiError();
                }
                int processed=SearchResults.resume(projection,currentKey,link->eligibleDownload(base,link),
                    (link,end)->resolve(base,currentKey,link,end),4,ReadBudget.deadline(4000),System::nanoTime,()->current(allowed));
                if(!current(allowed)||!Objects.equals(routeProof,routeSnapshot(route,base,currentKey))){discard();throw new ApiError();}
                if(processed==0)throw new ApiTimeout();
                // Log only numeric aggregate, using the original correlation.
                int[] counts={projection.input,projection.inline,projection.converted,projection.duplicates(),
                    projection.invalid,projection.failed,projection.skipped,projection.attempted};
                for(int i=0;i<counts.length;i++)PhoneTrace.log("phone.search_projection",correlation,i+1,counts[i]);
                String status="Найдено "+projection.torrents+" · передано "+projection.unique()+
                    " · не проверены по лимиту "+projection.skipped;
                if(remaining()==0)discard();
                return new Result(projection.rows(),status,groups,responded,timedOut,authFailures,malformed,projection,closed?null:this,now.enabled,blocked.size());
            }catch(Busy e){throw e;}
            catch(Exception e){discard();throw e;}
            finally{SEARCHES.release();}
        }
    }
    private static HttpURLConnection open(String url,String key,int timeout)throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection(Proxy.NO_PROXY);
        c.setConnectTimeout(Math.min(3000,timeout));c.setReadTimeout(timeout);
        c.setInstanceFollowRedirects(false);c.setRequestProperty("X-Api-Key",key);return c;
    }
    /** Same endpoint restriction before consuming a resolver slot and again at I/O. */
    private static boolean eligibleDownload(String base,String link){
        try{
            URI u=new URI(link),origin=new URI(base);
            return "http".equals(u.getScheme())&&u.getUserInfo()==null&&u.getFragment()==null&&
                Arrays.asList("localhost","127.0.0.1").contains(u.getHost())&&
                u.getPort()==origin.getPort()&&u.getPath().matches("/[0-9]+/download");
        }catch(Exception invalid){return false;}
    }
    private static String resolve(String base,String key,String link,long deadline){
        HttpURLConnection c=null;
        try{
            if(!eligibleDownload(base,link))return "";
            int ms=(int)Math.min(1200,java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime()));
            if(ms<=0)return "";
            long requestDeadline=ReadBudget.deadline(ms);
            c=open(link,key,ms);
            int code=c.getResponseCode();
            if(code>=300&&code<400){
                String to=c.getHeaderField("Location");return to!=null&&to.startsWith("magnet:?")?to:"";
            }
            if(code!=200)return "";
            return TorrentMagnet.from(ReadBudget.read(c.getInputStream(),1024*1024,requestDeadline));
        }catch(Exception e){return "";}finally{if(c!=null)c.disconnect();}
    }
}
