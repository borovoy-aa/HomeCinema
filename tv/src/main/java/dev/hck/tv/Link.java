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
    static final class SourceBackoff extends IOException {}
    static final class SearchUpstreamTimeout extends SocketTimeoutException {}
    static final class SearchApiTimeout extends SocketTimeoutException {}
    static final class SearchApiError extends IOException {}
    static final class SearchError extends IOException {}
    static final class SearchReply {
        final String body;final int answered,total;
        SearchReply(String body,int[] counts){this.body=body;answered=counts[0];total=counts[1];}
        boolean partial(){return answered>0&&answered<total;}
    }
    static final class Forbidden extends IOException {}
    static final class RepairRequired extends IOException {}
    static final Object ENROLL_LOCK=new Object();
    final SharedPreferences p;
    private final Context ctx;
    // Report the real installed package code on existing authenticated requests.
    // No extra request or polling; old clients simply omit the optional header.
    private static volatile String clientCode="";
    Link(Context c){
        ctx=c.getApplicationContext();p=c.getSharedPreferences("hc",0);
        try{
            android.content.pm.PackageInfo info=ctx.getPackageManager().getPackageInfo(ctx.getPackageName(),0);
            long code=android.os.Build.VERSION.SDK_INT>=28?info.getLongVersionCode():info.versionCode;
            if(code>0&&code<=999999999)clientCode=Long.toString(code);
        }catch(Exception ignored){}
    }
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
        if(!clientCode.isEmpty()&&(path.equals("/profile")||path.equals("/ack")||path.startsWith("/search?")))con.setRequestProperty("X-Node01-Client-Code",clientCode);
        return con;
    }
    private static byte[] requestBytes(JSONObject cfg,String path,int rev,String status,String body,int limit)throws Exception{
        return requestBytes(cfg,path,rev,status,body,limit,null,0);
    }
    private static byte[] requestBytes(JSONObject cfg,String path,int rev,String status,String body,int limit,int[] counts,int trace)throws Exception{
        int timeout=(path.startsWith("/search")||path.startsWith("/online/"))?28000:6500;
        long deadline=ReadBudget.deadline(timeout);
        HttpsURLConnection con=connect(cfg,path,rev,status,timeout);
        if(trace>0&&path.startsWith("/search?"))con.setRequestProperty("X-Node01-Search-Trace",Integer.toString(trace));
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
                        if("SOURCE_BACKOFF".equals(code))throw new SourceBackoff();
                        if("SEARCH_BUSY".equals(code)||"ONLINE_BUSY".equals(code))throw new Busy();
                        if("SEARCH_TIMEOUT".equals(code)||"Search timeout".equals(code))throw new SearchUpstreamTimeout();
                        if("SEARCH_API_TIMEOUT".equals(code))throw new SearchApiTimeout();
                        if("SEARCH_API_ERROR".equals(code))throw new SearchApiError();
                        if("SEARCH_ERROR".equals(code))throw new SearchError();
                        if("ONLINE_TIMEOUT".equals(code))throw new SocketTimeoutException("Upstream timeout");
                    }
                }
                if(response==403)throw new Forbidden();
                throw new IOException("HTTP "+response);
            }
            if(counts!=null){
                String partial=con.getHeaderField("X-Node01-Search-Partial");
                if(partial!=null&&partial.matches("[1-4]/[2-4]")){
                    int answered=partial.charAt(0)-'0',total=partial.charAt(2)-'0';
                    if(answered<total){counts[0]=answered;counts[1]=total;}
                }
            }
            return ReadBudget.read(con.getInputStream(),limit,deadline);
        }finally{con.disconnect();}
    }
    static int enrollmentProbe(JSONObject cfg){
        // TCP is measured independently so a refused/isolated reverse path is not
        // confused with an invalid TLS certificate or an expired ticket.
        try(Socket socket=new Socket()){
            socket.connect(new InetSocketAddress(cfg.getString("host"),18761),1400);
        }catch(Exception unavailable){return dev.hck.diag.EnrollProbe.TCP_FAILED;}
        HttpsURLConnection con=null;
        try{
            con=connect(cfg,"/enroll-probe",-1,"",1800);
            con.setConnectTimeout(1600);
            con.connect();
        }catch(Exception unavailable){
            if(con!=null)con.disconnect();
            return dev.hck.diag.EnrollProbe.TLS_FAILED;
        }
        try{
            int status=con.getResponseCode();
            if(status==403)return dev.hck.diag.EnrollProbe.TICKET_FAILED;
            if(status!=200)return dev.hck.diag.EnrollProbe.UNKNOWN;
            String body=ReadBudget.text(con.getInputStream(),64,ReadBudget.deadline(1000));
            if(!"{}".equals(body))return dev.hck.diag.EnrollProbe.UNKNOWN;
            return dev.hck.diag.EnrollProbe.PINNED;
        }catch(javax.net.ssl.SSLException tls){return dev.hck.diag.EnrollProbe.TLS_FAILED;}
        catch(Exception unavailable){return dev.hck.diag.EnrollProbe.UNKNOWN;}
        finally{con.disconnect();}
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
    SearchReply search(String query,int trace)throws Exception{return search(home(),query,trace);}
    private static SearchReply search(JSONObject cfg,String query,int trace)throws Exception{
        int[] counts=new int[2];
        String body=new String(requestBytes(cfg,"/search?"+query,-1,"",null,6291456,counts,trace),java.nio.charset.StandardCharsets.UTF_8);
        return new SearchReply(body,counts);
    }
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
    static boolean sameIdentity(JSONObject a,JSONObject b){
        String id=a.optString("id"),pin=a.optString("pin");
        return id.matches("[0-9a-f]{32}")&&pin.matches("[0-9a-f]{64}")&&
            id.equals(b.optString("id"))&&pin.equals(b.optString("pin"));
    }
    static boolean validHome(JSONObject cfg){
        return cfg.optString("id").matches("[0-9a-f]{32}")&&cfg.optString("pin").matches("[0-9a-f]{64}")&&
            cfg.optString("key").matches("[0-9a-f]{64}")&&!cfg.has("ticket")&&!cfg.optString("host").isEmpty();
    }
    private static JSONObject decoded(String raw){
        try{return new JSONObject(raw);}catch(Exception ignored){return new JSONObject();}
    }
    private boolean unchangedRequest(String expected){return expected.equals(p.getString("request",""));}
    private JSONObject fullProfile(JSONObject cfg)throws Exception{
        JSONObject profile=new JSONObject(get(cfg,"/profile",-1,""));
        if(!profile.has("rev")||!profile.has("plugins"))throw new IOException("Invalid profile");
        if(!profile.has("diagnosticMedia"))profile.put("diagnosticMedia",false);
        return profile;
    }
    // Do not overwrite a newer ADB request while the network operation was running.
    private JSONObject acceptProfile(JSONObject cfg,JSONObject profile,String expected)throws Exception{
        synchronized(ENROLL_LOCK){
            if(!unchangedRequest(expected))throw new IOException("New enrollment pending");
            JSONObject old=home(),previous=current();
            if(!sameIdentity(old,cfg))previous=new JSONObject();
            if(!p.edit().putString("home",cfg.toString()).putString("last",previous.toString())
                .putString("profile",profile.toString()).remove("request").remove("requestAt")
                .remove("previousHome").remove("forceProfile").commit())throw new IOException("Unable to save profile");
            return profile;
        }
    }
    private boolean clearRejectedRequest(String expected){
        synchronized(ENROLL_LOCK){
            // 403 may be transient during server startup; allow a newly issued ticket
            // time to become usable. Old alpha tickets with no timestamp are rejected.
            long age=System.currentTimeMillis()-p.getLong("requestAt",0);
            if(!unchangedRequest(expected)||age>=0&&age<120000L)return false;
            return p.edit().remove("request").remove("requestAt").commit();
        }
    }
    JSONObject poll() throws Exception{
        String request=p.getString("request","");
        JSONObject cfg=home();
        if(!request.isEmpty()){
            JSONObject pending=decoded(request),prior=cfg;
            // When updating the same trusted television, always try its current
            // credential against the phone's newly supplied address first.
            if(validHome(prior)&&sameIdentity(prior,pending)){
                JSONObject reuse=new JSONObject(prior.toString()).put("host",pending.optString("host"));
                try{return acceptProfile(reuse,fullProfile(reuse),request);}catch(Exception ignored){}
                if(!prior.optString("host").equals(reuse.optString("host")))
                    try{return acceptProfile(prior,fullProfile(prior),request);}catch(Exception ignored){}
            }
            try{
                JSONObject auth=new JSONObject(get(pending,"/enroll",-1,""));
                String key=auth.optString("key");
                if(!key.matches("[0-9a-f]{64}"))throw new IOException("Invalid enrollment");
                pending.remove("ticket");pending.put("key",key);
                synchronized(ENROLL_LOCK){
                    if(!unchangedRequest(request))throw new IOException("New enrollment pending");
                    SharedPreferences.Editor edit=p.edit().remove("request").remove("requestAt")
                        .putString("home",pending.toString()).putBoolean("forceProfile",true);
                    if(validHome(prior)&&sameIdentity(prior,pending))edit.putString("previousHome",prior.toString());
                    else edit.remove("previousHome").remove("profile").remove("last");
                    // Server still accepts previous credential until this staged key
                    // is used; do not send first authenticated request before fsync.
                    if(!edit.commit())throw new IOException("Unable to save enrollment");
                    cfg=pending;
                }
            }catch(Forbidden denied){
                if(!clearRejectedRequest(request))throw new IOException("Enrollment pending",denied);
                if(!validHome(prior)||!sameIdentity(prior,pending))throw new RepairRequired();
                // An expired request must not permanently shadow the previous binding.
                cfg=prior;
            }
        }
        if(!validHome(cfg))throw new RepairRequired();
        JSONObject previous=current();
        boolean forced=p.getBoolean("forceProfile",false);
        int revision=forced||!previous.has("diagnosticMedia")?-1:previous.optInt("rev",-1);
        String version=(previous.optBoolean("online")?"online":"offline")+(previous.optBoolean("diagnosticMedia")?".diag":"")+(previous.optString("torr").isEmpty()?".no-torr":".torr");
        JSONObject candidate;
        try{candidate=new JSONObject(get(cfg,"/profile",revision,version));}
        catch(Exception original){
            // If the staged key expired before first use, try the still-valid same
            // identity credential. Never use a different home's previous key.
            JSONObject prior=decoded(p.getString("previousHome",""));
            if(original instanceof Forbidden&&validHome(prior)&&sameIdentity(prior,cfg)){
                try{return acceptProfile(prior,fullProfile(prior),"");}catch(Exception ignored){}
            }
            // Discover a replacement address only after the old one fails.
            // Every request still pins the previously paired certificate before sending credentials.
            for(String host:HomeDiscovery.find(ctx,cfg.optString("pin"),cfg.optString("host"))){
                JSONObject next=new JSONObject(cfg.toString()).put("host",host);
                try{return acceptProfile(next,fullProfile(next),"");}catch(Exception ignored){}
                if(original instanceof Forbidden&&validHome(prior)&&sameIdentity(prior,cfg)){
                    try{
                        JSONObject oldNext=new JSONObject(prior.toString()).put("host",host);
                        return acceptProfile(oldNext,fullProfile(oldNext),"");
                    }catch(Exception ignored){}
                }
            }
            if(original instanceof Forbidden)throw new RepairRequired();
            throw original;
        }
        if(candidate.has("rev")&&candidate.has("plugins")){
            if(!candidate.has("diagnosticMedia"))candidate.put("diagnosticMedia",false);
            return acceptProfile(cfg,candidate,"");
        }
        if(forced||revision==-1)throw new IOException("Invalid profile");
        return current();
    }
}
