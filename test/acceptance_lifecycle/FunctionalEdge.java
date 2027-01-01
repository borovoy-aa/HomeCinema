package dev.hck.homecinema;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.json.*;

/** Supplemental, local-only checks of previously unexercised actual components.
 * No Android stubs, no external URLs accessed, no load benchmark. */
public final class FunctionalEdge {
    static final int[] STATUS={401,403,404,429,500,502,503,504};
    static final String HASH="a".repeat(40), MAGNET="magnet:?xt=urn:btih:"+HASH,
        ACCESS="a".repeat(64), CLIENT="f".repeat(32), PRIVATE_URL="https://fixture.invalid/movie.mp4?secret=fixture-private";
    static final PlaybackCommandStore.Scope TV=new PlaybackCommandStore.Scope("b".repeat(32),"c".repeat(64),1,1,1),
        NEW_NETWORK=new PlaybackCommandStore.Scope("b".repeat(32),"c".repeat(64),1,2,1);
    static void check(boolean ok,String context){if(!ok)throw new AssertionError(context);}
    static void await(CountDownLatch latch)throws IOException {try{if(!latch.await(5,TimeUnit.SECONDS))throw new IOException("fixture latch timeout");}catch(InterruptedException e){Thread.currentThread().interrupt();throw new InterruptedIOException("fixture interrupted");}}
    interface Attempt {void run()throws Exception;}
    static void refused(Attempt call,String name)throws Exception{try{call.run();throw new AssertionError(name+" accepted");}catch(IOException expected){check(!expected.toString().contains(ACCESS)&&!expected.toString().contains(PRIVATE_URL),name+" private diagnostic");}}
    static void response(HttpExchange exchange,int code,String body)throws IOException{
        try{byte[] bytes=body.getBytes(StandardCharsets.UTF_8);exchange.getResponseHeaders().set("Content-Type","application/json");
            if(code==429||code==503)exchange.getResponseHeaders().set("Retry-After","120");
            exchange.sendResponseHeaders(code,bytes.length);exchange.getResponseBody().write(bytes);
        }finally{exchange.close();}
    }
    static String movie(boolean rutube,String base){JSONObject item=new JSONObject().put("translate","Synthetic fixture");
        if(rutube)item.put("method","call").put("url",base+"/lite/rutubemovie/play?linkid="+"b".repeat(32));
        else item.put("method","play").put("url",PRIVATE_URL);
        return new JSONObject().put("type","movie").put("data",new JSONArray().put(item)).toString();}
    static final class Server implements AutoCloseable {
        final HttpServer h;final ExecutorService pool=Executors.newCachedThreadPool();final String base;
        Server()throws IOException{h=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);h.setExecutor(pool);base="http://127.0.0.1:"+h.getAddress().getPort();}
        public void close(){h.stop(0);pool.shutdownNow();}
    }
    static void onlineStatusMatrix()throws Exception{
        try(Server s=new Server()){
            AtomicInteger failCode=new AtomicInteger(200),vk=new AtomicInteger(),rt=new AtomicInteger(),wrong=new AtomicInteger();AtomicBoolean failVk=new AtomicBoolean();
            for(boolean isVk:new boolean[]{true,false})s.h.createContext(isVk?"/lite/vkmovie":"/lite/rutubemovie",x->{
                if(!ACCESS.equals(x.getRequestHeaders().getFirst("lcrqpasswd"))||x.getRequestURI().toString().contains(ACCESS))wrong.incrementAndGet();
                (isVk?vk:rt).incrementAndGet();int code=isVk==failVk.get()?failCode.get():200;
                response(x,code,code==200?movie(!isVk,s.base):ACCESS+" "+PRIVATE_URL);});s.h.start();
            for(boolean vkFails:new boolean[]{true,false})for(int code:STATUS){
                failVk.set(vkFails);failCode.set(code);vk.set(0);rt.set(0);
                OnlineCandidates store=new OnlineCandidates(()->100L);
                Map<String,Object> value=OnlineOwnerSearch.run(store,TV,CLIENT,"Synthetic fixture",2020,()->true,(p,q)->OnlineRelay.fetch(s.base,p,q,ACCESS));
                check("partial".equals(value.get("status")),"online HTTP "+code+" "+value);
                List<?> sources=(List<?>)value.get("sources"),items=(List<?>)value.get("items");
                Map<?,?> failing=(Map<?,?>)sources.get(vkFails?0:1),healthy=(Map<?,?>)sources.get(vkFails?1:0);
                check("unavailable".equals(failing.get("status"))&&"results".equals(healthy.get("status"))&&items.size()==1,"online healthy source lost "+code+" "+value);
                check(vk.get()==1&&rt.get()==1&&wrong.get()==0,"online HTTP count or secret "+code);
                check(!value.toString().contains(ACCESS)&&!value.toString().contains(PRIVATE_URL),"online descriptor disclosed "+code);
                String sid=(String)value.get("searchId"),item=(String)((Map<?,?>)items.get(0)).get("id");
                check(store.get(sid,item,TV)!=null&&store.get(sid,item,NEW_NETWORK)==null,"online candidate scope "+code);
                System.out.println("OBS online|"+(vkFails?"vk":"rutube")+"|"+code+"|partial|1 retained|1+1 GET|private-ok");
            }
        }
    }
    static void onlineChangedNetwork()throws Exception{
        try(Server s=new Server()){
            AtomicInteger vk=new AtomicInteger(),rt=new AtomicInteger(),epoch=new AtomicInteger(1);CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
            s.h.createContext("/lite/vkmovie",x->{if(vk.incrementAndGet()==1){entered.countDown();await(release);}response(x,200,movie(false,s.base));});
            s.h.createContext("/lite/rutubemovie",x->{rt.incrementAndGet();response(x,200,movie(true,s.base));});s.h.start();
            OnlineCandidates store=new OnlineCandidates(()->100L);ExecutorService worker=Executors.newSingleThreadExecutor();
            try{Future<Map<String,Object>> late=worker.submit(()->OnlineOwnerSearch.run(store,TV,CLIENT,"First",2020,()->epoch.get()==1,(p,q)->OnlineRelay.fetch(s.base,p,q,ACCESS)));
                await(entered);epoch.set(2);
                Map<String,Object> newer=OnlineOwnerSearch.run(store,NEW_NETWORK,"e".repeat(32),"Second",2020,()->epoch.get()==2,(p,q)->OnlineRelay.fetch(s.base,p,q,ACCESS));
                check("ready".equals(newer.get("status")),"new search blocked "+newer);
                release.countDown();Map<String,Object> old=late.get(5,TimeUnit.SECONDS);
                check("stale".equals(old.get("status"))&&!old.containsKey("items"),"late old result "+old);
                String id=(String)newer.get("searchId"),item=(String)((Map<?,?>)((List<?>)newer.get("items")).get(0)).get("id");
                check(store.get(id,item,NEW_NETWORK)!=null&&store.get(id,item,TV)==null&&vk.get()==2&&rt.get()==1,"old lease revoked new or extra request");
                System.out.println("OBS online|network epoch switched during real HTTP|old stale|new retained|2 VK+1 RUTUBE GET");
            }finally{release.countDown();worker.shutdownNow();}
        }
    }
    static void onlineSlotRelease()throws Exception{
        try(Server s=new Server()){
            CountDownLatch entered=new CountDownLatch(4),release=new CountDownLatch(1);AtomicInteger requests=new AtomicInteger();
            s.h.createContext("/online.js",x->{int i=requests.incrementAndGet();if(i<=4){entered.countDown();await(release);}response(x,i<=4?503:200,"{}");});s.h.start();
            ExecutorService workers=Executors.newFixedThreadPool(4);
            try{List<Future<?>> futures=new ArrayList<>();for(int i=0;i<4;i++)futures.add(workers.submit(()->{try{refused(()->OnlineRelay.fetch(s.base,"/online.js",null,ACCESS),"slot error");}catch(Exception e){throw new CompletionException(e);}}));
                await(entered);try{OnlineRelay.fetch(s.base,"/online.js",null,ACCESS);throw new AssertionError("fifth request not bounded");}catch(OnlineRelay.Busy expected){}
                check(requests.get()==4,"fifth request reached service");release.countDown();for(Future<?> f:futures)f.get(5,TimeUnit.SECONDS);
                check("{}".equals(OnlineRelay.fetch(s.base,"/online.js",null,ACCESS).getString("body"))&&requests.get()==5,"permits leaked on 503");
                System.out.println("OBS online|4 slots + fifth concurrent|busy before wire|4 failures release|next GET succeeds");
            }finally{release.countDown();workers.shutdownNow();}
        }
    }
    static void torrentMetadataAndRange()throws Exception{
        try(Server s=new Server()){
            AtomicInteger fault=new AtomicInteger(200),posts=new AtomicInteger(),streams=new AtomicInteger();AtomicBoolean live=new AtomicBoolean(true),bad=new AtomicBoolean();
            String payload=new JSONObject().put("hash",HASH).put("file_stats",new JSONArray().put(new JSONObject().put("id",3).put("path","private-dir/fixture.mp4").put("length",128))).toString();
            s.h.createContext("/torrents",x->{posts.incrementAndGet();JSONObject req=new JSONObject(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                if(!"POST".equals(x.getRequestMethod())||!("Basic "+Base64.getEncoder().encodeToString("home:fixture-secret".getBytes(StandardCharsets.UTF_8))).equals(x.getRequestHeaders().getFirst("Authorization")))bad.set(true);
                if("add".equals(req.optString("action"))&&(!MAGNET.equals(req.optString("link"))||req.optBoolean("save_to_db")))bad.set(true);
                if("get".equals(req.optString("action"))&&!HASH.equals(req.optString("hash")))bad.set(true);
                response(x,fault.get(),fault.get()==200?payload:"fixture-secret");});
            s.h.createContext("/stream/node01",x->{streams.incrementAndGet();int status=fault.get();if(status!=200){response(x,status,"fixture-secret");return;}
                check("bytes=16-31".equals(x.getRequestHeaders().getFirst("Range")),"range header");byte[] data=new byte[16];Arrays.fill(data,(byte)23);
                try{x.getResponseHeaders().set("Content-Range","bytes 16-31/128");x.sendResponseHeaders(206,16);x.getResponseBody().write(data);}finally{x.close();}});s.h.start();
            TorrentLocalApi api=new TorrentLocalApi("127.0.0.1",s.h.getAddress().getPort(),"fixture-secret",live::get);
            TorrentCandidates candidates=new TorrentCandidates(()->100L);var lease=candidates.begin(TV,CLIENT);
            var rows=candidates.commit(lease,TV,List.of(new TorrentCandidates.Raw(MAGNET,"Synthetic fixture","Local",128,1)));var chosen=candidates.selected(lease.id,(String)rows.get(0).get("id"),TV);
            check(chosen!=null,"fixture candidate");
            var initial=api.read(HASH);PlaybackContent content=api.content(initial,3);MediaRange range=MediaRange.parse("bytes=16-31",128);
            check(content!=null&&"files_ready".equals(initial.status),"fixture prepared");
            for(int code:STATUS){fault.set(code);posts.set(0);streams.set(0);
                refused(()->api.add(chosen),"torr add "+code);refused(()->api.read(HASH),"torr read "+code);refused(()->content.open(range,()->true),"range "+code);
                check(posts.get()==2&&streams.get()==1&&!bad.get(),"unexpected implicit HTTP request "+code);
                fault.set(200);var recovered=api.read(HASH);check("files_ready".equals(recovered.status)&&!recovered.view().toString().contains("private-dir"),"metadata did not recover "+code);
                try(InputStream input=content.open(range,()->true)){byte[] sample=input.readAllBytes();check(sample.length==16&&sample[0]==23,"wrong bytes "+code);}
                System.out.println("OBS torrent|"+code+"|ADD+GET+range refused|2 POST+1 GET|explicit metadata/range recovery");
            }
            live.set(false);int prev=posts.get(),reads=streams.get();refused(()->api.read(HASH),"revoked metadata");refused(()->content.open(range,()->true),"revoked range");
            check(posts.get()==prev&&streams.get()==reads,"revoked request reached wire");
        }
    }
    static byte[] png(int size){byte[] data=new byte[size];byte[] prefix={(byte)137,80,78,71,13,10,26,10};System.arraycopy(prefix,0,data,0,8);return data;}
    static String sum(byte[] data)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
    static DropQueuePlan.Entry entry(String name,byte[] data){return new DropQueuePlan.Entry(name,"image/png",data.length);}
    static String id(Map<String,Object> value){check(value!=null,"queue missing");return (String)value.get("id");}
    static void dropDiskAndRecovery()throws Exception{
        Path dir=Files.createTempDirectory("node01-edge-inbox");
        try{AtomicLong free=new AtomicLong(DropQueuePlan.RESERVE+4*1024*1024),clock=new AtomicLong(100);byte[] first=png(128),second=png(2*1024*1024);
            DropQueueInbox inbox=new DropQueueInbox(dir.toFile(),clock::get,free::get);String q=id(inbox.request("owner",List.of(entry("durable.png",first),entry("later.png",second)),()->true));
            check(inbox.approve(q,true),"queue approval");var g=inbox.prepare("owner",q,0,"durable.png","image/png",first.length,sum(first));check(g!=null,"first grant");
            check(inbox.receive("owner",q,g.token,first.length,new ByteArrayInputStream(first),()->{},()->true)==DropQueueWriter.Result.OK,"first receive");
            var next=inbox.prepare("owner",q,1,"later.png","image/png",second.length,sum(second));check(next!=null,"second grant");
            InputStream starving=new ByteArrayInputStream(second){@Override public synchronized int read(byte[] b,int o,int l){int n=super.read(b,o,l);if(pos>=1024*1024)free.set(DropQueuePlan.RESERVE-1);return n;}};
            check(inbox.receive("owner",q,next.token,second.length,starving,()->{},()->true)==DropQueueWriter.Result.NO_SPACE,"disk reserve failure not recognized");
            check(!inbox.transferActive()&&Arrays.equals(first,Files.readAllBytes(dir.resolve("durable.png")))&&!Files.exists(dir.resolve("later.png")),"partial or prior receipt lost");
            try(var files=Files.list(dir)){check(files.count()==1,"partial file retained");}
            check(!inbox.retry("owner",q,1),"retry while no space");free.set(DropQueuePlan.RESERVE+4*1024*1024);
            check(inbox.retry("owner",q,1),"retry after free space");var retry=inbox.prepare("owner",q,1,"later.png","image/png",second.length,sum(second));check(retry!=null&&!retry.token.equals(next.token),"old grant resurrected");
            check(inbox.receive("owner",q,next.token,second.length,new ByteArrayInputStream(second),()->{},()->true)==DropQueueWriter.Result.CANCELLED,"replayed old grant");
            // Process recreation cannot reuse volatile manifest; startup removes private orphan only.
            Files.write(dir.resolve(".queue-crashed.part"),new byte[16]);DropQueueInbox reopened=new DropQueueInbox(dir.toFile(),clock::get,free::get);
            check(reopened.browserInfo("owner",q)==null&&!Files.exists(dir.resolve(".queue-crashed.part"))&&Arrays.equals(first,Files.readAllBytes(dir.resolve("durable.png"))),"orphan/recovery incorrect");
            check(((List<?>)reopened.phoneInfo().get("receipts")).size()==1,"durable receipt lost");
            System.out.println("OBS queue|space falls mid-write|NO_SPACE|prior SHA intact|no part|retry gated|old grant denied|orphan cleanup/reopen");
        }finally{try(var files=Files.list(dir)){for(Path p:files.toList())Files.deleteIfExists(p);}Files.delete(dir);}
    }
    static void githubReportRefusals()throws Exception{
        // Real projection and upload control flow, transport injected to avoid external communication.
        String marker="DO_NOT_SEND_fixture_private", token="github_pat_"+"Z".repeat(60);
        StringBuilder raw=new StringBuilder("private path "+marker+"\n[PHONE]\n");
        for(int i=1;i<=4000;i++)raw.append("1700000000000\t").append(i).append("\tphone.search_result\t4\t-1\t4000\n");
        raw.append("1700000000000\t4001\tphone.search\t1\t").append(marker).append("\t0\n");
        GithubReport projection=GithubReport.project(raw.toString().getBytes(StandardCharsets.UTF_8),"0.2.0-alpha.33+40");
        check(projection.omitted==1&&projection.chunks("12345678-1234-1234-1234-123456789012").size()>=3,"report fixture shape");
        for(int code:STATUS){AtomicInteger posts=new AtomicInteger(),preflight=new AtomicInteger();
            GithubReportClient client=new GithubReportClient((path,key,data)->{
                check(token.equals(key),"fixture token mismatch");
                if(path.isEmpty()){preflight.incrementAndGet();return new JSONObject().put("full_name",GithubReport.REPO).put("private",false).put("visibility","public");}
                if(path.equals("/issues/1")){preflight.incrementAndGet();return new JSONObject().put("number",1).put("html_url",GithubReport.ISSUE).put("locked",false).put("state","open");}
                check(path.equals("/issues/1/comments")&&!data.contains(marker)&&!data.contains(token)&&!data.contains("1700000000000"),"public log private data");
                if(posts.incrementAndGet()==2)throw new GithubReportClient.Failure(code);
                return new JSONObject().put("html_url",GithubReport.ISSUE+"#issuecomment-1");
            });
            Map<String,Object> output=client.upload(token,projection);
            check(preflight.get()==2&&posts.get()==2&&("http_"+code).equals(output.get("status"))&&Integer.valueOf(1).equals(output.get("sent"))&&!output.toString().contains(token),"report error incorrect "+code+" "+output);
            System.out.println("OBS public-report|"+code+"|first chunk accepted then HTTP failure|stop after 2 attempts|sent=1|privacy-ok");
        }
    }
    static void typedMissingOnly()throws Exception{
        try(Server s=new Server()){
            AtomicInteger mode=new AtomicInteger(0),calls=new AtomicInteger();AtomicBoolean live=new AtomicBoolean(true);
            s.h.createContext("/torrents",x->{calls.incrementAndGet();JSONObject req=new JSONObject(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                check(HASH.equals(req.optString("hash"))||MAGNET.equals(req.optString("link")),"exact synthetic hash/magnet");
                if(mode.get()==1){response(x,404,"404 router page");return;}
                if(mode.get()==2)live.set(false);
                x.sendResponseHeaders(404,-1);x.close();});s.h.start();
            TorrentLocalApi api=new TorrentLocalApi("127.0.0.1",s.h.getAddress().getPort(),"fixture-secret",live::get);
            var c=new TorrentCandidates(()->100L);var lease=c.begin(TV,CLIENT);var rows=c.commit(lease,TV,List.of(new TorrentCandidates.Raw(MAGNET,"Synthetic","Local",128,1)));var chosen=c.selected(lease.id,(String)rows.get(0).get("id"),TV);
            try{api.read(HASH);throw new AssertionError("missing should fail");}catch(IOException e){check(e.getClass().getSimpleName().equals("MissingTorrent"),"trusted empty 404 was not classified");}
            try{api.add(chosen);throw new AssertionError("ADD 404 should fail");}catch(IOException e){check(!e.getClass().getSimpleName().equals("MissingTorrent"),"ADD 404 misclassified");}
            mode.set(1);try{api.read(HASH);throw new AssertionError("route 404 should fail");}catch(IOException e){check(!e.getClass().getSimpleName().equals("MissingTorrent"),"nonempty route error misclassified");}
            mode.set(2);try{api.read(HASH);throw new AssertionError("revoked read should fail");}catch(IOException e){check(!e.getClass().getSimpleName().equals("MissingTorrent"),"revoked reply misclassified");}
            check(calls.get()==4,"hidden request");System.out.println("OBS torrent|typed missing|exact read empty 404 only|ADD/nonempty/revoked refused|4 POST");
        }
    }
    public static void main(String[] args)throws Exception{onlineStatusMatrix();onlineChangedNetwork();onlineSlotRelease();torrentMetadataAndRange();typedMissingOnly();dropDiskAndRecovery();githubReportRefusals();System.out.println("PASS supplemental functional edge fixtures");}
}
