package dev.hck.homecinema;
import java.util.*;
import org.json.*;
import static dev.hck.homecinema.PlaybackCommandStore.State.*;
import static dev.hck.homecinema.PlaybackCommandStore.Operation.*;
public class MediaMatrix {
 static String id(int n){return String.format("%032x",n);}
 static final String media="https://fixture.invalid/video.mp4";
 static final PlaybackCommandStore.Scope a=new PlaybackCommandStore.Scope(id(1),"b".repeat(64),1,1,1);
 static JSONObject wrap(JSONArray arr)throws Exception{return new JSONObject().put("mime","application/json").put("body",new JSONObject().put("type","movie").put("data",arr).toString());}
 static JSONObject row(int i)throws Exception{return new JSONObject().put("title","Clip"+i).put("method","play").put("url",media+"?q="+i);}
 static void online()throws Exception{
  for(String q:new String[]{"144p","240p","360p","480p","720p","1080p","1440p","2160p","720","1080","mixed","auto"}){
    JSONObject qual=new JSONObject().put(q.equals("mixed")?"720p":q,media);
    if(q.equals("mixed"))qual.put("1080p","");
    var r=row(1).put("quality",qual);var items=OnlineCandidates.project(OnlineCandidates.Source.VK,wrap(new JSONArray().put(r)));
    if(q.equals("mixed")){assert items.isEmpty();System.out.println("quality mixed advertised=[] selectable=rejected");continue;}
    var c=items.get(0);
    String out;try{out=OnlineDescriptor.resolve(c,null).qualities.toString();}catch(Exception e){out="rejected";}
    if(!q.equals("auto")){int height=Integer.parseInt(q.replace("p",""));assert c.qualities.equals(List.of(height+"p"))&&out.equals("["+height+"]");}
    System.out.println("quality "+q+" advertised="+c.view().get("qualities")+" selectable="+out);
  }
  for(String mode:List.of("empty","single","invalid","unique13","unique24","dups","both","badJSON")){
    JSONArray arr=new JSONArray();
    for(int i=0;i<switch(mode){case "empty"->0;case "single","both","invalid","badJSON"->1;case "unique13","dups"->13;default->24;};i++)
      arr.put(mode.equals("invalid")?new JSONObject().put("title","Broken"):row(mode.equals("dups")&&i<12?1:i));
    var store=new OnlineCandidates(()->100L);
    var result=OnlineOwnerSearch.run(store,a,id(2),"Test",2000,()->true,(p,s)->{
      if(p.contains("rutube")){
        if(!mode.equals("both"))throw new java.net.SocketTimeoutException();
        return wrap(new JSONArray().put(new JSONObject().put("title","Second").put("method","call").put("url","http://localhost/hc-online/lite/rutubemovie/play?linkid="+id(44))));
      }
      return mode.equals("badJSON")?new JSONObject().put("mime","application/json").put("body","["):wrap(arr);
    });
    System.out.println("online "+mode+" status="+result.get("status")+" shown="+((List<?>)result.get("items")).size()+" details="+result.get("sources"));
  }
 }
 static void files()throws Exception{
  String h="a".repeat(40);
  for(String mode:List.of("empty","noVideo","wrongHash","folder","zero","duplicate","128","129","512","513","large")){
    int count=mode.matches("[0-9]+")?Integer.parseInt(mode):mode.equals("empty")?0:2;
    JSONArray arr=new JSONArray();
    for(int i=0;i<count;i++)arr.put(new JSONObject().put("id",mode.equals("duplicate")?1:i+1).put("length",mode.equals("zero")?0:mode.equals("large")?12L<<30:4096).put("path",(mode.equals("folder")?"Season"+i+"/film":"film"+i)+(mode.equals("noVideo")?".txt":".mkv")));
    String outcome;try{var s=TorrentLocalApi.project(new JSONObject().put("hash",mode.equals("wrongHash")?"b".repeat(40):h).put("file_stats",arr),h);
      if(mode.equals("129")||mode.equals("512"))assert s.view().get("eligibleFiles").equals(count)&&s.view().get("truncated").equals(true)&&s.files.size()==128;
      if(mode.equals("folder"))assert !s.choice(1).title.equals(s.choice(2).title)&&s.choice(2).index==2&&!s.choice(2).title.contains("Season");
      outcome=s.status+" shown="+s.files.size()+" fields="+s.view().keySet()+(s.files.isEmpty()?"":" first="+s.files.get(0).title+" last="+s.files.get(s.files.size()-1).title+" bytes="+s.files.get(0).bytes);}
      catch(Exception e){outcome="rejected "+e.getMessage();}
    System.out.println("files "+mode+" "+outcome);
  }
 }
 static void playback(){
  for(int dt:new int[]{0,1,44999,45000,45001,599999,600000}){
   var p=new PlaybackCommandStore();var m=PlaybackCommandStore.Media.online("Clip",Set.of(720),"{}");
   String r=p.register(a,m,0);var o=p.offer(a,id(3),r,0,"",true,1);assert Boolean.TRUE.equals(o.get("firstOffer"));assert !p.offer(a,id(3),r,0,"",true,1).containsKey("firstOffer");
   String sid=(String)p.claim(a,id(3),2).get("sessionId");assert !p.claim(a,id(3),2).containsKey("firstClaim");
   p.begin(a,id(3),sid,3);
   assert p.report(a,sid,PLAYING,1,1000,720,0,"",4,null,1).get("status").equals("unconfirmed_frame");
   p.report(a,sid,PLAYING,1,1000,720,1,"",5,null,2);
   assert p.report(a,sid,PAUSED,1,1000,720,1,"",6,null,1).get("status").equals("stale_event");
   var x=p.status(a,id(3),5+Math.max(1,dt));
   assert x.get("status").equals(dt>=600000?"expired":"playing");
   if(dt<600000)assert x.get("playerFresh").equals(dt<45000);
   var other=new PlaybackCommandStore.Scope(id(1),"b".repeat(64),1,2,1);
   assert p.status(other,id(3),6+dt).get("status").equals("unknown");
   System.out.println("play dt="+dt+" "+x.get("status")+" fresh="+x.get("playerFresh")+" guards=OK");
  }
  for(int dt:new int[]{0,1,9999,10000}){
    var p=new PlaybackCommandStore();String r=p.register(a,PlaybackCommandStore.Media.online("Clip",Set.of(720),"{}"),0);
    p.offer(a,id(3),r,0,"",true,1);String sid=(String)p.claim(a,id(3),2).get("sessionId");p.begin(a,id(3),sid,3);
    p.report(a,sid,PLAYING,1,1000,720,1,"",4,null,1);
    p.control(a,id(4),sid,PAUSE,0,true,10);p.claimControl(a,id(4),10);
    p.report(a,sid,PAUSED,1,1000,720,1,"",10+dt,null,2);
    System.out.println("pause dt="+dt+" result="+p.controlResult(a,id(4),true,10+dt).get("status"));
  }
 }
 public static void main(String[] args)throws Exception{online();files();playback();}
}
