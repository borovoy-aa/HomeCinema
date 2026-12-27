package dev.hck.homecinema;

import fi.iki.elonen.NanoHTTPD;
import org.json.JSONObject;
import org.json.JSONArray;
import dev.hck.diag.LanProbe;
import java.net.Socket;
import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import static fi.iki.elonen.NanoHTTPD.Response.Status.*;

/** Separate LAN listener. The owner must configure TLS before calling start(). */
final class PanelHttp extends NanoHTTPD {
    static final int PORT=18762;
    enum Command { START_ONLINE, STOP_ONLINE, RETRY_PARSER, RETRY_TORRENT, RESTART_ONLINE, RESTART_PARSER, RESTART_TORRENT, AUTOBOOT_ON, AUTOBOOT_OFF, METRICS_RUST_ON, METRICS_RUST_OFF, TORRENT_RUST_ON, TORRENT_RUST_OFF, HEALTH_ON, HEALTH_OFF }
    static boolean heavy(Command c){return c==Command.START_ONLINE||c==Command.RETRY_PARSER||c==Command.RETRY_TORRENT||c==Command.RESTART_ONLINE||c==Command.RESTART_PARSER||c==Command.RESTART_TORRENT;}
    interface Backend { PanelStatus status(); boolean command(Command command); boolean available(); byte[] logs()throws IOException; Map<String,Object> pulse(); default PanelRemote remote(){return null;} }
    interface Assets { InputStream open(String name)throws IOException; }
    private final String host;
    private final PanelSessions sessions;
    private final Backend backend;
    private final Assets assets;
    private final NodeDrop drop;
    private final DropQueueInbox queue;
    private final PanelCast cast;
    private volatile boolean remoteClosed;
    PanelHttp(String host,int port,PanelSessions sessions,Backend backend,Assets assets){
        this(host,port,sessions,backend,assets,null);
    }
    PanelHttp(String host,int port,PanelSessions sessions,Backend backend,Assets assets,NodeDrop drop){
        this(host,port,sessions,backend,assets,drop,null);
    }
    PanelHttp(String host,int port,PanelSessions sessions,Backend backend,Assets assets,NodeDrop drop,DropQueueInbox queue){
        super(host,port);this.host=host;this.sessions=sessions;this.backend=backend;this.assets=assets;this.drop=drop;this.queue=queue;this.cast=new PanelCast(sessions);
        setAsyncRunner(new BoundedHttpRunner(4));
    }
    @Override protected ClientHandler createClientHandler(Socket socket,InputStream input){
        return BoundedHttpRunner.socketHandler(this,socket,input);
    }
    void cancelCast(){cast.cancel();}
    void expireCast(){cast.expire();}
    void cancelRemote(){PanelRemote remote=backend.remote();if(remote!=null)remote.cancelAll();}
    void shutRemote(){remoteClosed=true;cancelRemote();}
    void expireRemote(){PanelRemote remote=backend.remote();if(remote!=null)remote.expire();}
    String origin(){return "https://"+host+":"+getListeningPort();}
    @Override public Response serve(IHTTPSession request){
        dev.hck.diag.ActionTrace span=null;try{span=panelTrace(request);}catch(RuntimeException ignored){}
        Response response;
        try{response=dispatch(request);}catch(Exception bad){response=message(BAD_REQUEST,"Недопустимый запрос");}
        if(span!=null)span.end(response.getStatus().getRequestStatus());
        response.closeConnection(true);
        response.addHeader("Cache-Control","no-store");
        response.addHeader("X-Content-Type-Options","nosniff");
        response.addHeader("X-Frame-Options","DENY");
        response.addHeader("Referrer-Policy","no-referrer");
        response.addHeader("Cross-Origin-Resource-Policy","same-origin");
        response.addHeader("Content-Security-Policy","default-src 'none'; script-src 'self'; style-src 'self'; font-src 'self'; connect-src 'self'; media-src 'self'; img-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'");
        return response;
    }
    // Only authenticated, explicit browser operations. Never trace status polls,
    // cast chunk/range traffic, URL/query strings, cookies or form payloads.
    private dev.hck.diag.ActionTrace panelTrace(IHTTPSession r){
        int operation=0;
        if(r.getMethod()==Method.POST){
            switch(r.getUri()){
                case "/panel/api/command":operation=1;break;
                case "/panel/api/logout":operation=2;break;
                case "/panel/api/lan-test":operation=3;break;
                case "/panel/api/drop/prepare":operation=4;break;
                case "/panel/api/drop":operation=5;break;
                case "/panel/api/cast-create":operation=6;break;
                case "/panel/api/cast-join":operation=7;break;
                case "/panel/api/cast-stop":operation=8;break;
                case "/panel/api/remote-open":operation=12;break;
                case "/panel/api/remote-key":operation=13;break;
                case "/panel/api/remote-close":operation=14;break;
                case "/panel/api/queue-request":operation=15;break;
                case "/panel/api/queue-prepare":operation=16;break;
                case "/panel/api/queue-upload":operation=17;break;
                case "/panel/api/queue-cancel":operation=18;break;
                case "/panel/api/queue-cancel-item":operation=19;break;
                case "/panel/api/queue-retry":operation=20;break;
                default:return null;
            }
            if(!origin().equals(r.getHeaders().get("origin")))return null;
        }else if(r.getMethod()==Method.GET){
            if("/panel/api/pulse".equals(r.getUri()))operation=9;
            else if("/panel/api/logs".equals(r.getUri()))operation=10;
            else return null;
        }else return null;
        if(!backend.available()||!(host+":"+getListeningPort()).equals(r.getHeaders().get("host"))||
            r.getQueryParameterString()!=null&&!r.getQueryParameterString().isEmpty())return null;
        PanelSessions.Session session=sessions.authenticate(cookie(r));
        if(session==null||!session.admin&&operation!=2||
            r.getMethod()==Method.POST&&!session.allows(r.getHeaders().get("x-node01-csrf")))return null;
        return dev.hck.diag.ActionTrace.begin(PhoneTrace::log,dev.hck.diag.ActionTrace.Channel.PANEL,operation,0);
    }
    private Response dispatch(IHTTPSession r)throws Exception{
        String expectedHost=host+":"+getListeningPort();
        if(!backend.available()||!expectedHost.equals(r.getHeaders().get("host"))||r.getQueryParameterString()!=null&&!r.getQueryParameterString().isEmpty())
            return message(FORBIDDEN,"Панель недоступна");
        String path=r.getUri();
        if(r.getMethod()==Method.GET){
            if("/".equals(path)||"/panel".equals(path)||"/panel/".equals(path))return asset("index.html","text/html; charset=utf-8");
            if("/panel/app.js".equals(path))return scriptAsset();
            if("/panel/api/cast-video".equals(path))return castVideo(r);
            if("/panel/style.css".equals(path))return asset("style.css","text/css; charset=utf-8");
            if("/panel/onest.ttf".equals(path))return asset("onest.ttf","font/ttf");
            if(!"/panel/api/status".equals(path)&&!"/panel/api/logs".equals(path)&&!"/panel/api/pulse".equals(path))return message(NOT_FOUND,"Не найдено");
            PanelSessions.Session session=sessions.authenticate(cookie(r));
            if(session==null)return message(UNAUTHORIZED,"Подключите браузер");
            if("/panel/api/pulse".equals(path)){
                if(!session.admin)return message(FORBIDDEN,"Этот браузер подключён только для просмотра");
                return json(OK,new JSONObject(backend.pulse()));
            }
            if("/panel/api/logs".equals(path)){
                if(!session.admin)return message(FORBIDDEN,"Этот браузер подключён только для просмотра");
                byte[] data=backend.logs();
                if(data.length>2*1024*1024)return message(INTERNAL_ERROR,"Журнал превышает лимит");
                Response file=newFixedLengthResponse(OK,"text/plain; charset=utf-8",new ByteArrayInputStream(data),data.length);
                file.addHeader("Content-Disposition","attachment; filename=NODE01-diagnostics.txt");return file;
            }
            JSONObject view=backend.status().json().put("admin",session.admin).put("csrf",session.csrf);
            if(session.admin&&!remoteClosed&&backend.remote()!=null)view.put("remote",backend.remote().snapshot());
            if(session.admin&&drop!=null){Map<String,Object> capacity=drop.browserInfo();for(Map.Entry<String,Object> entry:capacity.entrySet())view.put(entry.getKey(),entry.getValue());}
            return json(OK,view);
        }
        if(r.getMethod()!=Method.POST||!origin().equals(r.getHeaders().get("origin")))
            return message(FORBIDDEN,"Недопустимый источник запроса");
        if("/panel/api/drop/prepare".equals(path))return prepareDrop(r);
        if("/panel/api/drop".equals(path))return receiveDrop(r);
        if(path.startsWith("/panel/api/queue-"))return queuePost(r,path);
        if(path.startsWith("/panel/api/cast-"))return castPost(r,path);
        if(!Arrays.asList("/panel/api/pair","/panel/api/logout","/panel/api/command","/panel/api/lan-test","/panel/api/remote-open","/panel/api/remote-key","/panel/api/remote-close").contains(path))
            return message(NOT_FOUND,"Не найдено");
        JSONObject body=body(r);
        if("/panel/api/pair".equals(path)){
            PanelSessions.Login login=sessions.redeem(body.optString("code",null));
            if(login==null)return message(UNAUTHORIZED,"Код не принят. Проверьте срок, попытки и число подключений.");
            Response result=json(OK,new JSONObject().put("admin",login.session.admin));
            result.addHeader("Set-Cookie",cookieHeader(login.token,PanelSessions.SESSION_MS/1000));
            dev.hck.diag.ActionTrace paired=dev.hck.diag.ActionTrace.begin(PhoneTrace::log,dev.hck.diag.ActionTrace.Channel.PANEL,11,0);paired.end(200);return result;
        }
        String token=cookie(r);PanelSessions.Session session=sessions.authenticate(token);
        if(session==null)return message(UNAUTHORIZED,"Подключите браузер");
        if(!session.allows(r.getHeaders().get("x-node01-csrf")))return message(FORBIDDEN,"Недопустимый запрос");
        if("/panel/api/logout".equals(path)){
            cast.cancelFor(session);if(queue!=null)queue.cancelFor(session.hash);
            PanelRemote remote=backend.remote();if(remote!=null)remote.closeFor(session);
            if(!sessions.logout(token))return message(INTERNAL_ERROR,"Не удалось сохранить отзыв доступа");
            Response result=json(OK,new JSONObject().put("ok",true));result.addHeader("Set-Cookie",cookieHeader("",0));return result;
        }
        if(!session.admin)return message(FORBIDDEN,"Этот браузер подключён только для просмотра");
        if(path.startsWith("/panel/api/remote-")){
            PanelRemote remote=backend.remote();
            if(remote==null||remoteClosed)return message(SERVICE_UNAVAILABLE,"Пульт недоступен");
            PanelRemote.Reply result;
            switch(path){
                case "/panel/api/remote-open":
                    if(body.length()!=1||!(body.opt("revision") instanceof String))return message(BAD_REQUEST,"Недопустимые параметры");
                    result=remote.open(session,body.optString("revision"),()->!remoteClosed&&backend.available()&&sessions.stillActive(session));break;
                case "/panel/api/remote-key":
                    Object sequence=body.opt("seq");
                    TvToolbox.Key key=TvToolbox.key(body.optString("key",null));
                    if(body.length()!=3||!(body.opt("session") instanceof String)||!(body.opt("key") instanceof String)||key==null||
                        !(sequence instanceof Number)||((Number)sequence).doubleValue()!=((Number)sequence).intValue()||
                        ((Number)sequence).intValue()<1||((Number)sequence).intValue()>1000000)
                        return message(BAD_REQUEST,"Кнопка недоступна");
                    long started=System.nanoTime();
                    result=remote.press(session,body.optString("session"),((Number)sequence).intValue(),key);
                    PhoneTrace.log("phone.tv_toolbox",key.ordinal()+1,result.status==200?1:0,Math.min(86400000L,Math.max(0,(System.nanoTime()-started)/1000000)));break;
                default:
                    if(body.length()!=1||!(body.opt("session") instanceof String))return message(BAD_REQUEST,"Недопустимые параметры");
                    result=remote.close(session,body.optString("session"));break;
            }
            return json(result.status==200?OK:result.status==409?CONFLICT:SERVICE_UNAVAILABLE,result.data);
        }
        if("/panel/api/lan-test".equals(path)){
            if(body.length()!=0)return message(BAD_REQUEST,"Недопустимые параметры теста");
            Runnable abort=BoundedHttpRunner.currentSocketAbort();
            if(abort==null)return message(SERVICE_UNAVAILABLE,"Тест недоступен");
            InputStream stream=LanProbe.sharedGate().open(abort,()->backend.available()&&sessions.stillActive(session));
            if(stream==null)return message(SERVICE_UNAVAILABLE,"LAN-тест занят. Подождите несколько секунд.");
            Response result=newFixedLengthResponse(OK,"application/octet-stream",stream,LanProbe.BYTES);
            result.addHeader("Content-Encoding","identity");
            return result;
        }
        Command command;
        try{command=Command.valueOf(body.optString("command",""));}catch(IllegalArgumentException e){return message(BAD_REQUEST,"Команда недоступна");}
        if(!backend.command(command))return message(SERVICE_UNAVAILABLE,"Операция занята или недоступна");
        return json(OK,new JSONObject().put("accepted",true));
    }
    private Response castVideo(IHTTPSession r)throws Exception{
        PanelSessions.Session session=sessions.authenticate(cookie(r));
        if(session==null)return message(UNAUTHORIZED,"Подключите браузер");
        if(!session.admin)return message(FORBIDDEN,"Недоступно");
        PanelCast.Open open=cast.open(session,r.getHeaders().get("range"),BoundedHttpRunner.currentSocketAbort());
        if(open==null)return message(SERVICE_UNAVAILABLE,"Видео пока недоступно");
        Response result=newFixedLengthResponse(open.partial?PARTIAL_CONTENT:OK,open.type,open.stream,open.end-open.start+1);
        result.addHeader("Accept-Ranges","bytes");result.addHeader("Content-Encoding","identity");
        if(open.partial)result.addHeader("Content-Range","bytes "+open.start+"-"+open.end+"/"+open.total);
        return result;
    }
    private Response castPost(IHTTPSession r,String path)throws Exception{
        PanelSessions.Session session=sessions.authenticate(cookie(r));
        if(session==null)return message(UNAUTHORIZED,"Подключите браузер");
        if(!session.admin||!session.allows(r.getHeaders().get("x-node01-csrf")))return message(FORBIDDEN,"Недоступно");
        if("/panel/api/cast-chunk".equals(path)){
            Map<String,String> h=r.getHeaders();String length=h.getOrDefault("content-length",""),id=h.getOrDefault("x-node01-cast-id","");
            if(!"application/octet-stream".equals(h.get("content-type"))||h.containsKey("transfer-encoding")||!"identity".equalsIgnoreCase(h.getOrDefault("content-encoding","identity"))||
                !length.matches("[0-9]{1,6}")||!id.matches("[0-9]{1,15}"))return message(BAD_REQUEST,"Недопустимый блок");
            long requestId=Long.parseLong(id);int bytes=Integer.parseInt(length);
            if(bytes<=0||bytes>PanelCast.CHUNK||!cast.senderAuthorized(session))return message(BAD_REQUEST,"Недопустимый блок");
            int expected=cast.expected(session,requestId);
            // A cancelled seek/request must never allocate or read another body.
            if(expected<0)return message(CONFLICT,"Запрос фрагмента устарел");
            if(bytes!=expected)return message(BAD_REQUEST,"Недопустимый блок");
            byte[] chunk=new byte[bytes];new DataInputStream(r.getInputStream()).readFully(chunk);
            if(!cast.accept(session,requestId,chunk))return message(CONFLICT,"Запрос фрагмента устарел");
            return json(OK,new JSONObject().put("ok",true));
        }
        JSONObject data=body(r),out;
        switch(path){
            case "/panel/api/cast-create":out=data.length()==0?cast.create(session):null;break;
            case "/panel/api/cast-join":out=cast.join(session,data.optString("code",""),data.optLong("bytes",-1),data.optString("type",""));break;
            case "/panel/api/cast-status":out=data.length()==0?cast.status(session):null;break;
            case "/panel/api/cast-stop":cast.cancelFor(session);out=new JSONObject().put("ok",true);break;
            default:return message(NOT_FOUND,"Не найдено");
        }
        return out==null?message(SERVICE_UNAVAILABLE,"Не удалось начать трансляцию. Проверьте код, роли и формат."):json(OK,out);
    }
    /** Independent queue authorization. The browser cannot approve a manifest,
     * inspect another session, or access the phone receipt directory. */
    private Response queuePost(IHTTPSession r,String route)throws Exception{
        PanelSessions.Session session=sessions.authenticate(cookie(r));
        if(session==null)return message(UNAUTHORIZED,"Подключите браузер");
        if(!session.admin||!session.allows(r.getHeaders().get("x-node01-csrf")))return message(FORBIDDEN,"Недопустимый запрос");
        if(queue==null)return message(SERVICE_UNAVAILABLE,"Очередь недоступна");
        Map<String,String> h=r.getHeaders();
        if(h.containsKey("transfer-encoding")||!"identity".equalsIgnoreCase(h.getOrDefault("content-encoding","identity")))return message(BAD_REQUEST,"Недопустимый формат");
        if("/panel/api/queue-upload".equals(route)){
            long size=NodeDrop.parseSize(h.get("content-length"));
            if(size<16||!"application/octet-stream".equalsIgnoreCase(h.getOrDefault("content-type","")))return message(BAD_REQUEST,"Недопустимый файл");
            if(!BoundedHttpRunner.currentSocketReadTimeout(NodeDrop.IDLE_MS))return message(SERVICE_UNAVAILABLE,"Приём недоступен");
            DropQueueWriter.Result result=queue.receive(session.hash,h.get("x-node01-queue-id"),h.get("x-node01-queue-ticket"),size,r.getInputStream(),
                BoundedHttpRunner.currentSocketAbort(),()->backend.available()&&sessions.stillActive(session));
            if(result==DropQueueWriter.Result.OK)return json(OK,new JSONObject().put("received",size));
            return message(result==DropQueueWriter.Result.CANCELLED?FORBIDDEN:result==DropQueueWriter.Result.BAD_FILE?BAD_REQUEST:CONFLICT,
                result==DropQueueWriter.Result.BAD_FILE?"Файл или контрольная сумма не совпали":"Файл не принят. Проверьте очередь на телефоне.");
        }
        JSONObject data=body(r,8192);
        if("/panel/api/queue-request".equals(route)){
            if(data.length()!=1||!(data.opt("items") instanceof JSONArray))return message(BAD_REQUEST,"Неверный список");
            JSONArray raw=data.getJSONArray("items");
            if(raw.length()<1||raw.length()>DropQueuePlan.MAX_ITEMS)return message(BAD_REQUEST,"До 10 файлов");
            List<DropQueuePlan.Entry> entries=new ArrayList<>();
            for(int i=0;i<raw.length();i++){
                JSONObject item=raw.getJSONObject(i);
                if(item.length()!=3||!(item.opt("name") instanceof String)||!(item.opt("mime") instanceof String)||!(item.opt("bytes") instanceof Number))return message(BAD_REQUEST,"Неверные параметры файла");
                Number n=(Number)item.get("bytes");long bytes=n.longValue();
                if(n.doubleValue()!=bytes)return message(BAD_REQUEST,"Неверный размер");
                entries.add(new DropQueuePlan.Entry(item.getString("name"),item.getString("mime"),bytes));
            }
            Map<String,Object> out=queue.request(session.hash,entries,()->backend.available()&&sessions.stillActive(session));
            return out==null?message(CONFLICT,"Очередь занята, недостаточно места или имя уже существует. Проверьте телефон, измените имя файла."):json(OK,new JSONObject(out));
        }
        String id=data.optString("id","");
        if(!(data.opt("id") instanceof String)||!id.matches("[A-Za-z0-9_-]{43}"))return message(BAD_REQUEST,"Неверная очередь");
        Map<String,Object> result=null;
        switch(route){
            case "/panel/api/queue-status":if(data.length()==1)result=queue.browserInfo(session.hash,id);break;
            case "/panel/api/queue-cancel":if(data.length()==1&&queue.cancelPlan(session.hash,id,false))result=queue.browserInfo(session.hash,id);break;
            case "/panel/api/queue-cancel-item":
            case "/panel/api/queue-retry":
            case "/panel/api/queue-prepare":{
                Object indexRaw=data.opt("index");if(!(indexRaw instanceof Number)||((Number)indexRaw).doubleValue()!=((Number)indexRaw).intValue())break;
                int i=((Number)indexRaw).intValue();
                if(route.equals("/panel/api/queue-cancel-item")){
                    if(data.length()==2&&queue.cancelItem(session.hash,id,i,false))result=queue.browserInfo(session.hash,id);
                }else if(route.equals("/panel/api/queue-retry")){
                    if(data.length()==2&&queue.retry(session.hash,id,i))result=queue.browserInfo(session.hash,id);
                }else if(data.length()==6&&data.opt("name") instanceof String&&data.opt("mime") instanceof String&&data.opt("sha256") instanceof String&&data.opt("bytes") instanceof Number){
                    Number n=(Number)data.get("bytes");long bytes=n.longValue();if(n.doubleValue()!=bytes)break;
                    DropQueuePlan.Grant grant=queue.prepare(session.hash,id,i,data.getString("name"),data.getString("mime"),bytes,data.getString("sha256"));
                    if(grant!=null)return json(OK,new JSONObject().put("ticket",grant.token).put("timeoutMs",NodeDrop.transferMillis(bytes)));
                }
                break;
            }
            default:return message(NOT_FOUND,"Не найдено");
        }
        return result==null?message(FORBIDDEN,"Очередь не подтверждена или устарела"):json(OK,new JSONObject(result));
    }
    /** Small, authenticated preflight avoids sending gigabytes before size/consent checks. */
    private Response prepareDrop(IHTTPSession r)throws Exception{
        PanelSessions.Session session=sessions.authenticate(cookie(r));
        if(session==null)return message(UNAUTHORIZED,"Подключите браузер");
        if(!session.admin||!session.allows(r.getHeaders().get("x-node01-csrf")))return message(FORBIDDEN,"Недопустимый запрос");
        if(drop==null)return message(SERVICE_UNAVAILABLE,"NODE Drop недоступен");
        Map<String,String> headers=r.getHeaders();
        if(headers.containsKey("transfer-encoding")||!"identity".equalsIgnoreCase(headers.getOrDefault("content-encoding","identity"))
            ||body(r).length()!=0)return message(BAD_REQUEST,"Недопустимые параметры");
        long size=NodeDrop.parseSize(headers.get("x-node01-size"));
        NodeDrop.Prepared prepared=drop.prepare(headers.get("x-node01-drop"),headers.get("x-node01-name"),size,session.hash,
            ()->backend.available()&&sessions.stillActive(session));
        if(prepared.outcome==NodeDrop.Outcome.OK)return json(OK,new JSONObject().put("ticket",prepared.ticket).put("timeoutMs",prepared.timeoutMs));
        return dropFailure(prepared.outcome);
    }
    /** File input bypasses NanoHTTPD parseBody. Read a long Content-Length directly,
     * bounded chunks only, after validated ticket/role/origin and current storage checks. */
    private Response receiveDrop(IHTTPSession r)throws Exception{
        PanelSessions.Session session=sessions.authenticate(cookie(r));
        if(session==null)return message(UNAUTHORIZED,"Подключите браузер");
        if(!session.admin||!session.allows(r.getHeaders().get("x-node01-csrf")))return message(FORBIDDEN,"Недопустимый запрос");
        if(drop==null)return message(SERVICE_UNAVAILABLE,"NODE Drop недоступен");
        Map<String,String> headers=r.getHeaders();
        long size=NodeDrop.parseSize(headers.get("content-length"));
        if(!"application/octet-stream".equalsIgnoreCase(headers.getOrDefault("content-type",""))
            ||headers.containsKey("transfer-encoding")||!"identity".equalsIgnoreCase(headers.getOrDefault("content-encoding","identity"))
            ||size<16)return message(BAD_REQUEST,"Недопустимый формат передачи");
        if(!BoundedHttpRunner.currentSocketReadTimeout(NodeDrop.IDLE_MS))return message(SERVICE_UNAVAILABLE,"Приём недоступен");
        NodeDrop.Outcome result=drop.receive(headers.get("x-node01-drop"),session.hash,size,r.getInputStream(),
            BoundedHttpRunner.currentSocketAbort(),()->backend.available()&&sessions.stillActive(session));
        return result==NodeDrop.Outcome.OK?json(OK,new JSONObject().put("received",size)):dropFailure(result);
    }
    private Response dropFailure(NodeDrop.Outcome result){
        switch(result){
            case BAD_FILE:return message(BAD_REQUEST,"Формат, имя или размер файла недопустимы");
            case LIMIT:return message(BAD_REQUEST,"Файл превышает выбранный на телефоне лимит");
            case NO_SPACE:return message(SERVICE_UNAVAILABLE,"Недостаточно места с учётом резерва на телефоне");
            case REJECTED:return message(FORBIDDEN,"Разрешите приём на телефоне и проверьте код");
            default:return message(SERVICE_UNAVAILABLE,"Файл не принят. Проверьте состояние и создайте новый код.");
        }
    }
    private static JSONObject body(IHTTPSession r)throws Exception{return body(r,256);}
    private static JSONObject body(IHTTPSession r,int limit)throws Exception{
        String type=r.getHeaders().getOrDefault("content-type","");
        int content=Integer.parseInt(r.getHeaders().getOrDefault("content-length","-1"));
        if(!"application/json".equalsIgnoreCase(type.split(";",2)[0].trim())||content<2||content>limit)throw new IOException("Invalid body");
        Map<String,String> parsed=new HashMap<>();r.parseBody(parsed);
        String raw=parsed.get("postData");
        if(raw==null||raw.getBytes(StandardCharsets.UTF_8).length!=content)throw new IOException("Invalid body");
        return new JSONObject(raw);
    }
    /** Bundle the two small scripts into one HTTP response; a busy 4-socket
     * listener cannot accidentally send the dashboard without its cast module. */
    private Response scriptAsset()throws Exception{
        try(InputStream app=assets.open("app.js");InputStream module=assets.open("cast.js");InputStream queueModule=assets.open("queue.js");ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buffer=new byte[8192];
            for(InputStream in:new InputStream[]{app,module,queueModule}){
                for(int n;(n=in.read(buffer))!=-1;){if(out.size()+n>256*1024)throw new IOException("Asset limit");out.write(buffer,0,n);}
                out.write('\n');
            }
            byte[] data=out.toByteArray();return newFixedLengthResponse(OK,"application/javascript; charset=utf-8",new ByteArrayInputStream(data),data.length);
        }
    }
    private Response asset(String name,String type)throws Exception{
        try(InputStream in=assets.open(name);ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buffer=new byte[8192];
            for(int n;(n=in.read(buffer))!=-1;){if(out.size()+n>256*1024)throw new IOException("Asset limit");out.write(buffer,0,n);}
            byte[] data=out.toByteArray();return newFixedLengthResponse(OK,type,new ByteArrayInputStream(data),data.length);
        }
    }
    private static String cookie(IHTTPSession r){
        String result=null;
        for(String entry:r.getHeaders().getOrDefault("cookie","").split(";")){
            String[] f=entry.trim().split("=",2);
            if(f.length==2&&"node01_panel".equals(f[0])){
                if(result!=null)return null;result=f[1];
            }
        }
        return result;
    }
    private static String cookieHeader(String token,long seconds){
        return "node01_panel="+token+"; Max-Age="+seconds+"; Path=/panel; Secure; HttpOnly; SameSite=Strict";
    }
    private static Response json(Response.Status status,JSONObject payload){return newFixedLengthResponse(status,"application/json; charset=utf-8",payload.toString());}
    private static Response message(Response.Status status,String message){return newFixedLengthResponse(status,"text/plain; charset=utf-8",message);}
}
