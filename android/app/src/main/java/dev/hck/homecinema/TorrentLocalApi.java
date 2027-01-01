package dev.hck.homecinema;

import dev.hck.diag.ReadBudget;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Fixed owned TorrServer endpoint. Called after explicit selection. Metadata
 * requests never persist/drop/remove torrents. A file is streamed only through
 * an exact local hash/index and the existing authenticated PlaybackContent. */
final class TorrentLocalApi {
    private final String host,authorization;
    private final int port;
    private final BooleanSupplier permitted;
    TorrentLocalApi(String host,int port,String password,BooleanSupplier allowed){
        if(host==null||!host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")||port<1||port>65535||password==null||password.isEmpty()||password.length()>256||allowed==null)
            throw new IllegalArgumentException("endpoint");
        for(String octet:host.split("\\."))if(Integer.parseInt(octet)>255)throw new IllegalArgumentException("endpoint");
        this.host=host;this.port=port;permitted=allowed;
        authorization="Basic "+Base64.getEncoder().encodeToString(("home:"+password).getBytes(StandardCharsets.UTF_8));
    }
    private boolean allowed(){try{return permitted.getAsBoolean();}catch(RuntimeException e){return false;}}
    private HttpURLConnection connect(String path,int timeout)throws IOException{
        if(!allowed())throw new IOException("local server changed");
        HttpURLConnection c=(HttpURLConnection)new URL("http",host,port,path).openConnection(Proxy.NO_PROXY);
        c.setConnectTimeout(1500);c.setReadTimeout(timeout);c.setInstanceFollowRedirects(false);c.setUseCaches(false);
        c.setRequestProperty("Authorization",authorization);c.setRequestProperty("Accept-Encoding","identity");
        return c;
    }
    static final class FileChoice{
        final int index;final long bytes;final String title,mime;
        FileChoice(int index,long bytes,String title,String mime){this.index=index;this.bytes=bytes;this.title=title;this.mime=mime;}
        Map<String,Object> view(){Map<String,Object> m=new LinkedHashMap<>();m.put("index",index);m.put("bytes",bytes);m.put("title",title);m.put("type",mime);return m;}
    }
    static final class Snapshot{
        final String hash,status;final List<FileChoice> files;final long peers,useful;final int total;
        Snapshot(String hash,String status,List<FileChoice> files,long peers,long useful){this(hash,status,files,peers,useful,files.size());}
        Snapshot(String hash,String status,List<FileChoice> files,long peers,long useful,int total){this.total=total;this.hash=hash;this.status=status;this.files=Collections.unmodifiableList(files);this.peers=peers;this.useful=useful;}
        Map<String,Object> view(){Map<String,Object> m=new HashMap<>();m.put("status",status);List<Map<String,Object>> v=new ArrayList<>();for(FileChoice f:files)v.add(f.view());m.put("files",v);m.put("eligibleFiles",total);m.put("truncated",total>v.size());if(peers>=0)m.put("peers",peers);if(useful>=0)m.put("usefulBytes",useful);return m;}
        FileChoice choice(int index){for(FileChoice f:files)if(f.index==index)return f;return null;}
    }
    private static boolean hash(String v){return v!=null&&v.matches("[0-9a-f]{40}");}
    /** MatriX.152 reports an absent exact hash with an empty 404 from /torrents get.
     * Never infer absence from an ambiguous ADD/transport/authorization failure. */
    static final class MissingTorrent extends IOException{
        private static final long serialVersionUID=1L;
        MissingTorrent(){super("torrent not present");}
    }
    Snapshot add(TorrentCandidates.Candidate c)throws Exception{return add(c,()->true);}
    Snapshot add(TorrentCandidates.Candidate c,BooleanSupplier current)throws Exception{
        if(c==null||!hash(c.hash))throw new IOException("invalid selected result");
        return post(new JSONObject().put("action","add").put("link",c.magnet).put("save_to_db",false),c.hash,current);
    }
    Snapshot read(String hash)throws Exception{
        if(!hash(hash))throw new IOException("invalid selected result");
        return post(new JSONObject().put("action","get").put("hash",hash),hash,()->true);
    }
    private boolean current(BooleanSupplier guard){
        try{return !Thread.currentThread().isInterrupted()&&allowed()&&guard!=null&&guard.getAsBoolean();}
        catch(RuntimeException denied){return false;}
    }
    private static boolean emptyError(HttpURLConnection c)throws IOException{
        long length=c.getContentLengthLong();
        if(length>0)return false;
        InputStream error=c.getErrorStream();
        // Missing stream without a declared zero length is ambiguous. With a
        // stream read only one byte, never echo a router error or credentials.
        if(error==null)return length==0;
        try(InputStream in=error){return in.read()==-1;}
    }
    private Snapshot post(JSONObject data,String expected,BooleanSupplier guard)throws Exception{
        if(!current(guard))throw new IOException("local server changed");
        HttpURLConnection c=connect("/torrents",3000);
        try{
            c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");
            byte[] payload=data.toString().getBytes(StandardCharsets.UTF_8);c.setFixedLengthStreamingMode(payload.length);
            if(!current(guard))throw new IOException("local server changed");
            try(OutputStream out=c.getOutputStream()){
                if(!current(guard))throw new IOException("local server changed");
                out.write(payload);
            }
            int code=c.getResponseCode();
            if(!current(guard))throw new IOException("torrent unavailable");
            if(code==404&&"get".equals(data.optString("action"))&&expected.equals(data.optString("hash"))&&
                emptyError(c)&&current(guard))throw new MissingTorrent();
            if(code!=200)throw new IOException("torrent unavailable");
            JSONObject response=new JSONObject(ReadBudget.text(c.getInputStream(),512*1024,ReadBudget.deadline(3500)));
            if(!current(guard))throw new IOException("torrent unavailable");
            return project(response,expected);
        }finally{c.disconnect();}
    }
    static Snapshot project(JSONObject r,String expected)throws Exception{
        if(!hash(expected)||!expected.equalsIgnoreCase(r.optString("hash","")))throw new IOException("wrong torrent");
        long peers=number(r,"active_peers"),useful=number(r,"bytes_read_useful_data");
        JSONArray array=r.optJSONArray("file_stats");List<FileChoice> files=new ArrayList<>();
        if(array==null||array.length()==0)return new Snapshot(expected,"metadata_pending",files,peers,useful);
        if(array.length()>512)throw new IOException("too many files");
        int total=0;Set<Integer> seen=new HashSet<>();Map<String,Integer> names=new HashMap<>();
        for(int i=0;i<array.length();i++){
            JSONObject f=array.optJSONObject(i);if(f==null)throw new IOException("invalid file");
            long id=number(f,"id"),size=number(f,"length");
            if(id<=0||id>100000||!seen.add((int)id)||size<0)throw new IOException("invalid file");
            if(size==0)continue;
            String path=f.optString("path","").replace('\\','/');String title=TorrentCandidates.safeLabel(path.substring(path.lastIndexOf('/')+1),256);
            if(title==null)continue;String mime=mime(title);if(mime!=null){total++;names.merge(title,1,Integer::sum);
                if(files.size()<128)files.add(new FileChoice((int)id,size,title,mime));}
        }
        for(int i=0;i<files.size();i++){FileChoice f=files.get(i);if(names.get(f.title)>1)
            files.set(i,new FileChoice(f.index,f.bytes,distinctTitle(f.title,f.index),f.mime));}
        return new Snapshot(expected,files.isEmpty()?"no_video":"files_ready",files,peers,useful,total);
    }
    // PlaybackCommandStore and the TV both cap the UTF-16 label at 256 units.
    // Keep the file id and extension intact. Never forward directory names.
    private static String distinctTitle(String title,int index){
        String suffix=" · № "+index;
        if(title.length()+suffix.length()<=256)return title+suffix;
        String tail=title.substring(title.lastIndexOf('.'))+suffix;
        int end=256-tail.length();
        if(Character.isHighSurrogate(title.charAt(end-1)))end--;
        return title.substring(0,end)+tail;
    }
    private static long number(JSONObject obj,String key){Object v=obj.opt(key);if(!(v instanceof Number))return -1;Number n=(Number)v;long l=n.longValue();return l>=0&&n.doubleValue()==l?l:-1;}
    private static String mime(String title){String n=title.toLowerCase(Locale.ROOT);if(n.endsWith(".mp4")||n.endsWith(".m4v"))return "video/mp4";if(n.endsWith(".mkv"))return "video/x-matroska";if(n.endsWith(".webm"))return "video/webm";if(n.endsWith(".mov"))return "video/quicktime";if(n.endsWith(".ts"))return "video/mp2t";return null;}
    /** Use only freshly verified snapshot/file choice. No title/path in URL. */
    PlaybackContent content(Snapshot snapshot,int index){
        if(snapshot==null||!hash(snapshot.hash)||!allowed())return null;
        FileChoice file=snapshot.choice(index);if(file==null)return null;
        return new PlaybackContent(){
            public long size(){return file.bytes;}
            public String mime(){return file.mime;}
            public boolean permitted(){return allowed();}
            public InputStream open(MediaRange range,BooleanSupplier session)throws IOException{
                if(range==null||!range.partial||range.total!=file.bytes||range.length>512*1024||!allowed()||!session.getAsBoolean())throw new IOException("range refused");
                HttpURLConnection c=connect("/stream/node01?link="+snapshot.hash+"&index="+file.index+"&play",4500);
                try{
                    c.setRequestProperty("Range","bytes="+range.start+"-"+(range.start+range.length-1));
                    if(c.getResponseCode()!=206||!range.contentRange().equals(c.getHeaderField("Content-Range"))||
                        c.getContentLengthLong()!=range.length||!allowed()||!session.getAsBoolean())throw new IOException("invalid range");
                    String enc=c.getHeaderField("Content-Encoding");if(enc!=null&&!"identity".equalsIgnoreCase(enc))throw new IOException("invalid encoding");
                    InputStream raw=c.getInputStream();
                    return range.guard(new FilterInputStream(raw){@Override public void close()throws IOException{try{super.close();}finally{c.disconnect();}}},()->allowed()&&session.getAsBoolean());
                }catch(IOException|RuntimeException e){c.disconnect();throw e;}
            }
        };
    }
}
