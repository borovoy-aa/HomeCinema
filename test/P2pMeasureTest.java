package dev.hck.homecinema;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class P2pMeasureTest {
    private static String fixture(long stamp,long bytes,int peers){
        return "[{\"stat\":3,\"timestamp\":"+stamp+",\"torrent_size\":1000,\"bytes_read_useful_data\":"+bytes+
            ",\"active_peers\":"+peers+",\"connected_seeders\":1,\"title\":\"SECRET_TITLE\",\"hash\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\",\"torrs_hash\":\"SECRET_LINK\"}]";
    }
    private static Map<String,Object> run(P2pMeasure.Sample a,P2pMeasure.Sample b)throws Exception{
        AtomicInteger samples=new AtomicInteger(), clock=new AtomicInteger();
        return P2pMeasure.run(1,()->samples.getAndIncrement()==0?a:b,()->true,()->{},
            ()->clock.getAndIncrement()==0?1000000000L:4000000000L);
    }
    public static void main(String[] args)throws Exception{
        assert P2pMeasure.label(0)==0&&P2pMeasure.label(2)==2&&P2pMeasure.label(1.5)==-1&&P2pMeasure.label("1")==-1;
        P2pMeasure.Sample a=P2pMeasure.project(fixture(100,10,2)),b=P2pMeasure.project(fixture(100,800010,3));
        Map<String,Object> data=run(a,b);
        assert data.get("status").equals(P2pMeasure.COMPLETE)&&data.get("bytes").equals(800000L);
        assert data.get("elapsedMs").equals(3000L)&&data.get("peers").equals(3);
        assert !data.toString().contains("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")&&!data.toString().contains("SECRET")&&!data.toString().contains("timestamp")&&!data.toString().contains("hash");
        assert run(a,P2pMeasure.project(fixture(101,800010,3))).get("status").equals(P2pMeasure.CHANGED);
        assert run(a,P2pMeasure.project(fixture(100,1,3))).get("status").equals(P2pMeasure.CHANGED);
        assert run(a,a).get("bytes").equals(0L);
        // A different torrent with the same timestamp and size is not a match.
        assert run(a,P2pMeasure.project(fixture(100,800010,3).replace("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"))).get("status").equals(P2pMeasure.CHANGED);
        assert run(P2pMeasure.project(fixture(100,10,2).replace("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","bad")),b).get("status").equals(P2pMeasure.CHANGED);
        String waiting=fixture(100,0,0).replace("\"stat\":3","\"stat\":1").replace("\"torrent_size\":1000","\"torrent_size\":0");
        Map<String,Object> metadata=run(P2pMeasure.project(waiting),P2pMeasure.project(waiting));
        assert metadata.get("metadataState").equals(1)&&metadata.get("peers").equals(0)&&metadata.get("bytes").equals(0L);
        String buffering=fixture(100,800010,3).replace("\"stat\":3","\"stat\":2")
            .replace("\"title\":","\"file_stats\":[{\"path\":\"SECRET_FILE\"}],\"preloaded_bytes\":100,\"preload_size\":200,\"title\":");
        Map<String,Object> progress=run(P2pMeasure.project(waiting),P2pMeasure.project(buffering));
        assert progress.get("status").equals(P2pMeasure.COMPLETE)&&progress.get("metadataState").equals(2)&&progress.get("transferState").equals(2);
        assert progress.get("preloadedBytes").equals(100L)&&progress.get("preloadTarget").equals(200L)&&!progress.toString().contains("SECRET");
        assert run(P2pMeasure.project(fixture(100,10,0)),P2pMeasure.project(fixture(100,10,0))).get("peers").equals(0);
        assert run(a,a).get("metadataState").equals(0); // size is not metadata proof
        Map<String,Object> idle=run(P2pMeasure.project("[]"),a);
        assert idle.get("status").equals(P2pMeasure.NO_ACTIVE)&&idle.get("reason").equals("no_active");
        for(String cause:Arrays.asList("server_stopped","server_starting","wait_network","server_unhealthy","server_deferred","server_disabled")){
            Map<String,Object> unavailable=P2pMeasure.unavailable(0,cause);
            assert unavailable.get("reason").equals(cause)&&P2pMeasure.reasonCode(unavailable)>0;
            assert unavailable.get("status").equals(P2pMeasure.UNAVAILABLE)&&!unavailable.toString().contains("SECRET");
        }
        assert run(P2pMeasure.project("[{\"stat\":4},{\"stat\":5}]"),a).get("status").equals(P2pMeasure.NO_ACTIVE);
        assert run(P2pMeasure.project("[{\"stat\":3,\"timestamp\":100},{\"stat\":2,\"timestamp\":101}]"),a).get("status").equals(P2pMeasure.MULTIPLE);
        AtomicInteger reads=new AtomicInteger();
        assert P2pMeasure.run(0,()->{reads.incrementAndGet();return a;},()->false).get("status").equals(P2pMeasure.UNAVAILABLE)&&reads.get()==0;
        assert P2pMeasure.project("[{\"stat\":2,\"timestamp\":100}]").useful==0;
        for(String bad:new String[]{"[{}]","[{\"stat\":3,\"timestamp\":1,\"active_peers\":-1}]","[{\"stat\":3,\"timestamp\":1,\"bytes_read_useful_data\":\"SECRET\"}]"}){
            try{P2pMeasure.project(bad);throw new AssertionError();}catch(java.io.IOException expected){}
        }
        // Real loopback API: exact read-only action, no query or redirects.
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        final AtomicInteger call=new AtomicInteger(),responseCode=new AtomicInteger(200);
        final java.util.concurrent.atomic.AtomicBoolean malformed=new java.util.concurrent.atomic.AtomicBoolean();
        server.createContext("/torrents",exchange->{
            assert exchange.getRequestMethod().equals("POST");
            assert exchange.getRequestURI().getQuery()==null;
            assert exchange.getRequestHeaders().getFirst("Authorization").equals("Basic "+Base64.getEncoder().encodeToString("home:fixture-password".getBytes(StandardCharsets.UTF_8)));
            String body=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
            assert body.equals("{\"action\":\"list\"}");
            call.incrementAndGet();
            byte[] response=(malformed.get()?"SECRET-not-json":fixture(100,800010,3)).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(responseCode.get(),response.length);
            try(java.io.OutputStream out=exchange.getResponseBody()){out.write(response);}
        });
        server.start();
        URL endpoint=new URL("http","127.0.0.1",server.getAddress().getPort(),"/torrents");
        try{
            P2pMeasure.Sample actual=P2pMeasure.fetch(endpoint,"fixture-password");
            assert actual.useful==800010&&actual.peers==3&&call.get()==1;
            try{P2pMeasure.fetch(new URL(endpoint+"?secret=1"),"fixture-password");throw new AssertionError();}
            catch(java.io.IOException expected){}
            assert call.get()==1;
            responseCode.set(401);
            Map<String,Object> auth=P2pMeasure.run(0,()->P2pMeasure.fetch(endpoint,"fixture-password"),()->true);
            assert auth.get("status").equals(P2pMeasure.ERROR)&&auth.get("reason").equals("endpoint_auth");
            responseCode.set(503);
            assert P2pMeasure.run(0,()->P2pMeasure.fetch(endpoint,"fixture-password"),()->true).get("reason").equals("endpoint_http");
            responseCode.set(200);malformed.set(true);
            Map<String,Object> invalid=P2pMeasure.run(0,()->P2pMeasure.fetch(endpoint,"fixture-password"),()->true);
            assert invalid.get("reason").equals("invalid_response")&&!invalid.toString().contains("SECRET");
        }finally{server.stop(0);}
        assert P2pMeasure.run(0,()->P2pMeasure.fetch(endpoint,"fixture-password"),()->true).get("reason").equals("endpoint_unreachable");
        System.out.println("P2P read-only two-snapshot measurement: numeric projection, zero/changed/multiple states, exact local list POST, no raw content identifiers");
    }
}
