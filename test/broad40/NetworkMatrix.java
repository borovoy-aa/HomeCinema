package dev.hck.homecinema;
import java.util.*;
import org.json.*;
import java.util.concurrent.atomic.*;
public class NetworkMatrix {
 static String run(Audit525.Fixture f){
  try{var r=f.run("probe");
    return r.outcome(r.rows.length())+"|"+r.rows.length()+"|"+r.accounting.invalid+"|"+r.accounting.failed+"|"+r.accounting.skipped+"|"+r.report.retryAfter+"|"+r.report.serviceStatus;
  }catch(ParserSearch.GroupFailure g){return g.code()+"|-|-|-|-|"+g.report.retryAfter+"|";}
  catch(Exception e){return e.getClass().getSimpleName()+"|-|-|-|-|-|";}
 }
 public static void main(String[] args)throws Exception{
  System.out.println("stage|fault|outcome|count|invalid|fail|skip|retry|service|gets|search|hits|repeatSearch|repeatGets|repeatHits");
  for(int code:new int[]{429,503,401,403,404,500,502,504,200})for(String mode:List.of("indexerproxy","indexer","indexerstatus","search","after","download","proxy2")){
   try(var f=new Audit525.Fixture("none",-1)){
    f.fail=false;AtomicInteger requests=new AtomicInteger(),hits=new AtomicInteger();
    String path=mode.equals("after")?"indexerstatus":mode.equals("proxy2")?"indexerproxy":mode;
    String target=path.equals("download")?"/1/download":"/api/v1/"+path;
    f.h.createContext(target,x->{
      if(!target.equals(x.getRequestURI().getPath())){Retained40.send(x,200,"[]");return;}
      int call=requests.incrementAndGet();
      if((mode.equals("after")||mode.equals("proxy2"))&&call%2==1){Retained40.send(x,200,"[]");return;}
      hits.incrementAndGet();
      if(path.equals("search"))f.searches.incrementAndGet();
      if(path.equals("download"))f.downloads.incrementAndGet();
      if(code==429||code==503)x.getResponseHeaders().set("Retry-After","120");
      Retained40.send(x,code,"not-a-valid-response");
    });
    String first=run(f);int g=f.downloads.get(),s=f.searches.get(),n=hits.get();
    if(n==0) throw new AssertionError("target not reached: "+mode+" "+code);
    if(code==429||code==503){int total=requests.get();run(f);
        assert requests.get()==total:mode+" repeated read while paused";}
    System.out.println(mode+"|"+code+"|"+first+"|"+g+"|"+s+"|"+n+"|"+(f.searches.get()-s)+"|"+(f.downloads.get()-g)+"|"+(hits.get()-n));
   }
  }
 }
}
