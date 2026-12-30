package dev.hck.homecinema;
import com.sun.net.httpserver.*;
import java.util.concurrent.atomic.*;
import java.util.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.json.*;
public final class Extra40 {
 static void send(HttpExchange x,int status,String b)throws java.io.IOException{
  byte[] bytes=b.getBytes(StandardCharsets.UTF_8);
  x.sendResponseHeaders(status,bytes.length);try(var stream=x.getResponseBody()){stream.write(bytes);}
 }
 static final String A="a".repeat(40),B="b".repeat(40);
 static final String tail="&tr=https%3A%2F%2Ftracker.example%2Fannounce";
 static void run(String name,String column,String id,int code,int n)throws Exception{
  var h=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
  String base="http://127.0.0.1:"+h.getAddress().getPort();
  var gets=new AtomicInteger();var health=new AtomicInteger();
  var data=new JSONArray();
  var target="magnet:?xt=urn:btih:"+id+tail;
  for(int i=0;i<n;i++)data.put(new JSONObject().put("protocol","torrent").put("title","Synthetic "+i).put("indexerId",1)
    .put("infoHash",A).put(column, code==0?target:base+"/1/download?item="+i));
  h.createContext("/api/v1/indexer",x->send(x,200,"[{\"protocol\":\"torrent\",\"enable\":true,\"id\":1}]"));
  h.createContext("/api/v1/indexerstatus",x->{health.incrementAndGet();send(x,200,"[]");});
  h.createContext("/api/v1/search",x->send(x,200,data.toString()));
  h.createContext("/1/download",x->{
   gets.incrementAndGet();
   if(code==302)x.getResponseHeaders().set("Location",target);
   if(code==429||code==503)x.getResponseHeaders().set("Retry-After","120");
   send(x,code,"{}");
  });
  h.start();
  try{
   var r=ParserSearch.search(base,"fixture-secret","Synthetic","search",Collections.emptyList(),3000);
   var sc=new PlaybackCommandStore.Scope("a".repeat(32),"b".repeat(64),1,1,1);
   var select=new TorrentCandidates(()->100L);var lease=select.begin(sc);
   var items=new ArrayList<TorrentCandidates.Raw>();
   for(int i=0;i<r.rows.length();i++){
    var row=r.rows.getJSONObject(i);
    items.add(new TorrentCandidates.Raw(row.optString("downloadUrl"),row.optString("title"),row.optString("indexer"),row.optLong("size",-1),row.optLong("seeders",-1)));
   }
   var projected=select.commit(lease,sc,items);
   var chosen=projected.isEmpty()?null:select.selected(lease.id,(String)projected.get(0).get("id"),sc);
   System.out.println(name+" inline="+SearchResults.inlineCount(data)+" health="+health+" downloads="+gets+" rows="+r.rows.length()+" chosen="+(chosen==null?"none":A.equals(chosen.hash)?"A":B.equals(chosen.hash)?"B":"other")+" tracker="+(chosen!=null&&chosen.magnet.contains("tracker.example"))+" partial="+r.partial()+" "+r.status);
  }finally{h.stop(0);}
 }
 public static void main(String[] args)throws Exception{
  run("inlineGood","magnetUrl",A,0,1);
  run("inlineConflictM","magnetUrl",B,0,1);
  run("inlineConflictD","downloadUrl",B,0,1);
  run("redirectGood","magnetUrl",A,302,1);
  run("redirectConflict","magnetUrl",B,302,1);
  run("download429","downloadUrl",A,429,5);
  run("download503","downloadUrl",A,503,5);
 }
}
