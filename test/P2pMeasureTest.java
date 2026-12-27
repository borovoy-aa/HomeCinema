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
        Map<String,Object> noGrowth=run(a,a);
        assert noGrowth.get("status").equals(P2pMeasure.COMPLETE)&&noGrowth.get("summary").toString().contains("за время замера");
        assert noGrowth.get("note").toString().contains("это не доказывает блокировку");
        Map<String,Object> noPeers=run(a,P2pMeasure.project(fixture(100,10,0)));
        assert noPeers.get("summary").toString().contains("В конце замера");
        assert noPeers.get("status").equals(P2pMeasure.COMPLETE)&&noPeers.get("bytes").equals(0L);
        // If a second task appears only after the first snapshot, no counter
        // delta can be assigned to the original task. No aggregate exported.
        String two=fixture(100,900010,2).replace("]",",{\"stat\":3,\"timestamp\":101,\"bytes_read_useful_data\":99999}]");
        Map<String,Object> ambiguous=run(a,P2pMeasure.project(two));
        assert ambiguous.get("status").equals(P2pMeasure.MULTIPLE)&&!ambiguous.containsKey("bytes")&&!ambiguous.containsKey("elapsedMs");
        AtomicInteger shortReads=new AtomicInteger(),shortClock=new AtomicInteger();
        Map<String,Object> shortWindow=P2pMeasure.run(0,()->shortReads.getAndIncrement()==0?a:b,()->true,()->{},
            ()->shortClock.getAndIncrement()==0?1000000000L:3000000000L);
        assert shortWindow.get("status").equals(P2pMeasure.CHANGED)&&!shortWindow.containsKey("bytes");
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
        String reached=buffering.replace("\"preloaded_bytes\":100","\"preloaded_bytes\":200");
        P2pMeasure.Sample buffered=P2pMeasure.project(reached);
        Map<String,Object> zeroBuffered=run(buffered,buffered);
        assert zeroBuffered.get("summary").toString().contains("Целевой объём предзагрузки набран")&&zeroBuffered.get("bytes").equals(0L);
        assert zeroBuffered.get("note").toString().contains("не подтверждает кэш всего файла");
        // Positive useful bytes are a factual observation even if metadata
        // projection remains pending; metadata is separately reported.
        String waitingGrowth=waiting.replace("\"bytes_read_useful_data\":0","\"bytes_read_useful_data\":50");
        Map<String,Object> growing=run(P2pMeasure.project(waiting),P2pMeasure.project(waitingGrowth));
        assert growing.get("metadataState").equals(1)&&growing.get("bytes").equals(50L)&&growing.get("summary").toString().contains("получены новые полезные P2P-данные");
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
        final java.util.concurrent.atomic.AtomicReference<String> responseBody=new java.util.concurrent.atomic.AtomicReference<>(fixture(100,800010,3));
        server.createContext("/torrents",exchange->{
            assert exchange.getRequestMethod().equals("POST");
            assert exchange.getRequestURI().getQuery()==null;
            assert exchange.getRequestHeaders().getFirst("Authorization").equals("Basic "+Base64.getEncoder().encodeToString("home:fixture-password".getBytes(StandardCharsets.UTF_8)));
            String body=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
            assert body.equals("{\"action\":\"list\"}");
            call.incrementAndGet();
            byte[] response=(malformed.get()?"SECRET-not-json":responseBody.get()).getBytes(StandardCharsets.UTF_8);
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
            // Exercise the new ambiguous-second-snapshot behavior through the
            // loopback POST/list entry point as well as an in-memory projection.
            responseBody.set(fixture(100,10,2));AtomicInteger localClock=new AtomicInteger();
            Map<String,Object> localAmbiguous=P2pMeasure.run(0,()->P2pMeasure.fetch(endpoint,"fixture-password"),()->true,
                ()->responseBody.set(two),()->localClock.getAndIncrement()==0?1000000000L:4000000000L);
            assert call.get()==3&&localAmbiguous.get("status").equals(P2pMeasure.MULTIPLE)&&!localAmbiguous.containsKey("bytes");
            responseBody.set(reached);localClock.set(0);
            Map<String,Object> localCached=P2pMeasure.run(0,()->P2pMeasure.fetch(endpoint,"fixture-password"),()->true,
                ()->{},()->localClock.getAndIncrement()==0?1000000000L:4000000000L);
            assert call.get()==5&&localCached.get("status").equals(P2pMeasure.COMPLETE)&&localCached.get("bytes").equals(0L);
            assert localCached.get("summary").toString().contains("Целевой объём предзагрузки набран")&&!localCached.toString().contains("SECRET");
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
