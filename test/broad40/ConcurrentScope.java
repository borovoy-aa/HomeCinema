package dev.hck.homecinema;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.json.*;
/** Interleave real Hub/API requests in the resolver, not two sequential calls to a mock. */
public final class ConcurrentScope {
    static final String TV="a".repeat(32), KEY="b".repeat(64), A="c".repeat(32), B="d".repeat(32);
    static void test(boolean changeNetwork)throws Exception{
        try(var f=new Audit525.Fixture("mixed",503)){
            f.fail=false;var p=Protocol.values;p.clear();p.put("managedParserKey","fixture-secret");
            p.put("config","{\"managedParser\":true,\"rev\":12}");p.put("key."+TV,KEY);p.put("deviceScope","{\"id\":\""+TV+"\"}");
            var epoch=new AtomicInteger(30);
            var h=new Hub.API("127.0.0.1",Protocol.memory(),f.base,()->true,()->true);
            h.diagnosticEpoch=epoch::get;h.continuationDirect=()->true;
            h.presence.playbackCapability(TV,KEY,12,30,true,true);h.presence.record(TV,KEY,"127.0.0.1","30");h.presence.ack(TV,KEY,12,"ok");
            var first=h.torrentSearch(TV,KEY,A,"fixture");var list=(List<?>)first.get("items");
            assert list.size()==5:first;String sid=(String)first.get("searchId"),rid=(String)((Map<?,?>)list.get(0)).get("id");
            CountDownLatch arrived=new CountDownLatch(1), go=new CountDownLatch(1);
            AtomicInteger reads=new AtomicInteger();
            f.h.createContext("/1/download",x->{int i=reads.incrementAndGet();
                if(i==1){arrived.countDown();try{if(!go.await(5,TimeUnit.SECONDS))throw new AssertionError("latch");}catch(InterruptedException e){Thread.currentThread().interrupt();}}
                x.getResponseHeaders().set("Location",Audit525.M);Retained40.send(x,302,"{}");});
            var pool=Executors.newSingleThreadExecutor();
            try{
                var result=pool.submit(()->h.torrentSearch(TV,KEY,A,"fixture"));
                assert arrived.await(5,TimeUnit.SECONDS);
                if(changeNetwork)epoch.incrementAndGet();else {
                    var second=h.torrentCandidates.begin(h.playbackScope(TV,KEY,true),B);
                    assert second!=null;
                }
                go.countDown();var r=result.get(8,TimeUnit.SECONDS);
                assert !r.containsKey("retainedSearchId")&&!r.containsKey("items"):r;
                assert h.torrentCandidates.selected(sid,rid,h.playbackScope(TV,KEY,true))==null;
            }finally{go.countDown();pool.shutdownNow();h.phoneSearchContinuations.close();}
        }
    }
    static void moreRefusal()throws Exception{
        for(String stage:List.of("indexer","indexerstatus","download"))for(int code:new int[]{401,403}){
            try(var f=new Audit525.Fixture("none",-1)){
                f.fail=false;var p=Protocol.values;p.clear();p.put("managedParserKey","fixture-secret");
                p.put("config","{\"managedParser\":true,\"rev\":12}");p.put("key."+TV,KEY);p.put("deviceScope","{\"id\":\""+TV+"\"}");
                var h=new Hub.API("127.0.0.1",Protocol.memory(),f.base,()->true,()->true);
                try{
                    h.diagnosticEpoch=()->30;h.continuationDirect=()->true;
                    h.presence.playbackCapability(TV,KEY,12,30,true,true);h.presence.record(TV,KEY,"127.0.0.1","30");h.presence.ack(TV,KEY,12,"ok");
                    var first=h.torrentSearch(TV,KEY,A,"fixture");String sid=(String)first.get("searchId"),more=(String)first.get("moreToken");
                    assert more!=null:first;
                    String path=stage.equals("download")?"/1/download":"/api/v1/"+stage;
                    f.h.createContext(path,x->{boolean target=path.equals(x.getRequestURI().getPath());Retained40.send(x,target?code:200,target?"denied":"[]");});
                    var result=h.torrentMore(TV,KEY,A,sid,more);assert "parser_auth".equals(result.get("status")) : result;
                    assert h.torrentCandidates.current(sid,A,h.playbackScope(TV,KEY,true))==null;
                }finally{h.phoneSearchContinuations.close();}
            }
        }
        var c=new TorrentCandidates(()->100L);var scope=new PlaybackCommandStore.Scope(TV,KEY,1,1,1);
        var a=c.begin(scope,A);var b=c.begin(scope,B);
        assert !c.revoke(a,scope)&&c.current(b,scope);
    }
    static void linkControls()throws Exception{
        for(boolean health:List.of(false,true)){
            try(var f=new Audit525.Fixture("mixed",503)){
                f.fail=false;AtomicInteger requests=new AtomicInteger();
                if(health)f.h.createContext("/api/v1/indexerstatus",x->{int i=requests.incrementAndGet();Retained40.send(x,i==1?200:502,i==1?"[]":"bad");});
                else f.h.createContext("/1/download",x->{requests.incrementAndGet();Retained40.send(x,404,"bad");});
                var result=f.run("probe");
                assert result.outcome(1).equals("partial")&&result.rows.length()==1&&result.rows.getJSONObject(0).getInt("indexerId")==2;
                if(health){assert result.accounting.deferred==6&&result.accounting.invalid==0&&f.downloads.get()==0;}
                else assert result.accounting.linkErrors.get("not_found")==4&&requests.get()==4;
            }
        }
        AtomicLong clock=new AtomicLong(1000);
        var waits=new SearchResults.ServiceWaits(clock::get);
        String url="http://127.0.0.1:19000";waits.observe(url,null,429,null);assert waits.pending(url)==null;
        var date=java.time.Instant.parse("2026-12-01T10:00:00Z");
        assert SearchResults.retrySeconds("Tue, 1 Dec 2026 10:02:00 GMT",date)==120;
        waits.observe(url,null,503,"120");clock.addAndGet(119999);assert waits.pending(url).retry==1;
        clock.incrementAndGet();assert waits.pending(url)==null;
        var scope=new PlaybackCommandStore.Scope(TV,KEY,1,1,1);var candidates=new TorrentCandidates(clock::get);
        var initial=candidates.begin(scope,A);initial.context="q";
        var first=candidates.commit(initial,scope,List.of(new TorrentCandidates.Raw(Audit525.M,"Film","Local",10,2)));
        String selected=(String)first.get(0).get("id");
        clock.addAndGet(119000);
        var old=candidates.previous(scope,A,"q");var replacement=candidates.begin(scope,A);
        assert candidates.restore(old,replacement,scope,"q")&&candidates.remaining(initial,scope)==1000;
        clock.addAndGet(1000);assert candidates.selected(initial.id,selected,scope)==null;
    }
    public static void main(String[] args)throws Exception{test(false);test(true);linkControls();moreRefusal();System.out.println("Two sources; late HTTP result after owner change or network change cannot create or restore choices");}
}
