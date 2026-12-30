package dev.hck.homecinema;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
/** Scope isolation, honest deadlines, and real candidate capabilities (not just display text). */
public final class Admission525Test {
    public static void main(String[] args)throws Exception{
        AtomicLong clock=new AtomicLong(1000);
        SearchResults.ServiceWaits w=new SearchResults.ServiceWaits(clock::get);
        String url="http://127.0.0.1:19002";
        w.observe(url,List.of(1),503,"37");assert w.pending(url)==null&&w.pending(url,2)==null&&w.pending(url,1).retry==37;
        w.observe(url,null,429,"12");assert w.pending(url).retry==12&&w.pending(url,1).retry==37;
        clock.addAndGet(12500);assert w.pending(url)==null&&w.pending(url,1).retry==25;
        clock.addAndGet(24500);assert w.pending(url,1)==null;
        w.observe(url,List.of(1),429,"invalid");assert w.pending(url,1)==null;
        String client="c".repeat(32);
        var scope=new PlaybackCommandStore.Scope("a".repeat(32),"b".repeat(64),1,1,1);
        var other=new PlaybackCommandStore.Scope("a".repeat(32),"b".repeat(64),1,2,1);
        var r=new TorrentCandidates(clock::get);
        var first=r.begin(scope,client);first.context="query/network";
        var view=r.commit(first,scope,List.of(new TorrentCandidates.Raw(Audit525.M,"Film","Local",100,1)));
        String id=(String)view.get(0).get("id");
        var resumed=r.project(first,scope,List.of(new TorrentCandidates.Raw(Audit525.M,"Film","Local",100,2)),true);
        assert resumed.items.size()==1&&resumed.items.get(0).get("id").equals(id)&&r.selected(first.id,id,scope).seeders==2;
        assert r.previous(other,client,first.context)==null&&r.previous(scope,client,"other query")==null;
        var old=r.previous(scope,client,first.context);var next=r.begin(scope,client);
        assert r.restore(old,next,scope,first.context)&&r.selected(first.id,id,scope).magnet.equals(Audit525.M);
        old=r.previous(scope,client,first.context);next=r.begin(scope,client);r.clear();
        assert !r.restore(old,next,scope,first.context)&&r.selected(first.id,id,scope)==null;
        // New status/headers refusal first seen inside continuation, not a fictional /download failure.
        for(int code:new int[]{429,503})for(String mode:List.of("indexer","indexerstatus")){
            try(var f=new Audit525.Fixture(mode,code)){
                f.fail=false;var firstPage=f.run("before");assert firstPage.continuation.remaining()==2;
                int downloads=f.downloads.get();f.fail=true;
                var stopped=firstPage.continuation.resume(f.base,"fixture-secret",()->true);
                assert stopped.rows.length()==4&&stopped.partial()&&stopped.continuation==null&&stopped.accounting.remaining()==0;
                assert !stopped.accounting.resolverLimited()&&stopped.report.serviceRetry>115;
                assert stopped.report.serviceStatus.equals(code==429?"local_rate_limit":"local_service_unavailable")&&downloads==f.downloads.get();
            }
        }
        // Read the actual server response, including the independent TV group and resolver fields.
        var serialize=Hub.API.class.getDeclaredMethod("searchResponse",ParserSearch.Result.class);
        serialize.setAccessible(true);
        for(int code:new int[]{429,503})for(String mode:List.of("mixed","download")){
            try(var f=new Audit525.Fixture(mode,code)){
                var h=new Hub.API("127.0.0.1",Protocol.memory(),f.base,()->true,()->true);
                var res=f.run("Synthetic");var lease=h.torrentCandidates.begin(scope);
                var viewState=h.torrentProjection(lease,scope,res,false);
                var response=(fi.iki.elonen.NanoHTTPD.Response)serialize.invoke(h,res);
                try{
                    boolean group=mode.equals("mixed");String expected=Integer.toString(code);
                    assert expected.equals(response.getHeader(group?"X-Node01-Group-Status":"X-Node01-Link-Status"));
                    assert response.getHeader(group?"X-Node01-Link-Status":"X-Node01-Group-Status")==null;
                    assert Integer.parseInt(response.getHeader(group?"X-Node01-Group-Retry":"X-Node01-Link-Retry"))>=115;
                    assert ((Number)viewState.get(group?"groupRetrySeconds":"resolverRetrySeconds")).intValue()>=115;
                }finally{response.close();}
            }
        }
        System.out.println("Per-source/service deadlines, expiry, context isolation and original selected token PASS");
    }
}
