package dev.hck.homecinema;
import fi.iki.elonen.NanoHTTPD;
import java.util.*;
public class Projection525 {
 public static void main(String[] args) throws Exception {
  var tv=Hub.API.class.getDeclaredMethod("searchResponse",ParserSearch.Result.class);
  tv.setAccessible(true);
  for(int code:new int[]{429,503})for(String mode:new String[]{"download","mixed"}){
   try(var f=new Audit525.Fixture(mode,code)){
    var a=new Hub.API("127.0.0.1",Protocol.memory(),f.base,()->true,()->true);
    ParserSearch.Result r=f.run("Synthetic");
    var scope=new PlaybackCommandStore.Scope("a".repeat(32),"b".repeat(64),1,1,1);
    var lease=a.torrentCandidates.begin(scope);
    var result=a.torrentProjection(lease,scope,r,false);
    var resp=(NanoHTTPD.Response)tv.invoke(a,r);
    System.out.println(mode+"-"+code+" status="+result.get("status")+" items="+((List<?>)result.get("items")).size()+
        " retry="+result.get("retryAfterSeconds")+" groupsPartial="+result.get("groupsPartial")+
        " resolver="+result.get("resolverStatus")+" tvPartial="+resp.getHeader("X-Node01-Search-Partial")+
        " tvLink="+resp.getHeader("X-Node01-Link-Status")+" tvRetry="+resp.getHeader("Retry-After"));
    resp.close();
   }
  }
 }
}
