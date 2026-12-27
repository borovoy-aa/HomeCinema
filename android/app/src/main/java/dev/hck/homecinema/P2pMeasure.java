package dev.hck.homecinema;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.BooleanSupplier;
import org.json.*;
import dev.hck.diag.ReadBudget;

/** Manual two-snapshot observation of the owned TorrServer, not a download or
 * search. Torrent names, links, file paths and credentials never enter the result or journal.
 * A private hash fingerprint binds the two in-memory snapshots; it is never exported.
 * The API body is bounded and discarded. */
final class P2pMeasure {
    static final int NO_ACTIVE=1,MULTIPLE=2,COMPLETE=3,CHANGED=4,UNAVAILABLE=5,ERROR=6,INTERRUPTED=7;
    static final int WAIT_MS=3000, MAX_ROWS=128, MAX_PEERS=100000, MAX_HTTP_BYTES=512*1024;
    static final long MAX_COUNTER=1L<<50;
    // Additional typed cause keeps the stable status codes used in journals.
    private static final String[] REASONS={"","no_active","multiple","complete","changed","unavailable","invalid_response",
        "interrupted","server_stopped","server_starting","wait_network","server_unhealthy","server_deferred",
        "endpoint_auth","endpoint_unreachable","endpoint_http","server_disabled"};
    static int reasonCode(Map<String,Object> report){
        Object reason=report.get("reason");for(int i=1;i<REASONS.length;i++)if(REASONS[i].equals(reason))return i;return 0;
    }
    private static final class ProbeFailure extends IOException {
        final String reason;
        ProbeFailure(String reason){super("TorrServer probe failed");this.reason=reason;}
    }
    interface Reader{Sample read()throws Exception;}
    interface Sleeper{void sleep()throws InterruptedException;}
    private P2pMeasure(){}
    static int label(Object value){
        if(!(value instanceof Number))return -1;Number n=(Number)value;
        return n.doubleValue()==n.longValue()&&n.longValue()>=0&&n.longValue()<=2?n.intValue():-1;
    }
    static final class Sample{
        final int active,peers,seeders,metadata,stat;
        final long useful,stamp,size,preloaded,target;
        private final byte[] identity;
        Sample(int active,int peers,int seeders,long useful,long stamp,long size,int metadata,int stat,long preloaded,long target,byte[] identity){
            this.active=active;this.peers=peers;this.seeders=seeders;this.useful=useful;this.stamp=stamp;this.size=size;
            this.metadata=metadata;this.stat=stat;this.preloaded=preloaded;this.target=target;this.identity=identity;
        }
        // Unknown/invalid identifiers must not certify a transfer.
        boolean same(Sample other){
            return identity!=null&&other.identity!=null&&java.security.MessageDigest.isEqual(identity,other.identity);
        }
    }
    private static long number(JSONObject row,String key,long max,boolean required)throws IOException{
        if(!row.has(key)&&!required)return 0; // omitempty in MatriX.152
        Object raw=row.opt(key);
        if(!(raw instanceof Number))throw new IOException("Invalid numeric field");
        Number n=(Number)raw;long v=n.longValue();
        if(n.doubleValue()!=v||v<0||v>max)throw new IOException("Invalid value");
        return v;
    }
    static Sample project(String body)throws IOException,JSONException{
        JSONTokener input=new JSONTokener(body);
        Object parsed=input.nextValue();
        if(!(parsed instanceof JSONArray)||input.nextClean()!=0)throw new IOException("Invalid torrent list");
        JSONArray rows=(JSONArray)parsed;
        if(rows.length()>MAX_ROWS)throw new IOException("Too many torrent rows");
        int active=0,peers=0,seeders=0,metadata=0,state=-1;long useful=0,stamp=0,size=0,preloaded=0,target=0;byte[] identity=null;
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.getJSONObject(i);
            int stat=(int)number(row,"stat",5,true);
            if(stat>=4)continue; // closed / in DB
            active++;
            peers=Math.addExact(peers,(int)number(row,"active_peers",MAX_PEERS,false));
            seeders=Math.addExact(seeders,(int)number(row,"connected_seeders",MAX_PEERS,false));
            useful=Math.addExact(useful,number(row,"bytes_read_useful_data",MAX_COUNTER,false));
            if(peers>MAX_PEERS||seeders>MAX_PEERS||useful>MAX_COUNTER)throw new IOException("Counter limit");
            if(active==1){
                stamp=number(row,"timestamp",4000000000L,true);
                size=number(row,"torrent_size",MAX_COUNTER,false);
                state=stat;
                String hash=row.optString("hash","");
                if(hash.matches("[a-fA-F0-9]{40}"))try{
                    identity=java.security.MessageDigest.getInstance("SHA-256").digest(hash.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII));
                }catch(java.security.NoSuchAlgorithmException impossible){throw new IOException("Identity unavailable");}
                // MatriX.152 only emits FileStats from Torrent.Info()!=nil.
                // A known size alone may be persisted metadata from an old session.
                JSONArray files=row.optJSONArray("file_stats");
                metadata=files!=null&&files.length()>0?2:stat==0||stat==1?1:0;
                preloaded=number(row,"preloaded_bytes",MAX_COUNTER,false);
                target=number(row,"preload_size",MAX_COUNTER,false);
            }
        }
        return new Sample(active,peers,seeders,useful,stamp,size,metadata,state,preloaded,target,active==1?identity:null);
    }
    static Sample fetch(URL endpoint,String pass)throws Exception{
        // Caller is the current owned Hub/port. No user input can select a URL.
        if(endpoint==null||!"http".equals(endpoint.getProtocol())||endpoint.getUserInfo()!=null||
            endpoint.getQuery()!=null||endpoint.getRef()!=null||!"/torrents".equals(endpoint.getPath())||
            !endpoint.getHost().matches("[0-9.]+")||endpoint.getPort()<1||
            pass==null||pass.isEmpty())throw new IOException("Invalid local endpoint");
        HttpURLConnection c=(HttpURLConnection)endpoint.openConnection(Proxy.NO_PROXY);
        c.setRequestMethod("POST");c.setConnectTimeout(1200);c.setReadTimeout(1200);
        c.setInstanceFollowRedirects(false);c.setUseCaches(false);c.setDoOutput(true);
        c.setRequestProperty("Content-Type","application/json");
        c.setRequestProperty("Authorization","Basic "+Base64.getEncoder().encodeToString(
            ("home:"+pass).getBytes(StandardCharsets.UTF_8)));
        try{
            byte[] payload="{\"action\":\"list\"}".getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(payload.length);
            try(OutputStream out=c.getOutputStream()){out.write(payload);}
            int response=c.getResponseCode();
            if(response==401||response==403)throw new ProbeFailure("endpoint_auth");
            if(response!=200)throw new ProbeFailure("endpoint_http");
            try{return project(ReadBudget.text(c.getInputStream(),MAX_HTTP_BYTES,ReadBudget.deadline(2500)));}
            catch(SocketTimeoutException timeout){throw new ProbeFailure("endpoint_unreachable");}
            catch(Exception malformed){throw new ProbeFailure("invalid_response");}
        }catch(ProbeFailure typed){throw typed;}
        catch(IOException unavailable){throw new ProbeFailure("endpoint_unreachable");}
        finally{c.disconnect();}
    }
    static Map<String,Object> report(int label,int status,Sample before,Sample after,long elapsed){
        return report(label,status,before,after,elapsed,status>=1&&status<=7?REASONS[status]:"unavailable");
    }
    static Map<String,Object> unavailable(int label,String reason){return report(label,UNAVAILABLE,null,null,0,reason);}
    private static Map<String,Object> report(int label,int status,Sample before,Sample after,long elapsed,String reason){
        if(!Arrays.asList(REASONS).contains(reason)||reason.isEmpty())reason="unavailable";
        Map<String,Object> r=new LinkedHashMap<>();r.put("label",label);r.put("status",status);r.put("reason",reason);
        List<Map<String,Object>> rows=new ArrayList<>();r.put("rows",rows);
        Sample observed=after!=null?after:before;
        String summary;
        switch(status){
            case NO_ACTIVE:summary="TorrServer отвечает. Сейчас нет активной раздачи.";break;
            case MULTIPLE:summary="Активно несколько раздач. Для сопоставимого теста оставьте одну.";break;
            case COMPLETE:
                long delta=after.useful-before.useful;
                r.put("bytes",delta);r.put("elapsedMs",elapsed);r.put("peers",after.peers);
                r.put("metadataState",after.metadata);r.put("transferState",after.stat);
                r.put("preloadedBytes",after.preloaded);r.put("preloadTarget",after.target);
                // Counters describe this finite observation, not the cause of
                // a stalled download. A reached preload target isn't full-file
                // cache proof, and a positive counter isn't a TV frame proof.
                if(delta>0)summary="За время замера получены новые полезные P2P-данные.";
                else if(after.metadata==1)summary="Ожидаем метаданные раздачи; новых полезных данных за замер не наблюдалось.";
                else if(after.target>0&&after.preloaded>=after.target)summary="Целевой объём предзагрузки набран; новых полезных данных за замер не наблюдалось.";
                else if(after.peers==0)summary="В конце замера активных пиров не наблюдалось; прироста полезных данных нет.";
                else summary="Пиры есть, но новых полезных данных за время замера не наблюдалось.";
                row(rows,"Метаданные",after.metadata==2?"Получены":after.metadata==1?"Ожидаются":"Не подтверждены",after.metadata==2?"ok":"warn");
                if(after.target>0)row(rows,"Предзагрузка",String.format(Locale.ROOT,"%.2f из %.2f МиБ",after.preloaded/1048576.0,after.target/1048576.0),after.preloaded>=after.target?"ok":"warn");
                else if(after.stat==2)row(rows,"Предзагрузка","Выполняется; размер не подтверждён","warn");
                row(rows,"Активные пиры",before.peers+" → "+after.peers,"ok");
                row(rows,"Подключённые сиды",before.seeders+" → "+after.seeders,"ok");
                row(rows,"Новые полезные данные",String.format(Locale.ROOT,"%.2f МиБ · %.2f Мбит/с за %.1f с",delta/1048576.0,delta*8.0/(elapsed*1000.0),elapsed/1000.0),delta>0?"ok":"warn");
                break;
            case CHANGED:summary="Сеть, процесс или контрольная раздача изменились. Сравнение отменено.";break;
            case INTERRUPTED:summary="Проверка прервана.";break;
            case ERROR:
                if("endpoint_auth".equals(reason))summary="TorrServer отклонил локальную авторизацию.";
                else if("endpoint_unreachable".equals(reason))summary="Локальный API TorrServer не ответил.";
                else if("endpoint_http".equals(reason))summary="Локальный API TorrServer вернул ошибку.";
                else summary="TorrServer вернул неполный или некорректный ответ.";
                break;
            default:
                switch(reason){
                    case "server_disabled":summary="Передача торрентов выключена владельцем. Включите её в настройках кино.";break;
                    case "server_stopped":summary="Сервер NODE01 выключен. Запустите его.";break;
                    case "server_starting":summary="TorrServer ещё запускается. Дождитесь готовности.";break;
                    case "wait_network":summary="Нет подтверждённого сетевого подключения.";break;
                    case "server_unhealthy":summary="TorrServer не готов. Проверьте состояние сервера.";break;
                    case "server_deferred":summary="Защита ресурсов отложила запуск TorrServer.";break;
                    default:summary="Готовность TorrServer или сети не подтверждена.";
                }
        }
        if(status!=COMPLETE&&observed!=null)row(rows,"Активные раздачи",Integer.toString(observed.active),"warn");
        String context=label==1?"Вариант A (метка пользователя)":label==2?"Вариант B (метка пользователя)":"Текущая сеть";
        r.put("summary",label==0?summary:context+" · "+summary);
        r.put("note","Проверяется одна уже активная раздача; принадлежность выбранному ТВ и показ кадра не подтверждаются. Новая загрузка не запускается. Нулевой прирост за короткий замер может быть связан с кэшем, ожиданием данных или отсутствием активного чтения; это не доказывает блокировку. Набранная предзагрузка не подтверждает кэш всего файла.");
        return r;
    }
    private static void row(List<Map<String,Object>> rows,String name,String detail,String level){
        Map<String,Object> m=new LinkedHashMap<>();m.put("name",name);m.put("detail",detail);m.put("level",level);rows.add(m);
    }
    static Map<String,Object> run(int label,Reader reader,BooleanSupplier unchanged){
        return run(label,reader,unchanged,()->Thread.sleep(WAIT_MS),System::nanoTime);
    }
    static Map<String,Object> run(int label,Reader reader,BooleanSupplier unchanged,Sleeper sleep,java.util.function.LongSupplier nanos){
        Sample first=null,second=null;
        if(label(label)<0||!unchanged.getAsBoolean())return report(label,UNAVAILABLE,null,null,0);
        try{
            if(Thread.currentThread().isInterrupted())return report(label,INTERRUPTED,null,null,0);
            first=reader.read();long started=nanos.getAsLong();
            if(!unchanged.getAsBoolean())return report(label,CHANGED,first,null,0);
            if(first.active==0)return report(label,NO_ACTIVE,first,null,0);
            if(first.active!=1)return report(label,MULTIPLE,first,null,0);
            if(first.identity==null)return report(label,CHANGED,first,null,0);
            sleep.sleep();
            if(!unchanged.getAsBoolean())return report(label,CHANGED,first,null,0);
            second=reader.read();long elapsed=(nanos.getAsLong()-started)/1000000L;
            if(!unchanged.getAsBoolean())return report(label,CHANGED,first,second,0);
            // A second snapshot with multiple active tasks is unambiguously
            // non-attributable. Never expose aggregate bytes as one transfer.
            if(second.active>1)return report(label,MULTIPLE,first,second,0);
            if(second.active!=1||first.stamp<=0||second.stamp!=first.stamp||
                !first.same(second)||(first.size!=second.size&&!(first.metadata!=2&&second.metadata==2))||second.useful<first.useful||elapsed<2500||elapsed>10000)
                return report(label,CHANGED,first,second,0);
            return report(label,COMPLETE,first,second,elapsed);
        }catch(InterruptedException e){Thread.currentThread().interrupt();return report(label,INTERRUPTED,first,second,0);}
        catch(Exception e){
            if(Thread.currentThread().isInterrupted())return report(label,INTERRUPTED,first,second,0);
            if(!unchanged.getAsBoolean())return report(label,CHANGED,first,second,0);
            return report(label,ERROR,first,second,0,e instanceof ProbeFailure?((ProbeFailure)e).reason:"invalid_response");
        }
    }
}
