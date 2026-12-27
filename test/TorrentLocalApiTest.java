package dev.hck.homecinema;
import com.sun.net.httpserver.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.*;
public final class TorrentLocalApiTest {
    static final String HASH="a".repeat(40),MAGNET="magnet:?xt=urn:btih:"+HASH;
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        AtomicLong time=new AtomicLong(100);
        PlaybackCommandStore.Scope tv=new PlaybackCommandStore.Scope("b".repeat(32),"c".repeat(64),1,1,1);
        PlaybackCommandStore.Scope other=new PlaybackCommandStore.Scope("d".repeat(32),"e".repeat(64),1,1,1);
        TorrentCandidates registry=new TorrentCandidates(time::get);
        var first=registry.begin(tv);
        var second=registry.begin(tv,"f".repeat(32));
        check(!registry.clear(tv.tv,"0".repeat(32)));
        var raw=new TorrentCandidates.Raw(MAGNET,"Synthetic fixture","Local fixture",128,0);
        check(registry.commit(first,tv,List.of(raw))==null);
        var rows=registry.commit(second,tv,List.of(raw,raw,new TorrentCandidates.Raw(MAGNET+"&ws=https%3A%2F%2Fexample.test","Rejected","Local",1,1)));
        check(rows.size()==1&&!rows.toString().contains(HASH)&&!rows.toString().contains("magnet"));
        String id=(String)rows.get(0).get("id");
        var candidate=registry.selected(second.id,id,tv);check(candidate!=null);
        check(registry.selected(second.id,id,other)==null);
        check(TorrentCandidates.parseMagnet(MAGNET+"&tr=http%3A%2F%2F127.0.0.1%2Fann")==null);
        check(TorrentCandidates.parseMagnet(MAGNET+"&tr=https%3A%2F%2Ftracker.example.test%2Fann")!=null);
        check(registry.commit(second,tv,List.of(raw))==null);
        time.addAndGet(TorrentCandidates.TTL_MS);check(registry.selected(second.id,id,tv)==null);
        AtomicBoolean active=new AtomicBoolean(true),badRange=new AtomicBoolean(false),added=new AtomicBoolean(false);
        AtomicInteger posts=new AtomicInteger();
        byte[] payload=new byte[128];for(int i=0;i<payload.length;i++)payload[i]=(byte)i;
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/torrents",exchange->{
            try{
                check(exchange.getRequestHeaders().getFirst("Authorization").equals("Basic "+Base64.getEncoder().encodeToString("home:fixture".getBytes(StandardCharsets.UTF_8))));
                JSONObject body=new JSONObject(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                posts.incrementAndGet();String action=body.getString("action");
                JSONObject reply=new JSONObject().put("hash",HASH);
                if(action.equals("add")){check(!added.getAndSet(true)&&body.getString("link").equals(MAGNET)&&!body.getBoolean("save_to_db"));}
                else{check(action.equals("get")&&body.getString("hash").equals(HASH));
                    reply.put("file_stats",new JSONArray().put(new JSONObject().put("id",1).put("path","folder/subtitles.srt").put("length",20)).put(new JSONObject().put("id",3).put("path","folder/video.mp4").put("length",128))).put("active_peers",2).put("bytes_read_useful_data",64);
                }
                byte[] b=reply.toString().getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(200,b.length);exchange.getResponseBody().write(b);
            }catch(Exception e){throw new IOException(e);}finally{exchange.close();}
        });
        server.createContext("/stream/node01",exchange->{
            try{
                check(exchange.getRequestURI().getRawQuery().equals("link="+HASH+"&index=3&play"));
                check(exchange.getRequestHeaders().getFirst("Range").equals("bytes=16-31"));
                exchange.getResponseHeaders().set("Content-Range",badRange.get()?"bytes 0-15/128":"bytes 16-31/128");
                exchange.sendResponseHeaders(206,16);exchange.getResponseBody().write(payload,16,16);
            }finally{exchange.close();}
        });
        server.start();
        try{
            TorrentLocalApi api=new TorrentLocalApi("127.0.0.1",server.getAddress().getPort(),"fixture",active::get);
            check(posts.get()==0);
            check(api.add(candidate).status.equals("metadata_pending"));
            var snapshot=api.read(HASH);
            check(snapshot.status.equals("files_ready")&&snapshot.files.size()==1&&snapshot.files.get(0).index==3&&snapshot.peers==2&&snapshot.useful==64);
            check(!snapshot.view().toString().contains("folder")&&!snapshot.view().toString().contains(HASH));
            check(api.content(snapshot,1)==null);
            PlaybackContent content=api.content(snapshot,3);check(content!=null&&content.size()==128);
            MediaRange range=MediaRange.parse("bytes=16-31",128);
            try(InputStream input=content.open(range,()->true)){check(Arrays.equals(input.readAllBytes(),Arrays.copyOfRange(payload,16,32)));}
            badRange.set(true);try{content.open(range,()->true);throw new AssertionError();}catch(IOException expected){}
            active.set(false);check(!content.permitted());try{content.open(range,()->true);throw new AssertionError();}catch(IOException expected){}
            System.out.println("Torrent selection: stale/wrong TV refused, private magnet excluded, explicit add, metadata/file index, verified exact range, rejection/revoke PASS");
        }finally{server.stop(0);}
    }
}
