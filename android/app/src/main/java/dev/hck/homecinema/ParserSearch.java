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

    static void requireServiceReady(String base)throws GroupFailure{
        SearchResults.ResolverPause pause=SearchResults.WAITS.pending(base);
        if(pause==null)return;
        GroupReport r=new GroupReport(1);r.retryAfter=pause.retry;
        r.states[0]=pause.code==429?"rate_limit":"unavailable";
        if(pause.code==429)throw new LocalRateLimit(r);throw new LocalServiceUnavailable(r);
    }

    /** Exact owner-classified IDs; never infer a class from implementation or name.
     * An immutable exclusion view carries a generation/lifecycle guard supplied by the owner.
     * The legacy default is empty, so existing saved ordinary sources remain untouched. */
    static final class InventoryScope {
        static final InventoryScope ALL=new InventoryScope(Collections.emptySet(),()->true);
        final Set<Integer> excluded;
        private final BooleanSupplier current;
        InventoryScope(Set<Integer> excluded,BooleanSupplier current){
            if(excluded==null||current==null||excluded.size()>MAX_SOURCES)throw new IllegalArgumentException("source scope");
            Set<Integer> validated=new HashSet<>();
            for(Integer id:excluded){
                if(id==null||id<=0)throw new IllegalArgumentException("source scope");
                validated.add(id);
            }
            this.excluded=Collections.unmodifiableSet(validated);this.current=current;
        }
        boolean live(){
            try{return current.getAsBoolean();}
            catch(RuntimeException denied){return false;}
        }
    }

    static final class Sources {
        final int total, enabled, paused;
        final List<Integer> ids;
        final Map<Integer,String> identities;
        final InventoryScope inventory;
        Sources(int t,int e){this(t,e,Collections.emptyList());}
        Sources(int t,int e,List<Integer> ids){this(t,e,ids,-1);}
        private Sources(int t,int e,List<Integer> ids,int paused){
            this(t,e,ids,paused,Collections.emptyMap());
        }
        private Sources(int t,int e,List<Integer> ids,int paused,Map<Integer,String> identities){
            this(t,e,ids,paused,identities,InventoryScope.ALL);
        }
        private Sources(int t,int e,List<Integer> ids,int paused,Map<Integer,String> identities,InventoryScope inventory){
            total=t;enabled=e;this.ids=Collections.unmodifiableList(new ArrayList<>(ids));this.paused=paused;
            this.identities=Collections.unmodifiableMap(new HashMap<>(identities));this.inventory=inventory;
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
        return sources(base,key,retainIdentity,InventoryScope.ALL);
    }
    private static Sources sources(String base,String key,boolean retainIdentity,InventoryScope inventory)throws Exception{
        if(!inventory.live())throw new ApiError();
        long deadline=ReadBudget.deadline(2500);
        requireServiceReady(base);
        HttpURLConnection c=open(base+"/api/v1/indexer",key,2500);
        try{
            int status=c.getResponseCode();
            if(status==401||status==403)throw new ApiAuthorization();
            if(status==429||status==503){GroupReport r=new GroupReport(1);r.states[0]=status==429?"rate_limit":"unavailable";r.retryAfter=SearchResults.WAITS.observe(base,null,status,c.getHeaderField("Retry-After"));
                if(status==429)throw new LocalRateLimit(r);throw new LocalServiceUnavailable(r);}
            if(status!=200)throw new IOException();
            JSONArray rows;
            try{rows=new JSONArray(ReadBudget.text(c.getInputStream(),2*1024*1024,deadline));}
            catch(JSONException invalid){throw new ApiMalformed();}
            int total=0,enabled=0;
            List<Integer> ids=new ArrayList<>();Map<Integer,String> identities=new HashMap<>();
            for(int i=0;i<rows.length();i++){
                JSONObject r=rows.optJSONObject(i);
                if(r==null||!"torrent".equalsIgnoreCase(r.optString("protocol")))continue;
                int id=r.optInt("id",-1);
                if(inventory.excluded.contains(id))continue;
                total++;
                if(r.optBoolean("enable")){
                    enabled++;
                    if(id>0&&!ids.contains(id)){ids.add(id);if(retainIdentity)identities.put(id,identity(r));}
                }
            }
            if(!inventory.live())throw new ApiError();
            return new Sources(total,enabled,ids,-1,identities,inventory);
        }finally{c.disconnect();}
    }
    /** Local startup/readiness snapshot: two bounded API reads, no source
     * request. A missing health response remains unknown, not zero pauses. */
    static Sources localStatus(String base,String key)throws Exception{
        return localStatus(base,key,InventoryScope.ALL);
    }
    static Sources localStatus(String base,String key,InventoryScope scope)throws Exception{
        Sources listed=sources(base,key,false,scope);
        if(listed.enabled==0)return new Sources(listed.total,0,listed.ids,0,listed.identities,scope);
        if(listed.ids.size()!=listed.enabled||listed.enabled>MAX_SOURCES)return listed;
        Set<Integer> paused=blocked(base,key,listed,0);
        if(!scope.live())throw new ApiError();
        return new Sources(listed.total,listed.enabled,listed.ids,paused==null?-1:paused.size(),listed.identities,scope);
    }
    /** Bounded local API outcomes, in the order of requested groups, never remote HTTP statuses. */
    static final class GroupReport {
        final String[] states;
        int retryAfter,groupRetry=-1,serviceRetry;
        String serviceStatus="";boolean sourceGroups;
        String groupStatus(){
            boolean rate=count("rate_limit")>0,down=count("unavailable")>0;
            return rate&&down?"mixed":rate?"429":down?"503":"";
        }
        GroupReport(int n){states=new String[n];Arrays.fill(states,"busy");}
        int count(String state){int n=0;for(String x:states)if(state.equals(x))n++;return n;}
        String label(){
            List<String> notes=new ArrayList<>();
            for(String[] kind:new String[][]{{"rate_limit","ограничение частоты (429)"},{"unavailable","сервис недоступен (503)"},{"auth","доступ отклонён"},{"malformed","неверный формат"},{"timeout","тайм-аут"},{"busy","не запрошено"},{"error","прочие ошибки"}}){
                int n=count(kind[0]);if(n!=0)notes.add(kind[1]+": "+n);
            }
            int wait=groupRetry>=0?groupRetry:retryAfter;
            return notes.isEmpty()?"":"Локальный API Prowlarr: "+String.join(" · ",notes)+(wait>0?" · повтор не ранее чем через "+wait+" с":"");
        }
    }
    static final class Result {
        GroupReport report;
        SelectedRecovery recovery;
        int rejectedScope;
        final JSONArray rows;
        final String status;
        final int groups,responded,timedOut,authFailures,malformed,enabledSources,pausedSources;
        final SearchResults.Projection accounting;
        final Continuation continuation;
        Result(JSONArray r,String s,int g,int ok,int timedOut,int authFailures,int malformed,SearchResults.Projection accounting,Continuation continuation,int enabledSources,int pausedSources){
            rows=r;status=s;groups=g;responded=ok;this.timedOut=timedOut;this.authFailures=authFailures;this.malformed=malformed;this.accounting=accounting;this.continuation=continuation;this.enabledSources=enabledSources;this.pausedSources=pausedSources;
        }
        boolean groupsPartial(){return responded<groups;}
        boolean partial(){return accounting.hasFailure()||groupsPartial()||accounting.resolverLimited()||(report!=null&&!report.serviceStatus.isEmpty());}
        String resolverStatus(){return accounting.resolverCode==429?"local_rate_limit":accounting.resolverCode==503?"local_service_unavailable":"";}
        // A rejected identity is not a transient service error. Do not change
        // partial()/retry or restore a previous selection on this signal alone.
        boolean identityRejected(){
            return rows.length()==0&&accounting.identityConflicts>0&&!partial();
        }
        String outcome(int selectable){if(identityRejected())return "identity_conflict";if(selectable==0&&accounting.hasFailure()&&!accounting.resolverLimited())return accounting.deferred>0?"source_status_unconfirmed":"links_unavailable";return accounting.resolverLimited()&&selectable==0?resolverStatus():partial()?"partial":selectable==0?"empty":"ready";}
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
    static final class PauseUnknown extends IOException {}
    static class SearchError extends IOException {
        final int groups;
        SearchError(int groups){this.groups=groups;}
    }
    static class GroupFailure extends SearchError {
        final GroupReport report;
        GroupFailure(GroupReport report){super(report.states.length);this.report=report;}
        String code(){
            if(report.count("rate_limit")==groups)return "local_rate_limit";
            if(report.count("unavailable")==groups)return "local_service_unavailable";
            return "group_failure";
        }
    }
    static final class LocalRateLimit extends GroupFailure {LocalRateLimit(GroupReport r){super(r);}}
    static final class LocalServiceUnavailable extends GroupFailure {LocalServiceUnavailable(GroupReport r){super(r);}}
    private static final class LocalGroupStatus extends IOException {
        final int code,retry;
        LocalGroupStatus(int code,String retry){this.code=code;this.retry=retrySeconds(retry);}
    }
    static int retrySeconds(String raw){return SearchResults.retrySeconds(raw);}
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
            synchronized(SearchResults.ROUTE_WAITS){
                if(SearchResults.ROUTE_WAITS.pending(base)!=null)return false;
                c=open(base+"/api/v1/indexerproxy",key,600);
                int code=c.getResponseCode();if(code!=200){
                    SearchResults.ROUTE_WAITS.observe(base,null,code,c.getHeaderField("Retry-After"));return false;
                }
            }
            JSONArray rows=new JSONArray(ReadBudget.text(c.getInputStream(),128*1024,deadline));
            return rows.length()==0;
        }catch(Exception unavailable){return false;}
        finally{if(c!=null)c.disconnect();}
    }
    private static Result search(String base,String key,String query,String type,List<String> cats,int queryMs,int trace,RoutePolicy route)throws Exception{
        return search(base,key,query,type,cats,queryMs,trace,route,InventoryScope.ALL);
    }
    static Result searchOrdinary(String base,String key,String query,String type,List<String> cats,int queryMs,Set<Integer> exclusions,BooleanSupplier live)throws Exception{
        return search(base,key,query,type,cats,queryMs,0,null,new InventoryScope(exclusions,live));
    }
    static Result searchScoped(String base,String key,String query,String type,List<String> cats,int trace,RoutePolicy route,InventoryScope scope)throws Exception{
        return search(base,key,query,type,cats,QUERY_MS,trace,route,scope);
    }
    private static Result search(String base,String key,String query,String type,List<String> cats,int queryMs,int trace,RoutePolicy route,InventoryScope inventory)throws Exception{
        if(!inventory.live())throw new ApiError();
        if(!SEARCHES.tryAcquire())throw new Busy();
        final int correlation=trace>0&&trace<=999999999?trace:ThreadLocalRandom.current().nextInt(1,1000000000);
        try{
            // Unknown/proxied route falls back to the original search, not an
            // error or a second external search.
            requireServiceReady(base);
            String proof=routeSnapshot(route,base,key);
            boolean retain=proof!=null;
            Sources sources;
            try{sources=sources(base,key,retain,inventory);}
            catch(SocketTimeoutException e){throw new ApiTimeout();}
            catch(ApiAuthorization|ApiMalformed|GroupFailure e){throw e;}
            catch(Exception e){throw new ApiError();}
            if(sources.enabled==0)throw new NoSources(sources);
            if(sources.ids.size()!=sources.enabled||sources.enabled>MAX_SOURCES)throw new ApiError();
            // Match the exact health predicate used by pinned Prowlarr's
            // IndexerFactory.Enabled(): enabled does not mean available.
            String[] firstHealth={"unknown"};Set<Integer> blocked=blocked(base,key,sources,1,firstHealth);
            if(blocked==null){if("auth".equals(firstHealth[0]))throw new ApiAuthorization();throw new PauseUnknown();}
            if(blocked.size()==sources.enabled)
                throw new SourceBackoff(sources.enabled,blocked.size());
            List<Integer> usable=new ArrayList<>(sources.ids);
            if(blocked!=null)usable.removeAll(blocked);
            if(!inventory.live())throw new ApiError();
            return perform(base,key,query,type,cats,sources,usable,blocked,queryMs,correlation,route,proof);
        }finally{SEARCHES.release();}
    }
    // Prowlarr v3.1.0.5799 GET /api/v1/indexerstatus returns blocked
    // providers; pinned status service filters IsDisabled() before mapping.
    // The API omits null fields; timestamps can expire during the HTTP request.
    // Respect that state. Do not modify source config, retest, or retry.
    private static Set<Integer> blocked(String base,String key,Sources sources,int stage)throws GroupFailure{
        return blocked(base,key,sources,stage,null);
    }
    private static Set<Integer> blocked(String base,String key,Sources sources,int stage,String[] reason)throws GroupFailure{
        Set<Integer> result=null;
        HttpURLConnection c=null;
        try{
            long deadline=ReadBudget.deadline(900);
            requireServiceReady(base);
            c=open(base+"/api/v1/indexerstatus",key,900);
            int status=c.getResponseCode();
            if(status==429||status==503){
                int seconds=SearchResults.WAITS.observe(base,null,status,c.getHeaderField("Retry-After"));
                if(stage!=0){
                    GroupReport r=new GroupReport(1);r.states[0]=status==429?"rate_limit":"unavailable";r.retryAfter=seconds;
                    if(status==429)throw new LocalRateLimit(r);throw new LocalServiceUnavailable(r);
                }
            }
            if(status!=200){if(reason!=null)reason[0]=failureReason(status);throw new IOException();}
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
        }catch(GroupFailure wait){throw wait;}
        catch(SocketTimeoutException timeout){if(reason!=null)reason[0]="timeout";}
        catch(JSONException malformed){if(reason!=null)reason[0]="malformed";}
        catch(Exception unavailable){/* Unknown is not zero blocked. */}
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
    private static JSONArray request(String base,String url,String key,long deadline,int size,int ordinal,List<Integer> members,BooleanSupplier selectedLive)throws Exception{
        int remaining=(int)TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());
        if(remaining<=0)throw new SocketTimeoutException();
        long started=System.nanoTime();
        int status=0;HttpURLConnection c=null;
        try{
            SearchResults.ResolverPause wait=SearchResults.WAITS.pending(base);
            if(wait!=null)throw new LocalGroupStatus(wait.code,Integer.toString(wait.retry));
            for(int source:members){
                SearchResults.ResolverPause held=SearchResults.WAITS.pending(base,source);
                if(held!=null)throw new LocalGroupStatus(held.code,Integer.toString(held.retry));
            }
            if(selectedLive!=null&&!selectedLive.getAsBoolean())throw new ApiError();
            c=open(url,key,remaining);status=c.getResponseCode();
            if(status==401||status==403)throw new ApiAuthorization();
            if(status!=200){
                int hold=SearchResults.WAITS.observe(base,members,status,c.getHeaderField("Retry-After"));
                throw new LocalGroupStatus(status,Integer.toString(hold));
            }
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
        return perform(base,key,query,type,cats,sources,ids,before,queryMs,correlation,route,proof,null);
    }
    private static Result perform(String base,String key,String query,String type,List<String> cats,
        Sources sources,List<Integer> ids,Set<Integer> before,int queryMs,int correlation,RoutePolicy route,String proof,
        BooleanSupplier selectedLive)throws Exception{
        boolean retain=proof!=null;
        BooleanSupplier permitted=()->sources.inventory.live()&&(selectedLive==null||selectedLive.getAsBoolean());
        if(!permitted.getAsBoolean())throw new ApiError();
        String url=base+"/api/v1/search?query="+URLEncoder.encode(query,"UTF-8");
        if("tvsearch".equals(type)||"search".equals(type))url+="&type="+type;
        for(String group:cats)for(String cat:group.split(","))if(cat.matches("[0-9]{1,6}"))url+="&categories="+cat;
        // Group holds are independent of query text. Recheck only healthy IDs, even if the group
        // partition changes after an indexer is enabled/removed. Never suppress a healthy sibling.
        List<Integer> ready=new ArrayList<>();Map<Integer,List<Integer>> held=new LinkedHashMap<>();
        Map<Integer,Integer> heldSeconds=new HashMap<>();
        for(int id:ids){
            SearchResults.ResolverPause wait=SearchResults.WAITS.pending(base,id);
            if(wait==null)ready.add(id);
            else {held.computeIfAbsent(wait.code,k->new ArrayList<>()).add(id);
                heldSeconds.merge(wait.code,wait.retry,Math::max);}
        }
        List<List<Integer>> groups=groups(ready);int readyGroups=groups.size();
        for(List<Integer> group:held.values())groups.add(group);
        int n=groups.size(),completed=0,responded=0,timedOut=0,authFailures=0,malformed=0;
        long requestDeadline=ReadBudget.deadline(queryMs);
        int size=MAX_REPLY_BYTES/n;
        CompletionService<Batch> results=new ExecutorCompletionService<>(WORKERS);
        List<Future<Batch>> futures=new ArrayList<>();
        JSONArray[] batches=new JSONArray[n];
        GroupReport report=new GroupReport(n);report.sourceGroups=true;
        Map<Future<Batch>,Integer> ordinals=new IdentityHashMap<>();
        try{
            int heldIndex=readyGroups;
            for(int code:held.keySet()){
                report.states[heldIndex++]=code==429?"rate_limit":"unavailable";
                report.retryAfter=Math.max(report.retryAfter,heldSeconds.get(code));
            }
            for(int i=0;i<readyGroups;i++){
                StringBuilder address=new StringBuilder(url);
                for(int id:groups.get(i))address.append("&indexerIds=").append(id);
                final int index=i;final String endpoint=address.toString();
                try{
                    Future<Batch> f=results.submit(()->new Batch(index,request(base,endpoint,key,requestDeadline,size,index+1,groups.get(index),permitted)));
                    futures.add(f);ordinals.put(f,index);report.states[index]="timeout";
                }
                catch(RejectedExecutionException e){/* no queue: report a partial response, or Busy if none started */}
            }
            if(futures.isEmpty()&&held.isEmpty())throw new Busy();
            while(completed<futures.size()){
                long remaining=requestDeadline-System.nanoTime();
                Future<Batch> future=remaining<=0?results.poll():results.poll(remaining,TimeUnit.NANOSECONDS);
                if(future==null)break;
                completed++;
                try{Batch batch=future.get();batches[batch.index]=batch.rows;report.states[batch.index]="ok";responded++;}
                catch(ExecutionException e){
                    int index=ordinals.get(future);
                    Throwable cause=e.getCause();
                    if(cause instanceof SocketTimeoutException){timedOut++;report.states[index]="timeout";}
                    else if(cause instanceof ApiAuthorization){authFailures++;report.states[index]="auth";}
                    else if(cause instanceof ApiMalformed){malformed++;report.states[index]="malformed";}
                    else if(cause instanceof LocalGroupStatus){
                        LocalGroupStatus local=(LocalGroupStatus)cause;
                        report.states[index]=local.code==429?"rate_limit":local.code==503?"unavailable":"error";
                        report.retryAfter=Math.max(report.retryAfter,local.retry);
                    }else report.states[index]="error";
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
            // A mixed auth/transport failure must not resurrect access from an older search.
            if(authFailures>0)throw new ApiAuthorization();
            if(malformed==n)throw new ApiMalformed();
            if(report.count("rate_limit")==n)throw new LocalRateLimit(report);
            if(report.count("unavailable")==n)throw new LocalServiceUnavailable(report);
            if(report.count("rate_limit")+report.count("unavailable")>0)throw new GroupFailure(report);
            Set<Integer> after=blocked(base,key,sources,2);
            if(after!=null&&after.size()==sources.enabled)throw new SourceBackoff(sources.enabled,after.size());
            if(timedOut>0)throw new SourcesTimeout(n,timedOut);
            throw new SearchError(n);
        }
        if(!permitted.getAsBoolean())throw new ApiError();
        JSONArray src=new JSONArray();
        int outOfScope=0;
        for(int g=0;g<n;g++){
            JSONArray batch=batches[g];if(batch==null)continue;
            for(int i=0;i<batch.length();i++){
                JSONObject row=batch.optJSONObject(i);
                Object id=row==null?null:row.opt("indexerId");
                if(!(id instanceof Integer||id instanceof Long)||((Number)id).longValue()<=0||
                    ((Number)id).longValue()>Integer.MAX_VALUE||!groups.get(g).contains(((Number)id).intValue())||
                    !"torrent".equalsIgnoreCase(row.optString("protocol"))){outOfScope++;continue;}
                // The numeric path on a deferred URL must belong to this exact row too.
                // Inline results do not access the URL.
                String link=SearchResults.downloadLink(row);
                if(!SearchResults.inlineTarget(row).startsWith("magnet:?")&&eligibleDownload(base,link)&&
                        !new URI(link).getRawPath().equals("/"+((Number)id).intValue()+"/download")){outOfScope++;continue;}
                src.put(row);
            }
        }
        // One local health refresh, never a repeated search. Before optional
        // downloads, revoke resolution if the status can no longer be trusted.
        Set<Integer> finalHealth=null;GroupFailure healthWait=null;
        String[] healthReason={"unknown"};
        try{finalHealth=blocked(base,key,sources,2,healthReason);}catch(GroupFailure e){healthWait=e;}
        final Set<Integer> after=finalHealth;
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
        SearchResults.Projection accounting=SearchResults.project(src,key,link->eligibleDownload(base,link),
            (link,end)->{if(!permitted.getAsBoolean())throw new SearchResults.LinkFailure("stale");return resolve(base,key,link,end);},4,deadline,System::nanoTime,row->retain&&before!=null&&
                ids.contains(row.optInt("indexerId",-1))&&sources.identities.containsKey(row.optInt("indexerId",-1)),
            row->after==null||after.contains(row.optInt("indexerId",-1)));
        if(!permitted.getAsBoolean()){accounting.discardPending();throw new ApiError();}
        accounting.healthReason=after!=null?"paused":healthWait!=null?"service":healthReason[0];
        if(accounting.linkAuth)accounting.discardPending();
        int torrents=accounting.torrents;
        JSONArray safe=accounting.rows();
        // Each numeric aggregate has the same short-lived correlation label,
        // even if two independent requests finish concurrently.
        int[] counts={accounting.input,accounting.inline,accounting.converted,
            accounting.duplicates(),accounting.invalid,accounting.failed,accounting.skipped,accounting.attempted};
        for(int i=0;i<counts.length;i++)PhoneTrace.log("phone.search_projection",correlation,i+1,counts[i]);
        if(responded==n&&accounting.input==0&&after!=null&&after.size()==sources.enabled)throw new SourceBackoff(sources.enabled,after.size());
        String status=torrents==0?(responded<n?"Непроверенных групп: "+(n-responded)+" из "+n+" · в ответивших результатов нет":"Ответ API: результатов нет"):
            "Строк: "+torrents+" · передано на ТВ "+safe.length()+" · можно выбрать на телефоне "+SearchResults.readyRows(safe);
        if(outOfScope>0)status+=" · отклонено вне группы "+outOfScope;
        if(accounting.input!=torrents)status+=" · строк API "+accounting.input;
        if(accounting.duplicates()>0)status+=" · дублей "+accounting.duplicates();
        if(accounting.invalid>0)status+=" · непригодных "+accounting.invalid;
        if(accounting.failed>0)status+=" · преобразование не удалось "+accounting.failed;
        if(accounting.deferred>0)status+=" · проверка состояния не разрешила получение ссылок: "+accounting.deferred;
        if(accounting.skipped>accounting.deferred){
            String skipReason=accounting.linkAuth?"после отказа доступа":accounting.resolverLimited()?"из-за паузы":"по лимиту";
            status+=" · не проверены "+skipReason+" "+(accounting.skipped-accounting.deferred);
        }
        if(after!=null&&!after.isEmpty())status+=" · временно приостановлено "+after.size()+" из "+sources.enabled+" источников";
        if(after==null)status+=" · статус пауз не подтверждён: обновите состояние";
        if(n>1)status+=" · ответ API от "+responded+" из "+n+" групп";
        if(responded<n)status+=" · "+report.label();
        int groupRetry=report.retryAfter;report.groupRetry=groupRetry;
        if(healthWait!=null){
            report.serviceStatus=healthWait.code();report.serviceRetry=healthWait.report.retryAfter;
            report.retryAfter=Math.max(report.retryAfter,report.serviceRetry);status+=" · "+healthWait.report.label();
        }
        if(accounting.resolverLimited()){
            // A long wait outlives the original lease. Never extend URL lifetime just to resume.
            if(accounting.resolverRetry<=0||accounting.resolverRetry>=45)accounting.discardPending();
            report.retryAfter=Math.max(report.retryAfter,accounting.resolverRetry);
            status+=" · "+resolverLabel(accounting);
        }else if(accounting.remaining()>0&&!Objects.equals(proof,routeSnapshot(route,base,key)))accounting.discardPending();
        Continuation continuation=accounting.remaining()>0?new Continuation(base,key,sources,accounting,correlation,n,responded,timedOut,authFailures,malformed,route,proof):null;
        Result result=new Result(safe,status,n,responded,timedOut,authFailures,malformed,accounting,continuation,sources.enabled,after==null?-1:after.size());
        result.report=report;result.rejectedScope=outOfScope;
        // An ordinary search already visits every eligible ID. Only IDs explicitly excluded
        // before dispatch may be offered; an empty response/timeout is not retry permission.
        if(selectedLive==null&&retain&&"search".equals(type)&&cats.isEmpty()&&before!=null&&(!before.isEmpty()||!held.isEmpty())&&after!=null&&
                continuation==null&&SearchResults.readyRows(safe)==0&&authFailures==0&&malformed==0&&
                healthWait==null&&!accounting.linkAuth&&!accounting.resolverLimited()&&accounting.identityConflicts==0){
            Map<Integer,String> excluded=new TreeMap<>();
            for(int id:before)if(sources.identities.containsKey(id))excluded.put(id,sources.identities.get(id));
            for(List<Integer> group:held.values())for(int id:group)if(sources.identities.containsKey(id))excluded.put(id,sources.identities.get(id));
            if(!excluded.isEmpty())result.recovery=new SelectedRecovery(base,key,query,excluded,route,proof,correlation,sources.inventory);
        }
        if(!permitted.getAsBoolean()){if(continuation!=null)continuation.discard();throw new ApiError();}
        if(continuation!=null){continuation.report=report;continuation.groupRetry=groupRetry;continuation.rejectedScope=outOfScope;}return result;
    }
    /** Scoped by its owner to the original empty committed phone lease. This object never replays
     * an indexer query or resolves an arbitrary URL. A single selected action consumes the offer. */
    static final class SelectedRecovery {
        final Map<Integer,String> choices;
        private final String base,keyProof,queryProof,proof;
        private final RoutePolicy route;
        private final int correlation;
        private final InventoryScope inventory;
        private boolean used;
        SelectedRecovery(String base,String key,String query,Map<Integer,String> choices,RoutePolicy route,String proof,int correlation,InventoryScope inventory)throws Exception{
            this.base=base;keyProof=fingerprint(key);queryProof=fingerprint(query);this.route=route;this.proof=proof;this.correlation=correlation;this.inventory=inventory;
            this.choices=Collections.unmodifiableMap(new TreeMap<>(choices));
        }
        Result run(String currentBase,String key,String text,int id,String choice,BooleanSupplier allowed)throws Exception{
            if(!base.equals(currentBase)||!keyProof.equals(fingerprint(key))||text==null||!queryProof.equals(fingerprint(text))||choice==null||
                !choice.equals(choices.get(id))||!allowed.getAsBoolean()||!route.live()||!inventory.live())throw new ApiError();
            synchronized(this){if(used)throw new ApiError();used=true;}
            if(!SEARCHES.tryAcquire())throw new Busy();
            try{
                requireServiceReady(base);
                if(!proof.equals(routeSnapshot(route,base,key)))throw new ApiError();
                Sources now=sources(base,key,true,inventory);
                if(now.enabled>MAX_SOURCES||now.ids.size()!=now.enabled||!choice.equals(now.identities.get(id)))throw new ApiError();
                Sources one=new Sources(1,1,Collections.singletonList(id),-1,Collections.singletonMap(id,choice),inventory);
                String[] reason={"unknown"};Set<Integer> paused=blocked(base,key,one,1,reason);
                if(paused==null){if("auth".equals(reason[0]))throw new ApiAuthorization();throw new PauseUnknown();}
                if(paused.contains(id))throw new SourceBackoff(1,1);
                BooleanSupplier live=()->allowed.getAsBoolean()&&route.live()&&inventory.live();
                if(!live.getAsBoolean())throw new ApiError();
                // Reuse ordinary isolation, local Retry-After, projection and original trackers.
                // No continuation, aggregate search or extra selected dispatch on any error.
                Result found=perform(base,key,text,"search",Collections.emptyList(),one,one.ids,paused,
                    QUERY_MS,correlation,null,null,live);
                if(!live.getAsBoolean()||!proof.equals(routeSnapshot(route,base,key)))throw new ApiError();
                Sources latest=sources(base,key,true,inventory);
                if(latest.enabled>MAX_SOURCES||latest.ids.size()!=latest.enabled||!choice.equals(latest.identities.get(id))||
                    !live.getAsBoolean())throw new ApiError();
                if(found.pausedSources<0)throw new PauseUnknown();
                if(found.pausedSources>0)throw new SourceBackoff(1,1);
                return found;
            }finally{SEARCHES.release();}
        }
    }
    static String resolverLabel(SearchResults.Projection a){
        return (a.resolverCode==429?"Локальный Prowlarr ограничил получение ссылок (429)":"Локальный Prowlarr временно не может выдать ссылки (503)")+
            (a.resolverRetry>0?". Повторите вручную не раньше чем через "+a.resolverRetry+" с.":". Время повтора не указано.");
    }
    /** A single bounded in-memory projection. Never serialise it, persist it
     * or offer it to a different request owner. The gateway will own that
     * binding when the user-visible continuation is integrated. */
    static final class Continuation {
        GroupReport report;int rejectedScope,groupRetry;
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
        private boolean current(BooleanSupplier allowed){return !closed&&System.nanoTime()-created<TTL&&allowed.getAsBoolean()&&route.live()&&original.inventory.live();}
        private Result serviceStop(int code,int retry,int groupWait,BooleanSupplier allowed)throws ApiError{
            if(!current(allowed)){discard();throw new ApiError();}
            projection.clearStop();report.serviceStatus=code==429?"local_rate_limit":"local_service_unavailable";report.serviceRetry=retry;
            report.retryAfter=Math.max(groupWait,retry);report.groupRetry=groupWait;
            if(retry<=0||TimeUnit.SECONDS.toNanos(retry)>=TTL-(System.nanoTime()-created))discard();
            String reason="Локальный Prowlarr не подтвердил состояние источников ("+code+"). "+
                (retry>0?"Повторите вручную через "+retry+" с.":"Срок повтора не указан.");
            Result r=new Result(projection.rows(),reason,groups,responded,timedOut,authFailures,malformed,
                projection,closed?null:this,original.enabled,-1);
            r.report=report;r.rejectedScope=rejectedScope;return r;
        }
        synchronized Result resume(String currentBase,String currentKey,BooleanSupplier allowed)throws Exception{
            if(!base.equals(currentBase)||!keyFingerprint.equals(fingerprint(currentKey))||!current(allowed)||remaining()==0){discard();throw new ApiError();}
            if(!SEARCHES.tryAcquire())throw new Busy();
            try{
                // Only the local configuration and cooldown API may be read.
                // Unknown health or source mutation is not permission to retry.
                SearchResults.ResolverPause wait=SearchResults.WAITS.pending(base);
                int activeGroupWait=Math.max(0,groupRetry-(int)TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()-created));
                if(report!=null)report.groupRetry=activeGroupWait;
                if(wait!=null&&!wait.link)return serviceStop(wait.code,wait.retry,activeGroupWait,allowed);
                if(wait!=null){
                    projection.stop(wait);report.retryAfter=Math.max(activeGroupWait,wait.retry);
                    if(TimeUnit.SECONDS.toNanos(wait.retry)>=TTL-(System.nanoTime()-created))discard();
                    Result r=new Result(projection.rows(),resolverLabel(projection),groups,responded,timedOut,authFailures,malformed,projection,closed?null:this,original.enabled,-1);
                    r.report=report;r.rejectedScope=rejectedScope;return r;
                }
                if(projection.resolverLimited())projection.clearStop();
                report.retryAfter=activeGroupWait;report.serviceStatus="";report.serviceRetry=0;
                if(!Objects.equals(routeProof,routeSnapshot(route,base,currentKey))){discard();throw new ApiError();}
                Sources now=sources(base,currentKey,true,original.inventory);
                String[] health={"unknown"};
                Set<Integer> blocked=blocked(base,currentKey,now,2,health);
                if(blocked==null&&"auth".equals(health[0]))throw new ApiAuthorization();
                Set<Integer> candidates=projection.pendingSources();
                if(blocked==null||!now.ids.equals(original.ids)||!now.identities.equals(original.identities)||
                   candidates.stream().anyMatch(id->blocked.contains(id)||!now.identities.containsKey(id))||!current(allowed)){
                    discard();throw new ApiError();
                }
                int processed=SearchResults.resume(projection,currentKey,link->eligibleDownload(base,link),
                    (link,end)->resolve(base,currentKey,link,end),4,ReadBudget.deadline(4000),System::nanoTime,()->current(allowed));
                if(projection.linkAuth)throw new ApiAuthorization();
                if(!current(allowed)||(!projection.resolverLimited()&&!Objects.equals(routeProof,routeSnapshot(route,base,currentKey)))){discard();throw new ApiError();}
                if(processed==0&&!projection.resolverLimited())throw new ApiTimeout();
                // Log only numeric aggregate, using the original correlation.
                int[] counts={projection.input,projection.inline,projection.converted,projection.duplicates(),
                    projection.invalid,projection.failed,projection.skipped,projection.attempted};
                for(int i=0;i<counts.length;i++)PhoneTrace.log("phone.search_projection",correlation,i+1,counts[i]);
                String status="Строк: "+projection.torrents+" · передано на ТВ "+projection.unique()+" · можно выбрать на телефоне "+SearchResults.readyRows(projection.rows())+
                    " · не проверены по лимиту "+projection.skipped;
                if(responded<groups&&report!=null)status+=" · непроверенных групп "+(groups-responded)+" · "+report.label();
                if(projection.resolverLimited()){
                    report.retryAfter=Math.max(activeGroupWait,projection.resolverRetry);status+=" · "+resolverLabel(projection);
                    if(projection.resolverRetry<=0||TimeUnit.SECONDS.toNanos(projection.resolverRetry)>=TTL-(System.nanoTime()-created))discard();
                }
                if(remaining()==0)discard();
                Result result=new Result(projection.rows(),status,groups,responded,timedOut,authFailures,malformed,projection,closed?null:this,now.enabled,blocked.size());
                result.report=report;result.rejectedScope=rejectedScope;return result;
            }catch(Busy e){throw e;}
            catch(GroupFailure refusal){
                return serviceStop(refusal.code().equals("local_rate_limit")?429:503,refusal.report.retryAfter,
                    Math.max(0,groupRetry-(int)TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()-created)),allowed);
            }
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
                u.getPort()==origin.getPort()&&u.getRawPath().matches("/[1-9][0-9]*/download");
        }catch(Exception invalid){return false;}
    }
    // At most two searches run. Serialize only local /download admission through
    // response headers; body conversion remains independent. Thus a second request
    // never slips between observing 429/503 and registering its Retry-After.
    private static final Object DOWNLOAD_HEADERS=new Object();
    private static String failureReason(int code){
        return code==401||code==403?"auth":code==404||code==410?"not_found":code>=500?"service":"unknown";
    }
    private static String resolve(String base,String key,String link,long deadline){
        HttpURLConnection c=null;
        try{
            if(!eligibleDownload(base,link))return "";
            int code;long requestDeadline;
            synchronized(DOWNLOAD_HEADERS){
                SearchResults.ResolverPause wait=SearchResults.WAITS.pending(base);
                if(wait!=null)throw wait;
                int ms=(int)Math.min(1200,TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime()));
                if(ms<=0)return "";
                requestDeadline=ReadBudget.deadline(ms);
                c=open(link,key,ms);
                try{code=c.getResponseCode();}
                catch(SocketTimeoutException timeout){throw timeout;}
                catch(IOException unavailable){throw new SearchResults.LinkFailure("transport");}
                if(code<0)throw new SearchResults.LinkFailure("transport");
                if(code==429||code==503){
                    int retry=SearchResults.WAITS.observe(base,null,code,c.getHeaderField("Retry-After"),true);
                    throw new SearchResults.ResolverPause(code,retry,true);
                }
            }
            if(code>=300&&code<400){
                String to=c.getHeaderField("Location");if(to!=null&&to.startsWith("magnet:?"))return to;
                throw new SearchResults.LinkFailure("malformed");
            }
            if(code!=200)throw new SearchResults.LinkFailure(failureReason(code));
            // Only raw, fixed-length bodies have a comparable wire and decoded byte count.
            long expected=c.getContentEncoding()==null&&c.getHeaderField("Transfer-Encoding")==null
                    ?c.getContentLengthLong():-1;
            byte[] body;
            try{body=ReadBudget.read(c.getInputStream(),1024*1024,requestDeadline);}
            catch(SocketTimeoutException timeout){throw timeout;}
            catch(SocketException|EOFException closed){throw new SearchResults.LinkFailure("transport");}
            catch(ProtocolException framing){
                // Android's fixed-length source reports a premature EOF as ProtocolException.
                // Do not turn malformed chunks, complete bad payloads or budget failures into disconnects.
                if(expected>=0&&"unexpected end of stream".equals(framing.getMessage()))
                    throw new SearchResults.LinkFailure("transport");
                throw framing;
            }
            if(expected>=0&&body.length<expected)throw new SearchResults.LinkFailure("transport");
            String target=TorrentMagnet.from(body);
            if(!SearchResults.validTarget(target))throw new SearchResults.LinkFailure("malformed");
            return target;
        }catch(SearchResults.ResolverPause|SearchResults.LinkFailure known){throw known;}
        catch(SocketTimeoutException timeout){throw new SearchResults.LinkFailure("timeout");}
        catch(Exception e){throw new SearchResults.LinkFailure("malformed");}finally{if(c!=null)c.disconnect();}
    }
}
