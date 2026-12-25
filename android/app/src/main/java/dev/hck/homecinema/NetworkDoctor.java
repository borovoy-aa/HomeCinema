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
    private static final Semaphore RUNS=new Semaphore(1);
    private static final ThreadPoolExecutor NATIVE=new ThreadPoolExecutor(1,1,15,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1),r->{Thread t=new Thread(r,"hc-net-doctor");t.setDaemon(true);return t;});
    static {NATIVE.allowCoreThreadTimeOut(true);}
    private static final String[] LABELS={"","Android · DNS","Android · HTTPS","Linux · DNS","Linux · HTTPS","Linux · IPv4 HTTPS","Linux · IPv6 HTTPS"};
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
            add(rows,snapshot.network==null?new NetworkCheck(2,NetworkCheck.UNAVAILABLE,1):checked(context,snapshot,2,6000,()->{
                // Default network and platform proxy/resolver/TLS policy; no explicit bind or server override.
                HttpsURLConnection c=(HttpsURLConnection)new URL(URL).openConnection();
                c.setRequestMethod("HEAD");c.setConnectTimeout(2500);c.setReadTimeout(3000);c.setInstanceFollowRedirects(false);
                try{return NetworkCheck.http(2,c.getResponseCode());}finally{c.disconnect();}
            }));
            for(int stage=3;stage<=6;stage++){
                NetworkCheck check;
                if(snapshot.network==null)check=new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,1);
                else if(!snapshot.same(NetworkSnapshot.read(context)))check=new NetworkCheck(stage,NetworkCheck.CHANGED,0);
                else if(!snapshot.dns.allowed())check=new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,3);
                else if(runtime==null)check=new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,2);
                else check=runtime.networkProbe(snapshot,stage);
                add(rows,check);
            }
            if(snapshot.network!=null&&!snapshot.same(NetworkSnapshot.read(context)))report.put("summary","Сеть изменилась. Результаты относятся к моменту теста; повторите после стабилизации.");
            report.put("note","DNS Android использует системную политику; Linux проверяется только при совпадении разрешённого DNS текущей сети. HTTPS HEAD не загружает пакеты. Семейства DNS Android — наличие адресов, не гарантия связи. Linux IPv4/IPv6 — отдельные попытки HTTPS. Настроенный прокси Prowlarr не тестируется.");
            return report;
        }finally{RUNS.release();}
    }
    private static NetworkCheck checked(Context context,NetworkSnapshot snapshot,int stage,int timeout,Callable<NetworkCheck> work){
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
