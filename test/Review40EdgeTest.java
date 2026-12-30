package dev.hck.homecinema;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.json.*;

/** Functional regressions on generated records and loopback HTTP only. */
public final class Review40EdgeTest {
    static final String A="a".repeat(40), B="b".repeat(40);
    static final String tracker="&tr=https%3A%2F%2Ftracker.example%2Fannounce";
    static final String valid="magnet:?xt=urn:btih:"+A+tracker;
    static JSONObject row(String title,int source)throws Exception{
        return new JSONObject().put("title",title).put("protocol","torrent").put("indexerId",source);
    }
    static void identity()throws Exception{
        JSONArray rows=new JSONArray()
            .put(row("Mixed case",1).put("infoHash",A.toUpperCase(Locale.ROOT)).put("magnetUrl",valid))
            .put(row("Missing declaration",1).put("magnetUrl",valid))
            .put(row("Bare declaration",1).put("infoHash",A))
            .put(row("TV only",1).put("infoHash",A).put("magnetUrl",valid+"&xl=123"))
            .put(row("Duplicate xt",1).put("infoHash",A).put("magnetUrl",valid+"&xt=urn:btih:"+A))
            .put(row("Second decoded xt",1).put("infoHash",A).put("magnetUrl",valid+"&%78t=urn:btih:"+B))
            .put(row("Contradictory alternative",1).put("infoHash",A).put("magnetUrl",valid).put("downloadUrl","magnet:?xt=urn:btih:"+B));
        var projected=SearchResults.project(rows,"",x->false,(x,y)->null,4,10,()->1);
        assert projected.rows().length()==4&&projected.identityConflicts==3&&projected.completeAccounting();
        assert SearchResults.inlineCount(rows)==3;
        assert projected.rows().getJSONObject(0).getString("downloadUrl").equals(valid);
        JSONArray pending=new JSONArray().put(row("Conflicting later",1).put("infoHash",A).put("downloadUrl","http://127.0.0.1:12/1/download"));
        var held=SearchResults.project(pending,"",x->true,(x,y)->null,0,10,()->1,x->true);
        assert held.remaining()==1;
        int n=SearchResults.resume(held,"",x->true,(x,y)->{throw new SearchResults.ResolverPause(429,2,false);},4,10,()->1,()->true);
        assert n==0&&held.remaining()==1&&held.attempted==0&&held.completeAccounting();
        held.clearStop();
        SearchResults.resume(held,"",x->true,(x,y)->"magnet:?xt=urn:btih:"+B,4,10,()->1,()->true);
        assert held.remaining()==0&&held.rows().length()==0&&held.identityConflicts==1&&held.completeAccounting();
    }
    static void clock(){
        var t=new AtomicLong(1000);var waits=new SearchResults.ServiceWaits(t::get);String url="http://127.0.0.1:65001";
        waits.remember(url,429,120);assert waits.pending("http://localhost:65001").retry==120;
        t.set(120999);assert waits.pending(url).retry==1;
        assert waits.pending("http://127.0.0.1:65002")==null;
        waits.remember(url,503,0);assert waits.pending(url).code==429;
        t.set(121000);assert waits.pending(url)==null;
        var now=Instant.parse("2026-01-01T10:00:00Z");
        assert SearchResults.retrySeconds("Thu, 01 Jan 2026 10:02:00 GMT",now)==120;
        assert SearchResults.retrySeconds("Thu, 01 Jan 2026 09:59:59 GMT",now)==0;
        assert SearchResults.retrySeconds(null,now)==0&&SearchResults.retrySeconds("invalid",now)==0;
    }
    static final class Fixture implements AutoCloseable {
        final HttpServer h;final String base;
        final AtomicInteger search=new AtomicInteger(),get=new AtomicInteger(),all=new AtomicInteger();
        volatile int code=429;volatile String wait="120";volatile boolean dual=false,shortQueue=false,allGood=false;
        final List<String> ids=Collections.synchronizedList(new ArrayList<>());
        Fixture()throws Exception{
            h=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            base="http://127.0.0.1:"+h.getAddress().getPort();
            h.createContext("/",x->{try{
                all.incrementAndGet();String path=x.getRequestURI().getPath(),data="[]";int status=200;
                if(path.endsWith("/indexer"))data=dual?"[{\"protocol\":\"torrent\",\"enable\":true,\"id\":1},{\"protocol\":\"torrent\",\"enable\":true,\"id\":2}]":"[{\"protocol\":\"torrent\",\"enable\":true,\"id\":1}]";
                if(path.endsWith("/search")){
                    search.incrementAndGet();boolean second=x.getRequestURI().getQuery().endsWith("indexerIds=2");
                    JSONArray arr=new JSONArray();
                    if(second)arr.put(row("Already available",2).put("magnetUrl",valid).put("infoHash",A));
                    else for(int i=0;i<6;i++)arr.put(row("Synthetic "+i,1).put("downloadUrl",base+"/1/download?i="+i).put("infoHash",A));
                    data=arr.toString();
                }
                if(path.endsWith("/download")){
                    int seq=get.incrementAndGet();ids.add(x.getRequestURI().getQuery());status=code;
                    if(allGood||(shortQueue&&seq==1)){status=302;x.getResponseHeaders().set("Location",valid);}
                    else if(wait!=null)x.getResponseHeaders().set("Retry-After",wait);
                }
                Retained40.send(x,status,data);
            }catch(Exception e){throw new java.io.IOException(e);}});
            h.start();
        }
        ParserSearch.Result run()throws Exception{return ParserSearch.searchRetained(base,"fixture-secret","Synthetic","search",Collections.emptyList(),3000,0);}
        @Override public void close(){h.stop(0);}
    }
    static void paths()throws Exception{
        try(Fixture x=new Fixture()){
            x.dual=true;x.shortQueue=true;x.code=503;
            x.wait=java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(120));
            ParserSearch.Result r=x.run();assert r.responded==2&&!r.groupsPartial()&&r.partial();
            assert r.rows.length()==2&&r.outcome(2).equals("partial")&&r.resolverStatus().equals("local_service_unavailable");
            assert r.accounting.failed==1&&r.accounting.skipped==4&&r.accounting.completeAccounting();
            assert r.accounting.resolverRetry>115&&r.accounting.resolverRetry<=121&&r.continuation==null&&x.get.get()==2;
            int total=x.all.get();
            try{x.run();throw new AssertionError("fresh search submitted");}
            catch(ParserSearch.LocalServiceUnavailable correct){assert correct.report.retryAfter>0;}
            assert x.all.get()==total;
        }
        try(Fixture x=new Fixture()){
            x.wait=null;ParserSearch.Result r=x.run();
            assert x.get.get()==1&&r.accounting.resolverRetry==0&&r.outcome(0).equals("local_rate_limit")&&r.continuation==null;
            x.run();assert x.get.get()==2; // explicit action, no fictional wait
        }
        try(Fixture x=new Fixture()){
            x.wait="10";ParserSearch.Result r=x.run();int calls=x.all.get();assert r.continuation!=null;
            ParserSearch.Result held=r.continuation.resume(x.base,"fixture-secret",()->true);
            assert held.continuation!=null&&held.accounting.resolverRetry>0&&x.all.get()==calls;
            try{held.continuation.resume(x.base,"fixture-secret",()->false);throw new AssertionError("cancelled");}
            catch(ParserSearch.ApiError correct){assert x.all.get()==calls;}
            assert held.continuation.remaining()==0;
        }
        try(Fixture x=new Fixture()){
            x.wait="10";ParserSearch.Result r=x.run();int calls=x.all.get();
            try{r.continuation.resume("http://127.0.0.1:1","fixture-secret",()->true);throw new AssertionError("changed service");}
            catch(ParserSearch.ApiError correct){assert x.all.get()==calls&&r.continuation.remaining()==0;}
        }
        try(Fixture x=new Fixture()){
            x.wait="1";x.shortQueue=true;ParserSearch.Result r=x.run();assert r.continuation!=null&&x.get.get()==2;
            x.allGood=true;
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
            while(SearchResults.WAITS.pending(x.base)!=null&&System.nanoTime()<deadline)Thread.sleep(20);
            assert x.get.get()==2; // waiting did NOT cause any background retry
            var more=r.continuation.resume(x.base,"fixture-secret",()->true);
            assert !more.partial()&&more.rows.length()==5&&more.accounting.failed==1&&more.accounting.completeAccounting();
            assert x.get.get()==6&&x.ids.size()==new HashSet<>(x.ids).size(); // failed URL not retried
        }
        try(Fixture x=new Fixture()){
            CountDownLatch start=new CountDownLatch(1);
            ExecutorService threads=Executors.newFixedThreadPool(2);
            try{
                Callable<Void> same=()->{start.await();try{x.run();}catch(ParserSearch.LocalRateLimit held){}return null;};
                var a=threads.submit(same);var b=threads.submit(same);start.countDown();a.get(8,TimeUnit.SECONDS);b.get(8,TimeUnit.SECONDS);
                assert x.get.get()==1:"concurrent local downloads ignored service admission";
            }finally{threads.shutdownNow();}
        }
    }
    public static void main(String[] args)throws Exception{
        identity();clock();paths();
        System.out.println("Identity, tracker, mixed sources, local cooldown, HTTP date, explicit recovery, cancellation and concurrent admissions passed");
    }
}
