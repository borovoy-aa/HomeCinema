package dev.hck.homecinema;

import java.io.IOException;
import java.util.*;
import org.json.*;

/** In-memory Prowlarr API contract; never contacts external sources or media. */
final class ScopedMultiRouteTest {
    static final String KEY="a".repeat(32),V="/api/v1/";
    static final class Memory implements ScopedRouteSlots.Store{
        String value="";
        public String read(){return value;}
        public void write(String next){value=next;}
    }
    static final class Engine implements ScopedProxyRoute.EmbeddedEngine{
        final Map<String,ScopedProxyRoute.Lease> live=new LinkedHashMap<>();
        int starts;String failStop="";
        public ScopedProxyRoute.Lease start(int profile,String host)throws Exception{throw new IOException("Marker required");}
        public ScopedProxyRoute.Lease current(){
            if(live.size()>1)throw new IllegalStateException("Ambiguous lease");
            return live.values().stream().findFirst().orElse(null);
        }
        public void stop()throws Exception{throw new IOException("Marker required");}
        public ScopedProxyRoute.Lease start(String marker,int profile,String host)throws Exception{
            if(live.containsKey(marker))throw new IOException("Duplicate");
            int n=++starts;ScopedProxyRoute.Lease value=new ScopedProxyRoute.Lease(12000+n,profile,"node01-"+String.format("%032x",n),String.format("%064x",n),host);
            live.put(marker,value);return value;
        }
        public ScopedProxyRoute.Lease current(String marker){return live.get(marker);}
        public ScopedProxyRoute.Lease peek(String marker){return live.get(marker);}
        public ScopedProxyRoute.Lease usableForSearch(String marker){return live.get(marker);}
        public void stop(String marker)throws Exception{
            if(failStop.equals(marker))throw new IOException("Synthetic failed stop");
            live.remove(marker);
        }
    }
    static final class Api implements ScopedProxyRoute.Api{
        final Map<Integer,JSONObject> indexers=new LinkedHashMap<>(),tags=new LinkedHashMap<>(),proxies=new LinkedHashMap<>();
        int tagId=90,proxyId=190,indexerId=100,searches,mutations,tests,saves;boolean failAfterProxy,failTest;
        String globalState="unknown";int globalReads;
        public String globalProxyState(){globalReads++;return globalState;}
        Api()throws Exception{
            for(int i=1;i<=4;i++){
                String origin="https://approved"+i+".example.org/";
                indexers.put(i,new JSONObject().put("id",i).put("name","Source "+i).put("enable",true).put("supportsSearch",true)
                    .put("protocol","torrent").put("privacy","public").put("implementation","Cardigann").put("definitionName","fixture-"+i)
                    .put("added","2026-01-01T00:00:00Z").put("tags",new JSONArray().put(i))
                    .put("indexerUrls",new JSONArray().put(origin)).put("fields",new JSONArray().put(new JSONObject().put("name","baseUrl").put("value",origin))));
                tags.put(i,new JSONObject().put("id",i).put("label","user-tag-"+i));
            }
        }
        Set<Integer> memberships(JSONObject row)throws Exception{
            Set<Integer> out=new LinkedHashSet<>();JSONArray a=row.getJSONArray("tags");
            for(int i=0;i<a.length();i++)out.add(a.getInt(i));return out;
        }
        JSONArray uses(Map<Integer,JSONObject> rows,int tag)throws Exception{
            JSONArray a=new JSONArray();for(JSONObject row:rows.values())if(memberships(row).contains(tag))a.put(row.getInt("id"));return a;
        }
        public String request(String method,String path,JSONObject body)throws Exception{
            if(method.equals("GET")){
                assert body==null;
                if(path.startsWith(V+"search?")){
                    int source=Integer.parseInt(path.substring(path.lastIndexOf("=")+1));assert indexers.containsKey(source);
                    searches++;return new JSONArray().put(new JSONObject().put("indexerId",source).put("protocol","torrent")).toString();
                }
                return switch(path){
                    case V+"system/status" -> new JSONObject().put("appName","Prowlarr").put("version",ScopedProxyRoute.VERSION).toString();
                    case V+"indexer" -> new JSONArray(indexers.values()).toString();
                    case V+"tag" -> new JSONArray(tags.values()).toString();
                    case V+"indexerproxy" -> new JSONArray(proxies.values()).toString();
                    case V+"indexerstatus" -> "[]";
                    case V+"tag/detail" -> {
                        JSONArray details=new JSONArray();
                        for(JSONObject tag:tags.values()){
                            int id=tag.getInt("id");details.put(new JSONObject().put("id",id).put("label",tag.getString("label"))
                                .put("indexerIds",uses(indexers,id)).put("indexerProxyIds",uses(proxies,id))
                                .put("notificationIds",new JSONArray()).put("applicationIds",new JSONArray()));
                        }
                        yield details.toString();
                    }
                    default -> throw new AssertionError(path);
                };
            }
            mutations++;
            if("POST".equals(method)&&path.equals(V+"tag")){
                tags.put(++tagId,new JSONObject(body.toString()).put("id",tagId));return "";
            }
            if("POST".equals(method)&&path.equals(V+"indexerproxy")){
                JSONObject proxy=new JSONObject(body.toString()).put("id",++proxyId);
                JSONArray fields=proxy.getJSONArray("fields");
                for(int i=0;i<fields.length();i++){JSONObject field=fields.getJSONObject(i);if(field.getString("name").equals("password")&&!field.getString("value").isEmpty())field.put("value","********");}
                proxies.put(proxyId,proxy);
                if(failAfterProxy){failAfterProxy=false;throw new IOException("Synthetic lost proxy response");}
                return "";
            }
            if("POST".equals(method)&&path.equals(V+"indexer/test")){
                tests++;if(failTest)throw new IOException("Synthetic Test rejected");
                return "";
            }
            if("POST".equals(method)&&path.equals(V+"indexer")){
                saves++;JSONObject saved=new JSONObject(body.toString()).put("id",++indexerId).put("added","2026-01-01T00:00:00Z");
                indexers.put(indexerId,saved);return saved.toString();
            }
            if("PUT".equals(method)&&path.equals(V+"indexer/bulk")){
                int id=body.getJSONArray("ids").getInt(0),tag=body.getJSONArray("tags").getInt(0);
                assert body.getJSONArray("ids").length()==1&&body.getJSONArray("tags").length()==1;
                Set<Integer> members=memberships(indexers.get(id));
                if("add".equals(body.getString("applyTags")))members.add(tag);else members.remove(tag);
                indexers.get(id).put("tags",new JSONArray(members));return "";
            }
            if(method.equals("DELETE")){
                int id=Integer.parseInt(path.substring(path.lastIndexOf("/")+1));
                if(path.startsWith(V+"tag/")){assert uses(indexers,id).length()==0&&uses(proxies,id).length()==0;tags.remove(id);}
                else if(path.startsWith(V+"indexerproxy/"))proxies.remove(id);
                else throw new AssertionError(path);
                return "";
            }
            throw new AssertionError(path);
        }
    }
    static String select(ScopedProxyRoute route,int source,String key){
        List<?> choices=(List<?>)route.status().get("sources");
        for(Object raw:choices){Map<?,?> row=(Map<?,?>)raw;if(Objects.equals(row.get("id"),source))return (String)row.get(key);}
        throw new AssertionError("No selection");
    }
    static Map<String,Object> apply(ScopedMultiRoute multi,int source,int profile)throws Exception{
        ScopedProxyRoute route=multi.source(source);
        return route.applyEmbedded(source,profile,select(route,source,"embeddedSelection"),true);
    }
    static void state(Map<String,Object> report,String status){assert status.equals(report.get("status")):report;}
    static ScopedRouteSlots registry(Memory m)throws Exception{return new ScopedRouteSlots(m,ScopedProxyRoute::slotIdentity,ScopedProxyRoute.parserBinding(KEY));}
    static ScopedRouteSlots.Entry entry(Memory m,int source)throws Exception{
        for(ScopedRouteSlots.Entry e:registry(m).read())if(e.identity.source==source)return e;
        throw new AssertionError("Missing journal "+source);
    }
    static JSONObject newCandidate(int n)throws Exception{
        String origin="https://new"+n+".example.org/";
        return new JSONObject().put("name","Candidate "+n).put("enable",true).put("supportsSearch",true)
            .put("protocol","torrent").put("privacy","public").put("implementation","Cardigann")
            .put("definitionName","new-"+n).put("tags",new JSONArray())
            .put("indexerUrls",new JSONArray().put(origin)).put("fields",new JSONArray().put(new JSONObject().put("name","baseUrl").put("value",origin)));
    }
    static void candidateProof()throws Exception{
        Memory m=new Memory();Api api=new Api();Engine engine=new Engine();
        ScopedMultiRoute multi=new ScopedMultiRoute(api,m,KEY,engine);
        state(apply(multi,1,1),"active");
        state(apply(multi,2,2),"active");
        String original1=entry(m,1).journal,original2=entry(m,2).journal;
        JSONObject fresh=newCandidate(1);String token=ScopedProxyRoute.candidateToken(fresh);
        ScopedProxyRoute candidate=multi.candidate();
        int mutations=api.mutations;
        assert candidate.candidateCapacity(fresh,token)&&api.mutations==mutations;
        try{candidate.candidateCapacity(fresh,"0".repeat(64));throw new AssertionError("Invalid selection");}catch(IOException expected){}
        assert api.mutations==mutations;
        java.util.concurrent.atomic.AtomicInteger reads=new java.util.concurrent.atomic.AtomicInteger();
        try{
            candidate.verifyDirectCandidate(fresh,token,()->reads.incrementAndGet()==1);
            throw new AssertionError("Network changed during route inventory");
        }catch(IOException expected){assert reads.get()==2&&api.mutations==mutations;}
        api.failTest=true;
        state(candidate.addEmbedded(fresh,3,token,true),"off");
        assert api.tests==1&&api.saves==0&&engine.live.size()==2;
        assert entry(m,1).journal.equals(original1)&&entry(m,2).journal.equals(original2);
        api.failTest=false;candidate=multi.candidate();
        state(candidate.addEmbedded(fresh,3,token,true,()->api.tests==1),"off");
        assert api.tests==2&&api.saves==0&&engine.live.size()==2;
        assert entry(m,1).journal.equals(original1)&&entry(m,2).journal.equals(original2);
        candidate=multi.candidate();
        Map<String,Object> added=candidate.addEmbedded(fresh,3,token,true);
        state(added,"active");assert api.tests==3&&api.saves==1&&engine.live.size()==3;
        assert entry(m,1).journal.equals(original1)&&entry(m,2).journal.equals(original2);
        assert entry(m,101).identity.source==101;
        JSONObject fourth=newCandidate(2);String fourthToken=ScopedProxyRoute.candidateToken(fourth);
        candidate=multi.candidate();mutations=api.mutations;int starts=engine.starts;
        assert !candidate.candidateCapacity(fourth,fourthToken);
        assert !"active".equals(candidate.addEmbedded(fourth,4,fourthToken,true).get("status"));
        assert api.mutations==mutations&&engine.starts==starts;
        state(multi.revert(101,(String)multi.source(101).status().get("revertSelection"),true),"off");
        assert api.indexers.containsKey(101)&&api.memberships(api.indexers.get(101)).isEmpty();
        assert entry(m,1).journal.equals(original1)&&entry(m,2).journal.equals(original2);
        assert multi.candidate().candidateCapacity(fourth,fourthToken);
        multi.stopManaged();assert m.value.isEmpty()&&engine.live.isEmpty();
        System.out.println("Candidate scope: no duplicate Test/Save, capacity and failed-add isolation PASS");
    }
    static void globalProxyProof()throws Exception{
        var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        var body=new java.util.concurrent.atomic.AtomicReference<>("{\"proxyEnabled\":true,\"proxyPassword\":\"NEVER_EXPOSE\",\"apiKey\":\"SECRET\"}");
        var status=new java.util.concurrent.atomic.AtomicInteger(200);
        var count=new java.util.concurrent.atomic.AtomicInteger();
        server.createContext("/api/v1/config/host/1", exchange->{
            count.incrementAndGet();
            byte[] data=body.get().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            int code="GET".equals(exchange.getRequestMethod())&&KEY.equals(exchange.getRequestHeaders().getFirst("X-Api-Key"))?status.get():403;
            exchange.sendResponseHeaders(code,data.length);
            try(var out=exchange.getResponseBody()){out.write(data);}
        });
        server.start();
        try{
            var api=new ScopedProxyRoute.HttpApi("http://127.0.0.1:"+server.getAddress().getPort(),KEY);
            assert "enabled".equals(api.globalProxyState());
            body.set("{\"proxyEnabled\":false}");assert "disabled".equals(api.globalProxyState());
            body.set("{\"proxyEnabled\":\"true\"}");assert "unknown".equals(api.globalProxyState());
            body.set("malformed");assert "unknown".equals(api.globalProxyState());
            body.set("{\"proxyEnabled\":true,\"padding\":\""+"x".repeat(17000)+"\"}");
            assert "unknown".equals(api.globalProxyState());
            status.set(503);assert "unknown".equals(api.globalProxyState());
            assert count.get()==6;
        }finally{server.stop(0);}
    }
    public static void main(String[] args)throws Exception{
        globalProxyProof();
        candidateProof();
        Memory m=new Memory();Api api=new Api();Engine engine=new Engine();
        ScopedMultiRoute multi=new ScopedMultiRoute(api,m,KEY,engine);
        api.globalState="enabled";
        Map<String,Object> noAssignment=multi.sourceInventory();
        assert ((List<?>)noAssignment.get("routes")).isEmpty();
        assert "enabled".equals(noAssignment.get("globalProxyState"))&&api.searches==0&&api.mutations==0;
        api.globalState="disabled";
        ScopedProxyRoute staleLegacy=multi.legacyRoute(),legacy=multi.legacyRoute();
        state(legacy.applyEmbedded(1,1,select(legacy,1,"embeddedSelection"),true),"active");
        String first=entry(m,1).journal;String marker1=entry(m,1).identity.marker;
        assert m.value.equals(first)&&engine.live.containsKey(marker1); // legacy format
        int prior=api.mutations;
        state(staleLegacy.applyEmbedded(2,2,"a".repeat(64),true),"conflict");assert api.mutations==prior;
        state(apply(multi,2,3),"active");
        String second=entry(m,2).journal,marker2=entry(m,2).identity.marker;
        assert !marker1.equals(marker2)&&engine.live.size()==2&&m.value.startsWith("NODE01-ROUTES/1\n");
        assert entry(m,1).journal.equals(first)&&multi.assigned().size()==2;
        int mutationsBeforeInventory=api.mutations,searchesBeforeInventory=api.searches;
        String proof=multi.continuationProof();
        assert proof.matches("[a-f0-9]{64}")&&proof.equals(multi.continuationProof())&&multi.continuationListenersLive();
        String durable=m.value;
        ScopedProxyRoute.Lease old=engine.live.remove(marker1);
        assert !multi.continuationListenersLive();
        try{multi.continuationProof();throw new AssertionError("Missing listener accepted");}catch(IOException expected){}
        engine.live.put(marker1,old);
        api.proxies.put(777,new JSONObject().put("id",777).put("name","Unrelated").put("tags",new JSONArray()));
        try{multi.continuationProof();throw new AssertionError("Unknown proxy accepted");}catch(IOException expected){}
        api.proxies.remove(777);
        api.indexers.get(1).put("name","Changed");
        assert !proof.equals(multi.continuationProof());
        api.indexers.get(1).put("name","Source 1");
        assert proof.equals(multi.continuationProof());
        assert durable.equals(m.value)&&api.mutations==mutationsBeforeInventory&&api.searches==searchesBeforeInventory&&engine.live.size()==2;
        api.globalState="enabled";
        int globalReads=api.globalReads;
        Map<String,Object> inventory=multi.sourceInventory();
        assert "enabled".equals(inventory.get("globalProxyState"))&&api.globalReads==globalReads+1;
        api.globalState="unexpected secret";
        assert "unknown".equals(multi.sourceInventory().get("globalProxyState"));
        api.globalState="disabled";
        assert "disabled".equals(multi.sourceStatus(3).get("globalProxyState"));
        assert api.mutations==mutationsBeforeInventory&&api.searches==searchesBeforeInventory;
        assert "ready".equals(inventory.get("status"))&&Boolean.TRUE.equals(inventory.get("capacityAvailable"));
        assert ((List<?>)inventory.get("routes")).size()==2;
        assert ((List<?>)inventory.get("sources")).stream().map(r->(Map<?,?>)r)
            .anyMatch(r->Integer.valueOf(3).equals(r.get("id"))&&Boolean.TRUE.equals(r.get("eligible")));
        assert "active".equals(multi.sourceStatus(2).get("status"));
        assert "off".equals(multi.sourceStatus(3).get("status"));
        assert api.mutations==mutationsBeforeInventory&&api.searches==searchesBeforeInventory;
        try{multi.legacyRoute();throw new AssertionError("Ambiguous legacy view");}catch(IOException expected){}
        assert multi.beforeSearch()==ScopedProxyRoute.SearchGuard.READY;
        for(int source=1;source<=2;source++){
            ScopedProxyRoute route=multi.source(source);String token=(String)route.status().get("searchSelection");
            int before=api.searches;
            assert route.checkSearch(source,"embedded",token,"NODE01 synthetic",true,()->false).get("status").equals("network_changed");
            assert api.searches==before;
            assert route.checkSearch(source,"embedded",token,"NODE01 synthetic",true,()->true).get("status").equals("ok");
        }
        ScopedProxyRoute direct=multi.source(3);
        String token=select(direct,3,"selection");
        assert direct.checkSearch(3,"direct",token,"NODE01 synthetic",true).get("status").equals("ok");
        assert api.searches==3;
        // A saved untagged source may test a declared alternate without
        // inheriting either verified managed proxy. Tagged/managed targets
        // and any unrecognized provider remain refused.
        api.indexers.get(3).put("tags",new JSONArray());
        int beforeAlternate=api.mutations;
        direct.verifySavedAlternate(3);
        assert api.mutations==beforeAlternate&&engine.live.size()==2;
        try{multi.source(1).verifySavedAlternate(1);throw new AssertionError("Owned target");}catch(IOException expected){}
        String beforeForeign=select(direct,3,"selection");
        api.proxies.put(777,new JSONObject().put("id",777).put("name","Unrelated").put("tags",new JSONArray()));
        try{direct.verifySavedAlternate(3);throw new AssertionError("Unknown global provider");}catch(IOException expected){}
        assert direct.checkSearch(3,"direct",beforeForeign,"NODE01 synthetic",true).get("status").equals("stale");
        assert api.searches==3;
        api.proxies.remove(777);api.indexers.get(3).put("tags",new JSONArray().put(3));
        assert api.mutations==beforeAlternate;
        // Unknown marker poisons the global gate; no adoption or external query.
        api.tags.put(999,new JSONObject().put("id",999).put("label","node01-socks5-"+"f".repeat(32)));
        assert multi.beforeSearch()==ScopedProxyRoute.SearchGuard.PENDING;
        assert direct.checkSearch(3,"direct",token,"NODE01 synthetic",true).get("status").equals("stale");
        assert api.searches==3;api.tags.remove(999);
        // One route's credential or tag cannot authorize another's rollback.
        String firstRevert=(String)multi.source(1).status().get("revertSelection");
        String secondRevert=(String)multi.source(2).status().get("revertSelection");
        prior=api.mutations;multi.revert(2,firstRevert,true);assert api.mutations==prior;
        state(multi.revert(1,firstRevert,true),"off");
        assert !engine.live.containsKey(marker1)&&engine.live.containsKey(marker2)&&m.value.equals(second);
        assert api.memberships(api.indexers.get(1)).equals(Set.of(1));
        assert api.memberships(api.indexers.get(2)).size()==2;
        state(multi.source(2).status(),"active");
        // Lost response on a new source leaves only its own pending intent.
        api.failAfterProxy=true;state(apply(multi,3,2),"pending");
        assert entry(m,2).journal.equals(second)&&engine.live.containsKey(marker2);
        Map<String,Object> pending=multi.source(3).status();state(pending,"pending");
        int searched=api.searches;
        assert multi.beforeSearch()==ScopedProxyRoute.SearchGuard.RESTORED;
        assert api.searches==searched; // restored request is never replayed
        assert m.value.equals(second)&&engine.live.size()==1;
        // Stop failure after remote rollback keeps its exact durable record,
        // without silently acquiring another profile or reporting success.
        engine.failStop=marker2;
        state(multi.revert(2,secondRevert,true),"pending");
        assert registry(m).read().size()==1&&engine.live.containsKey(marker2);
        assert api.memberships(api.indexers.get(2)).equals(Set.of(2));
        assert multi.beforeSearch()==ScopedProxyRoute.SearchGuard.PENDING;
        engine.failStop="";
        pending=multi.source(2).status();state(pending,"pending");
        state(multi.revert(2,(String)pending.get("revertSelection"),true),"off");
        assert m.value.isEmpty()&&engine.live.isEmpty()&&api.proxies.isEmpty()&&api.tags.size()==4;
        System.out.println("ScopedMultiRoute: independent assignments, exact global ownership gate, direct isolation, partial recovery and rollback proof PASS");
    }
}
