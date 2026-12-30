package dev.hck.homecinema;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic fixture only; no external source or media. */
public final class SearchAccountingTest {
    private static JSONObject row(String target,String title){
        return new JSONObject().put("protocol","torrent").put("downloadUrl",target).put("title",title);
    }
    private static JSONArray fixture(boolean reversed){
        List<Object> rows=new ArrayList<>();
        rows.add(row("magnet:?xt=urn:btih:first","First"));
        rows.add(row("magnet:?xt=urn:btih:second","Second"));
        rows.add(row("magnet:?xt=urn:btih:first","First"));
        rows.add(row("https://invalid.example.invalid/path","Invalid"));
        for(int i=1;i<=6;i++)rows.add(row("local:"+i,"Candidate "+i));
        if(reversed)Collections.reverse(rows);
        return new JSONArray(rows);
    }
    private static void run(boolean reversed)throws Exception{
        List<String> queried=new ArrayList<>();
        SearchResults.Projection p=SearchResults.project(fixture(reversed),"fixture-secret",
            link->link.matches("local:[1-6]"),(link,deadline)->{
                queried.add(link);
                int n=Integer.parseInt(link.substring(6));
                return n%2==1?"magnet:?xt=urn:btih:converted"+n:"";
            },4,10,()->0);
        assert p.input==10&&p.torrents==10&&p.unique()==4&&p.inline==2&&p.converted==2;
        assert p.duplicates()==1&&p.invalid==1&&p.failed==2&&p.skipped==2&&p.attempted==4;
        assert p.completeAccounting()&&p.rows().length()==4;
        assert queried.size()==4&&!queried.contains("https://invalid.example.invalid/path");
    }
    private static void actualParser()throws Exception{
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        String base="http://127.0.0.1:"+server.getAddress().getPort();
        AtomicInteger downloads=new AtomicInteger(),searches=new AtomicInteger(),config=new AtomicInteger(),paused=new AtomicInteger();
        List<Integer> attempted=Collections.synchronizedList(new ArrayList<>());
        AtomicInteger invalid=new AtomicInteger(),proxyState=new AtomicInteger();
        server.createContext("/api/v1/indexerproxy",x->SearchIsolationTest.respond(x,proxyState.get()==2?500:200,
            proxyState.get()==1?"[{\"id\":1,\"name\":\"Fixture external proxy\"}]":"[]"));
        server.createContext("/api/v1/indexer",x->SearchIsolationTest.respond(x,200,
            new JSONArray().put(new JSONObject().put("protocol","torrent").put("enable",true).put("id",1).put("name","Fixture "+config.get())).toString()));
        server.createContext("/api/v1/indexerstatus",x->SearchIsolationTest.respond(x,paused.get()==2?500:200,paused.get()==0?"[]":
            new JSONArray().put(new JSONObject().put("indexerId",1).put("disabledTill","2099-01-01T00:00:00Z")).toString()));
        server.createContext("/api/v1/search",x->{
            searches.incrementAndGet();
            JSONArray rows=fixture(false);
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.getJSONObject(i);row.put("indexerId",1);
                String link=row.getString("downloadUrl");
                if(link.startsWith("local:"))row.put("downloadUrl",base+"/1/download?n="+link.substring(6));
                if(link.startsWith("https:"))row.put("downloadUrl",base+"/invalid");
            }
            SearchIsolationTest.respond(x,200,rows.toString());
        });
        server.createContext("/invalid",x->{invalid.incrementAndGet();SearchIsolationTest.respond(x,500,"{}");});
        {
            server.createContext("/1/download",x->{
                int n=Integer.parseInt(x.getRequestURI().getQuery().substring(2));
                downloads.incrementAndGet();attempted.add(n);
                if(n%2==1){x.getResponseHeaders().set("Location","magnet:?xt=urn:btih:converted"+n);x.sendResponseHeaders(302,-1);x.close();}
                else SearchIsolationTest.respond(x,404,"{}");
            });
        }
        server.start();
        try{
            ParserSearch.Result result=SearchIsolationTest.search(base,2000);
            assert result.rows.length()==4&&downloads.get()==4&&invalid.get()==0:result.status;
            assert result.accounting.completeAccounting();
            assert result.status.contains("не проверены по лимиту 2")&&result.status.contains("непригодных 1");
            assert result.continuation==null&&result.accounting.remaining()==0; // old clients retain nothing
            attempted.clear();downloads.set(0);searches.set(0);
            ParserSearch.Result first=ParserSearch.searchRetained(base,"fixture-secret","local fixture","search",Collections.emptyList(),2000,0);
            assert first.rows.length()==4&&first.continuation!=null&&first.accounting.remaining()==2&&first.accounting.notRetained()==0;
            ParserSearch.Result next=first.continuation.resume(base,"fixture-secret",()->true);
            assert next.rows.length()==5&&next.accounting.skipped==0&&next.accounting.failed==3&&next.accounting.attempted==6&&next.accounting.completeAccounting();
            assert next.continuation==null&&searches.get()==1&&attempted.equals(List.of(1,2,3,4,5,6))&&invalid.get()==0;
            try{first.continuation.resume(base,"fixture-secret",()->true);throw new AssertionError("replayed");}catch(ParserSearch.ApiError expected){}
            assert searches.get()==1&&downloads.get()==6;
            for(int mode=0;mode<3;mode++){
                attempted.clear();
                ParserSearch.Result pending=ParserSearch.searchRetained(base,"fixture-secret","local fixture","search",Collections.emptyList(),2000,0);
                assert pending.continuation!=null&&attempted.equals(List.of(1,2,3,4));
                if(mode==0)config.incrementAndGet();
                if(mode==1)paused.set(1);
                final boolean valid=mode!=2;
                try{pending.continuation.resume(base,"fixture-secret",()->valid);throw new AssertionError("stale continuation");}catch(ParserSearch.ApiError expected){}
                assert attempted.equals(List.of(1,2,3,4))&&pending.continuation.remaining()==0;
                paused.set(0);
            }
            attempted.clear();
            ParserSearch.Result interrupted=ParserSearch.searchRetained(base,"fixture-secret","local fixture","search",Collections.emptyList(),2000,0);
            assert interrupted.continuation!=null;
            try{interrupted.continuation.resume(base,"fixture-secret",()->attempted.size()<5);throw new AssertionError("changed scope");}
            catch(ParserSearch.ApiError expected){}
            assert attempted.equals(List.of(1,2,3,4,5))&&interrupted.continuation.remaining()==0;
            // Registry: a new group cancels earlier claims, two simultaneous
            // queries of one group are independent, and an expired lease
            // cannot be taken even before its scheduled cleanup runs.
            try(SearchContinuationRegistry registry=new SearchContinuationRegistry()){
                SearchContinuationRegistry.Lease a=registry.begin("tv","g1",()->true),b=registry.begin("tv","g1",()->true);
                assert a!=null&&b!=null&&registry.begin("other","g2",()->true)==null;
                ParserSearch.Result ra=ParserSearch.searchRetained(base,"fixture-secret","local fixture","search",Collections.emptyList(),2000,0);
                ParserSearch.Result rb=ParserSearch.searchRetained(base,"fixture-secret","local fixture","search",Collections.emptyList(),2000,0);
                String ta=registry.offer(a,ra),tb=registry.offer(b,rb);
                assert ta.matches("[0-9a-f]{32}")&&tb.matches("[0-9a-f]{32}")&&!ta.equals(tb);
                assert registry.take("other",ta)==null;
                assert registry.take("tv",ta)==a&&registry.take("tv",ta)==null;
                assert registry.begin("tv","g2",()->true)!=null&&!a.current()&&!b.current();
                assert a.pending==null&&b.pending==null&&registry.take("tv",tb)==null;
                SearchContinuationRegistry.Lease expires=registry.begin("tv","g2",()->true);
                ParserSearch.Result exp=ParserSearch.searchRetained(base,"fixture-secret","local fixture","search",Collections.emptyList(),2000,0);
                String te=registry.offer(expires,exp);assert !te.isEmpty();
                expires.deadline=System.nanoTime()-1;
                assert registry.take("tv",te)==null&&expires.pending==null;
            }
            for(int mode=1;mode<=2;mode++){
                proxyState.set(mode);attempted.clear();
                int beforeSearches=searches.get();
                ParserSearch.Result ordinary=ParserSearch.searchRetained(base,"fixture-secret","local fixture","search",Collections.emptyList(),2000,0);
                assert ordinary.continuation==null&&ordinary.rows.length()==4&&searches.get()==beforeSearches+1&&attempted.equals(List.of(1,2,3,4));
            }
            proxyState.set(0);attempted.clear();
            ParserSearch.Result direct=ParserSearch.searchRetained(base,"fixture-secret","local fixture","search",Collections.emptyList(),2000,0);
            assert direct.continuation!=null;
            proxyState.set(1);
            try{direct.continuation.resume(base,"fixture-secret",()->true);throw new AssertionError("proxy mutation");}catch(ParserSearch.ApiError expected){}
            assert attempted.equals(List.of(1,2,3,4));
            // A verified app-owned route may retain candidates; a foreign
            // inventory is still refused by default above. No extra search.
            AtomicInteger proofVersion=new AtomicInteger(1),proofReads=new AtomicInteger();
            java.util.concurrent.atomic.AtomicBoolean live=new java.util.concurrent.atomic.AtomicBoolean(true);
            ParserSearch.RoutePolicy verified=new ParserSearch.RoutePolicy(){
                public boolean live(){return live.get();}
                public String snapshot(String endpoint,String key){
                    proofReads.incrementAndGet();
                    assert endpoint.equals(base)&&key.equals("fixture-secret");
                    return live()?"fixture-owned-"+proofVersion.get():null;
                }
            };
            attempted.clear();int searchBefore=searches.get();
            ParserSearch.Result managed=ParserSearch.searchRetained(base,"fixture-secret","local fixture","search",Collections.emptyList(),0,verified);
            assert managed.continuation!=null&&proofReads.get()==2;
            assert managed.continuation.resume(base,"fixture-secret",()->true).rows.length()==5;
            assert proofReads.get()==4&&searches.get()==searchBefore+1&&attempted.equals(List.of(1,2,3,4,5,6));
            attempted.clear();
            managed=ParserSearch.searchRetained(base,"fixture-secret","local fixture","search",Collections.emptyList(),0,verified);
            proofVersion.incrementAndGet();
            try{managed.continuation.resume(base,"fixture-secret",()->true);throw new AssertionError("Route proof changed");}catch(ParserSearch.ApiError expected){}
            assert attempted.equals(List.of(1,2,3,4));
            attempted.clear();
            managed=ParserSearch.searchRetained(base,"fixture-secret","local fixture","search",Collections.emptyList(),0,verified);
            live.set(false);
            try{managed.continuation.resume(base,"fixture-secret",()->true);throw new AssertionError("Listener stopped");}catch(ParserSearch.ApiError expected){}
            assert attempted.equals(List.of(1,2,3,4));
            attempted.clear();
            managed=ParserSearch.searchRetained(base,"fixture-secret","local fixture","search",Collections.emptyList(),0,verified);
            assert managed.continuation==null&&managed.rows.length()==4&&attempted.equals(List.of(1,2,3,4));
            proxyState.set(0);
            paused.set(2);attempted.clear();
            try{ParserSearch.searchRetained(base,"fixture-secret","local fixture","search",Collections.emptyList(),2000,0);throw new AssertionError("unknown pause");}
            catch(ParserSearch.PauseUnknown expected){assert attempted.isEmpty();}
        }finally{server.stop(0);}
    }
    public static void main(String[] args)throws Exception{
        run(false);run(true);actualParser();
        AtomicLong clock=new AtomicLong();
        SearchResults.Projection slow=SearchResults.project(fixture(true),"fixture-secret",link->link.startsWith("local:"),
            (link,end)->{clock.set(end);return "";},4,10,clock::get);
        assert slow.attempted==1&&slow.failed==1&&slow.skipped==5&&slow.inline==2&&slow.duplicates()==1;
        assert slow.completeAccounting(); // inline rows after expired conversion budget survive
        JSONArray malformed=new JSONArray().put(7).put(JSONObject.NULL)
            .put(row("magnet:?xt=one&apikey=fixture-secret","secret"))
            .put(row("local:1","fixture-secret"))
            .put(row("magnet:?xt=ok","Valid"));
        SearchResults.Projection rejected=SearchResults.project(malformed,"fixture-secret",link->link.startsWith("local:"),
            (link,end)->"magnet:?xt=converted",4,10,()->0);
        assert rejected.invalid==3&&rejected.failed==1&&rejected.inline==1&&rejected.completeAccounting();
        assert !rejected.rows().toString().contains("fixture-secret");
        assert SearchResults.inlineCount(malformed)==0; // none meets the phone contract
        JSONArray duplicate=new JSONArray().put(row("magnet:?xt=same","Identical"))
            .put(row("local:1","Identical").put("indexerId",1));
        SearchResults.Projection d=SearchResults.project(duplicate,"fixture-secret",l->true,(l,end)->"",0,10,()->0,r->true);
        SearchResults.resume(d,"fixture-secret",l->true,(l,end)->"magnet:?xt=same",4,10,()->0,()->true);
        assert d.unique()==1&&d.duplicates()==1&&d.skipped==0&&d.completeAccounting();
        JSONArray oversized=new JSONArray().put(row("local:1","x".repeat(270000)).put("indexerId",1));
        SearchResults.Projection sizeBound=SearchResults.project(oversized,"fixture-secret",l->true,(l,end)->"",0,10,()->0,r->true);
        assert sizeBound.remaining()==0&&sizeBound.notRetained()==1&&sizeBound.completeAccounting();
        JSONArray large=new JSONArray();
        for(int i=0;i<70;i++)large.put(row("local:"+i,"Candidate "+i).put("indexerId",1));
        SearchResults.Projection bounded=SearchResults.project(large,"fixture-secret",link->link.startsWith("local:"),
            (link,end)->"magnet:?xt=ok",0,10,()->0,r->true);
        assert bounded.remaining()==64&&bounded.notRetained()==6&&bounded.completeAccounting();
        assert SearchResults.resume(bounded,"fixture-secret",l->true,(l,end)->"magnet:?xt=ok",4,10,()->0,()->false)==0;
        assert bounded.attempted==0&&bounded.remaining()==64;
        assert SearchResults.resume(bounded,"fixture-secret",l->true,(l,end)->"magnet:?xt=ok",4,10,()->0,()->true)==4;
        assert bounded.attempted==4&&bounded.remaining()==60&&bounded.notRetained()==6&&bounded.completeAccounting();
        bounded.discardPending();assert bounded.remaining()==0&&bounded.notRetained()==66;
        System.out.println("Search accounting: 10 rows -> 4 unique, 1 duplicate, 1 invalid, 2 failed, 2 skipped; reversed, expired budget, malformed and secrets OK");
    }
}
