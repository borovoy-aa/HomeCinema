package dev.hck.homecinema;

import com.sun.net.httpserver.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.json.*;

/** Regression across production group/search projection and final phone selection, isolated loopback. */
public final class Audit39RegressionTest {
    static final String A="magnet:?xt=urn:btih:"+"a".repeat(40), B="magnet:?xt=urn:btih:"+"b".repeat(40);
    static JSONObject row(int id,String name,String link){return new JSONObject().put("indexerId",id).put("protocol","torrent").put("title",name).put("magnetUrl",link);}
    static void send(HttpExchange x,int status,String b)throws java.io.IOException{
        byte[] raw=b.getBytes(java.nio.charset.StandardCharsets.UTF_8);x.sendResponseHeaders(status,raw.length);
        try(var os=x.getResponseBody()){os.write(raw);}finally{x.close();}
    }
    static void readiness()throws Exception{
        var store=new RouteMemoryTest.Memory();var memory=new RouteMemory(store);
        var scope=RouteMemoryTest.scope(RouteMemoryTest.token(9),1,1);
        for(String bad:List.of("","magnet:?dn=X","magnet:?xt=urn:btih:short","magnet:?xt=urn:btih:"+"A".repeat(32),A+"&xl=1024",A+"&tr=http%3A%2F%2F127.0.0.1%2Fa")){
            var input=new JSONArray().put(row(1,"Fixture",bad));
            int n=SearchResults.inlineCount(input);assert n==0;
            assert memory.observe(scope,1,-1,RouteMemoryTest.result(1,-1,1,n,"ok"),100)==null;
        }
        assert store.writes==0;
        var untitled=row(1,"Fixture",A);untitled.remove("title");
        assert SearchResults.inlineCount(new JSONArray().put(untitled))==0;
        assert SearchResults.inlineCount(new JSONArray().put(row(1,"Fixture",A).put("title",123)))==0;
        var rows=new JSONArray().put(row(1,"Fixture",A)).put(row(1,"Fixture",A));
        assert SearchResults.inlineCount(rows)==1;
        memory.observe(scope,1,-1,RouteMemoryTest.result(1,-1,2,1,"ok"),101);
        String previous=store.value;
        memory.observe(scope,1,1,RouteMemoryTest.result(1,1,1,0,"ok"),102);
        assert previous.equals(store.value)&&store.writes==1;
        store.value=new JSONObject(previous).put("version",1).toString();String old=store.value;
        assert memory.recommend(scope,103)==null&&store.value.equals(old)&&store.writes==1;
        String base="http://127.0.0.1:9696",key="fixture-secret";
        var mixed=new JSONArray().put(row(1,"Fixture",A)).put(row(1,key,B))
            .put(row(1,"Pending","").put("downloadUrl",base+"/1/download"))
            .put(row(1,"Foreign URL","").put("downloadUrl",base+"/2/download"))
            .put(row(1,"External URL","").put("downloadUrl","https://invalid.example/download"));
        var summary=SearchResults.links(mixed,key,base);
        assert summary.withLink==3&&summary.ready==1&&summary.pending==1;
    }
    static void managedRelease()throws Exception{
        String base="http://127.0.0.1:9696",url=base+"/1/download?apikey=fixture-secret&link=opaque",hash="a".repeat(40);
        String full=A+"&tr=https%3A%2F%2Ffixture.invalid%2Fannounce";
        for(String field:List.of("downloadUrl","magnetUrl")){
            var r=row(1,"Managed","").put(field,url).put("infoHash",hash);
            var input=new JSONArray().put(r);var diag=SearchResults.links(input,"fixture-secret",base);
            assert diag.pending==1&&diag.ready==0&&diag.withLink==1;
            AtomicInteger gets=new AtomicInteger();
            var projected=SearchResults.project(input,"fixture-secret",url::equals,(u,t)->{gets.incrementAndGet();return full;},1,2L,()->1L);
            assert gets.get()==1&&projected.converted==1&&projected.rows().getJSONObject(0).getString("downloadUrl").equals(full);
            var tv=SearchResults.project(input,"fixture-secret",url::equals,(u,t)->full+"&xl=1024",1,2L,()->1L);
            assert tv.rows().length()==1&&SearchResults.readyRows(tv.rows())==0;
            var duplicateHash=SearchResults.project(input,"fixture-secret",url::equals,(u,t)->full+"&xt=urn:btih:"+hash,1,2L,()->1L);
            assert duplicateHash.failed==1&&duplicateHash.rows().length()==0;
            var changed=SearchResults.project(input,"fixture-secret",url::equals,(u,t)->B,1,2L,()->1L);
            assert changed.failed==1&&changed.rows().length()==0;
            var deferred=SearchResults.project(input,"fixture-secret",url::equals,(u,t)->{throw new AssertionError();},0,2L,()->1L,x->true);
            assert deferred.remaining()==1&&deferred.rows().length()==0;
            assert SearchResults.resume(deferred,"fixture-secret",url::equals,(u,t)->B,1,2L,()->1L,()->true)==1&&deferred.failed==1;
        }
        assert SearchResults.inlineTarget(row(1,"Only hash","").put("infoHash",hash)).equals(A);
        assert SearchResults.inlineTarget(row(1,"Private","").put("infoHash",hash).put("private",true)).isEmpty();
    }
    public static void main(String[] args)throws Exception{
        readiness();managedRelease();
        var h=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        String base="http://127.0.0.1:"+h.getAddress().getPort();
        AtomicInteger phase=new AtomicInteger(),checks=new AtomicInteger(),calls=new AtomicInteger(),downloads=new AtomicInteger();
        h.createContext("/api/v1/indexer",x->send(x,200,"[{\"protocol\":\"torrent\",\"enable\":true,\"id\":1},{\"protocol\":\"torrent\",\"enable\":true,\"id\":2}]"));
        h.createContext("/api/v1/indexerstatus",x->{int n=checks.incrementAndGet(),p=phase.get();
            if(p==2||p==3&&n>1)send(x,503,"temporarily unavailable");
            else if(p==4)send(x,200,"{}");else if(p==5||p==6&&n>1)send(x,200,"[{\"indexerId\":1,\"disabledTill\":\"2099-01-01T00:00:00Z\"},{\"indexerId\":2,\"disabledTill\":\"2099-01-01T00:00:00Z\"}]");
            else send(x,200,"[]");});
        h.createContext("/2/download",x->{downloads.incrementAndGet();send(x,404,"");});
        h.createContext("/api/v1/search",x->{
            calls.incrementAndGet();int id=x.getRequestURI().getQuery().endsWith("indexerIds=2")?2:1,p=phase.get();
            if(p==6||p==7||p==8&&id==1||p==9&&id==1){x.getResponseHeaders().set("Retry-After","37");send(x,p==6||p==8?429:503,"must not expose this string");return;}
            var rows=new JSONArray().put(row(id,"Fixture"+id,id==1?A:B));
            if(id==1){var missing=row(1,"N",B);missing.remove("indexerId");
                rows.put(row(2,"Foreign inline",B)).put(row(2,"Foreign resolved","").put("downloadUrl",base+"/2/download"))
                    .put(row(1,"Wrong endpoint","").put("downloadUrl",base+"/2/download"))
                    .put(row(1,"Wrong scoped magnet",base+"/2/download").put("infoHash","a".repeat(40)))
                    .put(missing).put(row(1,"String ID",B).put("indexerId","1"))
                    .put(row(1,"Wrong protocol",A).put("protocol","usenet")).put(row(1,"Fixture1",A));}
            send(x,200,rows.toString());
        });
        h.start();
        try{
            for(int p:new int[]{0,2,3,4,5,6,7,8,9}){
                // Each independent fixture transition starts a new service instance logically.
                SearchResults.WAITS.clearForTest(base);checks.set(0);calls.set(0);phase.set(p);
                try{
                    var r=ParserSearch.search(base,"fixture-secret","Fixture","search",Collections.emptyList(),3000);
                    assert p==0||p==3||p==8||p==9;
                    var reg=new TorrentCandidates(()->100L);var scope=new PlaybackCommandStore.Scope("a".repeat(32),"b".repeat(64),1,1,1);
                    var lease=reg.begin(scope);var items=reg.commit(lease,scope,TorrentCandidates.fromSearchRows(r.rows));
                    assert downloads.get()==0;
                    if(p==0||p==3){assert items.size()==2&&r.rows.length()==2&&r.partial()==(p==3)&&r.accounting.duplicates()==1;
                        assert (r.pausedSources==-1)==(p==3);
                        for(var item:items)assert reg.selected(lease.id,(String)item.get("id"),scope)!=null;
                    }else{assert r.partial()&&r.responded==1&&items.size()==1&&r.report.count(p==8?"rate_limit":"unavailable")==1;
                        assert r.report.retryAfter==37;}
                }catch(ParserSearch.PauseUnknown e){assert (p==2||p==4)&&calls.get()==0;}
                catch(ParserSearch.SourceBackoff e){assert p==5&&calls.get()==0;}
                catch(ParserSearch.LocalRateLimit e){assert p==6&&e.report.retryAfter==37&&e.report.count("rate_limit")==2;}
                catch(ParserSearch.LocalServiceUnavailable e){assert (p==7&&e.report.retryAfter==37&&e.report.count("unavailable")==2)||(p==2&&e.report.retryAfter==0&&calls.get()==0);}
            }
            assert ParserSearch.retrySeconds("nonsense")==0&&ParserSearch.retrySeconds("-9")==0&&ParserSearch.retrySeconds("999999999")==0;
            System.out.println("Audit39 F1–F4: strict selectable, memory, cross-group/malformed IDs, no foreign GET, truthful pause/partial/local errors PASS");
        }finally{h.stop(0);}
    }
}
