package dev.hck.homecinema;
import fi.iki.elonen.NanoHTTPD;
import java.util.concurrent.atomic.*;
import java.util.*;
import org.json.*;
public class TvProjection {
 public static void main(String[] args)throws Exception{
  var tv=Hub.API.class.getDeclaredMethod("searchResponse",ParserSearch.Result.class);tv.setAccessible(true);
  for(String kind:List.of("empty","ok","after","download","mixed"))
  for(int code:kind.equals("empty")||kind.equals("ok")?new int[]{200}:new int[]{401,403,429,500,503,200}){
   try(var f=new Audit525.Fixture("none",-1)){
    f.fail=false;AtomicInteger requests=new AtomicInteger();
    if(kind.equals("empty"))f.h.createContext("/api/v1/search",x->Retained40.send(x,200,"[]"));
    if(kind.equals("after"))f.h.createContext("/api/v1/indexerstatus",x->{
     if(requests.incrementAndGet()==1){Retained40.send(x,200,"[]");return;}
     x.getResponseHeaders().set("Retry-After","120");Retained40.send(x,code,"bad");
    });
    if(kind.equals("download")||kind.equals("mixed"))f.h.createContext("/1/download",x->{
     if(requests.incrementAndGet()==1&&kind.equals("mixed")){
      x.getResponseHeaders().set("Location",Audit525.M);Retained40.send(x,302,"{}");return;
     }
     x.getResponseHeaders().set("Retry-After","120");Retained40.send(x,code,"bad");
    });
    var a=new Hub.API("127.0.0.1",Protocol.memory(),f.base,()->true,()->true);
    var r=f.run("probe");
    var sc=new PlaybackCommandStore.Scope("a".repeat(32),"b".repeat(64),1,1,1);
    var phone=a.torrentProjection(a.torrentCandidates.begin(sc),sc,r,false);
    var resp=(NanoHTTPD.Response)tv.invoke(a,r);
    if(kind.equals("after")){assert Long.valueOf(phone.get("deferred").toString())==6&&phone.get("invalid").equals(0);
      assert "status_check".equals(resp.getHeader("X-Node01-Failure-Stage"))&&"6".equals(resp.getHeader("X-Node01-Deferred"));}
    if(kind.equals("download")||kind.equals("mixed")){
      if(code!=429&&code!=503)assert "link".equals(resp.getHeader("X-Node01-Failure-Stage"))&&!"".equals(phone.get("failureReason"));
      if(kind.equals("mixed"))assert phone.get("status").equals("partial")&&r.rows.length()==1;
    }
    System.out.println(kind+" "+code+" phone="+phone.get("status")+" input="+phone.get("input")+" bad="+phone.get("invalid")+" failed="+phone.get("conversionFailed")+" http="+resp.getStatus().getRequestStatus()+" rows="+new JSONArray(new String(resp.getData().readAllBytes())).length()+" service="+resp.getHeader("X-Node01-Service-Status")+" link="+resp.getHeader("X-Node01-Link-Status")+" partial="+resp.getHeader("X-Node01-Search-Partial")+" retry="+resp.getHeader("Retry-After")+" stage="+resp.getHeader("X-Node01-Failure-Stage")+" reason="+resp.getHeader("X-Node01-Failure-Reason"));
    resp.close();a.phoneSearchContinuations.close();
   }
  }
 }
}
