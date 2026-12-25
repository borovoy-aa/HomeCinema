package dev.hck.homecinema;

import android.content.Context;
import java.net.*;
import javax.net.ssl.HttpsURLConnection;
import java.util.*;
import java.util.concurrent.*;

/** Explicit, one-shot diagnostic. Never contacts an indexer or changes the route/DNS. */
final class NetworkDoctor {
    static final String HOST="dl-cdn.alpinelinux.org";
    static final String URL="https://"+HOST+"/alpine/v3.25/main/aarch64/APKINDEX.tar.gz";
    // AOSP connectivity control, only if the Alpine default-path test fails.
    // Do not treat this secondary endpoint as required Internet infrastructure.
    static final String CONTROL_URL="https://www.google.com/generate_204";
    private static final Semaphore RUNS=new Semaphore(1);
    private static final ThreadPoolExecutor NATIVE=new ThreadPoolExecutor(1,1,15,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1),r->{Thread t=new Thread(r,"hc-net-doctor");t.setDaemon(true);return t;});
    static {NATIVE.allowCoreThreadTimeOut(true);}
    private static final String[] LABELS={"","Android · DNS","Android · HTTPS","Linux · DNS","Linux · HTTPS","Linux · IPv4 HTTPS","Linux · IPv6 HTTPS","Android · независимый HTTPS","Linux · независимый HTTPS"};
    private NetworkDoctor(){}
    static Map<String,Object> run(Context context,ManagedRuntime runtime){
        List<Map<String,Object>> rows=new ArrayList<>();Map<String,Object> report=new LinkedHashMap<>();
        report.put("rows",rows);
        if(!RUNS.tryAcquire()){report.put("summary","Проверка сети уже выполняется");return report;}
        try{
            NetworkSnapshot snapshot=NetworkSnapshot.read(context);
            PhoneTrace.log("phone.net_doctor",0,snapshot.dns.reason,snapshot.flags);
            report.put("summary",snapshot.dns.label()+". Проверка официального Alpine CDN; источники и скорость интернета не проверяются.");
            NetworkCheck dns=snapshot.network==null?new NetworkCheck(1,NetworkCheck.UNAVAILABLE,1):
                checked(context,snapshot,1,4500,()->{
                    int family=NetworkCheck.addressFamilies(InetAddress.getAllByName(HOST));
                    return new NetworkCheck(1,family==0?NetworkCheck.DNS:NetworkCheck.OK,family);
                });
            add(rows,dns);
            NetworkCheck android=https(context,snapshot,2,URL);
            add(rows,android);
            NetworkCheck guestDns=guest(context,snapshot,runtime,3);
            add(rows,guestDns);
            NetworkCheck guestHttps=guest(context,snapshot,runtime,4);
            add(rows,guestHttps);
            for(int stage=5;stage<=6;stage++){
                // A missing address family for the control host does not mean
                // that family's general network is down. No avoidable request.
                int family=stage==5?1:2;
                NetworkCheck check=snapshot.same(NetworkSnapshot.read(context))&&guestDns.result==NetworkCheck.OK&&(guestDns.detail&family)==0?
                    new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,NetworkCheck.NO_FAMILY):guest(context,snapshot,runtime,stage);
                add(rows,check);
            }
            NetworkCheck androidControl=null,guestControl=null;
            if(NetworkCheck.needsControl(android,guestHttps)&&snapshot.same(NetworkSnapshot.read(context))){
                androidControl=https(context,snapshot,NetworkCheck.ANDROID_CONTROL,CONTROL_URL);
                add(rows,androidControl);
                guestControl=guest(context,snapshot,runtime,NetworkCheck.GUEST_CONTROL);
                add(rows,guestControl);
            }
            if(snapshot.network!=null&&!snapshot.same(NetworkSnapshot.read(context)))report.put("summary","Сеть изменилась. Результаты относятся к моменту теста; повторите после стабилизации.");
            else report.put("summary",snapshot.dns.label()+". "+NetworkCheck.comparison(android,guestHttps,androidControl,guestControl));
            report.put("note","Проверены только нейтральные HTTPS-узлы Alpine и, при ошибке, независимый контроль Android (Google). Это не проверка источников, торрентов или доказательство блокировки провайдером. Используются обычные DNS/маршрут/TLS; Linux — только при подтверждённой политике. Отсутствие адреса IPv4/IPv6 Alpine не означает недоступность всего семейства. HEAD не загружает пакеты. Прокси Prowlarr не тестируется.");
            return report;
        }finally{RUNS.release();}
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
        if(runtime==null)return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,2);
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
    private static void add(List<Map<String,Object>> rows,NetworkCheck result){
        rows.add(result.row(LABELS[result.stage]));
        PhoneTrace.log("phone.net_doctor",result.stage,result.result,result.detail);
    }
}
