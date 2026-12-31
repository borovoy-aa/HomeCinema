package dev.hck.homecinema;
import java.util.*;
import java.util.concurrent.atomic.*;
public class RepeatHub {
 public static void main(String[] args)throws Exception{
  String id="a".repeat(32),key="b".repeat(64),client="c".repeat(32);
  for(int code:new int[]{429,503,401,403,404,500,502,504,200})for(String mode:List.of("indexer","indexerstatus","search","after","download","mixed")){
   try(var f=new Audit525.Fixture("none",-1)){
    f.fail=false;var p=Protocol.values;p.clear();
    p.put("managedParserKey","fixture-secret");p.put("config","{\"managedParser\":true,\"rev\":12}");
    p.put("key."+id,key);p.put("deviceScope","{\"id\":\""+id+"\"}");
    var h=new Hub.API("127.0.0.1",Protocol.memory(),f.base,()->true,()->true);
    h.diagnosticEpoch=()->30;h.continuationDirect=()->true;
    h.presence.playbackCapability(id,key,12,30,true,true);h.presence.record(id,key,"127.0.0.1","30");h.presence.ack(id,key,12,"ok");
    var first=h.torrentSearch(id,key,client,"fixture");
    var rows=(List<?>)first.get("items");assert rows!=null&&rows.size()==4:first.keySet()+" "+first.get("status")+" "+rows;
    String sid=(String)first.get("searchId"),rid=(String)((Map<?,?>)rows.get(0)).get("id");
    var sc=h.playbackScope(id,key,true);
    assert h.torrentCandidates.selected(sid,rid,sc)!=null;
    AtomicInteger hits=new AtomicInteger(),n=new AtomicInteger();
    String path=mode.equals("after")?"indexerstatus":mode.equals("mixed")?"download":mode;
    String target=path.equals("download")?"/1/download":"/api/v1/"+path;
    f.h.createContext(target,x->{
      if(!target.equals(x.getRequestURI().getPath())){Retained40.send(x,200,"[]");return;}
      if(n.incrementAndGet()==1){
        if(mode.equals("after")){Retained40.send(x,200,"[]");return;}
        if(mode.equals("mixed")){x.getResponseHeaders().set("Location",Audit525.M);Retained40.send(x,302,"{}");return;}
      }
      hits.incrementAndGet();
      if(code==429||code==503)x.getResponseHeaders().set("Retry-After","120");
      Retained40.send(x,code,"bad");
    });
    var next=h.torrentSearch(id,key,client,"fixture");
    assert hits.get()>0:mode;
    if((code==429||code==503)&&!mode.equals("mixed")){
     assert sid.equals(next.get("retainedSearchId"))&&h.torrentCandidates.selected(sid,rid,sc)!=null&& !next.containsKey("moreToken"):next;
    }
    if((code==401||code==403)&&!mode.equals("mixed"))assert h.torrentCandidates.selected(sid,rid,sc)==null;
    System.out.println(mode+" "+code+" first=4 next="+next.get("status")+" items="+((List<?>)next.getOrDefault("items",List.of())).size()+" retained="+sid.equals(next.get("retainedSearchId"))+" selected="+(h.torrentCandidates.selected(sid,rid,sc)!=null));
   }
  }
 }
}
