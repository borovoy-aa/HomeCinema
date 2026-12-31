package dev.hck.homecinema;
import com.sun.net.httpserver.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.net.*;
import org.json.*;

public final class Audit525 {
    static final String A="a".repeat(40), M="magnet:?xt=urn:btih:"+A+"&tr=https%3A%2F%2Ftracker.example%2Fannounce";
    static JSONObject row(int id,String name) throws Exception {
        return new JSONObject().put("protocol","torrent").put("title",name).put("indexerId",id).put("infoHash",A);
    }
    static class Fixture implements AutoCloseable {
        final HttpServer h;
        final String base,mode;
        final int code;
        final AtomicInteger hits=new AtomicInteger(), searches=new AtomicInteger(), downloads=new AtomicInteger();
        volatile boolean fail=true;
        Fixture(String mode,int code)throws Exception{
            this.mode=mode; this.code=code;
            h=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            base="http://127.0.0.1:"+h.getAddress().getPort();
            h.createContext("/",x->{try{
                String path=x.getRequestURI().getPath();
                boolean two=mode.equals("mixed");
                int status=200;
                String body="[]";
                if(path.endsWith("/indexer")){
                    var a=new JSONArray();
                    for(int i=1;i<=(two?2:1);i++)a.put(new JSONObject().put("enable",true).put("protocol","torrent").put("name","Fixture"+i).put("id",i));
                    body=a.toString();
                }
                if(path.endsWith("/search")){
                    searches.incrementAndGet();
                    boolean second=x.getRequestURI().getQuery().endsWith("indexerIds=2");
                    JSONArray rows=new JSONArray();
                    if(second)rows.put(row(2,"Inline").put("magnetUrl",M));
                    else for(int i=0;i<6;i++)rows.put(row(1,"Choice"+i).put("downloadUrl",base+"/1/download?n="+i));
                    if(two&&!second&&fail)status=code;
                    body=rows.toString();
                }
                if(path.endsWith("/download")){
                    downloads.incrementAndGet();
                    status=302;
                    if(!fail||!mode.equals("download"))x.getResponseHeaders().set("Location",M);
                }
                if(fail&&path.endsWith("/"+mode))status=code;
                if(status==code){hits.incrementAndGet();x.getResponseHeaders().set("Retry-After","120");body="{}";}
                Retained40.send(x,status,body);
            }catch(Exception e){throw new java.io.IOException(e);}});
            h.start();
        }
        ParserSearch.Result run(String q)throws Exception{return ParserSearch.searchRetained(base,"fixture-secret",q,"search",Collections.emptyList(),3000,0);}
        String read(String q)throws Exception{
            try{
                var r=run(q);
                return r.outcome(r.rows.length())+"/"+r.report.retryAfter+"/"+r.rows.length();
            }catch(ParserSearch.GroupFailure g){return g.code()+"/"+g.report.retryAfter+"/0";}
            catch(ParserSearch.PauseUnknown p){return "pause_unknown/0/0";}
        }
        int waitLeft(){var w=SearchResults.WAITS.pending(base);return w==null?0:w.retry;}
        public void close(){h.stop(0);SearchResults.WAITS.clearForTest(base);SearchResults.ROUTE_WAITS.clearForTest(base);}
    }
    public static void main(String[] args)throws Exception{
        for(int code:new int[]{429,503}){
            for(String path:new String[]{"download","indexer","indexerstatus","search","mixed"}){
                try(var f=new Fixture(path,code)){
                    String initial=f.read("first");int errors=f.hits.get();int firstSearch=f.searches.get();
                    int hold=f.waitLeft();
                    String second=f.read("second");
                    System.out.println(path+"-"+code+" first="+initial+" held="+hold+" second="+second+" refused1="+errors+" refused2="+(f.hits.get()-errors)+" search2="+(f.searches.get()-firstSearch));
                }
            }
            try(var f=new Fixture("download",code)){
                f.fail=false;var before=f.run("before");
                assert before.rows.length()==4 && before.continuation.remaining()==2;
                f.fail=true;var blocked=f.run("another");
                int calls=f.downloads.get();
                var result=before.continuation.resume(f.base,"fixture-secret",()->true);
                System.out.println("otherQueue-"+code+" wait="+result.accounting.resolverRetry+" firstRows="+result.rows.length()+" remaining="+(result.continuation==null?0:result.continuation.remaining())+" newGET="+(f.downloads.get()-calls));
            }
        }
    }
}
