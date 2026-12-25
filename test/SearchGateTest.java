package dev.hck.homecinema;

import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import com.sun.net.httpserver.*;

public final class SearchGateTest {
    static void json(HttpExchange x,String text)throws IOException{
        byte[] bytes=text.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type","application/json");x.sendResponseHeaders(200,bytes.length);
        try(OutputStream out=x.getResponseBody()){out.write(bytes);}
    }
    static ParserSearch.Result search(String base)throws Exception{
        return ParserSearch.search(base,"fixture","Synthetic Test","search",Collections.emptyList());
    }
    public static void main(String[] args)throws Exception{
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        ExecutorService http=Executors.newFixedThreadPool(4),clients=Executors.newFixedThreadPool(2);
        server.setExecutor(http);
        CountDownLatch entered=new CountDownLatch(2),release=new CountDownLatch(1);
        AtomicInteger indexers=new AtomicInteger(),searches=new AtomicInteger();
        AtomicBoolean enabled=new AtomicBoolean(true);
        server.createContext("/api/v1/indexer",x->{
            indexers.incrementAndGet();entered.countDown();
            try{if(!release.await(4,TimeUnit.SECONDS))throw new IOException("fixture timeout");}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
            json(x,enabled.get()?"[{\"id\":1,\"protocol\":\"torrent\",\"enable\":true}]":"[]");
        });
        server.createContext("/api/v1/indexerstatus",x->json(x,"[]"));
        server.createContext("/api/v1/search",x->{searches.incrementAndGet();json(x,"[]");});
        server.start();String base="http://127.0.0.1:"+server.getAddress().getPort();
        try{
            Future<ParserSearch.Result> a=clients.submit(()->search(base));
            Future<ParserSearch.Result> b=clients.submit(()->search(base));
            assert entered.await(2,TimeUnit.SECONDS):"preflight did not start";
            try{search(base);throw new AssertionError("Third search not bounded");}catch(ParserSearch.Busy expected){}
            assert indexers.get()==2&&searches.get()==0:"busy request reached server";
            release.countDown();
            assert a.get(3,TimeUnit.SECONDS).rows.length()==0;
            assert b.get(3,TimeUnit.SECONDS).rows.length()==0;
            enabled.set(false);
            try{search(base);throw new AssertionError("missing sources");}
            catch(ParserSearch.NoSources expected){assert expected.sources.enabled==0;}
            assert searches.get()==2;
            enabled.set(true);
            assert search(base).rows.length()==0&&searches.get()==3;
            System.out.println("Search gate covers indexer preflight, overload and permit recovery");
        }finally{release.countDown();server.stop(0);clients.shutdownNow();http.shutdownNow();}
    }
}
