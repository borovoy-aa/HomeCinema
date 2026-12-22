package dev.hck.homecinema;
import android.app.*;
import android.content.*;
import android.os.*;
import fi.iki.elonen.NanoHTTPD;
import org.json.*;
import java.io.*;
import java.util.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.*;
import java.util.concurrent.*;
import static fi.iki.elonen.NanoHTTPD.Response.Status.*;

public class Hub extends Service {
    static final int PORT = 18761;
    static volatile String status="Выключен", ip="", pin="", torrStatus="Выключен";
    static volatile boolean ready;
    private static volatile java.lang.Process torrent;
    private NanoHTTPD http;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("hc",MODE_PRIVATE);}
    static String address(Context c) throws Exception {
        android.net.ConnectivityManager cm=c.getSystemService(android.net.ConnectivityManager.class);
        for(android.net.Network network:cm.getAllNetworks()){
            android.net.NetworkCapabilities cap=cm.getNetworkCapabilities(network);
            android.net.LinkProperties lp=cm.getLinkProperties(network);
            if(cap==null||lp==null||(!cap.hasTransport(1)&&!cap.hasTransport(3)))continue;
            for(android.net.LinkAddress addr:lp.getLinkAddresses()){
                InetAddress a=addr.getAddress();
                if(a instanceof Inet4Address && a.isSiteLocalAddress())return a.getHostAddress();
            }
        }
        throw new IOException("Wi-Fi");
    }
    static String read(InputStream is,int max) throws IOException{
        try(InputStream s=is;ByteArrayOutputStream o=new ByteArrayOutputStream()){
            byte[] buf=new byte[16384];int n;
            while((n=s.read(buf))!=-1){if(o.size()+n>max)throw new IOException();o.write(buf,0,n);}
            return o.toString("UTF-8");
        }
    }
    public IBinder onBind(Intent i){return null;}
    public int onStartCommand(Intent intent,int flags,int id){
        NotificationManager m=getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel("sync","Домашняя сеть",2));
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
        startForeground(29,new Notification.Builder(this,"sync").setSmallIcon(R.drawable.hc)
            .setContentTitle("HomeCinema").setContentText("Синхронизация настроек ТВ").setContentIntent(open).setOngoing(true).build());
        worker.execute(this::startHub);
        return START_NOT_STICKY;
    }
    private synchronized void startHub(){
        try{
            String local=address(this);
            if(http==null||!local.equals(ip)||!http.isAlive()){
                if(http!=null)http.stop();
                stopTorrent();
                ready=false;ip=local;
                Identity identity=Identity.load(this,"sync");
                pin=identity.pin();
                KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                km.init(identity.store,identity.password);
                SSLContext ctx=SSLContext.getInstance("TLS");
                ctx.init(km.getKeyManagers(),null,null);
                http=new API(local,prefs(this));
                http.makeSecure(ctx.getServerSocketFactory(),new String[]{"TLSv1.2"});
                http.start(10000,true);
                ready=true;
            }
            status="Работает";
            JSONObject config=new JSONObject(prefs(this).getString("config","{}"));
            if(config.optBoolean("embedded"))startTorrent();else stopTorrent();
        }catch(Exception e){
            status="Проверьте Wi-Fi и порт "+PORT;
            if(!ready)stopSelf();
        }
    }
    static boolean running(){return torrent!=null&&torrent.isAlive();}
    private void startTorrent(){
        if(running())return;
        try{
            File dir=new File(getFilesDir(),"ts");dir.mkdirs();
            String pass=prefs(this).getString("tsPass",null);
            if(pass==null){
                pass=Identity.token();
                if(!prefs(this).edit().putString("tsPass",pass).commit())throw new IOException();
            }
            try(FileOutputStream s=new FileOutputStream(new File(dir,"accs.db"))){
                s.write(new JSONObject().put("home",pass).toString().getBytes(StandardCharsets.UTF_8));
            }
            try(ServerSocket test=new ServerSocket(18090,1,InetAddress.getByName(ip))){}
            ProcessBuilder pb=new ProcessBuilder(getApplicationInfo().nativeLibraryDir+"/libtorrserver.so",
                "--ip",ip,"--port","18090","--path",dir.getAbsolutePath(),"--httpauth","--dontkill");
            pb.directory(dir);pb.environment().put("HOME",dir.getAbsolutePath());
            pb.environment().put("TMPDIR",getCacheDir().getAbsolutePath());
            pb.redirectErrorStream(true);pb.redirectOutput(new File("/dev/null"));
            torrent=pb.start();torrStatus="Процесс запущен";
        }catch(Exception e){torrStatus="Ошибка запуска или занят порт 18090";}
    }
    private void stopTorrent(){
        if(torrent!=null){torrent.destroy();torrent=null;}
        torrStatus="Выключен";
    }
    public synchronized void onDestroy(){
        worker.shutdownNow();ready=false;
        if(http!=null)http.stop();
        stopTorrent();status="Выключен";ip="";super.onDestroy();
    }
    static final class API extends NanoHTTPD{
        final SharedPreferences p;
        API(String host,SharedPreferences p){super(host,PORT);this.p=p;}
        Response json(String s){Response r=newFixedLengthResponse(OK,"application/json; charset=utf-8",s);r.addHeader("Cache-Control","no-store");return r;}
        Response deny(){return newFixedLengthResponse(FORBIDDEN,"text/plain","Forbidden");}
        synchronized Response enroll(String ticket,String id) throws Exception{
            if(!ticket.matches("[0-9a-f]{64}") || !id.equals(p.getString("ticket."+ticket,"")) ||
              p.getLong("expires."+ticket,0)<System.currentTimeMillis())return deny();
            String key=Identity.token();
            if(!p.edit().remove("ticket."+ticket).remove("expires."+ticket).putString("key."+id,key).commit())return deny();
            return json(new JSONObject().put("key",key).toString());
        }
        public Response serve(IHTTPSession req){
            try{
                if(req.getMethod()!=Method.GET)return deny();
                String id=req.getHeaders().getOrDefault("x-device","");
                if(!id.matches("[0-9a-f]{32}"))return deny();
                String key=req.getHeaders().getOrDefault("x-access","");
                if(req.getUri().equals("/enroll"))return enroll(key,id);
                if(key.length()!=64||!key.equals(p.getString("key."+id,"")))return deny();
                JSONObject profile=new JSONObject(p.getString("config","{}"));
                String apiKey=profile.optString("apiKey");profile.remove("apiKey");
                int rev=profile.optInt("rev",0);
                if(req.getUri().equals("/search"))return search(profile,apiKey,req);
                if(req.getUri().equals("/ack")){
                    int n=Integer.parseInt(req.getHeaders().get("x-rev"));
                    String result=req.getHeaders().get("x-result");
                    if(n==rev && Arrays.asList("ok","pending","error").contains(result))
                        p.edit().putString("ack."+id,n+":"+result).apply();
                    return json("{}");
                }
                if(!req.getUri().equals("/profile"))return deny();
                if(Integer.toString(rev).equals(req.getHeaders().get("x-rev")))return json("{}");
                if(profile.optBoolean("embedded")){
                    if(!running())return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","TorrServer");
                    profile.put("torr","http://"+ip+":18090").put("pass",p.getString("tsPass",""));
                }
                return json(profile.toString());
            }catch(Exception ex){return newFixedLengthResponse(BAD_REQUEST,"text/plain","Request unavailable");}
        }
        Response search(JSONObject profile,String key,IHTTPSession req)throws Exception{
            String base=profile.optString("parser"),q=req.getParms().get("query");
            if(base.isEmpty()||q==null||q.length()>256||q.isEmpty())return deny();
            String url=base+"/api/v1/search?query="+URLEncoder.encode(q,"UTF-8");
            String type=req.getParms().get("type");
            if("tvsearch".equals(type)||"search".equals(type))url+="&type="+type;
            for(String cat:req.getParameters().getOrDefault("categories",Collections.emptyList()))
                if(cat.matches("[0-9]{1,6}"))url+="&categories="+cat;
            HttpURLConnection con=(HttpURLConnection)new URL(url).openConnection(Proxy.NO_PROXY);
            con.setConnectTimeout(4000);con.setReadTimeout(18000);con.setInstanceFollowRedirects(false);
            if(!key.isEmpty())con.setRequestProperty("X-Api-Key",key);
            try{
                if(con.getResponseCode()!=200)return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","Parser unavailable");
                String body=read(con.getInputStream(),4*1024*1024);
                JSONArray src=new JSONArray(body), safe=new JSONArray();
                for(int i=0;i<src.length();i++){
                    JSONObject item=src.optJSONObject(i);
                    if(item==null || !"torrent".equals(item.optString("protocol")))continue;
                    String target=item.optString("magnetUrl","");
                    if(!target.startsWith("magnet:?"))target=item.optString("downloadUrl","");
                    if(!target.startsWith("magnet:?") && item.optString("infoHash").matches("(?i)[a-f0-9]{40}"))
                        target="magnet:?xt=urn:btih:"+item.optString("infoHash");
                    if(!target.startsWith("magnet:?") || target.toLowerCase(Locale.ROOT).contains("apikey="))continue;
                    JSONObject result=new JSONObject().put("downloadUrl",target);
                    for(String field:new String[]{"protocol","title","indexer","size","publishDate","seeders","leechers"})
                        if(item.has(field))result.put(field,item.get(field));
                    if(key.isEmpty()||!result.toString().toLowerCase(Locale.ROOT).contains(key.toLowerCase(Locale.ROOT)))safe.put(result);
                }
                return json(safe.toString());
            }finally{con.disconnect();}
        }
    }
}
