package dev.hck.tv;
import android.content.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.security.cert.X509Certificate;
import javax.net.ssl.*;
import java.util.concurrent.*;
import dev.hck.diag.ReadBudget;
import dev.hck.diag.LanProbe;

final class Link {
    static final class NoSources extends IOException {}
    static final class Busy extends IOException {}
    final SharedPreferences p;
    private final Context ctx;
    Link(Context c){ctx=c.getApplicationContext();p=c.getSharedPreferences("hc",0);}
    static String fingerprint(X509Certificate cert)throws Exception{return PinnedTls.fingerprint(cert);}
    private static String get(JSONObject cfg,String path,int rev,String status) throws Exception{return request(cfg,path,rev,status,null);}
    private static String request(JSONObject cfg,String path,int rev,String status,String body) throws Exception{
        return new String(requestBytes(cfg,path,rev,status,body,6291456),java.nio.charset.StandardCharsets.UTF_8);
    }
    private static HttpsURLConnection connect(JSONObject cfg,String path,int rev,String status,int timeout)throws Exception{
        String host=cfg.getString("host"),pin=cfg.getString("pin");
        HttpsURLConnection con=(HttpsURLConnection)new URL("https://"+host+":18761"+path).openConnection(Proxy.NO_PROXY);
        con.setSSLSocketFactory(PinnedTls.factory(pin));
        con.setHostnameVerifier((name,session)->{
            try{return host.equals(name)&&pin.equals(fingerprint((X509Certificate)session.getPeerCertificates()[0]));}
            catch(Exception e){return false;}
        });
        con.setInstanceFollowRedirects(false);con.setConnectTimeout(2300);
        con.setReadTimeout(timeout);
        con.setRequestProperty("Connection","close");
        con.setRequestProperty("X-Device",cfg.getString("id"));
        con.setRequestProperty("X-Access",cfg.has("ticket")?cfg.getString("ticket"):cfg.getString("key"));
        con.setRequestProperty("X-Rev",""+rev);con.setRequestProperty("X-Result",status);
        return con;
    }
    private static byte[] requestBytes(JSONObject cfg,String path,int rev,String status,String body,int limit)throws Exception{
        int timeout=(path.startsWith("/search")||path.startsWith("/online/"))?28000:6500;
        long deadline=ReadBudget.deadline(timeout);
        HttpsURLConnection con=connect(cfg,path,rev,status,timeout);
        try{
            if(body!=null){
                byte[] bytes=body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                con.setRequestMethod("POST");con.setDoOutput(true);con.setFixedLengthStreamingMode(bytes.length);
                con.setRequestProperty("Content-Type","application/json; charset=utf-8");
                try(OutputStream out=con.getOutputStream()){out.write(bytes);}
            }
            int response=con.getResponseCode();
            if(response!=200){
                if((path.startsWith("/search")||path.startsWith("/online/"))&&response==503){
                    InputStream error=con.getErrorStream();
                    if(error!=null){
                        String code=ReadBudget.text(error,64,deadline);
                        if("NO_SOURCES".equals(code))throw new NoSources();
                        if("SEARCH_BUSY".equals(code)||"ONLINE_BUSY".equals(code))throw new Busy();
                        if("SEARCH_TIMEOUT".equals(code)||"ONLINE_TIMEOUT".equals(code)||"Search timeout".equals(code))
                            throw new SocketTimeoutException("Upstream timeout");
                    }
                }
                throw new IOException("HTTP "+response);
            }
            return ReadBudget.read(con.getInputStream(),limit,deadline);
        }finally{con.disconnect();}
    }
    LanProbe.Result lanTest()throws Exception{return lanTest(home());}
    private static LanProbe.Result lanTest(JSONObject cfg)throws Exception{
        long started=System.nanoTime();
        HttpsURLConnection con=connect(cfg,"/diagnostic-lan",-1,"",4000);
        try{
            con.setRequestProperty("Accept-Encoding","identity");
            int status=con.getResponseCode();
            if(status==503)throw new Busy();
            if(status!=200||con.getContentLengthLong()!=LanProbe.BYTES)throw new IOException("LAN test unavailable");
            long bodyStarted=System.nanoTime();
            return LanProbe.receive(con.getInputStream(),started,bodyStarted);
        }finally{con.disconnect();}
    }
    byte[] diagnostic(String name)throws Exception{return diagnostic(home(),name);}
    private static byte[] diagnostic(JSONObject cfg,String name)throws Exception{
        if(!dev.hck.diag.DiagnosticMedia.allowed(name))throw new IOException();
        return requestBytes(cfg,"/diagnostic-media/"+name,-1,"",null,dev.hck.diag.DiagnosticMedia.MAX_BYTES);
    }
    JSONObject home()throws Exception{return new JSONObject(p.getString("home","{}"));}
    JSONObject current(){
        try{return new JSONObject(p.getString("profile","{}"));}catch(Exception e){return new JSONObject();}
    }
    String search(String query)throws Exception{return get(home(),"/search?"+query,-1,"");}
    JSONObject online(String path,String query)throws Exception{return new JSONObject(get(home(),"/online"+path+(query==null?"":"?"+query),-1,""));}
    void syncLogs(dev.hck.diag.Journal journal){
        if(!p.contains("home"))return;
        try{
            JSONObject cfg=home();if(!cfg.has("key"))return;
            String pin=cfg.optString("pin");
            long cursor=p.getLong("trace.cursor",0);
            if(cursor>System.currentTimeMillis()*1000+300000000L)cursor=0;
            if(p.contains("trace.pin")&&!pin.equals(p.getString("trace.pin","")))cursor=System.currentTimeMillis()*1000;
            for(int i=0;i<4;i++){
                java.util.List<String> rows=journal.after(cursor,128);
                if(rows.isEmpty())return;
                JSONObject answer=new JSONObject(request(cfg,"/telemetry",-1,"",new JSONArray(rows).toString()));
                if(answer.optInt("accepted")!=rows.size())return;
                cursor=dev.hck.diag.Journal.sequence(rows.get(rows.size()-1));
                p.edit().putLong("trace.cursor",cursor).putString("trace.pin",pin).apply();
                if(rows.size()<128)return;
            }
        }catch(Exception ignored){/* keep local ring; retry on next profile poll */}
    }
    void ack(int rev,String state){
        try{get(home(),"/ack",rev,state);}catch(Exception ignored){}
    }
    JSONObject poll() throws Exception{
        String request=p.getString("request","");
        boolean enrolled=!request.isEmpty()||p.getBoolean("forceProfile",false);
        if(!request.isEmpty()){
            JSONObject cfg=new JSONObject(request);
            JSONObject auth=new JSONObject(get(cfg,"/enroll",-1,""));
            cfg.remove("ticket");cfg.put("key",auth.getString("key"));
            SharedPreferences.Editor edit=p.edit().remove("request").putString("home",cfg.toString()).putBoolean("forceProfile",true);
            if(!cfg.optString("pin").equals(home().optString("pin")))edit.remove("profile").remove("last");
            if(!edit.commit())throw new IOException("Unable to save enrollment");
        }
        if(!p.contains("home"))return current();
        JSONObject cfg=home(), candidate, previous=current();
        int revision=enrolled||!previous.has("diagnosticMedia")?-1:previous.optInt("rev",-1);
        String version=(previous.optBoolean("online")?"online":"offline")+(previous.optBoolean("diagnosticMedia")?".diag":"")+(previous.optString("torr").isEmpty()?".no-torr":".torr");
        try{candidate=new JSONObject(get(cfg,"/profile",revision,version));}
        catch(Exception original){
            // Discover a replacement address only after the old one fails.
            // Every request still pins the previously paired certificate before sending credentials.
            for(String host:HomeDiscovery.find(ctx,cfg.optString("pin"),cfg.optString("host"))){
                JSONObject next=new JSONObject(cfg.toString()).put("host",host);
                try{
                    JSONObject profile=new JSONObject(get(next,"/profile",-1,""));
                    if(!profile.has("rev")||!profile.has("plugins"))continue;
                    if(!profile.has("diagnosticMedia"))profile.put("diagnosticMedia",false);
                    if(!p.edit().putString("home",next.toString()).putString("last",previous.toString())
                        .putString("profile",profile.toString()).remove("forceProfile").commit())throw new IOException();
                    return profile;
                }catch(Exception ignored){}
            }
            throw original;
        }
        if(candidate.has("rev") && candidate.has("plugins")){
            if(!candidate.has("diagnosticMedia"))candidate.put("diagnosticMedia",false);
            p.edit().putString("last",previous.toString()).putString("profile",candidate.toString()).remove("forceProfile").commit();
        }
        return current();
    }
}
