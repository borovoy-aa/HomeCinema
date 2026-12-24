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
        AtomicInteger mode=new AtomicInteger();
        Set<Integer> seen=ConcurrentHashMap.newKeySet();
        server.createContext("/api/v1/indexer",x->{
            if(mode.get()==3){respond(x,503,"{}");return;}
            respond(x,200,SOURCES);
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
                if(current==2){respond(x,502,"{}");return;}
                if(current==4){respond(x,200,"[]");return;}
                String data="[{\"protocol\":\"torrent\",\"magnetUrl\":\"magnet:?xt=urn:btih:fixture"+id+"\",\"title\":\"Synthetic "+id+"\"}]";
                respond(x,200,data);
            }catch(IOException e){/* Coordinator intentionally times out and closes slower connections. */}
            finally{x.close();}
        });
        server.start();
        try{
            String base="http://127.0.0.1:"+server.getAddress().getPort();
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
            catch(ParserSearch.ApiError expected){}
            mode.set(4);
            ParserSearch.Result empty=search(base,1000);
            assert !empty.partial()&&empty.rows.length()==0; // valid empty response != timeout
            System.out.println("Search isolation: partial results, bounded stall, typed API errors, no extra sources");
        }finally{server.stop(0);http.shutdownNow();}
    }
}
