package dev.hck.homecinema;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.*;
import org.json.*;

/** Test-only gateway integration. Run with tools/protocol-test.sh's compiled
 * Android APK classpath and existing in-memory prefs fixture; it does not start
 * the production service or use an external TorrServer. */
public final class HubMetadataRecovery {
    static final String TV="a".repeat(32), KEY="b".repeat(64), CLIENT="c".repeat(32), HASH="d".repeat(40), MAGNET="magnet:?xt=urn:btih:"+HASH+"&tr=https%3A%2F%2Fone.fixture.invalid%2Fannounce&tr=udp%3A%2F%2Ftwo.fixture.invalid%3A80%2Fannounce";
    static final String SUCCESS=new JSONObject().put("hash",HASH).put("file_stats",new JSONArray().put(new JSONObject().put("id",3).put("path","fixture/video.mp4").put("length",128))).toString();
    interface Target extends AutoCloseable {Map<String,Object> metadata(boolean start)throws Exception;void invalidate(String reason);void refreshResults();void close();}
    interface Factory {Target open()throws Exception;}
    static void send(HttpExchange x,int status,String body)throws IOException {try{byte[] bytes=body.getBytes(StandardCharsets.UTF_8);x.getResponseHeaders().set("Content-Type","application/json");x.sendResponseHeaders(status,bytes.length);x.getResponseBody().write(bytes);}finally{x.close();}}
    /** Distinguish definitive server refusal (no add) from response lost after successful add. */
    enum ReadProof { NOT_FOUND_EMPTY, AUTH_DENIED, FORBIDDEN, RATE_LIMIT, SERVICE_DOWN, ROUTE_NOT_FOUND, TRANSPORT_LOST, TIMEOUT }
    static boolean scenario(Factory factory,boolean committedBeforeLoss,ReadProof proof)throws Exception {
        AtomicBoolean exists=new AtomicBoolean(),badRequest=new AtomicBoolean();AtomicInteger adds=new AtomicInteger(),reads=new AtomicInteger();List<String> wire=Collections.synchronizedList(new ArrayList<>());
        HttpServer fixture=HttpServer.create(new InetSocketAddress("127.0.0.1",18090),0);
        fixture.createContext("/torrents",x->{JSONObject request=new JSONObject(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));String action=request.optString("action");wire.add(action);
            if("add".equals(action)){
                int attempt=adds.incrementAndGet();if(!MAGNET.equals(request.optString("link"))||request.optBoolean("save_to_db"))badRequest.set(true);
                if(attempt==1){if(committedBeforeLoss){exists.set(true);x.close();}else send(x,503,"service not ready");return;}
                exists.set(true);send(x,200,SUCCESS);
            }else if("get".equals(action)){
                reads.incrementAndGet();if(!HASH.equals(request.optString("hash")))badRequest.set(true);
                if(exists.get()){send(x,200,SUCCESS);return;}
                switch(proof){
                    // Pinned MatriX.152 getTorrent uses status 404 without a body for a missing hash.
                    case NOT_FOUND_EMPTY: x.sendResponseHeaders(404,-1);x.close();break;
                    case AUTH_DENIED: send(x,401,"unauthorized");break;
                    case FORBIDDEN: send(x,403,"forbidden");break;
                    case RATE_LIMIT: x.getResponseHeaders().set("Retry-After","120");send(x,429,"busy");break;
                    case SERVICE_DOWN: send(x,503,"service not ready");break;
                    case ROUTE_NOT_FOUND: send(x,404,"404 page not found");break;
                    case TRANSPORT_LOST: x.close();break;
                    case TIMEOUT: pause(3300);x.close();break;
                }
            }
            else {badRequest.set(true);send(x,400,"bad fixture request");}});
        fixture.start();
        try(Target target=factory.open()){
            Map<String,Object> first=target.metadata(true);
            // Explicit refresh (start=false) must never add. If first add committed but ack was lost,
            // it should find the existing hash. If refused before commit, GET must remain not found.
            Map<String,Object> read=target.metadata(false);
            int addsBeforeRetry=adds.get();
            // Fresh user confirmation, same valid result; service is now available.
            Map<String,Object> retry=target.metadata(true);
            String firstStatus=String.valueOf(first.get("status")),readStatus=String.valueOf(read.get("status")),retryStatus=String.valueOf(retry.get("status"));
            boolean mayReadd=!committedBeforeLoss&&proof==ReadProof.NOT_FOUND_EMPTY;
            boolean shouldRecover=committedBeforeLoss||mayReadd;
            boolean ok="metadata_error".equals(firstStatus)&&addsBeforeRetry==1&&!badRequest.get()&&
                (committedBeforeLoss?"files_ready".equals(readStatus):!"files_ready".equals(readStatus))&&adds.get()==(mayReadd?2:1)&&
                (shouldRecover?"files_ready".equals(retryStatus)&&((List<?>)retry.get("files")).size()==1:!"files_ready".equals(retryStatus));
            System.out.printf("OBS hub-metadata|%s|proof=%s|first=%s|read=%s|retry=%s|adds=%d|gets=%d|wire=%s|%s%n",
                committedBeforeLoss?"lost-ack-after-commit":"explicit-503-before-commit",proof,firstStatus,readStatus,retryStatus,adds.get(),reads.get(),wire,ok?"PASS":"FAIL");
            return ok;
        }finally{fixture.stop(0);}
    }
    static Target realTarget()throws Exception{
        var p=Protocol.values;p.clear();p.put("config","{\"rev\":12,\"managedParser\":true}");p.put("tsPass","fixture-secret");p.put("key."+TV,KEY);p.put("deviceScope","{\"id\":\""+TV+"\"}");
        AtomicBoolean service=new AtomicBoolean(true);AtomicInteger epoch=new AtomicInteger(30);
        Hub.API api=new Hub.API("127.0.0.1",Protocol.memory(),"http://127.0.0.1:19000",()->true,service::get);
        api.diagnosticEpoch=epoch::get;api.presence.playbackCapability(TV,KEY,12,30,true,true);api.presence.record(TV,KEY,"127.0.0.1","40");api.presence.ack(TV,KEY,12,"ok");
        var scope=api.playbackScope(TV,KEY,true);if(scope==null)throw new AssertionError("fixture scope not live");
        var lease=api.torrentCandidates.begin(scope,CLIENT);var list=api.torrentCandidates.commit(lease,scope,List.of(new TorrentCandidates.Raw(MAGNET,"Synthetic fixture","Local",128,1)));
        String result=(String)list.get(0).get("id");
        return new Target(){public Map<String,Object> metadata(boolean start){return api.torrentMetadata(TV,KEY,lease.id,result,start);}
            public void invalidate(String reason){switch(reason){case "scope":epoch.incrementAndGet();break;case "auth":p.remove("key."+TV);break;case "service":service.set(false);break;default:throw new AssertionError(reason);}}
            public void refreshResults(){var projection=api.torrentCandidates.project(lease,scope,List.of(new TorrentCandidates.Raw(MAGNET,"Synthetic fixture","Local",128,9)),true);
                if(projection==null||projection.items.size()!=1||!result.equals(projection.items.get(0).get("id")))throw new AssertionError("fixture result ID changed");}
            public void close(){api.stop();p.clear();}};
    }
    static void pause(long millis)throws IOException{try{Thread.sleep(millis);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new InterruptedIOException("fixture interrupted");}}
    static void await(CountDownLatch latch)throws IOException{try{if(!latch.await(5,TimeUnit.SECONDS))throw new IOException("fixture timeout");}catch(InterruptedException e){Thread.currentThread().interrupt();throw new InterruptedIOException("fixture interrupted");}}
    static boolean invalidatedWhileReading(String reason)throws Exception{
        CountDownLatch arrived=new CountDownLatch(1),release=new CountDownLatch(1);AtomicInteger adds=new AtomicInteger(),reads=new AtomicInteger();
        HttpServer fixture=HttpServer.create(new InetSocketAddress("127.0.0.1",18090),0);
        fixture.createContext("/torrents",x->{JSONObject req=new JSONObject(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
            if("add".equals(req.optString("action"))){int n=adds.incrementAndGet();send(x,n==1?503:200,n==1?"refused":SUCCESS);}
            else{reads.incrementAndGet();arrived.countDown();await(release);x.sendResponseHeaders(404,-1);x.close();}});fixture.start();
        ExecutorService worker=Executors.newSingleThreadExecutor();
        try(Target t=realTarget()){
            if(!"metadata_error".equals(t.metadata(true).get("status")))throw new AssertionError("first ADD not refused");
            var request=worker.submit(()->t.metadata(true));await(arrived);t.invalidate(reason);release.countDown();Map<String,Object> answer=request.get(5,TimeUnit.SECONDS);
            boolean ok=adds.get()==1&&reads.get()==1&&!"files_ready".equals(answer.get("status"))&&!answer.containsKey("files");
            System.out.printf("OBS hub-metadata|invalidate-%s-during-missing-proof|status=%s|add=%d|get=%d|%s%n",reason,answer.get("status"),adds.get(),reads.get(),ok?"PASS":"FAIL");return ok;
        }finally{release.countDown();worker.shutdownNow();fixture.stop(0);}
    }
    static boolean concurrentStart(boolean recovery)throws Exception{
        CountDownLatch arrived=new CountDownLatch(1),release=new CountDownLatch(1);AtomicInteger adds=new AtomicInteger(),reads=new AtomicInteger();AtomicBoolean known=new AtomicBoolean(),bad=new AtomicBoolean();
        HttpServer fixture=HttpServer.create(new InetSocketAddress("127.0.0.1",18090),0);
        ExecutorService server=Executors.newCachedThreadPool();fixture.setExecutor(server);
        fixture.createContext("/torrents",x->{JSONObject req=new JSONObject(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
            if("add".equals(req.optString("action"))){int n=adds.incrementAndGet();if(!MAGNET.equals(req.optString("link"))||req.optBoolean("save_to_db"))bad.set(true);
                if(recovery&&n==1){send(x,503,"refused");return;}
                if(!recovery&&n==1){arrived.countDown();await(release);}
                known.set(true);send(x,200,SUCCESS);
            }else{int n=reads.incrementAndGet();if(recovery&&n==1){arrived.countDown();await(release);}
                if(known.get())send(x,200,SUCCESS);else{x.sendResponseHeaders(404,-1);x.close();}}});fixture.start();
        ExecutorService workers=Executors.newFixedThreadPool(2);
        try(Target t=realTarget()){
            if(recovery&&!"metadata_error".equals(t.metadata(true).get("status")))throw new AssertionError("first ADD not refused");
            var first=workers.submit(()->t.metadata(true));await(arrived);
            var duplicate=workers.submit(()->t.metadata(true));String concurrent;
            try{concurrent=String.valueOf(duplicate.get(1,TimeUnit.SECONDS).get("status"));}catch(TimeoutException e){concurrent="blocked";}
            release.countDown();Map<String,Object> selected=first.get(5,TimeUnit.SECONDS);duplicate.get(5,TimeUnit.SECONDS);
            boolean ok="busy".equals(concurrent)&&"files_ready".equals(selected.get("status"))&&adds.get()==(recovery?2:1)&&reads.get()==(recovery?1:0)&&!bad.get();
            System.out.printf("OBS hub-metadata|concurrent-explicit-%s|duplicate=%s|selected=%s|add=%d|get=%d|%s%n",recovery?"recovery":"initial",concurrent,selected.get("status"),adds.get(),reads.get(),ok?"PASS":"FAIL");return ok;
        }finally{release.countDown();workers.shutdownNow();fixture.stop(0);server.shutdownNow();}
    }
    static boolean projectionRecreated()throws Exception{
        AtomicInteger adds=new AtomicInteger(),reads=new AtomicInteger();AtomicBoolean known=new AtomicBoolean();
        HttpServer fixture=HttpServer.create(new InetSocketAddress("127.0.0.1",18090),0);
        fixture.createContext("/torrents",x->{JSONObject req=new JSONObject(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
            if("add".equals(req.optString("action"))){adds.incrementAndGet();known.set(true);send(x,200,SUCCESS);}
            else{reads.incrementAndGet();if(known.get())send(x,200,SUCCESS);else{x.sendResponseHeaders(404,-1);x.close();}}});fixture.start();
        try(Target t=realTarget()){
            if(!"files_ready".equals(t.metadata(true).get("status")))throw new AssertionError("first metadata not ready");
            t.refreshResults();Map<String,Object> read=t.metadata(false),again=t.metadata(true);
            boolean ok="files_ready".equals(read.get("status"))&&"files_ready".equals(again.get("status"))&&adds.get()==1&&reads.get()==2;
            System.out.printf("OBS hub-metadata|same exact projection re-created|read=%s|retry=%s|add=%d|get=%d|%s%n",read.get("status"),again.get("status"),adds.get(),reads.get(),ok?"PASS":"FAIL");return ok;
        }finally{fixture.stop(0);}
    }
    public static void main(String[] args)throws Exception{
        boolean ok=true;for(ReadProof proof:ReadProof.values())ok&=scenario(HubMetadataRecovery::realTarget,false,proof);
        ok&=scenario(HubMetadataRecovery::realTarget,true,ReadProof.NOT_FOUND_EMPTY);
        for(String reason:List.of("scope","auth","service"))ok&=invalidatedWhileReading(reason);
        ok&=concurrentStart(false);ok&=concurrentStart(true);ok&=projectionRecreated();
        if(!ok)throw new AssertionError("gateway add/recovery contract");
    }
}
