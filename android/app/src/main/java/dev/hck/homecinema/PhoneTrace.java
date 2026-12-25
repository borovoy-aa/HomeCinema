package dev.hck.homecinema;

import android.content.*;
import dev.hck.diag.Journal;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class PhoneTrace {
    static volatile File files;
    private static volatile Journal journal;
    private static final String[] METHODS={"start","stop","testSearch","stopOnlineProbe","shareProfile","startOnlineProbe","sourceCatalog","addSource","checkSources","parserLogin","openParser","discover","checkTv","cancelAdb","deploy","pair","forget","autoBoot","save","exportLogs","checkUpdate","installUpdate","profileHistory","profileCheckpoint","profileSnapshot","profilePluginHistory","profilePluginSource","torrentMode","profileBackupExport","profileBackupImport","oledScreen","testMark","panelToggle","panelRetry","panelPair","panelRevoke","panelCertificate","healthGuard","tvInspect","tvKey","tvSettings","checkTvClient","tvAppInfo","tvAppOpen","githubReportStatus","githubReportSetup","githubReportForget","githubReportPreview","githubReportSend","networkDoctor","openParserProxy","localProxyDoctor","p2pMeasure","dohDoctor","networkRouteStamp","scopedProxyStatus","scopedProxyApply","scopedProxyEmbeddedApply","scopedProxyRevert","scopedProxySearchCheck"};
    static void init(Context c){files=c.getFilesDir();journal=Journal.open(files);Journal.installCrashHandler("phone.crash");}
    static int method(String name){for(int i=0;i<METHODS.length;i++)if(METHODS[i].equals(name))return i+1;return 0;}
    static void log(String code,long a,long b,long c){Journal j=journal;if(j!=null)j.log(code,a,b,c);}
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
            "Actions: discover, prepare, check port, catalog, check sources, search, stop services, stop online, start online, start server, open sources, doctor, save, restore, add extension, export, import, profile, journal.\n"+
            "TV click: main,movie,tv,search,favorite,history,settings,play,online,torrent,book,like,back; media: loadstart,loadedmetadata,play,playing,pause,waiting,stalled,seeking,seeked,ended,error,resize.\n"+
            "Search result: a=0 success 1 unavailable 2 no sources 3 busy 4 upstream timeout 5 search API error 6 partial 7 local source-list timeout 8 local source-list API error 9 indexer backoff; b=returned rows (-1 unknown), c=duration ms. search_groups: requested groups, answered API groups, timed-out groups; remaining groups failed/busy. search_http: group ordinal, HTTP status (0 no response), duration ms; search_health: enabled sources, blocked count (-1 unknown), stage 1 before/2 after; search_trace: ephemeral request token, phase 1=start 2=end, local duration ms (0 on start); tv.request search status 206=partial (HTTP transport 200), 408=TV gateway timeout, 424=Prowlarr source backoff, 502=local parser/search API error, 504=upstream timeout. TV quality: actual width height; quality_requested: selected height (not actual); buffer: reason 1=startup 2=waiting 3=seek, duration_ms, phase 1=begin 2=playing 3=cancel; player_phase: 1=create 2=start 3=ready 4=destroy 5=external; play_route: engine 1=HTML video 2=HLS.js 3=HLS parser/native 4=DASH 5=MPEG TS 6=embedded, format 0=unknown 1=direct 2=HLS 3=DASH, flags; media_error: HTML media code, reason 0=unknown 1=CORS/access 2=TLS 3=network 4=codec 5=unsupported format; media_http/media_console: numeric HTTP/network status or browser reason; media: event elapsed_sec error_code; request: route 1=search 2=online.js 3=events 4=lifeevents 5=externalids 6=withsearch 7=VK 8=Rutube 9=Rutube play 10=unknown 11=LAN test failure, duration_ms, status; lan_test: bytes, body_ms, setup_ms (success); test_mark: 1=start 2=end, network bitmask, fresh TVs; panel_command: 1=start online 2=stop online 3=retry parser 4=retry torrent 5=restart online 6=restart parser 7=restart torrent 8/9=autoboot on/off 10/11=Rust metrics on/off 12/13=Rust torrent metadata on/off, accepted 1/0; panel_tls: success 1/0, stage 1=identity 2=bind; metrics: RAM free MB, app CPU%, battery °C; metrics_io: disk free MB, rx Mbps, tx Mbps; metrics_backend: 1=Rust 0=Java -1=unknown; metrics_memory: RSS MiB, visible process count, low memory 1/0/-1; torr_load/parser_load/online_load: grouped RSS MiB, CPU% of all cores, observed process count (-1 unavailable); network bitmask 1=active 2=HTTPS 4=Torr 8=parser 16=online.\n"+
            "Crash: 1=OOM 2=state 3=security 4=null 5=IO 6=other; own frame hash and source line, never exception message.\n"+
            "Network doctor (phone.net_doctor): stage 0=policy, 1=Android DNS, 2=Android HTTPS, 3=guest DNS, 4=guest HTTPS, 5=guest IPv4 HTTPS, 6=guest IPv6 HTTPS, 7=Android independent HTTPS, 8=guest independent HTTPS, 9=guest direct comparison, 10=guest local SOCKS5 comparison. Policy b: 1 plain default DNS, 2 no default, 3 VPN unverified, 4 private DNS, 5 system proxy, 6 no compatible DNS, 7 unknown, 8 changed; c flags VPN=1 private DNS=2 proxy=4 validated=8 Wi-Fi=16 Ethernet=32 cellular=64. Stage b: 1 success, 2 unavailable, 3 DNS, 4 connect, 5 timeout, 6 TLS, 7 HTTP non-success, 8 other, 9 changed, 10 busy, 11 local SOCKS handshake failure; c: DNS answer family bits, HTTPS HTTP code, or unavailable reason 1=no default 2=no guest 3=policy 4=resolver mismatch 5=tool missing 6=interrupted 7=no family for Alpine (5/6); guest HTTPS timeout/other detail checkpoint 0=unknown 1=DNS 2=TCP 3=TLS 4=HTTP started (stage 10 TCP is to local SOCKS5 only; DNS checkpoint 1 not valid); else 0.\n"+
            "DoH manual neutral A test: phone.doh_test a=operator 1 Cloudflare 2 Google, b=1 A answer 2 no A answer 3 HTTP error 4 transport error 5 malformed 6 unavailable; c=DNS rcode for b2, HTTP status for b3, else 0.\n"+
            "P2P manual sample: phone.p2p_test a=manual label 0 current/1 A/2 B, b=1 no active 2 multiple 3 complete 4 changed 5 unavailable 6 API error 7 interrupted, c=elapsed ms (0 if not complete). phone.p2p_transfer a=useful KiB (bounded), b=elapsed ms, c=active peers observed. No content identity or network route proof.\n"+
            "Numeric enum index starts at 1; 0 means unknown. No raw queries, titles, URLs, credentials or device IDs.\n";
        out.write(header.getBytes(StandardCharsets.UTF_8));
        out.write("\n[PHONE]\n".getBytes(StandardCharsets.UTF_8));out.write(journal.snapshot().getBytes(StandardCharsets.UTF_8));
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
