package dev.hck.homecinema;

import android.content.Context;
import java.net.*;
import javax.net.ssl.HttpsURLConnection;
import java.util.*;
import java.util.concurrent.*;

/** Explicit, one-shot diagnostic. Never contacts an indexer or changes the route/DNS. */
final class NetworkDoctor {
    static final String HOST=LocalProxyProbe.CONTROL_HOST;
    static final String URL=LocalProxyProbe.CONTROL_URL;
    // AOSP connectivity control, only if the Alpine default-path test fails.
    // Do not treat this secondary endpoint as required Internet infrastructure.
    static final String CONTROL_URL="https://www.google.com/generate_204";
    private static final Semaphore RUNS=new Semaphore(1);
    private static final ThreadPoolExecutor NATIVE=new ThreadPoolExecutor(1,1,15,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1),r->{Thread t=new Thread(r,"hc-net-doctor");t.setDaemon(true);return t;});
    static {NATIVE.allowCoreThreadTimeOut(true);}
    private static final String[] LABELS={"","Android · DNS","Android · HTTPS","Linux · DNS","Linux · HTTPS","Linux · IPv4 HTTPS","Linux · IPv6 HTTPS","Android · независимый HTTPS","Linux · независимый HTTPS","Linux · напрямую","Linux · локальный SOCKS5"};
    private NetworkDoctor(){}
    private static NetworkSnapshot lastStamp;
    private static int epoch;
    static synchronized int stamp(Context context){
        NetworkSnapshot now=NetworkSnapshot.read(context);
        if(now.network==null){lastStamp=null;return 0;}
        if(lastStamp==null||!lastStamp.same(now)){
            lastStamp=now;epoch=epoch==Integer.MAX_VALUE?1:epoch+1;
        }
        return epoch;
    }
    // Only the specific physical network hosting this gateway can describe
    // the inbound path. An ambiguous route, VPN/mobile default or a replaced
    // stamp is not evidence that the TV can reach this phone.
    static synchronized boolean toolkitLan(int observed,String gatewayLan) {
        return observed>0&&observed==epoch&&lastStamp!=null&&lastStamp.network!=null&&
            (lastStamp.flags&(1|64))==0&&(lastStamp.flags&(16|32))!=0&&
            lastStamp.network.toString().equals(gatewayLan);
    }
    static Map<String,Object> run(Context context,ManagedRuntime runtime){
        List<Map<String,Object>> rows=new ArrayList<>();Map<String,Object> report=new LinkedHashMap<>();
        report.put("rows",rows);
        if(!RUNS.tryAcquire()){report.put("summary","Проверка сети уже выполняется");return report;}
        try{
            NetworkSnapshot snapshot=NetworkSnapshot.read(context);
            PhoneTrace.log("phone.net_doctor",0,snapshot.dns.reason,snapshot.flags);
            report.put("summary",snapshot.dns.label()+". Проверка официального Alpine CDN; источники и скорость интернета не проверяются.");
            long started=System.nanoTime();
            NetworkCheck dns=snapshot.network==null?new NetworkCheck(1,NetworkCheck.UNAVAILABLE,1):
                checked(context,snapshot,1,4500,()->{
                    int family=NetworkCheck.addressFamilies(snapshot.network.getAllByName(HOST));
                    return new NetworkCheck(1,family==0?NetworkCheck.DNS:NetworkCheck.OK,family);
                });
            add(rows,dns,started);
            started=System.nanoTime();
            NetworkCheck android=https(context,snapshot,2,URL);
            add(rows,android,started);
            started=System.nanoTime();
            NetworkCheck guestDns=guest(context,snapshot,runtime,3);
            add(rows,guestDns,started);
            started=System.nanoTime();
            NetworkCheck guestHttps=guest(context,snapshot,runtime,4);
            add(rows,guestHttps,started);
            for(int stage=5;stage<=6;stage++){
                started=System.nanoTime();
                // A missing address family for the control host does not mean
                // that family's general network is down. No avoidable request.
                int family=stage==5?1:2;
                NetworkCheck check=snapshot.same(NetworkSnapshot.read(context))&&guestDns.result==NetworkCheck.OK&&(guestDns.detail&family)==0?
                    new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,NetworkCheck.NO_FAMILY):guest(context,snapshot,runtime,stage);
                add(rows,check,started);
            }
            NetworkCheck androidControl=null,guestControl=null;
            if(NetworkCheck.needsControl(android,guestHttps)&&snapshot.same(NetworkSnapshot.read(context))){
                started=System.nanoTime();
                androidControl=https(context,snapshot,NetworkCheck.ANDROID_CONTROL,CONTROL_URL);
                add(rows,androidControl,started);
                started=System.nanoTime();
                guestControl=guest(context,snapshot,runtime,NetworkCheck.GUEST_CONTROL);
                add(rows,guestControl,started);
            }
            if(snapshot.network!=null&&!snapshot.same(NetworkSnapshot.read(context)))report.put("summary","Сеть изменилась. Результаты относятся к моменту теста; повторите после стабилизации.");
            else report.put("summary",snapshot.dns.label()+". "+NetworkCheck.comparison(android,guestHttps,androidControl,guestControl));
            report.put("note","Проверены только нейтральные HTTPS-узлы Alpine и, при ошибке, независимый контроль Android (Google). Это не проверка источников, торрентов или доказательство блокировки провайдером. Используются обычные DNS/маршрут/TLS; Linux — только при подтверждённой политике. Отсутствие адреса IPv4/IPv6 Alpine не означает недоступность всего семейства. HEAD не загружает пакеты. Прокси Prowlarr не тестируется.");
            return report;
        }finally{RUNS.release();}
    }
    /** One explicit, source-scoped DNS comparison. Host must come from a freshly
     * verified catalog/indexer token, never the UI/query string. The caller must
     * revalidate that source before delivering this report. Both observations
     * use the ordinary current-network resolver; no alternate resolver or HTTP. */
    static Map<String,Object> sourceDns(Context context,ManagedRuntime runtime,String verifiedHost,java.util.function.BooleanSupplier permitted){
        Map<String,Object> report=new LinkedHashMap<>();List<Map<String,Object>> rows=new ArrayList<>();
        report.put("rows",rows);report.put("valid",false);report.put("comparison","unknown");
        report.put("note","Сравнение DNS выбранного подтверждённого источника: системный резолвер Android и вспомогательный BusyBox в Linux. Это не наблюдение .NET/Prowlarr, не проверка поиска или подключения к сайту. Адреса и имена не включаются в результат. Используется обычный DNS текущей сети.");
        if(!GuestDnsPlan.sourceHost(verifiedHost)||permitted==null||!permitted.getAsBoolean()){
            report.put("summary","Источник или разрешение проверки не подтверждены.");return report;
        }
        if(!RUNS.tryAcquire()){report.put("summary","Проверка сети уже выполняется.");return report;}
        try{
            NetworkSnapshot snapshot=NetworkSnapshot.read(context);
            int epoch=stamp(context);
            if(snapshot.network==null||!snapshot.dns.allowed()||epoch<=0||runtime==null){report.put("summary","Сеть, Linux или обычная DNS-политика не подтверждены.");return report;}
            long revision=runtime.sourceDnsRevision(snapshot);
            if(revision<=0){report.put("summary","DNS-файл Linux не подтверждён для текущей сети. Проверьте состояние Linux; DNS-запрос не выполнялся.");return report;}
            java.util.function.BooleanSupplier current=()->!Thread.currentThread().isInterrupted()&&permitted.getAsBoolean()&&
                stamp(context)==epoch&&snapshot.same(NetworkSnapshot.read(context))&&runtime.sourceDnsRevision(snapshot)==revision;
            if(!current.getAsBoolean()){report.put("summary","Сеть или состояние изменились. Проверка не выполнялась.");return report;}
            long started=System.nanoTime();GuestDnsPlan.Observation android=sourceAndroid(snapshot,verifiedHost,current);
            long androidMs=elapsed(started);
            if(!current.getAsBoolean()){report.put("summary","Сеть или состояние изменились. Результат не подтверждён.");return report;}
            started=System.nanoTime();GuestDnsPlan.Observation guest=runtime.sourceDns(snapshot,revision,verifiedHost,current);
            long guestMs=elapsed(started);
            if(!current.getAsBoolean()||"changed".equals(guest.state)){
                report.put("summary","Сеть или состояние изменились. Результат не подтверждён.");return report;
            }
            rows.add(android.row("Android · DNS источника",androidMs));
            rows.add(guest.row("Linux · BusyBox DNS источника",guestMs));
            report.put("valid",true);String comparison=GuestDnsPlan.Observation.comparison(android,guest);report.put("comparison",comparison);
            if("answer".equals(android.state)&&"answer".equals(guest.state)){
                report.put("summary","Обе среды вернули адресные записи. "+("same".equals(comparison)?"Наблюдавшиеся наборы совпали.":"different".equals(comparison)?"Наблюдавшиеся наборы различаются.":"Полное совпадение наборов не установлено.")+" Доступность сервиса поиска не проверена.");
            }else if("answer".equals(android.state))report.put("summary","Android вернул адреса; Linux не подтвердил адресный ответ. Причина отказа Prowlarr пока не установлена.");
            else if("answer".equals(guest.state))report.put("summary","Linux вернул адреса; Android не подтвердил адресный ответ. Причина отказа Prowlarr пока не установлена.");
            else report.put("summary","Обе среды не подтвердили адресные записи. Смотрите категории; причина отказа Prowlarr пока не установлена.");
            // Final check after formatting, including consent and freshness.
            if(!current.getAsBoolean()){rows.clear();report.put("valid",false);report.put("comparison","unknown");report.put("summary","Сеть или состояние изменились. Результат не подтверждён.");}
            return report;
        }finally{RUNS.release();}
    }
    private static GuestDnsPlan.Observation sourceAndroid(NetworkSnapshot snapshot,String host,java.util.function.BooleanSupplier current){
        Future<GuestDnsPlan.Observation> task=null;
        java.util.concurrent.atomic.AtomicBoolean started=new java.util.concurrent.atomic.AtomicBoolean();
        try{
            if(!current.getAsBoolean())return GuestDnsPlan.Observation.unavailable("changed");
            task=NATIVE.submit(()->{
                started.set(true);
                if(!current.getAsBoolean())return GuestDnsPlan.Observation.unavailable("changed");
                try{return GuestDnsPlan.Observation.android(snapshot.network.getAllByName(host));}
                catch(UnknownHostException e){return GuestDnsPlan.Observation.unavailable("unresolved");}
                catch(RuntimeException e){return GuestDnsPlan.Observation.unavailable("unknown");}
            });
            GuestDnsPlan.Observation result=task.get(4500,TimeUnit.MILLISECONDS);
            return current.getAsBoolean()?result:GuestDnsPlan.Observation.unavailable("changed");
        }catch(TimeoutException e){return GuestDnsPlan.Observation.unavailable(started.get()?"timeout":"busy");}
        catch(RejectedExecutionException e){return GuestDnsPlan.Observation.unavailable("busy");}
        catch(InterruptedException e){Thread.currentThread().interrupt();return GuestDnsPlan.Observation.unavailable("changed");}
        catch(ExecutionException e){return GuestDnsPlan.Observation.unavailable("unknown");}
        finally{if(task!=null&&!task.isDone()){task.cancel(true);NATIVE.remove((Runnable)task);}}
    }
    static Map<String,Object> doh(Context context,int provider){
        List<Map<String,Object>> rows=new ArrayList<>();Map<String,Object> report=new LinkedHashMap<>();report.put("rows",rows);
        if(DohProbe.provider(provider)==0){report.put("summary","Выберите доверенный DoH-сервис");return report;}
        if(!RUNS.tryAcquire()){report.put("summary","Проверка сети уже выполняется");return report;}
        try{
            NetworkSnapshot snapshot=NetworkSnapshot.read(context);
            long started=System.nanoTime();
            NetworkCheck system=snapshot.network==null?new NetworkCheck(1,NetworkCheck.UNAVAILABLE,1):
                checked(context,snapshot,1,4500,()->{
                    int family=NetworkCheck.addressFamilies(snapshot.network.getAllByName(HOST));
                    return new NetworkCheck(1,family==0?NetworkCheck.DNS:NetworkCheck.OK,family);
                });
            add(rows,system,started);
            long dohStarted=System.nanoTime();
            DohProbe.Result doh=new DohProbe.Result(DohProbe.UNAVAILABLE,0);
            // Same platform worker and bound as existing neutral HTTPS probes.
            if(snapshot.network!=null&&snapshot.same(NetworkSnapshot.read(context))&&!Thread.currentThread().isInterrupted()){
                Future<DohProbe.Result> task=null;
                try{
                    task=NATIVE.submit(()->snapshot.same(NetworkSnapshot.read(context))?DohProbe.request(provider):new DohProbe.Result(DohProbe.UNAVAILABLE,0));
                    doh=task.get(6500,TimeUnit.MILLISECONDS);
                }catch(InterruptedException e){if(task!=null){task.cancel(true);NATIVE.remove((Runnable)task);}Thread.currentThread().interrupt();}
                catch(TimeoutException e){if(task!=null){task.cancel(true);NATIVE.remove((Runnable)task);}doh=new DohProbe.Result(DohProbe.TRANSPORT,0);}
                catch(ExecutionException|RejectedExecutionException e){doh=new DohProbe.Result(DohProbe.UNAVAILABLE,0);}
            }
            if(snapshot.network==null||!snapshot.same(NetworkSnapshot.read(context)))doh=new DohProbe.Result(DohProbe.UNAVAILABLE,0);
            Map<String,Object> dohRow=doh.row(provider);
            if(doh.kind!=DohProbe.UNAVAILABLE)dohRow.put("elapsedMs",elapsed(dohStarted));
            rows.add(dohRow);PhoneTrace.log("phone.doh_test",provider,doh.kind,doh.detail);
            if(doh.kind==DohProbe.ANSWER&&(system.result!=NetworkCheck.OK||(system.detail&1)==0))
                report.put("summary","DoH получил A-ответ, системный DNS IPv4 не подтвердил. Возможна разница DNS; повторите проверку.");
            else if(doh.kind==DohProbe.ANSWER)
                report.put("summary","И системный DNS, и DoH вернули наблюдаемый IPv4-ответ Alpine.");
            else report.put("summary","Защищённый DNS не подтвердил A-ответ контрольного узла.");
            report.put("note","Одна явная DNS-over-HTTPS проба только для Alpine через выбранного доверенного оператора. Запрос имени видит оператор DoH. Проверка не меняет Android DNS, PRoot, индексеры или P2P; не доказывает доступность HTTPS самого Alpine. DoH может не работать при недоступности самого резолвера или ограничениях IP/TLS.");
            return report;
        }finally{RUNS.release();}
    }
    static Map<String,Object> proxy(Context context,ManagedRuntime runtime,int port){
        List<Map<String,Object>> rows=new ArrayList<>();Map<String,Object> report=new LinkedHashMap<>();
        report.put("rows",rows);
        if(LocalProxyProbe.port(port)==0){report.put("summary","Некорректный локальный порт");return report;}
        if(!RUNS.tryAcquire()){report.put("summary","Проверка сети уже выполняется");return report;}
        try{
            NetworkSnapshot snapshot=NetworkSnapshot.read(context);
            PhoneTrace.log("phone.net_doctor",0,snapshot.dns.reason,snapshot.flags);
            long started=System.nanoTime();
            NetworkCheck direct=proxyRow(context,snapshot,runtime,NetworkCheck.PROXY_DIRECT,port);
            add(rows,direct,started);
            started=System.nanoTime();
            NetworkCheck local=proxyRow(context,snapshot,runtime,NetworkCheck.PROXY_LOCAL,port);
            add(rows,local,started);
            if(snapshot.network!=null&&!snapshot.same(NetworkSnapshot.read(context)))
                report.put("summary","Сеть изменилась. Повторите после стабилизации.");
            else report.put("summary",snapshot.dns.label()+". "+LocalProxyProbe.compare(direct,local));
            report.put("note","Два разовых HEAD-запроса к одному нейтральному HTTPS-узлу Alpine; порт не сохраняется. SOCKS5 передаёт имя узла вашему локальному прокси; TCP до прокси не означает связь с внешним сервером. TLS проверяется штатно. Прямой маршрут использует текущую сеть и уже настроенный владельцем роутер; NODE01 не меняет его правила. Прокси Prowlarr, источники, P2P и воспроизведение не изменены и не проверены. Настройка разрешённого источника отдельно: Сервер → Источники → Прокси источников (Prowlarr).");
            return report;
        }finally{RUNS.release();}
    }
    private static NetworkCheck proxyRow(Context context,NetworkSnapshot snapshot,ManagedRuntime runtime,int stage,int port){
        if(Thread.currentThread().isInterrupted())return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,6);
        if(snapshot.network==null)return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,1);
        if(!snapshot.same(NetworkSnapshot.read(context)))return new NetworkCheck(stage,NetworkCheck.CHANGED,0);
        // Explicit user opt-in still must respect the current system policy;
        // no cleartext guest fallback under VPN, Private DNS or system proxy.
        if(!snapshot.dns.allowed())return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,3);
        if(runtime==null)return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,8);
        return runtime.localProxyProbe(snapshot,stage,port);
    }
    private static NetworkCheck https(Context context,NetworkSnapshot snapshot,int stage,String url){
        if(snapshot.network==null)return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,1);
        return checked(context,snapshot,stage,6000,()->{
            // Default network and platform proxy/resolver/TLS policy; no explicit
            // bind, server override, or certificate/hostname policy change.
            HttpsURLConnection c=(HttpsURLConnection)new URL(url).openConnection();
            c.setRequestMethod("HEAD");c.setConnectTimeout(2500);c.setReadTimeout(3000);
            c.setInstanceFollowRedirects(false);c.setUseCaches(false);
            try{return NetworkCheck.http(stage,c.getResponseCode());}finally{c.disconnect();}
        });
    }
    private static NetworkCheck guest(Context context,NetworkSnapshot snapshot,ManagedRuntime runtime,int stage){
        if(Thread.currentThread().isInterrupted())return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,6);
        if(snapshot.network==null)return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,1);
        if(!snapshot.same(NetworkSnapshot.read(context)))return new NetworkCheck(stage,NetworkCheck.CHANGED,0);
        if(!snapshot.dns.allowed())return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,3);
        if(runtime==null)return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,8);
        return runtime.networkProbe(snapshot,stage);
    }
    private static NetworkCheck checked(Context context,NetworkSnapshot snapshot,int stage,int timeout,Callable<NetworkCheck> work){
        if(Thread.currentThread().isInterrupted())return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,6);
        if(!snapshot.same(NetworkSnapshot.read(context)))return new NetworkCheck(stage,NetworkCheck.CHANGED,0);
        Future<NetworkCheck> task;
        java.util.concurrent.atomic.AtomicBoolean started=new java.util.concurrent.atomic.AtomicBoolean();
        try{task=NATIVE.submit(()->{
            started.set(true);
            if(!snapshot.same(NetworkSnapshot.read(context)))return new NetworkCheck(stage,NetworkCheck.CHANGED,0);
            return work.call();
        });}catch(RejectedExecutionException e){return new NetworkCheck(stage,NetworkCheck.BUSY,0);}
        NetworkCheck result;
        try{result=task.get(timeout,TimeUnit.MILLISECONDS);}
        catch(TimeoutException e){task.cancel(true);NATIVE.remove((Runnable)task);result=new NetworkCheck(stage,started.get()?NetworkCheck.TIMEOUT:NetworkCheck.BUSY,0);}
        catch(InterruptedException e){task.cancel(true);NATIVE.remove((Runnable)task);Thread.currentThread().interrupt();result=new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,6);}
        catch(ExecutionException e){result=NetworkCheck.failure(stage,e.getCause());}
        return snapshot.same(NetworkSnapshot.read(context))?result:new NetworkCheck(stage,NetworkCheck.CHANGED,0);
    }
    private static long elapsed(long start){return Math.max(0,TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start));}
    private static void add(List<Map<String,Object>> rows,NetworkCheck result,long started){
        Map<String,Object> row=result.row(LABELS[result.stage]);
        if(result.result!=NetworkCheck.UNAVAILABLE&&result.result!=NetworkCheck.CHANGED&&result.result!=NetworkCheck.BUSY)
            row.put("elapsedMs",elapsed(started));
        rows.add(row);
        PhoneTrace.log("phone.net_doctor",result.stage,result.result,result.detail);
    }
}
