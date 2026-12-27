package dev.hck.homecinema;

import android.content.*;
import dev.hck.diag.Journal;
import dev.hck.diag.ActionTrace;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class PhoneTrace {
    static volatile File files;
    private static volatile Journal journal;
    private static final String[] METHODS={"start","stop","testSearch","stopOnlineProbe","shareProfile","startOnlineProbe","sourceCatalog","addSource","checkSources","parserLogin","openParser","discover","checkTv","cancelAdb","deploy","pair","forget","autoBoot","save","exportLogs","checkUpdate","installUpdate","profileHistory","profileCheckpoint","profileSnapshot","profilePluginHistory","profilePluginSource","torrentMode","profileBackupExport","profileBackupImport","oledScreen","testMark","panelToggle","panelRetry","panelPair","panelRevoke","panelCertificate","healthGuard","tvInspect","tvKey","tvSettings","checkTvClient","tvAppInfo","tvAppOpen","githubReportStatus","githubReportSetup","githubReportForget","githubReportPreview","githubReportSend","networkDoctor","openParserProxy","localProxyDoctor","p2pMeasure","dohDoctor","networkRouteStamp","scopedProxyStatus","scopedProxyApply","scopedProxyEmbeddedApply","scopedProxyRevert","metricsMode","personalMediaChoose","personalMediaScan","personalMediaForget","personalMediaOpen","personalMediaInspect","personalMediaStatus","dropIssue","dropCancel","dropDelete","dropShare","rootCompatibilityCheck","rootPreflight","byeDpiStatus","byeDpiStart","byeDpiTest","byeDpiStop","starterSource","tvChangeHistory","tvChangePrepare","tvChangeApply","tvChangeRestore","tvRemoteOpen","tvRemoteClose","diagnostics","pulse","requestTvLogs","scopedProxySearchCheck","networkReadiness","dropOfferToTv","dropCancelTv","autoAddSource","autoSelectConnection","diagnoseSavedAlternate","viewingCheckSnapshot","shareViewingReport","dropQueueApprove","dropQueueCancel","dropQueueCancelItem","dropQueueDelete","dropQueueShare","torrentOwnerSearch","torrentOwnerMetadata","torrentOwnerPrepare","torrentOwnerCancel","onlineOwnerSearch","onlineOwnerCancel","onlineOwnerPrepare","onlinePlaybackOffer","torrentOwnerMore","dotCardPreview","dotCardShare","dotCardClear"};
    static void init(Context c){files=c.getFilesDir();journal=Journal.open(files);Journal.installCrashHandler("phone.crash");}
    static int method(String name){for(int i=0;i<METHODS.length;i++)if(METHODS[i].equals(name))return i+1;return 0;}
    private static final Map<Long,ActionTrace> uiActions=new HashMap<>();
    private static final TraceSync traceSync=new TraceSync();
    static boolean passive(String method){
        return Arrays.asList("networkRouteStamp","scopedProxyStatus","githubReportStatus","personalMediaStatus","byeDpiStatus","tvChangeHistory","networkReadiness").contains(method);
    }
    static int targetSlot(SharedPreferences p,Object raw){
        if(!(raw instanceof String))return 0;String id=(String)raw;
        return id.matches("[0-9a-f]{32}")&&p.getString("key."+id,"").matches("[0-9a-f]{64}")?slot(p,id):0;
    }
    static synchronized long beginAction(int kind,int target){
        if(kind<0||kind>64||uiActions.size()>=16)return 0;
        ActionTrace span=ActionTrace.begin(PhoneTrace::log,ActionTrace.Channel.PHONE_ACTION,kind,target);
        uiActions.put(span.id,span);return span.id;
    }
    static synchronized long parent(Object raw){
        if(!(raw instanceof Number))return 0;long id=((Number)raw).longValue();return uiActions.containsKey(id)?id:0;
    }
    static synchronized void endAction(long id,int result){
        ActionTrace span=uiActions.remove(id);if(span!=null)span.end(result);
    }
    static synchronized void cancelActions(){
        for(ActionTrace span:uiActions.values())span.end(ActionTrace.CANCELLED);uiActions.clear();
    }
    static Map<String,Object> requestTvLogs(SharedPreferences p){
        List<String> ids=new ArrayList<>();
        for(Map.Entry<String,?> entry:p.getAll().entrySet())if(entry.getKey().startsWith("key.")&&entry.getValue() instanceof String&&
            ((String)entry.getValue()).matches("[0-9a-f]{64}"))ids.add(entry.getKey().substring(4));
        traceSync.request(ids,System.currentTimeMillis());return traceSync.status();
    }
    static Map<String,Object> traceSyncStatus(){return traceSync.status();}
    static long traceOffer(String id){return traceSync.offer(id);}
    static boolean traceComplete(String id,long token){return traceSync.complete(id,token,System.currentTimeMillis());}
    static void log(String code,long a,long b,long c){Journal j=journal;if(j!=null)j.log(code,a,b,c);}
    static void scopedSearch(Map<String,Object> result){
        String state=String.valueOf(result.get("status"));
        int code=Arrays.asList("ok","empty","backoff","stale","timeout","error","unavailable","no_sources","source_disabled","source_missing","refused","network_changed","pause_cleared","pause_unknown","local_auth","local_access_denied","local_rate_limit","local_service_unavailable","local_http_rejected").indexOf(state)+1;
        long count=result.get("count") instanceof Number?((Number)result.get("count")).longValue():-1;
        long elapsed=result.get("elapsedMs") instanceof Number?((Number)result.get("elapsedMs")).longValue():0;
        log("phone.scoped_search",code,count,elapsed);
        if("backoff".equals(state)){
            int dispatch=Boolean.TRUE.equals(result.get("searchDispatched"))?2:
                Boolean.FALSE.equals(result.get("searchDispatched"))?1:0;
            log("phone.scoped_failure",ProwlarrFailureEvidence.Category.diagnosticCode(result.get("failureCategory")),dispatch,0);
        }
    }
    static void sourceProbe(SourceRouteChoice.Result result,Boolean searchDispatched){
        for(SourceRouteChoice.Attempt attempt:result.attempts)
            log("phone.source_probe",attempt.profile,attempt.code(),attempt.elapsedMs);
        log("phone.source_probe_result",result.state.ordinal()+1,result.attempts.size(),
            searchDispatched==null?0:searchDispatched?2:1);
    }
    static void scopedRoute(Map<String,Object> report){
        Object sources=report.get("sources");
        if(!(sources instanceof List))return;
        int total=0,ready=0,reasons=0;
        for(Object value:(List<?>)sources){
            if(!(value instanceof Map))continue;
            Map<?,?> row=(Map<?,?>)value;total++;
            if(Boolean.TRUE.equals(row.get("embeddedEligible")))ready++;
            String reason=String.valueOf(row.get("embeddedReason"));
            if("engine_unavailable".equals(reason))reasons|=1;
            else if("route_conflict".equals(reason))reasons|=2;
            else if("origin_unconfirmed".equals(reason))reasons|=4;
            if(row.get("retryAfterSeconds") instanceof Number)reasons|=8;
        }
        log("phone.scoped_route",total,ready,reasons);
    }
    static void moduleMetrics(Map<String,Object> measurement){
        Object raw=measurement.get("moduleMetrics");
        Map<?,?> modules=raw instanceof Map?(Map<?,?>)raw:Collections.emptyMap();
        for(String name:ModuleMetrics.NAMES){
            Object value=modules.get(name);
            Map<?,?> row=value instanceof Map?(Map<?,?>)value:Collections.emptyMap();
            log("phone."+name+"_load",numeric(row,"rssMb"),numeric(row,"cpu"),numeric(row,"count"));
        }
    }
    private static long numeric(Map<?,?> row,String key){
        Object v=row.get(key);return v instanceof Number?Math.round(((Number)v).doubleValue()):-1;
    }
    static int category(String value,String... names){
        for(int i=0;i<names.length;i++)if(value.startsWith(names[i]))return i+1;
        return 0;
    }
    private static final String[] HUB_EVENTS={"Запрошен запуск","Ошибка профиля","Ошибка проверки","Обнаружение в сети","mDNS недоступен","HTTPS готов","Локальная сеть пропала","Локальная сеть изменилась","Один повтор Prowlarr","Сетевой адрес TorrServer","Не удалось открыть HTTPS","TorrServer не отвечает","TorrServer запущен","Ошибка запуска TorrServer","Служба остановлена","Проверка ASP.NET 10","Lampac Core отвечает","ADB: ","Один повтор Lampac"};
    private static final String[] ADB_STAGES={"Сопряжение ADB","Проверка сетевого порта","Подключение ADB","ADB подключён","Передача APK","Установка APK","Привязка профиля","Запуск Lampa","Готово","Ошибка"};
    private static final String[] PARSER_STATES={"Выключен","Подготовка","Распаковка Alpine","Проверка PRoot","Загрузка и установка Prowlarr","Запуск Prowlarr","API отвечает","API временно не отвечает","Повтор запуска","Ошибка запуска","Linux не запустился","Освободите","Порт","Не удалось","Ошибка","Ожидаем Linux-среду","Ожидаем установку системных пакетов","DNS Linux:"};
    private static final String[] ONLINE_STATES={"Выключен","Проверяем ресурсы","Нужно не менее","Alpine не готова","Устанавливаем ASP.NET","ASP.NET 10:","ASP.NET 10 не установлен","Порт локальной пробы","Проверяем ASP.NET","Распаковываем","Запускаем Lampac","Lampac запущен","Lampac: API","Lampac остановился","Онлайн остановлен","Онлайн: ошибка","Онлайн: порт","Ожидаем Linux-среду","Ожидаем установку системных пакетов","Распаковка Alpine","Проверка PRoot","DNS Linux:"};
    static void event(String value){
        int code=category(value,HUB_EVENTS);
        if(code==18)log("phone.adb",category(value.substring(5),ADB_STAGES),0,0);
        else log("phone.service",code,0,0);
    }
    static int parser(String s){return category(s,PARSER_STATES);}
    static int online(String s){return category(s,ONLINE_STATES);}
    static synchronized int slot(SharedPreferences p,String id){
        int slot=p.getInt("trace.slot."+id,0);if(slot>0)return slot;
        int next=p.getInt("trace.nextSlot",1);if(next>128)return 0;
        if(p.edit().putInt("trace.slot."+id,next).putInt("trace.nextSlot",next+1).commit())return next;
        return 0;
    }
    static void writeReport(Context c,OutputStream out)throws IOException{
        File root=files;if(root==null)throw new IOException("not ready");
        String version="unknown";try{version=c.getPackageManager().getPackageInfo(c.getPackageName(),0).versionName;}catch(Exception ignored){}
        String header="NODE01 diagnostics v1 | "+version+" | Android API "+android.os.Build.VERSION.SDK_INT+"\n"+
            "Phone columns: unix_ms sequence code a b c\nTV columns: slot received_unix_ms tv_unix_ms sequence code a b c\n"+
            "Methods: "+String.join(", ",METHODS)+"\nHub events: "+String.join(", ",HUB_EVENTS)+"\n"+
            "ADB: "+String.join(", ",ADB_STAGES)+"\nParser: "+String.join(", ",PARSER_STATES)+"\nOnline: "+String.join(", ",ONLINE_STATES)+"\n"+
            "Actions: discover, prepare, check port, catalog, check sources, search, stop services, stop online, start online, start server, open sources, doctor, save, restore, add extension, export, import, profile, journal, update, request TV logs, confirmation. 0=other UI action.\n"+
            "Correlated operations: *_begin a=opaque operation ID, b=allowlisted action/method, c=parent action ID (phone.call/tv.call) or anonymized TV slot (phone.action). *_end a=same ID, b=1 callback returned (not playback/render proof), 2 error, 3 cancel, 4 rejected, 5 not implemented, 6 response observed, 7 no response confirmed, 8 event handled, 9 ignored, 100–599 HTTP response status; c=duration ms. phone.call_target a=operation ID, b=slot. TV action: 1–13 existing click categories, 14 generic actionable control, 100+Android key code; TV call: b=existing route enum. Panel action codes: 1=command, 2=logout, 3=LAN test, 4=Drop prepare, 5=Drop receive, 6=cast create, 7=cast join, 8=cast stop, 9=pulse, 10=logs, 11=successful pairing. TV action 300=explicit journal sync. HTTP responses do not prove device or player success. Phone page b=OmniPage enum index+1.\n"+
            "TV click: main,movie,tv,search,favorite,history,settings,play,online,torrent,book,like,back; media: loadstart,loadedmetadata,play,playing,pause,waiting,stalled,seeking,seeked,ended,error,resize.\n"+
            "Search result: a=0 success 1 unavailable 2 no sources 3 busy 4 upstream timeout 5 search API error 6 partial 7 local source-list timeout 8 local source-list API error 9 indexer backoff 10 restored route 11 pending route 12 denied local access 13 malformed API; b=returned rows (-1 unknown), c=duration ms. search_groups: requested groups, answered API groups, timed-out groups; remaining groups failed/busy. search_http: group ordinal, HTTP status (0 no response), duration ms; search_projection: ephemeral request token, field 1=input 2=unique inline 3=unique converted 4=duplicates 5=invalid 6=conversion failed 7=skipped 8=attempts, count; content_attempt: random player attempt label, 1=start 2=reported frames 3=decoded 4=failed 5=unverified 6=cancelled, player duration ms; content_stages: label, flags manifest=1 playlist=2 fragment=4 matched element=8, format 1=MP4 2=HLS; content_size: label, width, height; content_error: label, numeric reason, HTTP status; diag_attempt: random local sample label, 1=start 2=presented 3=decoded 4=failed 5=unverified 6=cancelled, elapsed ms; search_health: enabled sources, blocked count (-1 unknown), stage 1 before/2 after; search_trace: ephemeral request token, phase 1=start 2=end, local duration ms (0 on start); tv.request search status 206=partial (HTTP transport 200), 408=TV gateway timeout, 424=Prowlarr source backoff, 502=local parser/search API error, 504=upstream timeout. TV quality: actual width height; quality_requested: selected height (not actual); buffer: reason 1=startup 2=waiting 3=seek, duration_ms, phase 1=begin 2=playing 3=cancel; player_phase: 1=create 2=start 3=ready 4=destroy 5=external; play_route: engine 1=HTML video 2=HLS.js 3=HLS parser/native 4=DASH 5=MPEG TS 6=embedded, format 0=unknown 1=direct 2=HLS 3=DASH, flags; media_error: HTML media code, reason 0=unknown 1=CORS/access 2=TLS 3=network 4=codec 5=unsupported format; media_http/media_console: numeric HTTP/network status or browser reason; media: event elapsed_sec error_code; request: route 1=search 2=online.js 3=events 4=lifeevents 5=externalids 6=withsearch 7=VK 8=Rutube 9=Rutube play 10=unknown 11=LAN test failure, duration_ms, status; lan_test: bytes, body_ms, setup_ms (success); test_mark: 1=start 2=end, network bitmask, fresh TVs; panel_command: 1=start online 2=stop online 3=retry parser 4=retry torrent 5=restart online 6=restart parser 7=restart torrent 8/9=autoboot on/off 10/11=Rust metrics on/off 12/13=Rust torrent metadata on/off, accepted 1/0; panel_tls: success 1/0, stage 1=identity 2=bind; metrics: RAM free MB, app CPU%, battery °C; metrics_io: disk free MB, rx Mbps, tx Mbps; metrics_backend: 1=Rust 0=Java -1=unknown; metrics_memory: RSS MiB, visible process count, low memory 1/0/-1; torr_load/parser_load/online_load: grouped RSS MiB, CPU% of all cores, observed process count (-1 unavailable); network bitmask 1=active 2=HTTPS 4=Torr 8=parser 16=online.\n"+
            "Crash: 1=OOM 2=state 3=security 4=null 5=IO 6=other; own frame hash and source line, never exception message.\n"+
            "Network doctor (phone.net_doctor): stage 0=policy, 1=Android DNS, 2=Android HTTPS, 3=guest DNS, 4=guest HTTPS, 5=guest IPv4 HTTPS, 6=guest IPv6 HTTPS, 7=Android independent HTTPS, 8=guest independent HTTPS, 9=guest direct comparison, 10=guest local SOCKS5 comparison. Policy b: 1 plain default DNS, 2 no default, 3 VPN unverified, 4 private DNS, 5 system proxy, 6 no compatible DNS, 7 unknown, 8 changed; c flags VPN=1 private DNS=2 proxy=4 validated=8 Wi-Fi=16 Ethernet=32 cellular=64. Stage b: 1 success, 2 unavailable, 3 DNS, 4 connect, 5 timeout, 6 TLS, 7 HTTP non-success, 8 other, 9 changed, 10 busy, 11 local SOCKS handshake failure; c: DNS answer family bits, HTTPS HTTP code, or unavailable reason 1=no default 2=no guest 3=policy 4=resolver mismatch 5=tool missing 6=interrupted 7=no family for Alpine (5/6), 8=NODE01 service unavailable; guest HTTPS timeout/other detail checkpoint 0=unknown 1=DNS 2=TCP 3=TLS 4=HTTP started (stage 10 TCP is to local SOCKS5 only; DNS checkpoint 1 not valid); else 0.\n"+
            "DoH manual neutral A test: phone.doh_test a=operator 1 Cloudflare 2 Google, b=1 A answer 2 no A answer 3 HTTP error 4 transport error 5 malformed 6 unavailable; c=DNS rcode for b2, HTTP status for b3, else 0.\n"+
            "P2P manual sample: phone.p2p_test a=manual label 0 current/1 A/2 B, b=1 no active 2 multiple 3 complete 4 changed 5 unavailable 6 API error 7 interrupted, c=elapsed ms (0 if not complete). phone.p2p_transfer a=useful KiB (bounded), b=elapsed ms, c=active peers observed. No content identity or network route proof. phone.p2p_reason a=label, b=1 no active 2 multiple 3 complete 4 changed 5 unconfirmed 6 invalid response 7 interrupted 8 server stopped 9 starting 10 no network 11 unhealthy 12 deferred 13 API auth 14 API unreachable 15 API HTTP error, c=0.\n"+
            "Cinema owner failure: operation 1=torrent search 2=more 3=metadata 4=prepare 5=online search 6=prepare 7=offer; status 1=TV unready 2=upgrade 3=parser unready 4=route pending 5=no sources 6=disabled 7=backoff 8=busy 9=auth 10=malformed 11=timeout 12=search error 13=unavailable 14=torrent unready 15=metadata error 16=media unavailable 17=online unready 18=unsupported source 19=partial. c=0.\n"+
            "Scoped search: phone.scoped_search a=1 found 2 empty 3 backoff 4 stale 5 timeout 6 error 7 unavailable 8 no sources 9 disabled 10 removed 11 refused 12 network or service changed 13 pause cleared (no search), 14 pause status unknown, 15 local API auth, 16 local API denied, 17 local API rate limit, 18 local API 5xx, 19 local API rejected, b=result count (-1 unknown), c=elapsed ms. No query or source identity. phone.scoped_failure: a=0 unknown 1 DNS 2 connect 3 timeout 4 TLS 5 auth 6 rate limit 7 access denied 8 upstream, b=0 not observed 1 local search not invoked 2 local search invoked (not external proof), c=0. Correlated redacted local warning only. phone.source_probe (explicit TLS-only preflight): a=profile (-1 system, 0..4 native, 6/7 scoped DNS), b=10*phase+outcome (phase 1 unknown 2 DNS 3 remote TCP 4 local relay 5 TLS 6 complete; outcome 1 OK 2 DNS 3 TCP 4 TLS transport 5 certificate 6 unknown 7 changed 8 timeout), c=elapsed ms. phone.source_probe_result: a=outcome, b=completed attempt count, c=0 unknown 1 local search not invoked 2 invoked. Neither event proves an external search. phone.scoped_route: a=selectable rows, b=embedded eligible rows, c=reason bitmask 1=engine unavailable 2=route conflict 4=origin unconfirmed 8=active cooldown.\n"+
            "Numeric enum index starts at 1; 0 means unknown. No raw queries, titles, URLs, credentials or device IDs.\n";
        out.write(header.getBytes(StandardCharsets.UTF_8));
        out.write("\n[PHONE]\n".getBytes(StandardCharsets.UTF_8));out.write(journal.snapshot().getBytes(StandardCharsets.UTF_8));
        Map<String,Object> sync=traceSyncStatus();out.write(("\nTV explicit sync: requested at "+sync.get("traceRequestedAt")+", completed at "+sync.get("traceCompletedAt")+", received "+sync.get("traceReceived")+"/"+sync.get("traceExpected")+", pending "+sync.get("tracePending")+" (zero time means no confirmed request/completion).\n").getBytes(StandardCharsets.UTF_8));
        out.write("\n[TV]\n".getBytes(StandardCharsets.UTF_8));String remote=Journal.remoteSnapshot(root);out.write((remote.isEmpty()?"No TV events received yet.\n":remote).getBytes(StandardCharsets.UTF_8));
    }
    private static Map<String,Object> pulseCache=Collections.emptyMap();
    private static long pulseAt=-1;
    private static final Object PULSE_LOCK=new Object();
    static Map<String,Object> pulse(Context c){
        synchronized(PULSE_LOCK){
        boolean enabled=Hub.prefs(c).getBoolean("nativeMetrics",true);
        if(!enabled)return PulseReport.unavailable("Rust отключён. Полный журнал доступен отдельно.");
        long now=android.os.SystemClock.elapsedRealtime();
        if(pulseAt>=0&&now>=pulseAt&&now-pulseAt<3000)return pulseCache;
        Journal j=journal;if(j==null)return PulseReport.unavailable("Журнал ещё не готов.");
        try{pulseCache=PulseReport.analyze(j.pulseSnapshot(),System.currentTimeMillis(),true);}
        catch(IOException e){pulseCache=PulseReport.unavailable("Не удалось прочитать журнал.");}
        pulseAt=now;
        return pulseCache;
        }
    }
    static void cinemaFailure(String method,Object raw){
        if(!(raw instanceof Map))return;
        int[] event=DotFailureCard.ownerFailure(method,((Map<?,?>)raw).get("status"));
        if(event!=null)log("phone.cinema_failure",event[0],event[1],0);
    }
    static DotFailureCard latestFailure(long now,long clearedThrough)throws IOException{
        Journal j=journal;
        if(j==null)throw new IOException("journal unavailable");
        return DotFailureCard.latest(j.pulseSnapshot(),now,clearedThrough);
    }
    static byte[] report(Context c)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();writeReport(c,out);return out.toByteArray();
    }
    static synchronized File export(Context c)throws IOException{
        File dir=new File(c.getCacheDir(),"diagnostics");if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException();
        File target=new File(dir,"NODE01-diagnostics.txt"),tmp=new File(dir,"NODE01-diagnostics.tmp");
        try(OutputStream out=new FileOutputStream(tmp)){writeReport(c,out);}
        java.nio.file.Files.move(tmp.toPath(),target.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return target;
    }
}
