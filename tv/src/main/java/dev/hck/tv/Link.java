package dev.hck.tv;
import android.content.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.security.cert.X509Certificate;
import javax.net.ssl.*;
import java.util.concurrent.*;
import java.util.List;
import java.util.Collections;
import dev.hck.diag.ReadBudget;
import dev.hck.diag.LanProbe;

final class Link {
    static final class NoSources extends IOException {}
    static final class Busy extends IOException {}
    static final class SourceBackoff extends IOException {}
    static final class RouteRestored extends IOException {}
    static final class RoutePending extends IOException {}
    static final class SearchUpstreamTimeout extends SocketTimeoutException {}
    static final class SearchApiTimeout extends SocketTimeoutException {}
    static final class SearchApiError extends IOException {}
    static final class PauseUnknown extends IOException {}
    static final class SearchLocalFailure extends IOException {
        final String code;final int retry;
        SearchLocalFailure(String code,String seconds){this.code=code;int r=0;
            try{if(seconds!=null&&seconds.matches("[0-9]{1,6}"))r=Integer.parseInt(seconds);}catch(Exception ignored){}
            retry=r>0&&r<=604800?r:0;}
    }
    static final class SearchApiAuthorization extends IOException {}
    static final class SearchApiMalformed extends IOException {}
    static final class SearchError extends IOException {}
    // Whitelist the wire summary; never accept arbitrary provider text or URLs.
    static final String[] FAILURE_STAGES={"","status_check","link"};
    static final String[] FAILURE_REASONS={"unknown","auth","not_found","service","malformed","timeout","paused","rate_limit","unavailable","multiple","transport","identity_conflict"};
    private static int code(String value,String[] allow){
        for(int i=1;i<allow.length;i++)if(allow[i].equals(value))return i;return 0;
    }
    private static int countHeader(String value){
        if(value==null||!value.matches("[0-9]{1,5}"))return 0;
        return Math.min(20000,Integer.parseInt(value));
    }
    static final class SearchReply {
        final String body,continuation,failureStage,failureReason;final int deferred,resolveFailed;final int answered,total,linkStatus,linkRetry,groupStatus,groupRetry,serviceStatus,serviceRetry;
        SearchReply(String body,int[] counts){this(body,counts,"");}
        SearchReply(String body,int[] counts,String continuation){this.body=body;answered=counts[0];total=counts[1];linkStatus=counts.length>2?counts[2]:0;linkRetry=counts.length>3?counts[3]:0;groupStatus=counts.length>4?counts[4]:0;groupRetry=counts.length>5?counts[5]:0;
            serviceStatus=counts.length>6?counts[6]:0;serviceRetry=counts.length>7?counts[7]:0;this.continuation=continuation;
            failureStage=FAILURE_STAGES[counts.length>8?counts[8]:0];failureReason=FAILURE_REASONS[counts.length>9?counts[9]:0];
            deferred=counts.length>10?counts[10]:0;resolveFailed=counts.length>11?counts[11]:0;
        }
        String failureNotice(){
            if(failureStage.isEmpty())return "";
            String reason;
            switch(failureReason){
                case "auth":reason="Локальный сервис не подтвердил доступ.";break;
                case "not_found":reason="Ссылка больше не доступна.";break;
                case "transport":reason="Ответ локального сервиса не получен полностью.";break;
                case "identity_conflict":reason="Идентификаторы раздачи не совпали. Ссылка отклонена.";break;
                case "malformed":reason="Сервис вернул неожиданный ответ.";break;
                case "timeout":reason="Сервис не ответил вовремя.";break;
                case "multiple":reason="Получены разные ответы сервиса.";break;
                case "paused":reason="Источник на паузе.";break;
                case "service":case "unavailable":reason="Сервис временно недоступен.";break;
                case "rate_limit":reason="Сервис ограничил частоту запросов.";break;
                default:reason="Причина пока не подтверждена.";
            }
            return ("status_check".equals(failureStage)?"Не удалось подтвердить доступность найденных вариантов. ":"Не все найденные ссылки удалось открыть. ")
                +reason+(deferred>0?" Отложено: "+deferred+".":"")+(resolveFailed>0?" Не получено: "+resolveFailed+".":"");
        }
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
        if(path.equals("/profile")){
            con.setRequestProperty("X-Node01-Content-Capability","1");
            con.setRequestProperty("X-Node01-Playback-Capability","1");
            con.setRequestProperty("X-Node01-Torrent-Capability","1");
            con.setRequestProperty("X-Node01-Online-Capability","1");
            con.setRequestProperty("X-Node01-Search-Capability","1");
        }
        return con;
    }
    private static byte[] requestBytes(JSONObject cfg,String path,int rev,String status,String body,int limit)throws Exception{
        return requestBytes(cfg,path,rev,status,body,limit,null,0);
    }
    private static byte[] requestBytes(JSONObject cfg,String path,int rev,String status,String body,int limit,int[] counts,int trace)throws Exception{
        return requestBytes(cfg,path,rev,status,body,limit,counts,trace,null,null);
    }
    private static byte[] requestBytes(JSONObject cfg,String path,int rev,String status,String body,int limit,int[] counts,int trace,String group,String[] more)throws Exception{
        int timeout=(path.startsWith("/search")||path.startsWith("/online/"))?28000:6500;
        long deadline=ReadBudget.deadline(timeout);
        HttpsURLConnection con=connect(cfg,path,rev,status,timeout);
        if(trace>0&&path.startsWith("/search?"))con.setRequestProperty("X-Node01-Search-Trace",Integer.toString(trace));
        if(group!=null&&path.startsWith("/search?"))con.setRequestProperty("X-Node01-Search-Continuation",group);
        if(more!=null&&"/search-more".equals(path))con.setRequestProperty("X-Node01-Search-More",more[0]);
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
                        if("PAUSE_UNKNOWN".equals(code))throw new PauseUnknown();
                        if("LOCAL_RATE_LIMIT".equals(code)||"LOCAL_SERVICE_UNAVAILABLE".equals(code)||"GROUP_FAILURE".equals(code))
                            throw new SearchLocalFailure(code,con.getHeaderField("Retry-After"));
                        if("SOURCE_BACKOFF".equals(code))throw new SourceBackoff();
                        if("ROUTE_RESTORED".equals(code))throw new RouteRestored();
                        if("ROUTE_PENDING".equals(code))throw new RoutePending();
                        if("SEARCH_BUSY".equals(code)||"ONLINE_BUSY".equals(code))throw new Busy();
                        if("SEARCH_TIMEOUT".equals(code)||"Search timeout".equals(code))throw new SearchUpstreamTimeout();
                        if("SEARCH_API_TIMEOUT".equals(code))throw new SearchApiTimeout();
                        if("SEARCH_API_ERROR".equals(code))throw new SearchApiError();
                        if("SEARCH_API_AUTH".equals(code))throw new SearchApiAuthorization();
                        if("SEARCH_API_FORMAT".equals(code))throw new SearchApiMalformed();
                        if("SEARCH_ERROR".equals(code))throw new SearchError();
                        if("ONLINE_TIMEOUT".equals(code))throw new SocketTimeoutException("Upstream timeout");
                    }
                }
                if(response==403)throw new Forbidden();
                throw new IOException("HTTP "+response);
            }
            if(counts!=null){
                if(counts.length>=4){
                    String linkStatus=con.getHeaderField("X-Node01-Link-Status");
                    if("429".equals(linkStatus)||"503".equals(linkStatus)){
                        counts[2]=Integer.parseInt(linkStatus);
                        String scoped=con.getHeaderField("X-Node01-Link-Retry");
                        counts[3]=new SearchLocalFailure("",scoped!=null?scoped:con.getHeaderField("X-Node01-Group-Status")==null?con.getHeaderField("Retry-After"):null).retry;
                    }
                }
                if(counts.length>=8){
                    String groupCode=con.getHeaderField("X-Node01-Group-Status"),serviceCode=con.getHeaderField("X-Node01-Service-Status");
                    counts[4]="mixed".equals(groupCode)?-1:"429".equals(groupCode)?429:"503".equals(groupCode)?503:0;
                    counts[5]=new SearchLocalFailure("",con.getHeaderField("X-Node01-Group-Retry")).retry;
                    counts[6]="429".equals(serviceCode)?429:"503".equals(serviceCode)?503:0;
                    counts[7]=new SearchLocalFailure("",con.getHeaderField("X-Node01-Service-Retry")).retry;
                }
                if(counts.length>=12){
                    counts[8]=code(con.getHeaderField("X-Node01-Failure-Stage"),FAILURE_STAGES);
                    counts[9]=code(con.getHeaderField("X-Node01-Failure-Reason"),FAILURE_REASONS);
                    counts[10]=countHeader(con.getHeaderField("X-Node01-Deferred"));
                    counts[11]=countHeader(con.getHeaderField("X-Node01-Resolve-Failed"));
                }
                String partial=con.getHeaderField("X-Node01-Search-Partial");
                if(partial!=null&&partial.matches("[1-6]/[2-6]")){
                    int answered=partial.charAt(0)-'0',total=partial.charAt(2)-'0';
                    if(answered<total){counts[0]=answered;counts[1]=total;}
                }
            }
            byte[] data=ReadBudget.read(con.getInputStream(),limit,deadline);
            if(more!=null){
                String token=con.getHeaderField("X-Node01-Search-More");
                more[0]=token!=null&&token.matches("[a-f0-9]{32}")?token:"";
            }
            return data;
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
    byte[] diagnostic(String name)throws Exception{return diagnostic(home(),name,"");}
    static final class DiagnosticPlayback{
        final JSONObject cfg;final String token;final int height;
        final boolean benchmark;
        DiagnosticPlayback(JSONObject cfg,String token,int height,boolean benchmark){this.cfg=cfg;this.token=token;this.height=height;this.benchmark=benchmark;}
    }
    DiagnosticPlayback startPlayback(int height)throws Exception{
        return startPlayback(height,false);
    }
    DiagnosticPlayback startPlayback(int height,boolean benchmark)throws Exception{
        JSONObject cfg=home();if(!cfg.has("key"))throw new IOException();
        if(benchmark&&height!=360)throw new IOException();
        String token=new JSONObject(get(cfg,"/diagnostic-playback/start",-1,benchmark?"360:benchmark1":Integer.toString(height))).optString("attempt");
        if(!token.matches("[0-9a-f]{32}"))throw new IOException();
        return new DiagnosticPlayback(cfg,token,height,benchmark);
    }
    byte[] diagnostic(String name,DiagnosticPlayback trial)throws Exception{
        return diagnostic(trial.cfg,name,trial.token);
    }
    boolean finishPlayback(DiagnosticPlayback trial,int outcome,int frames){
        try{
            JSONObject cfg=home();
            if(!sameIdentity(cfg,trial.cfg)||!cfg.optString("key").equals(trial.cfg.optString("key"))||
                !cfg.optString("host").equals(trial.cfg.optString("host")))return false;
            return "{}".equals(get(trial.cfg,"/diagnostic-playback/result",-1,trial.token+":"+outcome+":"+frames));
        }catch(Exception e){return false;}
    }
    boolean finishBenchmark(DiagnosticPlayback trial,int frames,int first,int stalls,int wait,int pss){
        if(!trial.benchmark)return false;
        try{
            JSONObject cfg=home();
            if(!sameIdentity(cfg,trial.cfg)||!cfg.optString("key").equals(trial.cfg.optString("key"))||
                !cfg.optString("host").equals(trial.cfg.optString("host")))return false;
            return "{}".equals(get(trial.cfg,"/diagnostic-playback/result",-1,
                trial.token+":b1:"+frames+":"+first+":"+stalls+":"+wait+":"+pss));
        }catch(Exception e){return false;}
    }
    static final class ContentPlayback {
        final JSONObject cfg;final String token;final int rev,format;
        ContentPlayback(JSONObject cfg,String token,int rev,int format){this.cfg=cfg;this.token=token;this.rev=rev;this.format=format;}
    }
    ContentPlayback startContent(int revision,int engine,int format)throws Exception{
        JSONObject profile=current(),cfg=home();
        if(!profile.optBoolean("contentEvidence")||profile.optInt("rev",-1)!=revision||!validHome(cfg)||!dev.hck.diag.ContentPlaybackReport.route(engine,format))throw new IOException();
        String token=new JSONObject(get(cfg,"/content-attempt/start",revision,engine+":"+format)).optString("attempt");
        if(!token.matches("[a-f0-9]{32}"))throw new IOException();
        return new ContentPlayback(cfg,token,revision,format);
    }
    boolean finishContent(ContentPlayback trial,int[] n){
        if(n==null||n.length!=8||!dev.hck.diag.ContentPlaybackReport.result(trial.format,n[0],n[1],n[2],n[3],n[4],n[5],n[6],n[7]))return false;
        try{
            JSONObject cfg=home(),profile=current();
            if(!profile.optBoolean("contentEvidence")||profile.optInt("rev",-1)!=trial.rev||!sameIdentity(cfg,trial.cfg)||
                !cfg.optString("key").equals(trial.cfg.optString("key"))||!cfg.optString("host").equals(trial.cfg.optString("host")))return false;
            StringBuilder value=new StringBuilder(trial.token);for(int v:n)value.append(':').append(v);
            return "{}".equals(get(trial.cfg,"/content-attempt/result",trial.rev,value.toString()));
        }catch(Exception unavailable){return false;}
    }
    private static byte[] diagnostic(JSONObject cfg,String name)throws Exception{return diagnostic(cfg,name,"");}
    private static byte[] diagnostic(JSONObject cfg,String name,String attempt)throws Exception{
        if(!dev.hck.diag.DiagnosticMedia.allowed(name))throw new IOException();
        return requestBytes(cfg,"/diagnostic-media/"+name,-1,attempt,null,dev.hck.diag.DiagnosticMedia.MAX_BYTES);
    }
    static final class TvFileOffer {
        final String name,mime,ticket;final long size;
        private final String id,key,pin,host;
        TvFileOffer(JSONObject cfg,JSONObject value)throws Exception{
            id=cfg.getString("id");key=cfg.getString("key");pin=cfg.getString("pin");host=cfg.getString("host");
            name=value.getString("name");mime=value.getString("mime");ticket=value.getString("ticket");size=value.getLong("size");
            if(!dev.hck.diag.TvFileFormat.token(ticket)||!dev.hck.diag.TvFileFormat.size(size)||
                !mime.equals(dev.hck.diag.TvFileFormat.mime(name)))throw new IOException("Invalid TV file offer");
        }
        boolean matches(JSONObject cfg){return id.equals(cfg.optString("id"))&&key.equals(cfg.optString("key"))&&pin.equals(cfg.optString("pin"))&&host.equals(cfg.optString("host"));}
    }
    /** One activity-owned, cancellable request; cancellation closes the current pinned socket. */
    static final class TvFileTransfer {
        private volatile boolean cancelled;
        private HttpsURLConnection connection;
        boolean alive(){return !cancelled;}
        synchronized void attach(HttpsURLConnection next)throws IOException{
            if(cancelled){next.disconnect();throw new InterruptedIOException();}
            connection=next;
        }
        synchronized void clear(HttpsURLConnection expected){if(connection==expected)connection=null;}
        synchronized void cancel(){cancelled=true;if(connection!=null)try{connection.disconnect();}catch(RuntimeException ignored){}}
    }
    TvFileOffer fileOffer(TvFileTransfer transfer)throws Exception{
        if(p.contains("request"))throw new RepairRequired();
        return fileOffer(home(),transfer);
    }
    static TvFileOffer fileOffer(JSONObject cfg,TvFileTransfer transfer)throws Exception{
        if(!validHome(cfg))throw new RepairRequired();
        HttpsURLConnection con=connect(cfg,"/tv-file/offer",-1,"",6500);
        try{
            transfer.attach(con);
            int status=con.getResponseCode();if(status==403)throw new Forbidden();
            if(status!=200)throw new IOException("TV file offer unavailable");
            JSONObject value=new JSONObject(ReadBudget.text(con.getInputStream(),1024,ReadBudget.deadline(6500)));
            return value.length()==0?null:new TvFileOffer(cfg,value);
        }finally{transfer.clear(con);con.disconnect();}
    }
    File receiveFile(TvFileOffer offer,TvFileInbox inbox,TvFileTransfer transfer,java.util.function.LongConsumer progress)throws Exception{
        String binding=p.getString("home","{}");JSONObject cfg=new JSONObject(binding);
        return receiveFile(cfg,offer,inbox,transfer,progress,()->!p.contains("request")&&binding.equals(p.getString("home","{}")));
    }
    static File receiveFile(JSONObject cfg,TvFileOffer offer,TvFileInbox inbox,TvFileTransfer transfer,
        java.util.function.LongConsumer progress,java.util.function.BooleanSupplier authorized)throws Exception{
        if(!validHome(cfg)||offer==null||!offer.matches(cfg)||!authorized.getAsBoolean())throw new RepairRequired();
        if(offer.size>inbox.capacity())throw new TvFileInbox.NoSpace();
        HttpsURLConnection con=connect(cfg,"/tv-file/body",-1,"",20000);
        try{
            transfer.attach(con);con.setRequestProperty("Accept-Encoding","identity");con.setRequestProperty("X-File-Ticket",offer.ticket);
            if(con.getResponseCode()!=200||con.getContentLengthLong()!=offer.size||!offer.mime.equals(con.getContentType()))throw new IOException("Invalid TV file response");
            try(InputStream body=con.getInputStream()){
                return inbox.receive(offer.name,offer.size,body,digest->{
                    con.disconnect();transfer.clear(con);
                    if(!transfer.alive()||!authorized.getAsBoolean())return false;
                    HttpsURLConnection verify=connect(cfg,"/tv-file/verify",-1,"",6500);
                    try{
                        transfer.attach(verify);verify.setRequestProperty("X-File-Ticket",offer.ticket);verify.setRequestProperty("X-File-Digest",digest);
                        return verify.getResponseCode()==200&&"{}".equals(ReadBudget.text(verify.getInputStream(),16,ReadBudget.deadline(6500)));
                    }finally{transfer.clear(verify);verify.disconnect();}
                },()->transfer.alive()&&authorized.getAsBoolean(),progress);
            }
        }finally{transfer.clear(con);con.disconnect();}
    }
    static final class PlaybackSessionGone extends IOException {}
    static final class PlaybackStart {
        final JSONObject binding;final int revision,quality;final boolean reportSequenced,renditionEvidence,bufferEvidence;final java.util.concurrent.atomic.AtomicLong reportSequence=new java.util.concurrent.atomic.AtomicLong();final String command,session,title,mime,kind;final long bytes,startPosition;
        PlaybackStart(JSONObject binding,int revision,String command,JSONObject claim)throws Exception{
            this.binding=new JSONObject(binding.toString());this.revision=revision;this.command=command;
            reportSequenced=claim.optInt("reportSequenceVersion",0)==1;
            renditionEvidence=reportSequenced&&claim.optInt("renditionEvidenceVersion",0)==1;
            bufferEvidence=renditionEvidence&&claim.optInt("bufferEvidenceVersion",0)==1;
            session=claim.getString("sessionId");title=claim.getString("title");kind=claim.optString("kind");quality=claim.optInt("quality",0);
            mime=claim.optString("mime");bytes=claim.optLong("bytes",0);startPosition=claim.optLong("startPositionMs",0);
            if(!command.equals(claim.getString("commandId"))||!binding.getString("id").equals(claim.getString("tvId"))||
                !session.matches("[0-9a-f]{32}")||!("personal".equals(kind)||"torrent".equals(kind)||"online".equals(kind))||
                (!"online".equals(kind)&&(!mime.startsWith("video/")||mime.length()>80||bytes<=0))||
                ("online".equals(kind)&&(bytes!=0||startPosition!=0||!java.util.Arrays.asList(0,144,240,360,480,720,1080,1440,2160).contains(quality)))||
                startPosition<0||startPosition>86400000L||title.isEmpty()||title.length()>256)throw new IOException("Invalid playback offer");
        }
    }
    private static JSONObject playbackRequest(JSONObject binding,int revision,String operation,String command,String session,String report)throws Exception{
        return playbackRequest(binding,revision,operation,command,session,report,null,null);
    }
    private static JSONObject playbackRequest(JSONObject binding,int revision,String operation,String command,String session,String report,String rates,String timing)throws Exception{
        if(revision<=0||binding.has("ticket")||!binding.getString("id").matches("[0-9a-f]{32}")||
            !binding.getString("key").matches("[0-9a-f]{64}")||
            !operation.matches("claim|begin|status|report|control|control-result")||
            command!=null&&!command.matches("[0-9a-f]{32}")||session!=null&&!session.matches("[0-9a-f]{32}"))throw new IOException();
        HttpsURLConnection c=connect(binding,"/playback/"+operation,revision,"control-result".equals(operation)?report:"",5000);
        if(command!=null)c.setRequestProperty("X-Playback-Command",command);
        if(session!=null)c.setRequestProperty("X-Playback-Session",session);
        if(report!=null&&"report".equals(operation))c.setRequestProperty("X-Playback-Report",report);
        if(rates!=null&&!rates.isEmpty()&&rates.length()<=256&&"report".equals(operation))c.setRequestProperty("X-Playback-Rates",rates);
        if(timing!=null&&timing.length()<=96&&"report".equals(operation))c.setRequestProperty("X-Playback-Timing",timing);
        try{
            int code=c.getResponseCode();
            if(code==403&&"report".equals(operation))throw new PlaybackSessionGone();
            if(code!=200)throw new IOException("Playback session unavailable");
            return new JSONObject(ReadBudget.text(c.getInputStream(),8192,ReadBudget.deadline(5000)));
        }finally{c.disconnect();}
    }
    /** One explicit native launch. A repeated claim without firstClaim must
     * never start again. Only a known first claim may recover a lost begin ACK
     * by looking up that exact command and session. */
    PlaybackStart beginPlayback(String command,java.util.function.BooleanSupplier alive)throws Exception{
        return beginPlayback(command,alive,false);
    }
    PlaybackStart beginOnlinePlayback(String command,java.util.function.BooleanSupplier alive)throws Exception{
        return beginPlayback(command,alive,true);
    }
    private PlaybackStart beginPlayback(String command,java.util.function.BooleanSupplier alive,boolean online)throws Exception{
        String rawHome=p.getString("home","{}");
        JSONObject binding=new JSONObject(rawHome);int revision=current().optInt("rev",0);
        if(!alive.getAsBoolean())throw new IOException();
        JSONObject claim=playbackRequest(binding,revision,"claim",command,null,null);
        if(!claim.optBoolean("firstClaim")||!"accepted".equals(claim.optString("status")))throw new IOException("Offer expired or already accepted");
        PlaybackStart start=new PlaybackStart(binding,revision,command,claim);
        if(online!="online".equals(start.kind))throw new IOException("Playback type mismatch");
        if(!alive.getAsBoolean()||!rawHome.equals(p.getString("home","{}"))||revision!=current().optInt("rev",0))throw new IOException();
        JSONObject begin;
        try{begin=playbackRequest(binding,revision,"begin",command,start.session,null);}
        catch(Exception lost){
            if(!alive.getAsBoolean())throw lost;
            begin=playbackRequest(binding,revision,"status",command,null,null);
        }
        if(!"loading".equals(begin.optString("status"))||!start.session.equals(begin.optString("sessionId")))throw new IOException("Playback not started");
        if(!alive.getAsBoolean()||!rawHome.equals(p.getString("home","{}"))||revision!=current().optInt("rev",0)){
            try{reportPlayback(start,"failed",0,0,0,false,"player");}catch(Exception ignored){}
            throw new IOException("Playback cancelled");
        }
        return start;
    }
    static JSONObject onlineDescriptor(PlaybackStart start)throws Exception{
        if(!"online".equals(start.kind))throw new IOException("Playback type mismatch");
        HttpsURLConnection c=connect(start.binding,"/playback/online",start.revision,"",5000);
        c.setRequestProperty("X-Playback-Session",start.session);
        try{
            if(c.getResponseCode()!=200)throw new IOException("Online descriptor unavailable");
            JSONObject data=new JSONObject(ReadBudget.text(c.getInputStream(),128*1024,ReadBudget.deadline(5000)));
            if(!"play".equals(data.optString("method"))||!data.optBoolean("isonline")||!start.title.equals(data.optString("title")))throw new IOException("Online descriptor invalid");
            if(start.quality!=0){
                JSONObject q=data.optJSONObject("quality");String url=q==null?"":q.optString(start.quality+"p",q.optString(Integer.toString(start.quality)));
                if(url.isEmpty())throw new IOException("Selected quality unavailable");
                data.put("url",url);data.put("quality",new JSONObject().put(Integer.toString(start.quality),url));
            }
            return data;
        }finally{c.disconnect();}
    }
    static void reportPlayback(PlaybackStart start,String state,long position,long duration,int height,boolean frame,String reason)throws Exception{
        reportPlayback(start,state,position,duration,height,frame,reason,null,null);
    }
    static void reportPlayback(PlaybackStart start,String state,long position,long duration,int height,boolean frame,String reason,String rates,String timing)throws Exception{
        reportPlayback(start,state,position,duration,height,frame,reason,rates,timing,start.reportSequence.incrementAndGet());
    }
    static void reportPlayback(PlaybackStart start,String state,long position,long duration,int height,boolean frame,String reason,String rates,String timing,long sequence)throws Exception{
        if(sequence<=0||!state.matches("playing|paused|ended|failed")||position<0||duration<0||height<0||reason==null||
            !reason.matches("|network|decode|access|unsupported|player|timeout"))throw new IOException();
        // The server independently gates session scope and accepts PLAYING only
        // after this native player's actual first-frame event.
        String report=state+":"+position+":"+duration+":"+height+":"+(frame?1:0)+":"+reason+(start.reportSequenced?":"+sequence:"");
        rates=playbackEvidenceForPeer(rates,start.renditionEvidence,start.bufferEvidence);
        JSONObject reply=playbackRequest(start.binding,start.revision,"report",null,start.session,report,rates,timing);
        String status=reply.optString("status");
        if(status.matches("unknown|expired|refused|cancelled|replaced"))throw new PlaybackSessionGone();
        if(!state.equals(status))throw new IOException("Playback confirmation unavailable");
    }
    /** Strip only evidence fields not negotiated by the paired phone. */
    static String playbackEvidenceForPeer(String rates,boolean renditionEvidence,boolean bufferEvidence){
        if(rates!=null&&rates.startsWith("v2:")&&!bufferEvidence){
            int separator=rates.indexOf(';'),last=separator<0?-1:rates.lastIndexOf(':',separator);
            rates=last<0?"":"v1"+rates.substring(2,last)+rates.substring(separator);
        }
        if(rates!=null&&rates.startsWith("v1:")&&!renditionEvidence){int separator=rates.indexOf(';');rates=separator<0?"":rates.substring(separator+1);}
        return rates;
    }
    static final class PlaybackControl {
        final String id,session,operation;final long position;
        PlaybackControl(String id,JSONObject value)throws Exception{
            this.id=id;session=value.getString("sessionId");operation=value.getString("operation");position=value.optLong("positionMs",0);
            if(!id.equals(value.getString("controlId"))||!session.matches("[0-9a-f]{32}")||
                !operation.matches("play|pause|seek")||position<0||position>86400000L)throw new IOException();
        }
    }
    static PlaybackControl claimPlaybackControl(PlaybackStart start,String id)throws Exception{
        JSONObject reply=playbackRequest(start.binding,start.revision,"control",id,null,null);
        if(!"pending".equals(reply.optString("status"))||!reply.optBoolean("firstClaim"))return null;
        PlaybackControl command=new PlaybackControl(id,reply);
        return command.session.equals(start.session)?command:null;
    }
    static boolean finishPlaybackControl(PlaybackStart start,String id,boolean applied)throws Exception{
        JSONObject response=playbackRequest(start.binding,start.revision,"control-result",id,null,applied?"applied":"failed");
        return (applied?"applied":"failed").equals(response.optString("status"));
    }
    /** Captures the exact authenticated binding and profile; no arbitrary
     * host or source URI is accepted via playback commands. */
    final class PlaybackLink implements PlaybackReadCache.Reader {
        private final JSONObject binding;
        private final int revision;
        private final String session;
        private final long size;
        private final dev.hck.diag.RangeRateMeter rateMeter=new dev.hck.diag.RangeRateMeter();
        String rateSnapshot(){return rateMeter.snapshot(android.os.SystemClock.elapsedRealtime());}
        private volatile String validatedHome,validatedProfile;
        private volatile boolean closed;
        private volatile HttpsURLConnection flight;
        PlaybackLink(JSONObject binding,int revision,String session,long size)throws Exception{
            this.binding=new JSONObject(binding.toString());this.revision=revision;this.session=session;this.size=size;
            if(revision<=0||session==null||!session.matches("[0-9a-f]{32}")||size<=0||!currentBinding())throw new IOException();
        }
        boolean currentBinding(){
            try{
                if(closed)return false;
                String nowHome=p.getString("home","{}"),nowProfile=p.getString("profile","{}");
                if(!nowHome.equals(validatedHome)){
                    JSONObject latest=new JSONObject(nowHome);
                    if(latest.has("ticket")||!binding.getString("id").equals(latest.getString("id"))||
                        !binding.getString("key").equals(latest.getString("key"))||
                        !binding.getString("host").equals(latest.getString("host"))||
                        !binding.getString("pin").equals(latest.getString("pin")))return false;
                    validatedHome=nowHome;
                }
                if(!nowProfile.equals(validatedProfile)){
                    if(new JSONObject(nowProfile).optInt("rev",-1)!=revision)return false;
                    validatedProfile=nowProfile;
                }
                return !closed;
            }catch(Exception changed){return false;}
        }
        @Override public byte[] range(long start,int length)throws IOException{
            if(start<0||length<=0||length>PlaybackReadCache.BLOCK||start>=size||length>size-start||!currentBinding())throw new IOException("Playback unavailable");
            HttpsURLConnection con=null;long deadline=ReadBudget.deadline(6500);
            long transferStart=android.os.SystemClock.elapsedRealtime();
            try{
                con=connect(binding,"/playback/media",revision,"",6500);
                con.setRequestProperty("X-Playback-Session",session);
                long end=start+length-1;
                con.setRequestProperty("Range","bytes="+start+"-"+end);
                con.setRequestProperty("Accept-Encoding","identity");
                flight=con;
                if(!currentBinding())throw new IOException();
                if(con.getResponseCode()!=206||
                    !("bytes "+start+"-"+end+"/"+size).equals(con.getHeaderField("Content-Range"))||
                    !Integer.toString(length).equals(con.getHeaderField("Content-Length")))throw new IOException("Invalid media range");
                String encoding=con.getHeaderField("Content-Encoding");
                if(encoding!=null&&!encoding.equalsIgnoreCase("identity"))throw new IOException("Unexpected content encoding");
                // Content-Length is validated, so fill the one exact-size
                // cache allocation instead of growing and copying a buffer.
                byte[] result=new byte[length];
                try(InputStream input=con.getInputStream()){
                    int read=0;
                    while(read<length){
                        if(Thread.currentThread().isInterrupted()||deadline-System.nanoTime()<=0||!currentBinding())throw new IOException("Playback cancelled");
                        int count=input.read(result,read,Math.min(32768,length-read));
                        if(count<=0)throw new EOFException("Incomplete media range");
                        read+=count;
                    }
                }
                if(deadline-System.nanoTime()<=0||!currentBinding())throw new IOException("Playback cancelled");
                rateMeter.complete(length,transferStart,android.os.SystemClock.elapsedRealtime());
                return result;
            }catch(IOException failed){throw failed;}
            catch(Exception failure){throw new IOException("Local video unavailable",failure);}
            finally{flight=null;if(con!=null)con.disconnect();}
        }
        @Override public void cancel(){closed=true;HttpsURLConnection c=flight;if(c!=null)c.disconnect();}
    }
    JSONObject home()throws Exception{return new JSONObject(p.getString("home","{}"));}
    JSONObject current(){
        try{return new JSONObject(p.getString("profile","{}"));}catch(Exception e){return new JSONObject();}
    }
    SearchReply search(String query,int trace)throws Exception{return search(home(),query,trace);}
    private static SearchReply search(JSONObject cfg,String query,int trace)throws Exception{
        int[] counts=new int[12];
        String body=new String(requestBytes(cfg,"/search?"+query,-1,"",null,6291456,counts,trace),java.nio.charset.StandardCharsets.UTF_8);
        return new SearchReply(body,counts);
    }
    String searchScope(int revision)throws Exception{
        if(revision<=0||current().optInt("rev",-1)!=revision)return "";
        String raw=p.getString("home","");
        return scopeFingerprint(raw,revision);
    }
    private static String scopeFingerprint(String raw,int revision)throws Exception{
        if(raw.isEmpty()||!new JSONObject(raw).has("key"))return "";
        return java.util.Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-256")
            .digest((revision+"\n"+raw).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    private JSONObject searchHome(int revision,String scope)throws Exception{
        String raw=p.getString("home","");
        if(revision<=0||scope.isEmpty()||current().optInt("rev",-1)!=revision||!scope.equals(scopeFingerprint(raw,revision)))
            throw new IOException("Search context changed");
        // Use the exact same captured home/scope, not another preferences read.
        return new JSONObject(raw);
    }
    SearchReply searchWithContinuation(String query,int trace,int revision,String group,String scope)throws Exception{
        return searchWithContinuation(searchHome(revision,scope),query,trace,revision,group);
    }
    private static SearchReply searchWithContinuation(JSONObject cfg,String query,int trace,int revision,String group)throws Exception{
        if(revision<=0||group==null||!group.matches("[a-f0-9]{32}")||!cfg.has("key")||cfg.has("ticket"))throw new IOException("Search context unavailable");
        int[] counts=new int[12];String[] responseToken={""};
        String body=new String(requestBytes(cfg,"/search?"+query,revision,"",null,6291456,counts,trace,group,responseToken),java.nio.charset.StandardCharsets.UTF_8);
        return new SearchReply(body,counts,responseToken[0]);
    }
    SearchReply searchMore(int revision,String token,String scope)throws Exception{
        return searchMore(searchHome(revision,scope),revision,token);
    }
    private static SearchReply searchMore(JSONObject cfg,int revision,String token)throws Exception{
        if(revision<=0||token==null||!token.matches("[a-f0-9]{32}")||!cfg.has("key")||cfg.has("ticket"))throw new IOException("Search context unavailable");
        int[] counts=new int[12];String[] responseToken={token};
        String body=new String(requestBytes(cfg,"/search-more",revision,"",null,6291456,counts,0,null,responseToken),java.nio.charset.StandardCharsets.UTF_8);
        return new SearchReply(body,counts,responseToken[0]);
    }
    JSONObject online(String path,String query)throws Exception{return new JSONObject(get(home(),"/online"+path+(query==null?"":"?"+query),-1,""));}
    private volatile long traceRequest;
    boolean hasTraceRequest(){return traceRequest>0;}
    private JSONObject traceOffer(JSONObject profile){
        traceRequest=Math.max(0,profile.optLong("traceRequest",0));profile.remove("traceRequest");return profile;
    }
    boolean syncLogs(dev.hck.diag.Journal journal,boolean manualFull){
        if(!p.contains("home")||journal==null)return false;
        final long requested=traceRequest;
        try{
            JSONObject cfg=home();if(!cfg.has("key"))return false;
            String pin=cfg.optString("pin");
            long cursor=p.getLong("trace.cursor",0);
            if(cursor>System.currentTimeMillis()*1000+300000000L)cursor=0;
            if(p.contains("trace.pin")&&!pin.equals(p.getString("trace.pin","")))cursor=System.currentTimeMillis()*1000;
            // Explicit sync can read the bounded ring once. An explicit LAN
            // test retains its old small budget. No periodic upload otherwise.
            boolean full=requested>0||manualFull;
            java.util.List<String> rows=journal.after(cursor,full?20000:512);
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(full?45:12);
            int count=0;
            while(count<rows.size()&&System.nanoTime()<deadline&&(requested==0||traceRequest==requested)){
                int end=Math.min(rows.size(),count+128);
                JSONObject answer=new JSONObject(request(cfg,"/telemetry",-1,"",new JSONArray(rows.subList(count,end)).toString()));
                if(answer.optInt("accepted")!=end-count)return false;
                cursor=dev.hck.diag.Journal.sequence(rows.get(end-1));
                p.edit().putLong("trace.cursor",cursor).putString("trace.pin",pin).apply();count=end;
            }
            if(count<rows.size())return false;
            if(requested>0&&traceRequest==requested){
                JSONObject answer=new JSONObject(request(cfg,"/telemetry",-1,Long.toString(requested),"[]"));
                if(answer.optInt("accepted",-1)!=0)return false;
                if(traceRequest==requested)traceRequest=0;
            }
            return true;
        }catch(Exception ignored){return false;/* bounded local history remains */}
    }
    // Explicit LAN measurement still reaches the phone promptly, even when
    // older unsynced action history fills the ring. Do not advance the cursor:
    // subsequent explicit journal collection retains all other events.
    void syncLanResult(dev.hck.diag.Journal journal){
        if(journal==null||!p.contains("home"))return;
        try{
            JSONObject cfg=home();if(!cfg.has("key"))return;
            List<String> rows=journal.after(0,20000);
            for(int i=rows.size()-1;i>=0;i--){
                String[] columns=rows.get(i).split("\\t",-1);
                if(columns.length==6&&("tv.lan_test".equals(columns[2])||"tv.request".equals(columns[2])&&"11".equals(columns[3]))){
                    request(cfg,"/telemetry",-1,"",new JSONArray(Collections.singletonList(rows.get(i))).toString());return;
                }
            }
        }catch(Exception ignored){}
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
    private JSONObject verifiedFullProfile(JSONObject cfg)throws Exception{
        JSONObject profile=new JSONObject(get(cfg,"/profile",-1,""));
        if(!profile.has("rev")||!profile.has("plugins"))throw new IOException("Invalid profile");
        if(!profile.has("diagnosticMedia"))profile.put("diagnosticMedia",false);
        if(!profile.has("contentEvidence"))profile.put("contentEvidence",false);
        if(!profile.has("searchContinuation"))profile.put("searchContinuation",false);
        return profile;
    }
    private JSONObject fullProfile(JSONObject cfg)throws Exception{return traceOffer(verifiedFullProfile(cfg));}
    // Do not overwrite a newer ADB request while the network operation was running.
    private JSONObject acceptProfile(JSONObject cfg,JSONObject profile,String expected)throws Exception{
        synchronized(ENROLL_LOCK){
            if(!unchangedRequest(expected))throw new IOException("New enrollment pending");
            // "last" was a second complete copy of the profile without any
            // reader/recovery path. Preserve actual credentials and current
            // profile; retire only that unused cache.
            if(!p.edit().putString("home",cfg.toString()).remove("last")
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
    /** Strict local literal only. Never let a user-entered host become a URL,
     * redirect, hostname, loopback or arbitrary internet destination. */
    static boolean manualHost(String host){
        if(host==null||!host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))return false;
        String[] parts=host.split("\\.");int[] value=new int[4];
        try{for(int i=0;i<4;i++){
            value[i]=Integer.parseInt(parts[i]);
            if(value[i]>255||!Integer.toString(value[i]).equals(parts[i]))return false;
        }}catch(NumberFormatException invalid){return false;}
        return value[0]==10||value[0]==172&&value[1]>=16&&value[1]<=31||value[0]==192&&value[1]==168;
    }
    /** Explicit address repair with the same paired key and certificate.
     * Do not persist the candidate until the full authenticated profile is
     * returned, and never overwrite a newer enrollment/binding. */
    static JSONObject manualCandidate(JSONObject prior,String host)throws Exception{
        if(!manualHost(host)||!validHome(prior))throw new RepairRequired();
        return new JSONObject(prior.toString()).put("host",host);
    }
    JSONObject reconnectAt(String host,java.util.function.BooleanSupplier allowed)throws Exception{
        if(!manualHost(host)||!allowed.getAsBoolean())throw new IOException("Invalid local address");
        String raw=p.getString("home","");JSONObject prior=decoded(raw);
        if(!validHome(prior)||!unchangedRequest(""))throw new RepairRequired();
        JSONObject next=manualCandidate(prior,host);
        JSONObject profile=verifiedFullProfile(next);
        synchronized(ENROLL_LOCK){
            if(!allowed.getAsBoolean()||!raw.equals(p.getString("home",""))||!unchangedRequest(""))throw new IOException("Binding changed");
            return acceptProfile(next,traceOffer(profile),"");
        }
    }
    JSONObject poll() throws Exception{
        if(p.contains("last"))p.edit().remove("last").apply();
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
        String previousRaw=p.getString("profile","{}");
        JSONObject previous=decoded(previousRaw);
        boolean forced=p.getBoolean("forceProfile",false);
        int revision=forced||!previous.has("diagnosticMedia")||!previous.has("contentEvidence")||!previous.has("searchContinuation")?-1:previous.optInt("rev",-1);
        String version=(previous.optBoolean("online")?"online":"offline")+(previous.optBoolean("diagnosticMedia")?".diag":"")+(previous.optBoolean("contentEvidence")?".content":"")+(previous.optBoolean("searchContinuation")?".more":"")+(previous.optString("torr").isEmpty()?".no-torr":".torr");
        JSONObject candidate;
        try{candidate=traceOffer(new JSONObject(get(cfg,"/profile",revision,version)));}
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
            if(!candidate.has("contentEvidence"))candidate.put("contentEvidence",false);
            if(!candidate.has("searchContinuation"))candidate.put("searchContinuation",false);
            return acceptProfile(cfg,candidate,"");
        }
        if(forced||revision==-1)throw new IOException("Invalid profile");
        String latest=p.getString("profile","{}");
        if(previousRaw.equals(latest)){
            boolean content=candidate.optBoolean("contentEvidence"),more=candidate.optBoolean("searchContinuation");
            if(previous.optBoolean("contentEvidence")!=content||previous.optBoolean("searchContinuation")!=more){
                // An unchanged profile still negotiates capabilities. Old
                // servers omit them; don't call an unknown endpoint.
                previous.put("contentEvidence",content).put("searchContinuation",more);
                return acceptProfile(cfg,previous,"");
            }
        }
        return previousRaw.equals(latest)?previous:decoded(latest);
    }
}
