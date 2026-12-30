package dev.hck.homecinema;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import com.sun.net.httpserver.*;

// No external queries: exercise the exact configured-source API shape on loopback.
public final class SearchIsolationTest {
    static final String SOURCES="[{\"protocol\":\"torrent\",\"enable\":true,\"id\":1},{\"protocol\":\"torrent\",\"enable\":true,\"id\":2},{\"protocol\":\"torrent\",\"enable\":true,\"id\":3},{\"protocol\":\"torrent\",\"enable\":false,\"id\":4},{\"protocol\":\"usenet\",\"enable\":true,\"id\":5}]";
    static void respond(HttpExchange x,int status,String text)throws IOException{
        byte[] data=text.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type","application/json");
        x.sendResponseHeaders(status,data.length);
        try(OutputStream out=x.getResponseBody()){out.write(data);}
    }
    static ParserSearch.Result search(String base,int budget)throws Exception{
        return ParserSearch.search(base,"fixture-secret","Synthetic example","search",Collections.emptyList(),budget);
    }
    public static void main(String[] args)throws Exception{
        List<List<Integer>> groups=ParserSearch.groups(Arrays.asList(1,2,3,4,5,6,7));
        assert groups.size()==4;
        Set<Integer> combined=new HashSet<>();for(List<Integer> group:groups)for(int i:group)assert combined.add(i);
        assert combined.size()==7;
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        ExecutorService http=Executors.newFixedThreadPool(12);
        server.setExecutor(http);
        AtomicInteger mode=new AtomicInteger(),healthCalls=new AtomicInteger();
        Set<Integer> seen=ConcurrentHashMap.newKeySet();
        server.createContext("/api/v1/indexer",x->{
            if(mode.get()==3){respond(x,503,"{}");return;}
            if(mode.get()==11){respond(x,401,"{}");return;}
            if(mode.get()==12){respond(x,200,"{}");return;}
            respond(x,200,SOURCES);
        });
        server.createContext("/api/v1/indexerstatus",x->{
            int current=mode.get(),call=healthCalls.incrementAndGet();
            if(current==8){respond(x,503,"{}");return;}
            String blocked=current==5||(current==7||current==9)&&call>1?"[{\"indexerId\":1,\"disabledTill\":\"2030-01-01T00:00:00Z\"},{\"indexerId\":2,\"disabledTill\":\"2030-01-01T00:00:00Z\"},{\"indexerId\":3,\"disabledTill\":\"2030-01-01T00:00:00Z\"}]":
                current==6?"[{\"indexerId\":2,\"disabledTill\":\"2030-01-01T00:00:00Z\"}]":"[]";
            if(current==10)blocked="[{\"indexerId\":1,\"disabledTill\":\"2000-01-01T00:00:00Z\"},{\"indexerId\":2}]";
            respond(x,200,blocked);
        });
        server.createContext("/api/v1/search",x->{
            try{
                assert "fixture-secret".equals(x.getRequestHeaders().getFirst("X-Api-Key"));
                String query=x.getRequestURI().getRawQuery();
                assert !query.contains("fixture-secret");
                int id=-1;
                for(String field:query.split("&"))if(field.startsWith("indexerIds="))id=Integer.parseInt(field.substring(11));
                assert id>=1&&id<=3:query;
                seen.add(id);
                int current=mode.get();
                if(current==1||current==0&&id==3){
                    try{Thread.sleep(1300);}catch(InterruptedException e){Thread.currentThread().interrupt();}
                }
                if(current==2||current==7){respond(x,current==7?400:502,"{}");return;}
                if(current==4||current==9){respond(x,200,"[]");return;}
                if(current==13||current==15&&id==2){respond(x,403,"{}");return;}
                if(current==14||current==15&&id==3){respond(x,200,"{}");return;}
                String data="[{\"indexerId\":"+id+",\"protocol\":\"torrent\",\"magnetUrl\":\"magnet:?xt=urn:btih:fixture"+id+"\",\"title\":\"Synthetic "+id+"\"}]";
                respond(x,200,data);
            }catch(IOException e){/* Coordinator intentionally times out and closes slower connections. */}
            finally{x.close();}
        });
        server.start();
        try{
            String base="http://127.0.0.1:"+server.getAddress().getPort();
            // The very first status check after startup reads health, never
            // performs a search or mutates a source. Unknown != zero pauses.
            mode.set(5);ParserSearch.Sources paused=ParserSearch.localStatus(base,"fixture-secret");
            assert paused.enabled==3&&paused.paused==3&&seen.isEmpty();
            mode.set(6);assert ParserSearch.localStatus(base,"fixture-secret").paused==1&&seen.isEmpty();
            mode.set(8);assert ParserSearch.localStatus(base,"fixture-secret").paused==-1&&seen.isEmpty();
            mode.set(10);assert ParserSearch.localStatus(base,"fixture-secret").paused==0&&seen.isEmpty();
            mode.set(0);
            ParserSearch.Result partial=search(base,700);
            assert partial.partial()&&partial.responded==2&&partial.groups==3&&partial.timedOut==1:partial.status;
            assert partial.rows.length()==2;
            assert seen.equals(new HashSet<>(Arrays.asList(1,2,3))):seen;
            assert !partial.rows.toString().contains("fixture-secret");

            mode.set(1);
            try{search(base,450);throw new AssertionError("Missing upstream timeout");}
            catch(ParserSearch.SourcesTimeout expected){assert expected.groups==3&&expected.timedOut==3;}
            mode.set(2);
            try{search(base,1000);throw new AssertionError("Missing search API error");}
            catch(ParserSearch.SearchError expected){assert expected.groups==3;}
            mode.set(3);
            try{search(base,1000);throw new AssertionError("Missing source-list API error");}
            catch(ParserSearch.LocalServiceUnavailable expected){assert expected.code().equals("local_service_unavailable");}
            mode.set(4);
            ParserSearch.Result empty=search(base,1000);
            assert !empty.partial()&&empty.rows.length()==0; // valid empty response != timeout
            seen.clear();mode.set(5);
            try{search(base,1000);throw new AssertionError("Blocked sources must not be queried");}
            catch(ParserSearch.SourceBackoff expected){assert expected.enabled==3&&expected.blocked==3;}
            assert seen.isEmpty():seen;
            seen.clear();mode.set(6);
            ParserSearch.Result healthy=search(base,1000);
            assert healthy.rows.length()==2&&healthy.status.contains("приостановлено 1 из 3");
            assert seen.equals(new HashSet<>(Arrays.asList(1,3))):seen;
            seen.clear();mode.set(7);healthCalls.set(0);
            try{search(base,1000);throw new AssertionError("Backoff after real API error not classified");}
            catch(ParserSearch.SourceBackoff expected){assert expected.blocked==3;}
            assert seen.size()==3&&healthCalls.get()==2;
            seen.clear();mode.set(9);healthCalls.set(0);
            try{search(base,1000);throw new AssertionError("Empty response masked known backoff");}
            catch(ParserSearch.SourceBackoff expected){assert expected.blocked==3;}
            seen.clear();mode.set(8);
            try{search(base,1000);throw new AssertionError("unknown health must stop search");}
            catch(ParserSearch.LocalServiceUnavailable expected){assert seen.isEmpty()&&expected.report.retryAfter==0;}
            seen.clear();mode.set(10);
            assert search(base,1000).rows.length()==3&&seen.size()==3;
            seen.clear();mode.set(11);
            try{search(base,1000);throw new AssertionError("Missing local authorization error");}
            catch(ParserSearch.ApiAuthorization expected){assert seen.isEmpty();}
            mode.set(12);
            try{search(base,1000);throw new AssertionError("Missing malformed source list");}
            catch(ParserSearch.ApiMalformed expected){assert seen.isEmpty();}
            mode.set(13);
            try{search(base,1000);throw new AssertionError("Missing group authorization error");}
            catch(ParserSearch.ApiAuthorization expected){}
            mode.set(14);
            try{search(base,1000);throw new AssertionError("Missing malformed search response");}
            catch(ParserSearch.ApiMalformed expected){}
            mode.set(15);
            ParserSearch.Result typedPartial=search(base,1000);
            assert typedPartial.rows.length()==1&&typedPartial.partial()&&typedPartial.authFailures==1&&typedPartial.malformed==1;
            System.out.println("Search isolation: partial results, typed errors, source backoff before/after, unknown health, no extra sources");
        }finally{server.stop(0);http.shutdownNow();}
    }
}
