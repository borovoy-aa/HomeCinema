package dev.hck.homecinema;
import android.content.*;
import android.net.nsd.*;
import android.os.*;
import io.flutter.embedding.android.FlutterActivity;
import io.flutter.embedding.engine.FlutterEngine;
import io.flutter.plugin.common.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import java.net.*;
import java.io.*;

public class MainActivity extends FlutterActivity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService timers=Executors.newScheduledThreadPool(1);
    @Override public void configureFlutterEngine(FlutterEngine engine){
        super.configureFlutterEngine(engine);
        new MethodChannel(engine.getDartExecutor().getBinaryMessenger(),"homecinema/android").setMethodCallHandler(this::handle);
    }
    Map<String,Object> state(){
        SharedPreferences p=Hub.prefs(this);
        Map<String,Object> s=new HashMap<>();
        s.put("status",Hub.status);s.put("ready",Hub.ready);s.put("ip",Hub.ip);
        s.put("active",Hub.active);s.put("autoBoot",p.getBoolean("autoBoot",false));
        s.put("wanted",p.getBoolean("wanted",false));
        s.put("torrStatus",Hub.running()?Hub.torrStatus:Hub.torrStatus.equals("Процесс запущен")?"Процесс завершился":Hub.torrStatus);
        s.put("parserStatus",Hub.parserStatus());s.put("parserReady",Hub.parserReady());
        s.put("freeMb",getFilesDir().getUsableSpace()/1048576);
        for(Map.Entry<String,?> entry:p.getAll().entrySet())if(entry.getKey().startsWith("ack."))s.put(entry.getKey(),entry.getValue());
        return s;
    }
    private void handle(MethodCall call,MethodChannel.Result result){
        SharedPreferences p=Hub.prefs(this);
        switch(call.method){
            case "state":result.success(state());return;
            case "load":result.success(p.getString(call.argument("key"),""));return;
            case "save":{
                String key=call.argument("key"),value=call.argument("value");
                SharedPreferences.Editor edit=p.edit();
                if("config".equals(key))edit.putString("previous",p.getString("config",""));
                edit.putString(key,value).apply();result.success(true);return;
            }
            case "forget":{
                String id=call.argument("id");
                SharedPreferences.Editor edit=p.edit().remove("key."+id).remove("ack."+id);
                for(Map.Entry<String,?> en:p.getAll().entrySet()){
                    if(en.getKey().startsWith("ticket.")&&id.equals(en.getValue()))edit.remove(en.getKey());
                }
                edit.apply();result.success(true);return;
            }
            case "local":
                try{result.success(Hub.address(this));}catch(Exception e){result.success("");}return;
            case "autoBoot":
                p.edit().putBoolean("autoBoot",Boolean.TRUE.equals(call.argument("enabled"))).apply();result.success(true);return;
            case "diagnostics":{
                android.app.ActivityManager.MemoryInfo mem=new android.app.ActivityManager.MemoryInfo();
                getSystemService(android.app.ActivityManager.class).getMemoryInfo(mem);
                String network="нет";try{Hub.address(this);network="есть";}catch(Exception ignored){}
                // Deliberately omit addresses, profile, credentials, query text and process output.
                String report="HomeCinema 0.1.2\nAndroid "+Build.VERSION.RELEASE+" / API "+Build.VERSION.SDK_INT+
                    "\nУстройство: "+Build.MODEL+" / "+String.join(",",Build.SUPPORTED_ABIS)+
                    "\nСвободно RAM: "+mem.availMem/1048576+" / "+mem.totalMem/1048576+" МБ"+
                    "\nДиск: "+getFilesDir().getUsableSpace()/1048576+" МБ"+
                    "\nЛокальная сеть: "+network+"\nСлужба: "+Hub.active+" / HTTPS: "+Hub.ready+
                    "\nTorrServer: "+Hub.torrReady()+" / Prowlarr: "+Hub.parserDiagnostic()+
                    "\nАвтозапуск: "+p.getBoolean("autoBoot",false)+"\nЗапрошенная работа: "+p.getBoolean("wanted",false)+
                    "\nСобытия (последние 30):\n"+Hub.events();
                result.success(report);return;
            }
            case "start":
                try{
                    if(Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0&&!p.getBoolean("asked",false)){
                        p.edit().putBoolean("asked",true).apply();
                        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},7);
                    }
                    p.edit().putBoolean("wanted",true).commit();
                    startForegroundService(new Intent(this,Hub.class));result.success(true);
                }catch(Exception e){p.edit().putBoolean("wanted",false).apply();result.error("fgs","Невозможно запустить службу",null);}
                return;
            case "stop":p.edit().putBoolean("wanted",false).commit();stopService(new Intent(this,Hub.class));result.success(true);return;
            case "parserLogin":
                result.success(Hub.parserLogin());return;
            case "openParser":
                if(!Hub.parserReady()){result.error("parser","Prowlarr ещё не готов",null);return;}
                try{startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse(ManagedRuntime.BASE)));result.success(true);}
                catch(Exception e){result.error("browser","Нет браузера. Адрес "+ManagedRuntime.BASE,null);}
                return;
            case "discover":discover(result);return;
            case "deploy":case "pair":break;
            default:result.notImplemented();return;
        }
        worker.execute(()->{
            boolean pair=call.method.equals("pair");
            try(Installer installer=new Installer(getApplicationContext())){
                Thread t=Thread.currentThread();
                ScheduledFuture<?> timer=timers.schedule(()->{t.interrupt();try{installer.disconnect();}catch(Exception ignored){}},180,TimeUnit.SECONDS);
                try{
                    installer.run(call.argument("host"),call.argument("port"),call.argument("pairPort"),call.argument("code"),call.argument("id"),pair);
                }finally{timer.cancel(false);}
                ui.post(()->result.success(true));
            }catch(Exception ex){
                String m=ex.getMessage();
                String message=m!=null&&m.matches("[А-ЯЁ].*")?m:
                    (pair?"Проверьте код и порт сопряжения":"Нет связи по ADB. Проверьте Wi-Fi, порт подключения и разрешение на ТВ.");
                ui.post(()->result.error("adb",message,null));
            }
        });
    }
    @SuppressWarnings("deprecation") private void discover(MethodChannel.Result result){
        NsdManager nsd=getSystemService(NsdManager.class);
        Map<String,Integer> found=new ConcurrentHashMap<>();
        List<NsdManager.DiscoveryListener> listeners=new ArrayList<>();
        Queue<NsdServiceInfo> queue=new ArrayDeque<>();
        Runnable resolver=new Runnable(){
            boolean pending;
            public void run(){
                if(pending||queue.isEmpty())return;
                pending=true;
                try{nsd.resolveService(queue.remove(),new NsdManager.ResolveListener(){
                    void next(){ui.post(()->{pending=false;run();});}
                    public void onResolveFailed(NsdServiceInfo info,int error){next();}
                    public void onServiceResolved(NsdServiceInfo info){
                        InetAddress address=info.getHost();
                        if(address instanceof Inet4Address && address.isSiteLocalAddress()){
                            String ip=address.getHostAddress();
                            if(info.getServiceType().contains("adb-tls-connect"))found.put(ip,info.getPort());
                            else found.putIfAbsent(ip,5555);
                        }
                        next();
                    }
                });}catch(Exception e){pending=false;}
            }
        };
        for(String type:new String[]{"_adb-tls-connect._tcp.","_androidtvremote2._tcp."}){
            NsdManager.DiscoveryListener d=new NsdManager.DiscoveryListener(){
                public void onDiscoveryStarted(String s){}
                public void onDiscoveryStopped(String s){}
                public void onStartDiscoveryFailed(String s,int i){}
                public void onStopDiscoveryFailed(String s,int i){}
                public void onServiceLost(NsdServiceInfo i){}
                public void onServiceFound(NsdServiceInfo i){ui.post(()->{queue.add(i);resolver.run();});}
            };
            try{nsd.discoverServices(type,NsdManager.PROTOCOL_DNS_SD,d);listeners.add(d);}catch(Exception ignored){}
        }
        ui.postDelayed(()->{for(NsdManager.DiscoveryListener d:listeners)try{nsd.stopServiceDiscovery(d);}catch(Exception ignored){}
            result.success(new HashMap<>(found));},5200);
    }
    @Override protected void onDestroy(){worker.shutdownNow();timers.shutdownNow();super.onDestroy();}
}
