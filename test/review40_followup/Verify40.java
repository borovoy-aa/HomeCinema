package dev.hck.homecinema;
import fi.iki.elonen.NanoHTTPD;
import org.json.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public class Verify40 {
 static final String id="a".repeat(32),key="b".repeat(64),client="c".repeat(32);
 static void files()throws Exception{
   for(int len:new int[]{64,240,246,247,248,249,250,251,252,254,255,256})
   for(int idx:new int[]{0,1,10000}){
     JSONArray a=new JSONArray();
     for(int i=0;i<(idx==0?1:2);i++)a.put(new JSONObject().put("id",idx==0?1:idx+i).put("length",4096)
       .put("path","Season"+i+"/"+"f".repeat(len-4)+".mkv"));
     var snap=TorrentLocalApi.project(new JSONObject().put("hash",Audit525.A).put("file_stats",a),Audit525.A);
     int bad=0;
     for(var file:snap.files)try{
       new PlaybackCommandStore.Media(PlaybackCommandStore.Kind.TORRENT,"selected",file.title,Set.of());
     }catch(IllegalArgumentException e){bad++;}
     System.out.printf("file length=%d id=%d state=%s shown=%d title=%d rejected=%d%n",len,idx,snap.status,snap.files.size(),snap.files.isEmpty()?0:snap.files.get(0).title.length(),bad);
   }
 }
 static void compare()throws Exception{
   for(String mode:List.of("after","download","429","503","pause","auth","empty","ready","bad")){
     try(var f=new Audit525.Fixture("none",-1)){
       f.fail=false;var p=Protocol.values;p.clear();
       p.put("managedParserKey","fixture-secret");p.put("config","{\"managedParser\":true,\"rev\":12}");
       p.put("key."+id,key);p.put("deviceScope","{\"id\":\""+id+"\"}");
       var h=new Hub.API("127.0.0.1",Protocol.memory(),f.base,()->true,()->true);
       h.diagnosticEpoch=()->30;h.continuationDirect=()->true;
       h.presence.playbackCapability(id,key,12,30,true,true);h.presence.record(id,key,"127.0.0.1","30");h.presence.ack(id,key,12,"ok");
       AtomicInteger n=new AtomicInteger();
       String path=switch(mode){case "download"->"/1/download";case "after","pause"->"/api/v1/indexerstatus";case "empty","bad","ready"->"/api/v1/search";default->"/api/v1/indexer";};
       if(!mode.equals("ready")) f.h.createContext(path,x->{
         if(mode.equals("after")&&n.getAndIncrement()==0||mode.equals("empty")){Retained40.send(x,200,"[]");return;}
         int code=switch(mode){case "429","503"->Integer.parseInt(mode);case "auth"->401;case "bad"->200;default->500;};
         if(code==429||code==503)x.getResponseHeaders().set("Retry-After","120");
         Retained40.send(x,code,"bad");
       });
       var result=h.torrentSearch(id,key,client,"fixture");
       var sample=h.searchComparison.view(id,client,h.comparisonScope(id,key),true);
       System.out.printf("compare %s original=%s available=%s sample=%s%n",mode,result.get("status"),result.get("compareAvailable"),((Map<?,?>)sample.get("phone")).get("outcome"));
       h.phoneSearchContinuations.close();
     }
   }
 }
 static void request(String mode,boolean transport)throws Exception{
   try(var f=new Audit525.Fixture("none",-1)){
     f.fail=false;
     var count=new AtomicInteger();
     Set<String> seen=java.util.concurrent.ConcurrentHashMap.newKeySet();
     String wrong=Audit525.M.replace(Audit525.A,"b".repeat(40));
     if(!transport)f.h.createContext("/api/v1/search",x->{
       JSONArray arr=new JSONArray(); int n=mode.startsWith("limit")?Integer.parseInt(mode.substring(5)):mode.equals("empty")?0:1;
       for(int i=0;i<n;i++){
         var row=new JSONObject().put("indexerId",mode.equals("unrelated")?2:1).put("title",mode.equals("blankTitle")?"":"Item"+i).put("protocol","torrent").put("infoHash",Audit525.A);
         if(mode.startsWith("resolve"))row.put("downloadUrl",f.base+"/1/download?n="+i);
         else if(mode.equals("unsupported"))row.put("protocol","usenet");
         else if(mode.equals("missing"))row.remove("infoHash");
         else row.put("magnetUrl",mode.equals("conflict")?wrong:Audit525.M);
         arr.put(row);
       }
       Retained40.send(x,200,arr.toString());
     });
     f.h.createContext("/1/download",x->{
       int n=count.incrementAndGet();boolean first=seen.add(x.getRequestURI().toString());
       switch(mode){
         case "close","resolveClosed":x.close();return;
         case "cut":x.sendResponseHeaders(200,1024);x.getResponseBody().write(65);x.close();return;
         case "bad","resolveBadBody":Retained40.send(x,200,"unexpected");return;
         case "404":Retained40.send(x,404,"{}");return;
         case "503":x.getResponseHeaders().set("Retry-After","120");Retained40.send(x,503,"{}");return;
         case "mixed":if(n%2==1){Retained40.send(x,404,"{}");return;}break;
         case "failThenGood":if(first){x.close();return;}break;
       }
       x.getResponseHeaders().set("Location",mode.equals("resolveConflict")?wrong:mode.equals("resolveBadMagnet")?"magnet:?xt=invalid":Audit525.M);
       Retained40.send(x,302,"{}");
     });
     var h=new Hub.API("127.0.0.1",Protocol.memory(),f.base,()->true,()->true);
     var r=f.run("probe");
     var sc=new PlaybackCommandStore.Scope(id,key,1,1,1);
     var phone=h.torrentProjection(h.torrentCandidates.begin(sc),sc,r,false);
     var tv=Hub.API.class.getDeclaredMethod("searchResponse",ParserSearch.Result.class);tv.setAccessible(true);
     try(var resp=(NanoHTTPD.Response)tv.invoke(h,r)){
       System.out.printf("%s %s phone=%s input=%s conflict=%s http=%d rows=%d stage=%s reason=%s attempted=%d GET=%d unique=%d retry=%s%n",transport?"transport":"edge",mode,phone.get("status"),phone.get("input"),phone.get("identityConflicts"),resp.getStatus().getRequestStatus(),new JSONArray(new String(resp.getData().readAllBytes())).length(),resp.getHeader("X-Node01-Failure-Stage"),resp.getHeader("X-Node01-Failure-Reason"),r.accounting.attempted,count.get(),seen.size(),resp.getHeader("Retry-After"));
     }
     h.phoneSearchContinuations.close();
   }
 }
 public static void main(String[] args)throws Exception{
   files();compare();
   for(String s:List.of("empty","ordinary","conflict","resolveConflict","resolveBadMagnet","resolveBadBody","resolveClosed","resolveGood","unrelated","blankTitle","unsupported","limit63","limit64","limit65","limit512","limit513"))request(s,false);
   for(String s:List.of("close","cut","bad","404","503","clean","mixed","failThenGood"))request(s,true);
 }
}
