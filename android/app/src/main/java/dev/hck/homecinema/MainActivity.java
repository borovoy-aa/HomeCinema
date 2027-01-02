package dev.hck.homecinema;
import android.content.*;
import android.net.nsd.*;
import android.os.*;
import android.view.WindowManager;
import io.flutter.embedding.android.FlutterActivity;
import io.flutter.embedding.engine.FlutterEngine;
import io.flutter.plugin.common.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import java.net.*;
import java.io.*;

public class MainActivity extends FlutterActivity {
    // A worker queued before pause must stay cancelled even after resume.
    private volatile Object searchVisit;
    private java.util.function.BooleanSupplier searchAllowed(int epoch){
        final Object visit=searchVisit;
        Context app=getApplicationContext();
        return ()->visit!=null&&searchVisit==visit&&epoch>0&&!Thread.currentThread().isInterrupted()
            &&Hub.parserReady()&&NetworkDoctor.stamp(app)==epoch&&searchVisit==visit;
    }
    private boolean oledScreenActive, priorKeepScreen;
    private float priorBrightness=-1f;
    private boolean setOledScreen(boolean enabled,boolean keepAwake){
        if(!enabled&&!oledScreenActive)return true;
        if(enabled){
            if(!hasWindowFocus()||isFinishing())return false;
            WindowManager.LayoutParams params=getWindow().getAttributes();
            if(!oledScreenActive){
                priorBrightness=params.screenBrightness;
                priorKeepScreen=(params.flags&WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)!=0;
            }
            if(keepAwake||priorKeepScreen)params.flags|=WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
            else params.flags&=~WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
            params.screenBrightness=0.08f;
            getWindow().setAttributes(params);
            oledScreenActive=true;
        }else{
            WindowManager.LayoutParams params=getWindow().getAttributes();
            params.screenBrightness=priorBrightness;
            if(priorKeepScreen)params.flags|=WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
            else params.flags&=~WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
            getWindow().setAttributes(params);
            oledScreenActive=false;
        }
        return true;
    }
    private final ExecutorService worker=IdleSerialExecutor.create("node01-ui-commands");
    private final ExecutorService metricsWorker=IdleSerialExecutor.create("node01-ui-metrics");
    private final ExecutorService reportWorker=IdleSerialExecutor.create("node01-ui-report");
    private final DotFailureCard.Preview dotPreview=new DotFailureCard.Preview();
    private static final String DOT_CLEAR="dotCardClearedThrough";
    // Manual network checks must not delay start/stop or other TV operations.
    private final ExecutorService networkDoctorWorker=new ThreadPoolExecutor(0,1,10,TimeUnit.SECONDS,new SynchronousQueue<>());
    private final java.util.concurrent.atomic.AtomicReference<String> torrentOwner=new java.util.concurrent.atomic.AtomicReference<>();
    private final java.util.concurrent.atomic.AtomicReference<String> onlineOwner=new java.util.concurrent.atomic.AtomicReference<>();
    private final ExecutorService onlineSearchWorker=new ThreadPoolExecutor(0,1,10,TimeUnit.SECONDS,new SynchronousQueue<>());
    private final ExecutorService torrentWorker=new ThreadPoolExecutor(0,1,10,TimeUnit.SECONDS,new SynchronousQueue<>());
    private final ExecutorService mediaWorker=new ThreadPoolExecutor(0,1,5,TimeUnit.SECONDS,new java.util.concurrent.LinkedBlockingQueue<>());
    private PersonalMediaLibrary personalMedia;
    private MethodChannel.Result mediaPicker;
    private boolean mediaBusy;
    private volatile CancellationSignal mediaCancel;
    private static final int MEDIA_TREE=4203;
    private PersonalMediaLibrary mediaLibrary(){
        if(personalMedia==null)personalMedia=PersonalMediaLibrary.get(this);
        return personalMedia;
    }
    interface MediaTask {Object run(PersonalMediaLibrary library)throws Exception;}
    private void mediaTask(MethodChannel.Result result,MediaTask task){
        if(mediaBusy||mediaPicker!=null){result.error("media","Другая операция с папкой выполняется",null);return;}
        mediaBusy=true;
        try{mediaWorker.execute(()->{
            try{
                Object value=task.run(mediaLibrary());
                ui.post(()->{
                    mediaBusy=false;
                    if(value instanceof Intent){
                        try{if(isFinishing()||isDestroyed())throw new IOException();startActivity((Intent)value);result.success(true);}
                        catch(Exception e){result.error("media","Нет доступного приложения просмотра или экран закрыт.",null);}
                    }else result.success(value);
                });
            }catch(Exception e){ui.post(()->{mediaBusy=false;result.error("media","Не удалось прочитать выбранную папку или файл. Проверьте доступ и повторите.",null);});}
        });}catch(RejectedExecutionException closed){mediaBusy=false;result.error("media","Экран закрыт",null);}
    }
    @SuppressWarnings("deprecation") private void chooseMedia(MethodChannel.Result result){
        if(mediaPicker!=null||mediaBusy||backupJob!=null){result.error("media","Закончите текущую операцию",null);return;}
        try{
            Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            mediaPicker=result;startActivityForResult(picker,MEDIA_TREE);
        }catch(Exception e){mediaPicker=null;result.error("media","Системный выбор папки недоступен",null);}
    }
    private Object scanMedia(PersonalMediaLibrary library)throws Exception{
        CancellationSignal signal=new CancellationSignal();mediaCancel=signal;
        ScheduledFuture<?> deadline=null;
        try{deadline=timers.schedule(signal::cancel,5,TimeUnit.SECONDS);return library.scan(signal);}
        finally{if(deadline!=null)deadline.cancel(false);mediaCancel=null;}
    }
    private Object inspectMedia(PersonalMediaLibrary library,String revision,int id,String tvId)throws Exception{
        CancellationSignal signal=new CancellationSignal();mediaCancel=signal;
        ScheduledFuture<?> deadline=null;
        try{
            deadline=timers.schedule(signal::cancel,5,TimeUnit.SECONDS);
            Map<String,Object> report=library.inspect(revision,id,signal);
            if(tvId!=null&&!signal.isCanceled())report.put("tvFit",Hub.ownerTvFit(this,tvId,report));
            return report;
        }
        finally{if(deadline!=null)deadline.cancel(false);mediaCancel=null;}
    }
    private ProfileHistory history(){return new ProfileHistory(new File(getFilesDir(),"profile-history"));}
    private final AppUpdater updater=new AppUpdater(this);
    private OwnedTempCleanup.Plan cleanupPlan; // worker-owned, one-use and two minutes
    private final ParserReturnGate parserReturn=new ParserReturnGate();
    private final DeviceMetrics deviceMetrics=new DeviceMetrics();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private static ScheduledThreadPoolExecutor timerPool(){
        ScheduledThreadPoolExecutor pool=new ScheduledThreadPoolExecutor(1);
        pool.setRemoveOnCancelPolicy(true);
        return pool;
    }
    private final ScheduledExecutorService timers=timerPool();
    private volatile AdbJob adbJob;
    private final ExecutorService byeStopWorker=new ThreadPoolExecutor(0,1,10,TimeUnit.SECONDS,new ArrayBlockingQueue<>(1));
    private final ExecutorService remoteWorker=new ThreadPoolExecutor(0,1,10,TimeUnit.SECONDS,new ArrayBlockingQueue<>(1));
    private final ExecutorService remoteCleanup=new ThreadPoolExecutor(0,2,10,TimeUnit.SECONDS,new ArrayBlockingQueue<>(8));
    private ScheduledFuture<?> remoteExpiry;
    private static final class RemoteKey{
        final TvToolbox.Key key;final boolean nativeEnabled;
        RemoteKey(TvToolbox.Key key,boolean nativeEnabled){this.key=key;this.nativeEnabled=nativeEnabled;}
    }
    private final TvRemoteSession<RemoteRoute,RemoteKey> remoteSession=new TvRemoteSession<>(
        RemoteRoute::same,android.os.SystemClock::elapsedRealtime,link->{
            Runnable close=()->TvRemoteSession.closeQuietly(link);
            try{remoteCleanup.execute(close);}
            catch(RejectedExecutionException closed){
                try{timers.execute(close);}catch(RejectedExecutionException shutdown){close.run();}
            }
        });
    private volatile String lastAdbStage="Не запускалась";
    private volatile String lastAdbResult="—";
    private final Map<String,Map<String,Object>> lastLink=new ConcurrentHashMap<>();
    private static final int BACKUP_EXPORT=4201,BACKUP_IMPORT=4202;
    private BackupJob backupJob;
    private static final class BackupJob {
        final int request;final char[] password;final MethodChannel.Result result;
        BackupJob(int request,char[] password,MethodChannel.Result result){this.request=request;this.password=password;this.result=result;}
        void clear(){Arrays.fill(password,'\0');}
    }
    @SuppressWarnings("deprecation") private void chooseBackup(int request,String pass,MethodChannel.Result result){
        if(backupJob!=null||mediaPicker!=null){result.error("backup","Другая операция с копией уже выполняется",null);return;}
        if(pass==null||pass.length()<12||pass.length()>256){result.error("backup","Пароль должен содержать от 12 до 256 символов",null);return;}
        BackupJob job=new BackupJob(request,pass.toCharArray(),result);
        try{
            Intent picker=new Intent(request==BACKUP_EXPORT?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT);
            picker.addCategory(Intent.CATEGORY_OPENABLE);
            picker.setType(request==BACKUP_EXPORT?"application/octet-stream":"*/*");
            if(request==BACKUP_EXPORT)picker.putExtra(Intent.EXTRA_TITLE,"NODE01-profile.node01");
            backupJob=job;startActivityForResult(picker,request);
        }catch(Exception e){backupJob=null;job.clear();result.error("backup","Не удалось открыть выбор файла",null);}
    }
    @Override @SuppressWarnings("deprecation") protected void onActivityResult(int request,int outcome,Intent data){
        super.onActivityResult(request,outcome,data);
        if(request==MEDIA_TREE){
            MethodChannel.Result pending=mediaPicker;mediaPicker=null;
            if(pending==null)return;
            if(outcome!=RESULT_OK||data==null||data.getData()==null){pending.success(null);return;}
            final android.net.Uri folder=data.getData();final int flags=data.getFlags();
            if(!PersonalMediaLibrary.localTree(folder)){pending.error("media","Выберите обычную локальную папку на телефоне/карте памяти, не облачное хранилище.",null);return;}
            mediaTask(pending,library->{library.select(folder,flags);Hub.cancelPersonalFile();Hub.forgetPersonalPlayback();return library.status();});
            return;
        }
        BackupJob job=backupJob;
        if(job==null||job.request!=request)return;
        backupJob=null;
        if(outcome!=RESULT_OK||data==null||data.getData()==null){job.clear();job.result.success(null);return;}
        android.net.Uri uri=data.getData();
        if(!"content".equals(uri.getScheme())){job.clear();job.result.error("backup","Неподдерживаемый файл",null);return;}
        try{
            worker.execute(()->{
                try{
                    if(request==BACKUP_EXPORT){
                        byte[] encrypted=ProfileBackup.seal(Hub.prefs(this).getString("config",""),job.password);
                        try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                            if(out==null)throw new IOException("destination");
                            out.write(encrypted);out.flush();
                        }
                        ui.post(()->job.result.success(true));
                    }else{
                        String decoded;
                        try(InputStream in=getContentResolver().openInputStream(uri)){
                            decoded=ProfileBackup.open(ProfileBackup.readBounded(in),job.password);
                        }
                        final String payload=decoded;
                        ui.post(()->job.result.success(payload));
                    }
                }catch(Exception e){
                    ui.post(()->job.result.error("backup",request==BACKUP_EXPORT?"Не удалось сохранить зашифрованную копию. Проверьте место и выбранный файл.":"Неверный пароль, повреждённая или несовместимая копия. Текущие настройки сохранены.",null));
                }finally{job.clear();}
            });
        }catch(RejectedExecutionException closed){job.clear();job.result.error("backup","Экран закрыт. Повторите операцию.",null);}
    }
    private static final class AdbJob {
        volatile Thread thread;
        volatile Installer installer;
        volatile Runnable remoteDisconnect;
        String remoteToken;
        volatile String stage="Подготовка";
        final java.util.concurrent.atomic.AtomicReference<String> stop=new java.util.concurrent.atomic.AtomicReference<>();
        void interrupt(String reason){
            if(!stop.compareAndSet(null,reason))return;
            Thread t=thread;if(t!=null)t.interrupt();
        }
        void disconnect(){Runnable remote=remoteDisconnect;if(remote!=null){remote.run();return;}Installer i=installer;if(i!=null)try{i.disconnect();}catch(Exception ignored){}}
    }
    private MethodChannel navigationChannel;
    private String notificationRoute(){
        Intent intent=getIntent();String route=intent==null?null:intent.getStringExtra("node01.noticeRoute");
        return Arrays.asList("home","station","sources","televisions","browser").contains(route)?route:null;
    }
    @Override public void onNewIntent(Intent intent){
        super.onNewIntent(intent);setIntent(intent);
        String route=notificationRoute();
        if(route==null||navigationChannel==null)return;
        navigationChannel.invokeMethod("notificationRoute",route,new MethodChannel.Result(){
            public void success(Object value){if(Boolean.TRUE.equals(value)&&getIntent()==intent)intent.removeExtra("node01.noticeRoute");}
            public void error(String code,String message,Object details){}
            public void notImplemented(){}
        });
    }
    @Override public void configureFlutterEngine(FlutterEngine engine){
        super.configureFlutterEngine(engine);PhoneTrace.init(this);PhoneTrace.log("phone.lifecycle",1,0,0);
        EmbeddedRouteBridge.installEngine(getApplicationContext());

        navigationChannel=new MethodChannel(engine.getDartExecutor().getBinaryMessenger(),"homecinema/android");
        navigationChannel.setMethodCallHandler(this::handle);
        // Remove any temporary attachment left by a terminated process.
        reportWorker.execute(()->{try{DotCardExport.clear(getApplicationContext());}catch(IOException ignored){}});
    }
    private static long number(Map<String,Object> m,String key){Object v=m.get(key);return v instanceof Number?Math.round(((Number)v).doubleValue()):-1;}
    private boolean toolkitWatching;
    Map<String,Object> state(){return state(null,null,0);}
    private Map<String,Object> state(String toolkitId,String host,int port){
        SharedPreferences p=Hub.prefs(this);
        Map<String,Object> s=new HashMap<>();
        try{s.put("version",getPackageManager().getPackageInfo(getPackageName(),0).versionName);}catch(Exception ignored){}
        s.put("updateBytes",updater.downloaded);s.put("updateTotal",updater.totalBytes);
        Hub.Snapshot hub=Hub.snapshot();
        s.put("status",hub.status);s.put("ready",hub.ready);s.put("ip",hub.ip);
        s.put("testStartedAt",p.getLong("testStartedAt",0));
        s.putAll(Hub.panelInfo(this));s.putAll(Hub.tvFileInfo());s.putAll(PhoneTrace.traceSyncStatus());s.put("castSupported",true);
        s.put("health",Hub.healthInfo(this));s.put("recovery",Hub.recoveryInfo());
        s.put("active",hub.active);s.put("autoBoot",p.getBoolean("autoBoot",false));
        s.put("wanted",p.getBoolean("wanted",false));
        s.put("torrStatus",Hub.running()?hub.torrStatus:hub.torrStatus.equals("Процесс запущен")?"Процесс завершился":hub.torrStatus);
        s.put("torrentWanted",Hub.torrentWanted(this));s.put("parserProgress",Hub.parserProgress());s.put("torrRunning",Hub.running());s.put("torrReady",Hub.torrReady());s.put("parserStatus",Hub.parserStatus());s.put("parserReady",Hub.parserReady());s.put("parserBusy",Hub.parserBusy());s.put("guestDnsWarning",Hub.guestDnsWarning());
        ParserSearch.Sources sources=Hub.indexers();s.put("indexersEnabled",sources.enabled);s.put("indexersPaused",sources.paused);s.put("indexerStatus",sources.label());s.put("starterStatus",p.getString("managedStarterStatus",""));s.put("searchStatus",Hub.lastSearch);
        s.put("wantedOnline",p.getBoolean("wantedOnline",false));s.put("onlineReady",Hub.onlineReady());s.put("onlineProbeStatus",Hub.onlineProbeStatus());s.put("onlineProbeBusy",Hub.onlineProbeBusy());
        AdbJob j=adbJob;s.put("adbBusy",j!=null);s.put("adbStage",j==null?lastAdbStage:j.stage);
        s.put("adbResult",lastAdbResult);
        // Overlay each explicit attempt with current gateway-only profile evidence.
        // A prior ACK and a stored key are not a confirmed live session.
        for(Map.Entry<String,Map<String,Object>> e:lastLink.entrySet()){
            Map<String,Object> info=new HashMap<>(e.getValue());
            Object since=info.remove("linkSince");
            info.remove("profileAck");info.remove("profileAge");
            String gateway=String.valueOf(info.get("gatewayIp"));
            Object generation=info.get("gatewayGeneration");
            if(!hub.ready||!hub.ip.equals(gateway)||!(generation instanceof Number)||
                ((Number)generation).longValue()!=hub.gatewayGeneration)info.put("linkState","network_changed");
            else{
                info.put("linkState",info.getOrDefault("probeState","unknown"));
                info.putAll(Hub.linkEvidence(this,e.getKey(),since instanceof Number?((Number)since).longValue():0L));
            }
            s.put("link."+e.getKey(),info);
        }
        s.put("personalPlayback",Hub.ownerPlaybackSummary(this));
        s.put("freeMb",getFilesDir().getUsableSpace()/1048576);s.put("nativeMetrics",p.getBoolean("nativeMetrics",true));s.put("nativeTorrent",p.getBoolean("nativeTorrent",true));
        for(Map.Entry<String,?> entry:p.getAll().entrySet()){
            if(entry.getKey().startsWith("ack."))s.put(entry.getKey(),entry.getValue());
            if(entry.getKey().startsWith("key.")&&entry.getValue() instanceof String){
                String id=entry.getKey().substring(4),key=(String)entry.getValue();
                s.put("linked."+id,true);
                if(!s.containsKey("link."+id)){
                    Map<String,Object> info=new HashMap<>();
                    info.put("gatewayIp",hub.ip);info.put("linkState","unknown");
                    info.putAll(Hub.linkEvidence(this,id,0));s.put("link."+id,info);
                }
                Map<String,Object> lan=Hub.lanResult(id,key);if(lan!=null)for(Map.Entry<String,Object> item:lan.entrySet())s.put("lan."+item.getKey()+"."+id,item.getValue());
                Map<String,Object> playback=Hub.playbackResult(id,key);if(playback!=null)s.put("playback."+id,playback);
                long age=Hub.seenAge(id,key);
                if(age>=0){s.put("seen."+id,age/1000);s.put("peer."+id,Hub.seenPeer(id,key));}
            }
        }
        try{
            android.net.wifi.WifiInfo w=getApplicationContext().getSystemService(android.net.wifi.WifiManager.class).getConnectionInfo();
            if(w!=null&&w.getFrequency()>0&&w.getRssi()>-127){
                s.put("wifiFrequency",w.getFrequency());s.put("wifiRssi",w.getRssi());s.put("wifiLink",w.getLinkSpeed());
            }
        }catch(Exception ignored){}
        if(toolkitId!=null&&searchVisit!=null){
            s.put("toolkit",Hub.toolkitSnapshot(this,toolkitId,host,port,String.valueOf(s.getOrDefault("version",""))));
            s.put("toolkitSourceCount",sources.total);
            toolkitWatching=true;
        }else if(toolkitWatching){Hub.closeToolkitWatch();toolkitWatching=false;}
        return s;
    }
    private void handle(MethodCall call,MethodChannel.Result result){
        int code=PhoneTrace.method(call.method);
        long parent=PhoneTrace.parent(call.arguments instanceof Map?call.argument("_traceParent"):null);
        if(code==0||parent==0&&PhoneTrace.passive(call.method)){handleInner(call,result);return;}
        dev.hck.diag.ActionTrace span=dev.hck.diag.ActionTrace.begin(PhoneTrace::log,dev.hck.diag.ActionTrace.Channel.PHONE_CALL,code,parent);
        try{if(call.arguments instanceof Map)span.target(PhoneTrace.targetSlot(Hub.prefs(this),call.argument("id")));}catch(RuntimeException ignored){}
        try{handleInner(call,new MethodChannel.Result(){
            public void success(Object value){
                PhoneTrace.cinemaFailure(call.method,value);
                int outcome=Boolean.FALSE.equals(value)?dev.hck.diag.ActionTrace.REJECTED:
                    value==null&&Arrays.asList("personalMediaChoose","profileBackupExport","profileBackupImport").contains(call.method)?
                    dev.hck.diag.ActionTrace.CANCELLED:dev.hck.diag.ActionTrace.RETURNED;
                span.end(outcome);result.success(value);
            }
            public void error(String error,String msg,Object details){
                span.end("cancelled".equals(error)||"canceled".equals(error)?dev.hck.diag.ActionTrace.CANCELLED:dev.hck.diag.ActionTrace.ERROR);
                result.error(error,msg,details);
            }
            public void notImplemented(){span.end(dev.hck.diag.ActionTrace.NOT_IMPLEMENTED);result.notImplemented();}
        });}catch(RuntimeException failure){span.end(dev.hck.diag.ActionTrace.ERROR);throw failure;}
    }
    private void handleInner(MethodCall call,MethodChannel.Result result){
        SharedPreferences p=Hub.prefs(this);
        switch(call.method){
            case "oledScreen":{
                boolean enabled=Boolean.TRUE.equals(call.argument("enabled"));
                Object requestedHold=call.argument("keepAwake");
                result.success(setOledScreen(enabled,requestedHold==null?enabled:Boolean.TRUE.equals(requestedHold)));return;
            }
            case "healthGuard":{
                boolean enabled=Boolean.TRUE.equals(call.argument("enabled"));p.edit().putBoolean("healthGuard",enabled).apply();result.success(true);return;
            }
            case "metricsMode":{
                boolean enabled=Boolean.TRUE.equals(call.argument("enabled"));p.edit().putBoolean("nativeMetrics",enabled).apply();PhoneTrace.log("phone.metrics_backend",enabled?1:0,0,1);result.success(true);return;
            }
            case "torrentMode":{
                boolean enabled=Boolean.TRUE.equals(call.argument("enabled"));p.edit().putBoolean("nativeTorrent",enabled).apply();NativeTorrent.setEnabled(enabled);result.success(true);return;
            }
            case "traceActionBegin":{
                Number action=call.argument("action");int kind=action==null?0:action.intValue();
                result.success(PhoneTrace.beginAction(kind,PhoneTrace.targetSlot(p,call.argument("id"))));return;
            }
            case "traceActionEnd":{
                Number id=call.argument("id"),outcome=call.argument("outcome");
                if(id!=null&&outcome!=null)PhoneTrace.endAction(id.longValue(),outcome.intValue());
                result.success(true);return;
            }
            case "requestTvLogs":result.success(PhoneTrace.requestTvLogs(p));return;
            case "traceAction":{
                Number n=call.argument("action");if(n!=null&&n.intValue()>=0&&n.intValue()<64)PhoneTrace.log("phone.action",n.intValue(),0,0);
                result.success(true);return;
            }
            case "consumeNotificationRoute":{
                String route=notificationRoute();if(route!=null)getIntent().removeExtra("node01.noticeRoute");
                result.success(route);return;
            }
            case "saveNavigation":{
                Object page=call.argument("page"),path=call.argument("path");
                if(!(page instanceof String)||!((String)page).matches("[a-zA-Z]{1,32}")||!(path instanceof List)||((List<?>)path).size()>20){result.success(false);return;}
                try{
                    JSONArray rows=new JSONArray();
                    for(Object key:(List<?>)path){
                        if(!(key instanceof String)||!((String)key).matches("[a-zA-Z]{1,32}"))throw new IOException();
                        rows.put(key);
                    }
                    JSONObject offsets=new JSONObject();Object raw=call.argument("offsets");
                    if(raw instanceof Map&&((Map<?,?>)raw).size()<=20)for(Map.Entry<?,?> entry:((Map<?,?>)raw).entrySet()){
                        if(!(entry.getKey() instanceof String)||!((String)entry.getKey()).matches("[a-zA-Z]{1,32}")||!(entry.getValue() instanceof Number))continue;
                        double offset=((Number)entry.getValue()).doubleValue();
                        if(Double.isFinite(offset)&&offset>=0&&offset<=100000)offsets.put((String)entry.getKey(),offset);
                    }
                    p.edit().putString("navigationRoute",new JSONObject().put("page",page).put("path",rows).put("offsets",offsets).toString()).apply();
                    result.success(true);
                }catch(Exception invalid){result.success(false);}
                return;
            }
            case "tracePage":{
                Number n=call.argument("page"),detail=call.argument("detail");if(n!=null&&n.intValue()>=0&&n.intValue()<6)PhoneTrace.log("phone.page",n.intValue(),detail!=null&&detail.intValue()>0&&detail.intValue()<64?detail.intValue():0,0);
                result.success(true);return;
            }
            case "personalMediaStatus":mediaTask(result,PersonalMediaLibrary::status);return;
            case "personalMediaChoose":chooseMedia(result);return;
            case "personalMediaScan":mediaTask(result,this::scanMedia);return;
            case "personalMediaForget":mediaTask(result,library->{library.forget();Hub.cancelPersonalFile();Hub.forgetPersonalPlayback();return library.status();});return;
            case "personalHistoryEnable":{
                boolean enabled=Boolean.TRUE.equals(call.argument("enabled")),confirmed=Boolean.TRUE.equals(call.argument("confirmed"));
                mediaTask(result,library->{if(!library.enableHistory(enabled,confirmed))throw new IOException();return library.status();});return;
            }
            case "personalHistoryClear":{
                String revision=call.argument("revision");Number index=call.argument("id");
                if(!Boolean.TRUE.equals(call.argument("confirmed"))||index!=null&&(revision==null||index.longValue()<0||
                    index.longValue()>=PersonalMediaIndex.MAX_SCAN||index.doubleValue()!=index.longValue())){
                    result.error("media","Подтвердите очистку истории",null);return;
                }
                mediaTask(result,library->{if(!library.clearHistory(revision,index==null?null:index.intValue()))throw new IOException();return library.status();});return;
            }
            case "onlineOwnerSearch":{
                String tv=call.argument("tvId"),client=call.argument("clientId"),query=call.argument("query");Number year=call.argument("year");
                if(tv==null||!tv.matches("[0-9a-f]{32}")||client==null||!client.matches("[0-9a-f]{32}")||
                    query==null||query.length()>120||year==null||year.longValue()<1888||year.longValue()>2100||year.doubleValue()!=year.longValue()){
                    result.success(OnlineOwnerSearch.status("invalid_query"));return;
                }
                String owner=tv+client;
                if(!onlineOwner.compareAndSet(null,owner)){result.success(OnlineOwnerSearch.status("busy"));return;}
                try{onlineSearchWorker.execute(()->{
                    Map<String,Object> response;
                    try{response=Hub.ownerOnlineSearch(this,tv,client,query,year.intValue(),()->owner.equals(onlineOwner.get()));}
                    catch(Exception unavailable){response=OnlineOwnerSearch.status("unavailable");}
                    if(!owner.equals(onlineOwner.get())){Hub.ownerOnlineCancel(tv,client);response=OnlineOwnerSearch.status("stale");}
                    Map<String,Object> reply=response;ui.post(()->result.success(reply));
                });}catch(RejectedExecutionException busy){onlineOwner.compareAndSet(owner,null);result.success(OnlineOwnerSearch.status("busy"));}
                return;
            }
            case "onlineOwnerPrepare":{
                String tv=call.argument("tvId"),client=call.argument("clientId"),search=call.argument("searchId"),selection=call.argument("resultId");
                if(tv==null||!tv.matches("[0-9a-f]{32}")||client==null||!client.matches("[0-9a-f]{32}")||
                    search==null||!search.matches("[0-9a-f]{32}")||selection==null||!selection.matches("[0-9a-f]{32}")||
                    !Boolean.TRUE.equals(call.argument("confirmed"))){result.success(OnlineOwnerSearch.status("invalid"));return;}
                String owner=tv+client;
                if(!owner.equals(onlineOwner.get())){result.success(OnlineOwnerSearch.status("stale"));return;}
                try{onlineSearchWorker.execute(()->{
                    Map<String,Object> response;
                    try{response=Hub.ownerOnlinePrepare(this,tv,client,search,selection,()->owner.equals(onlineOwner.get()));}
                    catch(Exception unavailable){response=OnlineOwnerSearch.status("unavailable");}
                    if(!owner.equals(onlineOwner.get())){Hub.ownerOnlineCancel(tv,client);response=OnlineOwnerSearch.status("stale");}
                    Map<String,Object> reply=response;ui.post(()->result.success(reply));
                });}catch(RejectedExecutionException busy){result.success(OnlineOwnerSearch.status("busy"));}
                return;
            }
            case "onlineOwnerCancel":{
                String tv=call.argument("tvId"),client=call.argument("clientId");
                if(tv!=null&&tv.matches("[0-9a-f]{32}")&&client!=null&&client.matches("[0-9a-f]{32}")){
                    String current=onlineOwner.get();if((tv+client).equals(current))onlineOwner.compareAndSet(current,null);
                    Hub.ownerOnlineCancel(tv,client);
                }
                result.success(true);return;
            }
            case "torrentOwnerCompareCancel":{
                String tv=call.argument("tvId"),client=call.argument("clientId");
                if(tv!=null&&tv.matches("[0-9a-f]{32}")&&client!=null&&client.matches("[0-9a-f]{32}")&&(tv+client).equals(torrentOwner.get()))
                    Hub.ownerTorrentCompareCancel(tv,client);
                result.success(true);return;
            }
            case "torrentOwnerCompare":{
                String tv=call.argument("tvId"),client=call.argument("clientId");
                if(tv==null||!tv.matches("[0-9a-f]{32}")||client==null||!client.matches("[0-9a-f]{32}")||
                    !(tv+client).equals(torrentOwner.get())){result.success(Collections.singletonMap("status","stale"));return;}
                result.success(Hub.ownerTorrentCompare(this,tv,client,Boolean.TRUE.equals(call.argument("arm"))));return;
            }
            case "torrentOwnerSearch":case "torrentOwnerMore":case "torrentOwnerMetadata":case "torrentOwnerPrepare":{
                String method=call.method,tv=call.argument("tvId"),client=call.argument("clientId"),
                    query=call.argument("query"),search=call.argument("searchId"),selection=call.argument("resultId");
                Number index=call.argument("index");
                String more=call.argument("moreToken");
                boolean isSearch=method.equals("torrentOwnerSearch"),isMeta=method.equals("torrentOwnerMetadata"),isMore=method.equals("torrentOwnerMore");
                if(tv==null||!tv.matches("[0-9a-f]{32}")||
                    (client==null||!client.matches("[0-9a-f]{32}"))||isSearch&&(query==null||query.length()>120)||
                    !isSearch&&(search==null||!search.matches("[0-9a-f]{32}"))||
                    !isSearch&&!isMore&&(selection==null||!selection.matches("[0-9a-f]{32}"))||
                    isMore&&(more==null||!more.matches("[0-9a-f]{32}"))||
                    !isSearch&&!isMeta&&!isMore&&(index==null||index.longValue()<1||index.longValue()>100000||index.doubleValue()!=index.longValue())){
                    result.success(Collections.singletonMap("status","invalid"));return;
                }
                boolean confirmed=Boolean.TRUE.equals(call.argument("confirmed"));
                String owner=tv+client;
                if(isSearch)torrentOwner.set(owner);
                else if(!owner.equals(torrentOwner.get())){result.success(Collections.singletonMap("status","stale"));return;}
                try{torrentWorker.execute(()->{
                    Map<String,Object> response;
                    try{response=!owner.equals(torrentOwner.get())?Collections.singletonMap("status","stale"):isSearch?Hub.ownerTorrentSearch(this,tv,client,query):
                        isMore?Hub.ownerTorrentMore(this,tv,client,search,more):
                        isMeta?Hub.ownerTorrentMetadata(this,tv,search,selection,confirmed):
                        Hub.ownerTorrentPrepare(this,tv,search,selection,index.intValue());}
                    catch(Exception unavailable){response=Collections.singletonMap("status","unavailable");}
                    if(!owner.equals(torrentOwner.get())){Hub.ownerTorrentCancel(tv,client);response=Collections.singletonMap("status","stale");}
                    Map<String,Object> reply=response;ui.post(()->result.success(reply));
                });}catch(RejectedExecutionException busy){if(isSearch)torrentOwner.compareAndSet(owner,null);result.success(Collections.singletonMap("status","busy"));}
                return;
            }
            case "torrentOwnerSearchSelected":{
                String tv=call.argument("tvId"),client=call.argument("clientId"),search=call.argument("searchId"),query=call.argument("query");
                Object fingerprint=call.argument("savedSourceFingerprint");
                int source=ScopedProxyRoute.positive(call.argument("savedSourceId"),Integer.MAX_VALUE);
                if(tv==null||!tv.matches("[0-9a-f]{32}")||client==null||!client.matches("[0-9a-f]{32}")||
                    search==null||!search.matches("[0-9a-f]{32}")||query==null||query.trim().isEmpty()||query.length()>120||
                    query.codePoints().anyMatch(Character::isISOControl)||source<=0||!(fingerprint instanceof String)||
                    !((String)fingerprint).matches("[A-Za-z0-9+/]{43}=")||!Boolean.TRUE.equals(call.argument("confirmed"))){
                    result.success(Collections.singletonMap("status","invalid"));return;
                }
                String owner=tv+client;
                java.util.function.BooleanSupplier visit=searchAllowed(NetworkDoctor.stamp(getApplicationContext()));
                java.util.function.BooleanSupplier live=()->owner.equals(torrentOwner.get())&&visit.getAsBoolean();
                if(!live.getAsBoolean()){result.success(Collections.singletonMap("status","stale"));return;}
                try{torrentWorker.execute(()->{
                    Map<String,Object> reply;
                    try{reply=Hub.ownerTorrentSearchSelected(this,tv,client,search,query,source,(String)fingerprint,live);}
                    catch(Exception unavailable){reply=Collections.singletonMap("status","unavailable");}
                    Map<String,Object> done=reply;
                    ui.post(()->result.success(live.getAsBoolean()?done:Collections.singletonMap("status","stale")));
                });}catch(RejectedExecutionException busy){result.success(Collections.singletonMap("status","busy"));}return;
            }
            case "torrentOwnerLeaseCurrent":{
                String tv=call.argument("tvId"),client=call.argument("clientId"),search=call.argument("searchId"),query=call.argument("query");
                result.success(tv!=null&&client!=null&&(tv+client).equals(torrentOwner.get())&&Hub.ownerTorrentLeaseCurrent(this,tv,client,search,query));return;
            }
            case "torrentOwnerCancel":{
                String tv=call.argument("tvId"),client=call.argument("clientId");
                if(tv!=null&&tv.matches("[0-9a-f]{32}")&&client!=null&&client.matches("[0-9a-f]{32}")){
                    String current=torrentOwner.get();if((tv+client).equals(current))torrentOwner.compareAndSet(current,null);
                    Hub.ownerTorrentCancel(tv,client);
                }
                result.success(true);return;
            }
            case "personalMediaOfferToTv":{
                String revision=call.argument("revision"),tvId=call.argument("tvId");Number index=call.argument("id");
                if(!Boolean.TRUE.equals(call.argument("confirmed"))||revision==null||tvId==null||!tvId.matches("[0-9a-f]{32}")||index==null||
                    index.longValue()<0||index.longValue()>=PersonalMediaIndex.MAX_SCAN||index.doubleValue()!=index.longValue()){
                    result.error("media","Подтвердите выбранный файл и телевизор",null);return;
                }
                mediaTask(result,library->Hub.offerPersonalFile(this,tvId,library.copyFile(revision,index.intValue())));return;
            }
            case "personalPlaybackPrepare":{
                String revision=call.argument("revision"),tvId=call.argument("tvId");Number index=call.argument("id");
                if(revision==null||tvId==null||!tvId.matches("[0-9a-f]{32}")||index==null||
                    index.longValue()<0||index.longValue()>=PersonalMediaIndex.MAX_SCAN||index.doubleValue()!=index.longValue()){
                    result.error("media","Выберите файл и привязанный телевизор",null);return;
                }
                mediaTask(result,library->Hub.preparePersonalPlayback(this,tvId,library.playbackFile(revision,index.intValue())));return;
            }
            case "personalPlaybackStatus":{
                String id=call.argument("id"),commandId=call.argument("commandId");
                if(id==null||!id.matches("[0-9a-f]{32}")||commandId!=null&&!commandId.matches("[0-9a-f]{32}")){
                    result.error("playback","Выберите телевизор",null);return;
                }
                try{worker.execute(()->{Map<String,Object> status=Hub.ownerPlaybackStatus(this,id,commandId);ui.post(()->result.success(status));});}
                catch(RejectedExecutionException closed){result.success(Collections.singletonMap("status","tv_unready"));}
                return;
            }
            case "personalPlaybackControlStatus":{
                String id=call.argument("id"),control=call.argument("controlId");
                if(id==null||!id.matches("[0-9a-f]{32}")||control==null||!control.matches("[0-9a-f]{32}")){
                    result.error("playback","Выберите текущий просмотр",null);return;
                }
                try{worker.execute(()->{Map<String,Object> status=Hub.ownerControlStatus(this,id,control);ui.post(()->result.success(status));});}
                catch(RejectedExecutionException closed){result.success(Collections.singletonMap("status","tv_unready"));}
                return;
            }
            case "personalPlaybackCancel":{
                String id=call.argument("id");if(id!=null&&id.matches("[0-9a-f]{32}")&&id.equals(Hub.playbackSelected(p)))Hub.cancelUnconfirmedPlayback(id);
                result.success(true);return;
            }
            case "personalMediaOpen":case "personalMediaInspect":{
                String revision=call.argument("revision");Number id=call.argument("id");
                if(revision==null||id==null||id.longValue()<0||id.longValue()>=PersonalMediaIndex.MAX_SCAN||
                    id.doubleValue()!=id.longValue()){result.error("media","Сначала обновите список файлов",null);return;}
                if(call.method.equals("personalMediaInspect")){
                    String tvId=call.argument("tvId");
                    mediaTask(result,library->inspectMedia(library,revision,id.intValue(),tvId));
                }else mediaTask(result,library->library.viewer(revision,id.intValue()));
                return;
            }
            case "githubReportStatus":case "githubReportSetup":case "githubReportForget":
            case "githubReportPreview":case "githubReportSend":{
                final String method=call.method;
                final String token=call.argument("token");
                final boolean consent=Boolean.TRUE.equals(call.argument("publicConsent"));
                reportWorker.execute(()->{
                    try{
                        GithubReportStore store=new GithubReportStore(this);
                        GithubReportClient client=new GithubReportClient();
                        Object output;
                        switch(method){
                            case "githubReportStatus":output=store.configured();break;
                            case "githubReportForget":store.clear();output=true;break;
                            case "githubReportSetup":
                                if(!consent||!GithubReport.tokenFormat(token))throw new IOException();
                                client.verify(token);store.save(token);output=true;break;
                            case "githubReportPreview":case "githubReportSend":{
                                if(method.equals("githubReportSend")&&(!consent||!store.configured()))throw new IOException();
                                String version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;
                                GithubReport report=GithubReport.project(PhoneTrace.report(this),version);
                                if(method.equals("githubReportPreview")){
                                    Map<String,Object> preview=new HashMap<>();preview.put("summary",report.summary());
                                    preview.put("first",String.join("\n",report.rows.subList(0,Math.min(12,report.rows.size()))));
                                    output=preview;
                                }else output=client.upload(store.read(),report);
                                break;
                            }
                            default:throw new IOException();
                        }
                        final Object value=output;ui.post(()->result.success(value));
                    }catch(GithubReportClient.Failure e){
                        final int code=e.status;
                        ui.post(()->result.error("github","GitHub HTTP "+code+". Проверьте токен, разрешения и доступность issue #1.",null));
                    }catch(Exception e){
                        ui.post(()->result.error("github","Операция с GitHub не выполнена. Проверьте сеть, токен и настройки; ничего автоматически не повторяется.",null));
                    }
                });return;
            }
            case "dotCardPreview":case "dotCardShare":case "dotCardClear":{
                final String method=call.method;
                final Object visit=searchVisit;
                final Object rawToken=call.argument("preview");
                final boolean consent=Boolean.TRUE.equals(call.argument("consent"));
                try{reportWorker.execute(()->{
                    try{
                        if(visit==null||searchVisit!=visit)throw new IOException();
                        if(method.equals("dotCardClear")){
                            // Suppress old journal entries without deleting the
                            // independent diagnostics journal or future failures.
                            if(!p.edit().putLong(DOT_CLEAR,System.currentTimeMillis()).commit())throw new IOException();
                            dotPreview.clear();DotCardExport.clear(getApplicationContext());
                            ui.post(()->result.success(true));return;
                        }
                        if(method.equals("dotCardPreview")){
                            dotPreview.clear();
                            long now=System.currentTimeMillis();
                            DotFailureCard card=PhoneTrace.latestFailure(now,p.getLong(DOT_CLEAR,0));
                            int build=getPackageManager().getPackageInfo(getPackageName(),0).versionCode;
                            Map<String,Object> value=new HashMap<>();
                            if(card!=null){
                                String text=card.text(now,build);
                                String id=dotPreview.set(text,SystemClock.elapsedRealtime(),card.remaining(now),java.util.UUID.randomUUID().toString());
                                if(!id.isEmpty()){value.put("text",text);value.put("preview",id);
                                    ui.postDelayed(()->dotPreview.discard(id),Math.min(DotFailureCard.PREVIEW_MS,card.remaining(now)));}
                            }
                            ui.post(()->{if(searchVisit!=visit){dotPreview.discard((String)value.get("preview"));result.error("dotCard","Экран закрыт",null);}
                                else result.success(value);});return;
                        }
                        if(!consent||!(rawToken instanceof String))throw new IOException();
                        String text=dotPreview.take((String)rawToken,SystemClock.elapsedRealtime());
                        if(text.isEmpty())throw new IOException();
                        Intent send=DotCardExport.prepare(getApplicationContext(),text);
                        ui.post(()->{
                            try{
                                if(searchVisit!=visit||isFinishing()||isDestroyed())throw new IOException();
                                startActivity(Intent.createChooser(send,"Поделиться карточкой NODE01"));result.success(true);
                            }catch(Exception error){result.error("dotCard","Не удалось открыть отправку. Повторите предварительный просмотр.",null);}
                        });
                    }catch(Exception error){ui.post(()->result.error("dotCard","Карточка недоступна. Обновите предварительный просмотр.",null));}
                });}catch(RejectedExecutionException closed){result.error("dotCard","Экран закрыт",null);}
                return;
            }
            case "exportLogs":
                worker.execute(()->{
                    try{
                        PhoneTrace.log("phone.export",1,0,0);File file=PhoneTrace.export(this);
                        ui.post(()->{
                            try{
                                android.net.Uri uri=androidx.core.content.FileProvider.getUriForFile(this,getPackageName()+".diagnostics",file);
                                Intent send=new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                send.setClipData(ClipData.newRawUri("NODE01 diagnostics",uri));
                                startActivity(Intent.createChooser(send,"Отправить журнал NODE01"));result.success(true);
                            }catch(Exception e){result.error("share","Не удалось открыть отправку журнала",null);}
                        });
                    }catch(Exception e){ui.post(()->result.error("journal","Не удалось подготовить журнал",null));}
                });return;
            case "checkUpdate":
                worker.execute(()->{
                    try{Map<String,Object> release=updater.check();ui.post(()->result.success(release));}
                    catch(Exception e){ui.post(()->result.error("update","Не удалось проверить релизы GitHub. Проверьте интернет.",null));}
                });return;
            case "installUpdate":{
                Number requested=call.argument("code");
                if(requested==null){result.error("update","Сначала проверьте обновления",null);return;}
                if(!updater.permission()){
                    try{startActivity(updater.permissionIntent());result.success("permission");}
                    catch(Exception e){result.error("update","Разрешение на установку приложений недоступно",null);}
                    return;
                }
                worker.execute(()->{
                    try{
                        File file=updater.download(requested.longValue());
                        ui.post(()->{
                            try{
                                if(isFinishing()||isDestroyed())throw new IOException();
                                startActivity(updater.installIntent(file));result.success("installer");
                            }catch(Exception e){result.error("update","Не удалось открыть установщик Android",null);}
                        });
                    }catch(Exception e){
                        String reason=e instanceof IOException&&e.getMessage()!=null&&e.getMessage().matches("[А-Яа-яЁё0-9 APK., -]+")?e.getMessage():"Не удалось скачать или проверить APK. Старое приложение не изменено.";
                        ui.post(()->result.error("update",reason,null));
                    }
                });return;
            }
            case "panelToggle":{
                boolean enable=Boolean.TRUE.equals(call.argument("enabled"));
                worker.execute(()->{
                    boolean success=Hub.panelToggle(this,enable);
                    ui.post(()->{if(success)result.success(true);else result.error("panel","Не удалось применить настройки панели. Проверьте сервер и хранилище.",null);});
                });return;
            }
            case "panelRetry":
                result.success(Hub.panelRetry());return;
            case "panelPair":{
                boolean admin=Boolean.TRUE.equals(call.argument("admin"));
                worker.execute(()->{
                    PanelSessions.Pairing pair=Hub.panelPair(admin);
                    if(pair==null){ui.post(()->result.error("panel","Сначала дождитесь готовности HTTPS панели.",null));return;}
                    Map<String,Object> info=new HashMap<>(Hub.panelInfo(this));info.put("code",pair.code);info.put("admin",pair.admin);
                    ui.post(()->result.success(info));
                });return;
            }
            case "panelRevoke":
                worker.execute(()->{boolean ok=Hub.panelRevoke(this);ui.post(()->{if(ok)result.success(true);else result.error("panel","Не удалось сохранить отзыв доступа",null);});});return;
            case "dropQueueInfo":
                worker.execute(()->{Map<String,Object> q=PanelManager.queue(this).phoneInfo();ui.post(()->result.success(q));});return;
            case "dropQueueApprove":{
                String id=call.argument("id");boolean confirm=Boolean.TRUE.equals(call.argument("confirmed"));
                worker.execute(()->{boolean ok=Hub.panelInfo(this).get("panelReady")==Boolean.TRUE&&PanelManager.queue(this).approve(id,confirm);ui.post(()->result.success(ok));});return;
            }
            case "dropQueueCancel":{
                String id=call.argument("id");
                worker.execute(()->{boolean ok=PanelManager.queue(this).cancelPlan(null,id,true);ui.post(()->result.success(ok));});return;
            }
            case "dropQueueCancelItem":{
                String id=call.argument("id");Object index=call.argument("index");int i=index instanceof Number?((Number)index).intValue():-1;
                worker.execute(()->{boolean ok=PanelManager.queue(this).cancelItem(null,id,i,true);ui.post(()->result.success(ok));});return;
            }
            case "dropQueueDelete":{
                String id=call.argument("id");boolean confirm=Boolean.TRUE.equals(call.argument("confirmed"));
                worker.execute(()->{boolean ok=confirm&&PanelManager.queue(this).delete(id);ui.post(()->result.success(ok));});return;
            }
            case "dropQueueShare":
                try{
                    String id=call.argument("id");File f=PanelManager.queue(this).receipt(id);
                    if(f==null||isFinishing()||isDestroyed())throw new IOException();
                    android.net.Uri uri=androidx.core.content.FileProvider.getUriForFile(this,getPackageName()+".diagnostics",f);
                    Intent share=new Intent(Intent.ACTION_SEND).setType(NodeDrop.mime(f.getName())).putExtra(Intent.EXTRA_STREAM,uri);
                    share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);share.setClipData(ClipData.newRawUri("NODE Drop",uri));
                    startActivity(Intent.createChooser(share,"Передать принятый файл"));result.success(true);
                }catch(Exception failed){result.error("drop","Принятый файл недоступен.",null);}return;
            case "dropIssue":{
                Object requested=call.argument("limit");
                long limit=requested instanceof Number?((Number)requested).longValue():0;
                worker.execute(()->{
                    NodeDrop.Consent consent=Hub.dropIssue(limit);
                    ui.post(()->{if(consent==null)result.error("drop","Панель, свободное место или приём недоступны. Проверьте состояние.",null);else result.success(consent.values());});
                });return;
            }
            case "dropCancel":
                worker.execute(()->{PanelManager.drop(this).cancel();ui.post(()->result.success(true));});return;
            case "dropOfferToTv":{
                String tvId=call.argument("id");
                worker.execute(()->{boolean ok=Hub.offerFile(this,tvId);ui.post(()->{if(ok)result.success(true);else result.error("tv_file","Не удалось предложить файл. Проверьте связь с выбранным ТВ, формат файла и предыдущую передачу.",null);});});return;
            }
            case "dropCancelTv":
                Hub.cancelFile();result.success(true);return;
            case "dropDelete":
                worker.execute(()->{Hub.cancelReceiptFile();boolean ok=PanelManager.drop(this).deleteReceipt();ui.post(()->{if(ok)result.success(true);else result.error("drop","Не удалось удалить принятый файл.",null);});});return;
            case "dropShare":
                try{
                    File f=PanelManager.drop(this).receipt();
                    if(f==null||isFinishing()||isDestroyed())throw new IOException();
                    android.net.Uri uri=androidx.core.content.FileProvider.getUriForFile(this,getPackageName()+".diagnostics",f);
                    Intent share=new Intent(Intent.ACTION_SEND).setType(NodeDrop.mime(f.getName())).putExtra(Intent.EXTRA_STREAM,uri);
                    share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);share.setClipData(ClipData.newRawUri("NODE Drop",uri));
                    startActivity(Intent.createChooser(share,"Передать принятый файл"));result.success(true);
                }catch(Exception failed){result.error("drop","Принятый файл или меню передачи недоступны.",null);}return;
            case "panelCertificate":
                worker.execute(()->{
                    try{
                        File root=Hub.panelCertificate();
                        if(root==null||root.length()>8192)throw new IOException();
                        File dir=new File(getCacheDir(),"panel-cert");if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException();
                        File target=new File(dir,"NODE01-panel.cer");
                        java.nio.file.Files.copy(root.toPath(),target.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        ui.post(()->{
                            try{
                                if(isFinishing()||isDestroyed())throw new IOException();
                                android.net.Uri uri=androidx.core.content.FileProvider.getUriForFile(this,getPackageName()+".diagnostics",target);
                                Intent share=new Intent(Intent.ACTION_SEND);share.setType("application/pkix-cert");share.putExtra(Intent.EXTRA_STREAM,uri);
                                share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);share.setClipData(ClipData.newRawUri("NODE01 public CA",uri));
                                startActivity(Intent.createChooser(share,"Публичный сертификат NODE01"));result.success(true);
                            }catch(Exception e){result.error("panel","Не удалось открыть меню передачи сертификата.",null);}
                        });
                    }catch(Exception e){ui.post(()->result.error("panel","Сертификат не готов. Включите панель.",null));}
                });return;
            case "testMark":{
                boolean start=Boolean.TRUE.equals(call.argument("start"));
                long before=p.getLong("testStartedAt",0);
                if(start==(before>0)){result.success(false);return;}
                if(start)p.edit().putLong("testStartedAt",System.currentTimeMillis()).apply();
                else p.edit().remove("testStartedAt").apply();
                Hub.Snapshot mark=Hub.snapshot();
                int mask=(mark.active?1:0)|(mark.ready?2:0)|(Hub.torrReady()?4:0)|(Hub.parserReady()?8:0)|(Hub.onlineReady()?16:0);
                PhoneTrace.log("phone.test_mark",start?1:2,mask,Hub.tvCounts(p)[0]);
                result.success(true);return;
            }
            case "pulse":metricsWorker.execute(()->{
                Map<String,Object> report=PhoneTrace.pulse(this);ui.post(()->result.success(report));
            });return;
            case "toolkitClose":if(toolkitWatching){Hub.closeToolkitWatch();toolkitWatching=false;}result.success(null);return;
            case "state":{if(!(call.arguments instanceof Map)){result.success(state());return;}
                Object id=call.argument("toolkitTv"),host=call.argument("toolkitHost"),port=call.argument("toolkitPort");
                result.success(id instanceof String&&host instanceof String&&port instanceof Integer?
                    state((String)id,(String)host,(Integer)port):state());return;}
            case "viewingCheckSnapshot":{
                String target=call.argument("id");
                if(target!=null&&!target.matches("[a-f0-9]{32}")){result.error("viewing","Некорректный выбор ТВ",null);return;}
                boolean refreshSources=Boolean.TRUE.equals(call.argument("refreshSources"));
                final Object visit=searchVisit;
                try{worker.execute(()->{
                    Map<String,Object> value=visit==null||searchVisit!=visit?Collections.singletonMap("status","changed"):
                        ViewingCheckSnapshot.read(getApplicationContext(),target,refreshSources);
                    ui.post(()->result.success(value));
                });}catch(RejectedExecutionException unavailable){result.error("viewing","Проверка занята, повторите позже",null);}
                return;
            }
            case "afterUpdateSnapshot":{
                String target=call.argument("id");
                boolean capture=Boolean.TRUE.equals(call.argument("capture"));
                final Object visit=searchVisit;
                try{worker.execute(()->{
                    Map<String,Object> value=visit==null||visit!=searchVisit?Collections.singletonMap("status","changed"):
                        AfterUpdateSnapshot.read(getApplicationContext(),target,capture);
                    ui.post(()->result.success(visit!=searchVisit?Collections.singletonMap("status","changed"):value));
                });}catch(RejectedExecutionException closed){result.error("benchmark","Проверка занята",null);}
                return;
            }
            case "afterUpdateRead":result.success(AfterUpdateSnapshot.storage(this).getString("samples",""));return;
            case "afterUpdateSave":{
                String data=call.argument("data");
                if(data==null||data.length()>16384){result.error("benchmark","Недопустимый размер замеров",null);return;}
                try{if(data.length()>0&&new JSONArray(data).length()>30)throw new IllegalArgumentException();}
                catch(Exception invalid){result.error("benchmark","Недопустимые замеры",null);return;}
                final Object visit=searchVisit;
                try{worker.execute(()->{
                    boolean saved=visit!=null&&searchVisit==visit&&AfterUpdateSnapshot.storage(getApplicationContext()).edit().putString("samples",data).commit();
                    ui.post(()->result.success(saved));
                });}catch(RejectedExecutionException closed){result.error("benchmark","Проверка занята",null);}
                return;
            }
            case "shareViewingReport":{
                String report=call.argument("text");
                if(report==null||report.length()>4096||!report.startsWith("NODE01 · проверка просмотра\n")){
                    result.error("viewing","Нет корректного отчёта",null);return;
                }
                try{
                    Intent share=new Intent(Intent.ACTION_SEND);share.setType("text/plain");share.putExtra(Intent.EXTRA_TEXT,report);
                    startActivity(Intent.createChooser(share,"Поделиться отчётом NODE01"));result.success(true);
                }catch(Exception e){result.error("share","Не удалось открыть меню отправки",null);}
                return;
            }
            case "rootCompatibilityCheck":{
                // Explicit device-only visibility check. No process, permissions,
                // root-manager query, file contents, iptables or privileged operation.
                try{networkDoctorWorker.execute(()->{
                    Map<String,Object> report=RootCompatibility.inspect(Build.VERSION.SDK_INT,Build.SUPPORTED_ABIS,path->{
                        try{android.system.Os.lstat(path);return RootCompatibility.Visibility.VISIBLE;}
                        catch(android.system.ErrnoException e){
                            if(e.errno==android.system.OsConstants.ENOENT||e.errno==android.system.OsConstants.ENOTDIR)
                                return RootCompatibility.Visibility.NOT_VISIBLE;
                            return RootCompatibility.Visibility.UNKNOWN;
                        }
                    });
                    ui.post(()->result.success(report));
                });}catch(RejectedExecutionException e){result.error("network","Другая проверка сети уже выполняется",null);}
                return;
            }
            case "rootPreflight":{
                if(!Boolean.TRUE.equals(call.argument("consent"))){
                    result.error("root","Для проверки root нужно явное подтверждение.",null);return;
                }
                try{networkDoctorWorker.execute(()->{
                    Map<String,Object> report=RootPreflight.check();
                    ui.post(()->result.success(report));
                });}catch(RejectedExecutionException e){
                    result.error("network","Другая проверка сети уже выполняется",null);
                }return;
            }
            case "byeDpiStatus":result.success(EmbeddedByeDpi.status(getApplicationContext()));return;
            case "byeDpiStart":case "byeDpiTest":case "byeDpiStop":{
                final String method=call.method;
                final Object value=call.argument("profile");
                if("byeDpiStart".equals(method)&&!EmbeddedByeDpi.validProfile(value)){
                    result.error("byedpi","Выберите доступный профиль.",null);return;
                }
                ExecutorService target="byeDpiStop".equals(method)?byeStopWorker:networkDoctorWorker;
                try{target.execute(()->{
                    try{
                        Map<String,Object> response;
                        if("byeDpiStart".equals(method)){
                            EmbeddedByeDpi.start(getApplicationContext(),((Number)value).intValue(),"");
                            response=EmbeddedByeDpi.status(getApplicationContext());
                        }else if("byeDpiStop".equals(method)){
                            // Close the actual listener first, independently of
                            // source API/lock delays. Then recover owned metadata.
                            try{EmbeddedByeDpi.stop();}catch(RuntimeException pendingStop){}
                            Map<String,Object> rollback=null;
                            synchronized(SourceSetup.MUTATION){
                                boolean pending=true;
                                try{pending=!EmbeddedRouteBridge.journal(getApplicationContext()).getString("journal","").isEmpty();}catch(Exception ignored){}
                                if(pending)rollback=EmbeddedRouteBridge.stop(getApplicationContext(),p);
                            }
                            response=EmbeddedByeDpi.status(getApplicationContext());
                            boolean stopped=!Boolean.TRUE.equals(response.get("running"))&&!Boolean.TRUE.equals(response.get("cleanupPending"));
                            response.put("engineStopped",stopped);
                            if(!stopped)response.put("notice","Остановка процесса не подтверждена. Повторите остановку.");
                            else if(rollback!=null&&rollback.get("notice") instanceof String)response.put("notice",rollback.get("notice"));
                        }else response=EmbeddedByeDpi.test(getApplicationContext());
                        ui.post(()->result.success(response));
                    }catch(Exception e){ui.post(()->result.error("byedpi","Сессия не запущена или уже завершена. Проверьте состояние.",null));}
                });}catch(RejectedExecutionException e){result.error("byedpi","Операция не выполнена.",null);}return;
            }
            case "networkRouteStamp":result.success(NetworkDoctor.stamp(getApplicationContext()));return;
            case "previewTempCleanup":case "cleanTempFiles":{
                final boolean preview="previewTempCleanup".equals(call.method);
                final Object token=call.argument("token");
                if(!preview&&(!Boolean.TRUE.equals(call.argument("confirmed"))||!(token instanceof String))){
                    result.error("cleanup","Подтвердите показанный объём.",null);return;
                }
                try{worker.execute(()->{
                    try{
                        Map<String,Object> report;
                        if(preview){cleanupPlan=OwnedTempCleanup.preview(getCacheDir().toPath(),getFilesDir().toPath(),System.currentTimeMillis());report=cleanupPlan.summary();}
                        else{OwnedTempCleanup.Plan plan=cleanupPlan;cleanupPlan=null;report=OwnedTempCleanup.clean(plan,(String)token,System.currentTimeMillis());}
                        ui.post(()->result.success(report));
                    }catch(Exception changed){cleanupPlan=null;ui.post(()->result.error("cleanup","Состав временных файлов изменился. Проверьте объём ещё раз.",null));}
                });}catch(RejectedExecutionException e){result.error("cleanup","Экран закрыт.",null);}
                return;
            }
            case "torrentWanted":{
                Object value=call.argument("wanted");
                if(!(value instanceof Boolean)||!Boolean.TRUE.equals(call.argument("confirmed"))){
                    result.error("module","Подтвердите изменение передачи.",null);return;
                }
                try{worker.execute(()->{
                    boolean saved=Hub.setTorrentWanted(getApplicationContext(),(Boolean)value);
                    ui.post(()->result.success(saved));
                });}catch(RejectedExecutionException closed){result.error("module","Экран закрыт.",null);}
                return;
            }
            case "retryModule":{
                Object module=call.argument("module");
                if(!(module instanceof String)||!Boolean.TRUE.equals(call.argument("confirmed"))){
                    result.error("module","Подтвердите запуск модуля.",null);return;
                }
                result.success(Hub.retryModule((String)module));return;
            }
            case "networkReadiness":result.success(Hub.networkReadiness(getApplicationContext()));return;
            case "networkDoctor":case "localProxyDoctor":case "p2pMeasure":case "dohDoctor":{
                final boolean proxy=call.method.equals("localProxyDoctor"),p2p=call.method.equals("p2pMeasure"),doh=call.method.equals("dohDoctor");
                final int provider=doh?DohProbe.provider(call.argument("provider")):0;
                if(doh&&provider==0){result.error("network","Выберите доверенный DoH-сервис",null);return;}
                final int port=proxy?LocalProxyProbe.port(call.argument("port")):0;
                final Object rawLabel=call.argument("label");
                final int label=p2p&&rawLabel!=null?P2pMeasure.label(rawLabel):0;
                if(proxy&&port==0){result.error("network","Введите порт локального SOCKS5 от 1 до 65535",null);return;}
                if(p2p&&label<0){result.error("network","Выберите метку текущей сети",null);return;}
                try{networkDoctorWorker.execute(()->{
                    try{Map<String,Object> report=doh?NetworkDoctor.doh(getApplicationContext(),provider):p2p?Hub.p2pMeasure(getApplicationContext(),label):proxy?Hub.localProxyDoctor(getApplicationContext(),port):Hub.networkDoctor(getApplicationContext());ui.post(()->result.success(report));}
                    catch(Exception e){ui.post(()->result.error("network","Проверка сети не завершилась",null));}
                });}catch(RejectedExecutionException e){result.error("network","Проверка сети уже выполняется",null);}return;
            }
            case "metrics":metricsWorker.execute(()->{Map<String,Object> m=deviceMetrics.sample(this,true);PhoneTrace.log("phone.metrics",number(m,"ramFreeMb"),number(m,"appCpu"),number(m,"batteryTemp"));PhoneTrace.log("phone.metrics_memory",number(m,"appRssMb"),number(m,"appProcessCount"),m.get("lowMemory") instanceof Boolean?Boolean.TRUE.equals(m.get("lowMemory"))?1:0:-1);PhoneTrace.moduleMetrics(m);ui.post(()->result.success(m));});return;
            case "starterDigest":{
                String value=call.argument("text");
                if(value==null||value.length()>300000){result.error("starter","Некорректный код",null);return;}
                worker.execute(()->{
                    try{
                        byte[] data=value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                        if(data.length>300000)throw new IOException("size");
                        byte[] hash=java.security.MessageDigest.getInstance("SHA-256").digest(data);
                        StringBuilder hex=new StringBuilder(64);
                        for(byte b:hash)hex.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
                        ui.post(()->result.success(hex.toString()));
                    }catch(Exception e){ui.post(()->result.error("starter","Не удалось проверить код расширения",null));}
                });return;
            }
            case "load":result.success(p.getString(call.argument("key"),""));return;
            case "save":{
                String key=call.argument("key"),value=call.argument("value");
                if("config".equals(key)){
                    worker.execute(()->{
                        try{
                            String current=p.getString("config","");
                            if(!current.equals(value)){
                                ProfileHistory history=history();
                                String legacy=p.getString("previous","");
                                if(!legacy.isEmpty()){
                                    try{history.record(legacy,System.currentTimeMillis()-1);}catch(org.json.JSONException ignored){}
                                }
                                if(!current.isEmpty()){
                                    try{history.record(current,System.currentTimeMillis());}catch(org.json.JSONException ignored){}
                                }
                                if(!p.edit().putString("config",value).remove("previous").commit())
                                    throw new IOException("profile commit");
                            }
                            ui.post(()->result.success(true));
                        }catch(Exception e){ui.post(()->result.error("profile","Не удалось сохранить настройки и резервную копию. Проверьте свободное место.",null));}
                    });return;
                }
                if("deviceScope".equals(key)){
                    String previous=Hub.playbackSelected(p);
                    p.edit().putString(key,value).apply();
                    String next=Hub.playbackSelected(p);
                    if(!previous.equals(next))Hub.cancelUnconfirmedPlayback(previous);
                }else p.edit().putString(key,value).apply();
                result.success(true);return;
            }
            case "profileHistory":
                worker.execute(()->{
                    try{
                        ProfileHistory history=history();
                        String legacy=p.getString("previous","");
                        if(!legacy.isEmpty()){
                            try{history.record(legacy,System.currentTimeMillis()-1);}catch(org.json.JSONException ignored){}
                        }
                        String rows=history.list().toString();ui.post(()->result.success(rows));
                    }catch(Exception e){ui.post(()->result.error("profile","История настроек недоступна",null));}
                });return;
            case "profileCheckpoint":
                worker.execute(()->{
                    try{history().record(p.getString("config",""),System.currentTimeMillis());ui.post(()->result.success(true));}
                    catch(Exception e){ui.post(()->result.error("profile","Не удалось сохранить контрольную точку",null));}
                });return;
            case "profileBackupExport":chooseBackup(BACKUP_EXPORT,call.argument("password"),result);return;
            case "profileBackupImport":chooseBackup(BACKUP_IMPORT,call.argument("password"),result);return;
            case "profilePluginHistory":{
                String url=call.argument("url");
                worker.execute(()->{
                    try{String rows=history().versions(p.getString("config",""),url).toString();ui.post(()->result.success(rows));}
                    catch(Exception e){ui.post(()->result.error("profile","История расширения недоступна",null));}
                });return;
            }
            case "profilePluginSource":{
                String snapshot=call.argument("id"),url=call.argument("url");
                worker.execute(()->{
                    try{String source=history().pluginSource(p.getString("config",""),snapshot,url);ui.post(()->result.success(source));}
                    catch(Exception e){ui.post(()->result.error("profile","Копия расширения недоступна или повреждена. Текущий профиль сохранён.",null));}
                });return;
            }
            case "profileSnapshot":{
                String snapshot=call.argument("id");
                worker.execute(()->{
                    try{String data=history().read(snapshot);ui.post(()->result.success(data));}
                    catch(Exception e){ui.post(()->result.error("profile","Копия недоступна или повреждена. Текущий профиль сохранён.",null));}
                });return;
            }
            case "forget":{
                String id=call.argument("id");
                try{
                    if(Boolean.TRUE.equals(TvChange.history(Installer.changeStore(this,id)).get("active"))){
                        result.error("adb","Сначала восстановите изменение в TV Toolbox",null);return;
                    }
                }catch(Exception ex){result.error("adb","Журнал не прочитан; отвязка заблокирована",null);return;}
                if(adbJob!=null){result.error("busy","Дождитесь завершения ADB",null);return;}
                if(!Enrollment.forget(p,id)){result.error("adb","Не удалось отозвать привязку",null);return;}
                remoteSession.endAll();lastLink.remove(id);Hub.forgetSeen(id);result.success(true);return;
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
                String version="неизвестна";try{version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;}catch(Exception ignored){}
                Hub.Snapshot hub=Hub.snapshot();
                String report="NODE01 "+version+"\nAndroid "+Build.VERSION.RELEASE+" / API "+Build.VERSION.SDK_INT+
                    "\nУстройство: "+Build.MODEL+" / "+String.join(",",Build.SUPPORTED_ABIS)+
                    "\nСвободно RAM: "+mem.availMem/1048576+" / "+mem.totalMem/1048576+" МБ"+
                    "\nДиск: "+getFilesDir().getUsableSpace()/1048576+" МБ"+
                    "\nЛокальная сеть: "+network+"\nСлужба: "+hub.active+" / HTTPS: "+hub.ready+
                    "\nTorrServer: "+Hub.torrReady()+" / Prowlarr: "+Hub.parserDiagnostic()+" / "+Hub.indexers().label()+" / Поиск: "+Hub.lastSearch+
                    "\nОнлайн: "+Hub.onlineProbeStatus()+"\nАвтозапуск: "+p.getBoolean("autoBoot",false)+"\nЗапрошенная работа: "+p.getBoolean("wanted",false)+
                    "\nADB: "+lastAdbStage+" / "+lastAdbResult+
                    "\nСобытия (последние 30):\n"+Hub.events();
                result.success(report);return;
            }
            case "start":
                try{
                    if(Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=android.content.pm.PackageManager.PERMISSION_GRANTED&&!p.getBoolean("asked",false)){
                        p.edit().putBoolean("asked",true).apply();
                        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},7);
                    }
                    p.edit().putBoolean("wanted",true).commit();
                    startForegroundService(new Intent(this,Hub.class));result.success(true);
                }catch(Exception e){p.edit().putBoolean("wanted",false).apply();result.error("fgs","Невозможно запустить службу",null);}
                return;
            case "stop":p.edit().putBoolean("wanted",false).commit();stopService(new Intent(this,Hub.class));result.success(true);return;
            case "testSearch":{
                String q=call.argument("query");
                if(q==null||q.isEmpty()||q.length()>256||!Hub.parserReady()){
                    result.error("parser","Prowlarr не готов или некорректный запрос",null);return;
                }
                worker.execute(()->{
                    String message;
                    try{
                        String key=p.getString("managedParserKey","");
                        ScopedProxyRoute.SearchGuard guard=EmbeddedRouteBridge.beforeSearch(getApplicationContext(),p);
                        if(guard!=ScopedProxyRoute.SearchGuard.READY){
                            message=guard==ScopedProxyRoute.SearchGuard.RESTORED?
                                "Старое подключение восстановлено. Повторите поиск.":"Подключение не подтверждено. Откройте проверку поиска в NODE01.";
                            PhoneTrace.log("phone.search_result",guard==ScopedProxyRoute.SearchGuard.RESTORED?10:11,-1,0);
                        }else{
                            ParserSearch.Result found=ParserSearch.search(ManagedRuntime.BASE,key,q,"search",Collections.emptyList());
                            message=found.status;
                            PhoneTrace.log("phone.search_groups",found.groups,found.responded,found.timedOut);
                        }
                    }catch(ParserSearch.NoSources e){message=e.sources.label();}
                    catch(ParserSearch.PauseUnknown e){message="Статус пауз неизвестен. Обновите состояние источников; поиск не отправлен.";}
                    catch(ParserSearch.GroupFailure e){message=e.report.label();}
                    catch(ParserSearch.SourceBackoff e){message=e.label();PhoneTrace.log("phone.search_result",9,-1,0);}
                    catch(ParserSearch.Busy e){message="Поиск занят другими запросами · повторите позже";}
                    catch(ParserSearch.ApiTimeout e){message="Локальный API Prowlarr не ответил на проверку источников";}
                    catch(ParserSearch.ApiAuthorization e){message="Локальный Prowlarr отклонил доступ. Проверьте настройки службы.";PhoneTrace.log("phone.search_result",12,-1,0);}
                    catch(ParserSearch.ApiMalformed e){message="Prowlarr вернул непонятный формат ответа. Повторите проверку позже.";PhoneTrace.log("phone.search_result",13,-1,0);}
                    catch(ParserSearch.ApiError e){message="Локальный API Prowlarr не вернул корректный список источников";}
                    catch(ParserSearch.SourcesTimeout e){message="Поисковый API не вернул групп результатов вовремя";}
                    catch(Exception e){message="Ошибка поискового API Prowlarr";}
                    Hub.lastSearch=message;String done=message;ui.post(()->result.success(done));
                });
                return;
            }
            case "stopOnlineProbe":worker.execute(()->{Hub.stopOnlineProbe();ui.post(()->result.success(true));});return;
            case "shareProfile":{
                String profile=call.argument("profile");
                if(profile==null||profile.length()>65536){result.error("profile","Профиль слишком большой",null);return;}
                try{
                    Intent share=new Intent(Intent.ACTION_SEND);share.setType("text/plain");share.putExtra(Intent.EXTRA_TEXT,profile);
                    startActivity(Intent.createChooser(share,"Поделиться профилем NODE01"));result.success(true);
                }catch(Exception e){result.error("share","Не удалось открыть меню отправки",null);}
                return;
            }
            case "startOnlineProbe":
                worker.execute(()->{
                    boolean started=Hub.startOnlineProbe();
                    ui.post(()->{
                        if(started)result.success(true);
                        else result.error("probe",Hub.healthDeferred()?"Health Guard отложил запуск: проверьте ресурсы телефона":"Сначала запустите службу NODE01 или дождитесь завершения текущей операции онлайн",null);
                    });
                });return;
            case "scopedProxyInventory":{
                try{worker.execute(()->{
                    Map<String,Object> report;
                    try{report=EmbeddedRouteBridge.sourceInventory(this,p);}
                    catch(Exception e){report=new LinkedHashMap<>();report.put("status","unavailable");}
                    final Map<String,Object> value=report;ui.post(()->result.success(value));
                });}catch(RejectedExecutionException e){result.error("proxy","Список подключений недоступен.",null);}
                return;
            }
            case "scopedProxyExactRevert":{
                final Object rawSource=call.argument("sourceId"),rawToken=call.argument("selection");
                final int source=rawSource instanceof Number&&((Number)rawSource).doubleValue()==((Number)rawSource).intValue()?
                    ((Number)rawSource).intValue():-1;
                if(source<0||!(rawToken instanceof String)||!((String)rawToken).matches("[0-9a-f]{64}")||
                    !Boolean.TRUE.equals(call.argument("confirmed"))){
                    result.error("proxy","Подтвердите конкретное подключение.",null);return;
                }
                try{worker.execute(()->{
                    Map<String,Object> report;
                    try{report=EmbeddedRouteBridge.revertSelected(this,p,source,(String)rawToken,true);}
                    catch(Exception e){report=EmbeddedRouteBridge.unavailable(this);}
                    PhoneTrace.scopedRoute(report);
                    final Map<String,Object> value=report;ui.post(()->result.success(value));
                });}catch(RejectedExecutionException e){result.error("proxy","Откат недоступен.",null);}
                return;
            }
            case "routeMemoryPermission":{
                if(!Boolean.TRUE.equals(call.argument("confirmed"))){result.success(false);return;}
                if(RouteMemoryBridge.permitted(this)){result.success(true);return;}
                // No background location permission; this dialog is only
                // reached by the user's explicit memory action.
                requestPermissions(new String[]{android.Manifest.permission.ACCESS_COARSE_LOCATION,
                    android.Manifest.permission.ACCESS_FINE_LOCATION},4301);
                result.success(false);return;
            }
            case "routeMemoryState":case "routeMemoryHome":case "routeMemoryChange":{
                final String command=call.method;
                final int epoch=ScopedProxyRoute.positive(call.argument("networkEpoch"),Integer.MAX_VALUE);
                final int source=ScopedProxyRoute.positive(call.argument("sourceId"),Integer.MAX_VALUE);
                final boolean exact=Boolean.TRUE.equals(call.argument("sourceSpecific"));
                final boolean confirmed=Boolean.TRUE.equals(call.argument("confirmed"));
                final Object scope=call.argument("scope"),selection=call.argument("selection"),raw=call.argument("action");
                final String action=raw instanceof String?(String)raw:"";
                final Object pr=call.argument("profile"),time=call.argument("successAt");
                final int profile=pr instanceof Integer?(Integer)pr:-2;
                final long at=time instanceof Number?((Number)time).longValue():0;
                final java.util.function.BooleanSupplier allowed=searchAllowed(epoch);
                if(!"routeMemoryState".equals(command)&&!confirmed){result.error("memory","Подтвердите действие.",null);return;}
                try{worker.execute(()->{
                    Map<String,Object> report;
                    try{
                        Context app=getApplicationContext();
                        if("routeMemoryHome".equals(command)){
                            boolean changed="clear".equals(action)?RouteMemoryBridge.forgetHome(app):
                                "confirm".equals(action)&&RouteMemoryBridge.confirmHome(app,allowed);
                            report=RouteMemoryBridge.base(app);report.put("changed",changed);
                        }else if(source>0&&scope instanceof String&&selection instanceof String&&
                            ((String)selection).matches("[0-9a-f]{64}")&&allowed.getAsBoolean()){
                            if("routeMemoryChange".equals(command)&&!Arrays.asList("remember","revoke","forget").contains(action))throw new IOException();
                            // Source state is always re-read locally, no external
                            // search or mutation can be triggered by memory.
                            report=RouteMemoryBridge.inspect(app,EmbeddedRouteBridge.selectedRoute(app,p,source,exact),
                                source,(String)scope,(String)selection,allowed,"routeMemoryState".equals(command)?"":action,profile,at);
                        }else report=RouteMemoryBridge.base(app);
                    }catch(Exception e){report=RouteMemoryBridge.base(this);report.put("unavailable",true);}
                    final Map<String,Object> value=report;ui.post(()->result.success(value));
                });}catch(RejectedExecutionException closed){result.error("memory","Экран закрыт.",null);}
                return;
            }
            case "scopedProxySearchCheck":{
                final int source=ScopedProxyRoute.positive(call.argument("sourceId"),Integer.MAX_VALUE);
                final boolean exact=Boolean.TRUE.equals(call.argument("sourceSpecific"));
                final Object rawScope=call.argument("scope"),rawToken=call.argument("selection"),rawQuery=call.argument("query");
                final String scope=rawScope instanceof String?(String)rawScope:"",selection=rawToken instanceof String?(String)rawToken:"",
                    query=rawQuery instanceof String?(String)rawQuery:"";
                final boolean confirmed=Boolean.TRUE.equals(call.argument("confirmed"));
                final boolean diagnosticOnly=Boolean.TRUE.equals(call.argument("diagnosticOnly"));
                final boolean comparisonOnly=Boolean.TRUE.equals(call.argument("comparisonOnly"));
                final int scopedEpoch=ScopedProxyRoute.positive(call.argument("networkEpoch"),Integer.MAX_VALUE);
                if((comparisonOnly&&(diagnosticOnly||!"direct".equals(scope)))||source==0||!confirmed||(!diagnosticOnly&&query.isEmpty())||query.length()>120||!selection.matches("[0-9a-f]{64}")||
                    scopedEpoch==0||!("direct".equals(scope)||"embedded".equals(scope)||"external".equals(scope))){
                    result.error("proxy","Подтвердите источник и запрос.",null);return;
                }
                final java.util.function.BooleanSupplier allowed=searchAllowed(scopedEpoch);
                try{worker.execute(()->{
                    Map<String,Object> report;
                    try{
                        synchronized(SourceSetup.MUTATION){
                            // Both the legacy single-slot and exact source views validate
                            // their own token. Gate the actual dispatch after local reads.
                            report=allowed.getAsBoolean()?EmbeddedRouteBridge.selectedRoute(this,p,source,exact)
                                .checkSearch(source,scope,selection,query,confirmed,allowed,
                                    // A comparison must not train route preferences.
                                    (diagnosticOnly||comparisonOnly)?null:RouteMemoryBridge.observe(this,allowed),diagnosticOnly):null;
                            if(report==null||!allowed.getAsBoolean()){
                                report=new LinkedHashMap<>();report.put("status","network_changed");
                                report.put("detail","Сеть или сервис поиска изменились. Нужна новая проверка.");
                                report.put("mode",scope);report.put("sourceId",source);
                            }
                        }
                    }
                    catch(Exception e){report=new LinkedHashMap<>();
                        report.put("status","unavailable");report.put("detail","Локальный API Prowlarr недоступен. Проверьте состояние поиска.");
                        report.put("mode",scope);report.put("sourceId",source);}
                    PhoneTrace.scopedSearch(report);
                    final Map<String,Object> value=report;ui.post(()->result.success(value));
                });}catch(RejectedExecutionException e){result.error("proxy","Проверка недоступна.",null);}
                return;
            }
            case "autoSelectConnection":{
                final int source=ScopedProxyRoute.positive(call.argument("sourceId"),Integer.MAX_VALUE);
                final boolean exact=Boolean.TRUE.equals(call.argument("sourceSpecific"));
                final Object t=call.argument("selection"),q=call.argument("query");
                if(source==0||!(t instanceof String)||!(q instanceof String)||((String)q).isEmpty()||((String)q).length()>120||
                    !Boolean.TRUE.equals(call.argument("confirmed"))){
                    result.error("proxy","Подтвердите источник и проверку поиска.",null);return;
                }
                final String token=(String)t,query=(String)q;
                final boolean initialCheck=Boolean.TRUE.equals(call.argument("initialCheck"));
                final boolean connectionOnly=Boolean.TRUE.equals(call.argument("connectionOnly"));
                final int epoch=ScopedProxyRoute.positive(call.argument("networkEpoch"),Integer.MAX_VALUE);
                final java.util.function.BooleanSupplier allowed=searchAllowed(epoch);
                try{worker.execute(()->{
                    Map<String,Object> response;
                    SourceRouteChoice.Result observedChoice=null;
                    Boolean searchDispatched=false;
                    synchronized(SourceSetup.MUTATION){
                        try{
                            Context app=getApplicationContext();ScopedProxyRoute route=EmbeddedRouteBridge.selectedRoute(app,p,source,exact);
                            String host=route.existingOrigin(source,token);
                            if(exact?EmbeddedByeDpi.temporaryActive():EmbeddedByeDpi.lease()!=null)throw new IOException("Existing session");
                            if(!allowed.getAsBoolean())throw new IOException("Check expired");
                            SourceRouteChoice.Result choice=exact?SourceConnectionCheck.runIndependent(app,host,allowed):
                                SourceConnectionCheck.run(app,host,allowed);
                            observedChoice=choice;
                            response=route.status();
                            response.put("notice",choice.message());
                            response.put("connectionState",choice.state.name());
                            if(connectionOnly){
                                // Explicit diagnostic consent is not consent
                                // to configure a source or dispatch a search.
                                // Re-read the same source, current pause and
                                // network before recommending a profile.
                                response.put("connectionOnly",true);
                                if(choice.ready()&&allowed.getAsBoolean()&&"off".equals(response.get("status"))&&
                                    host.equals(route.existingOrigin(source,token))&&allowed.getAsBoolean()){
                                    if(choice.profile>=0&&EmbeddedByeDpi.validScopedProfile(choice.profile)){
                                        response.put("suggestedProfile",choice.profile);
                                        response.put("notice","Проверенный вариант подключения найден. Профиль пока не назначен. Подтвердите отдельное назначение, затем проверьте поиск.");
                                    }else if(choice.profile<0){
                                        response.put("notice","Обычное защищённое соединение отвечает. Причина отказа поиска не подтверждена; профиль не назначен.");
                                    }
                                }else if(choice.ready())response.put("notice","Сеть или состояние изменились. Рекомендация не подтверждена.");
                            }else if(choice.ready()&&allowed.getAsBoolean()){
                                if(choice.profile<0){
                                    if(initialCheck){
                                        String directToken=route.existingDirectSelection(source,token,host);
                                        if(allowed.getAsBoolean()){
                                            searchDispatched=null;
                                            Map<String,Object> checked=route.checkSearch(source,"direct",directToken,query,true,allowed,RouteMemoryBridge.observe(app,allowed));
                                            searchDispatched=checked.get("searchDispatched") instanceof Boolean?(Boolean)checked.get("searchDispatched"):null;
                                            PhoneTrace.scopedSearch(checked);response.put("searchCheck",checked);
                                            response.put("searchSelection",directToken);
                                            response.put("searchSourceId",source);
                                            response.put("notice","Обычное подключение проверено. Другой профиль не назначен.");
                                        }
                                    }else response.put("notice","Обычное защищённое соединение отвечает. Причина сбоя поиска не подтверждена; другой профиль не назначен.");
                                }
                                else if(host.equals(route.existingOrigin(source,token))&&allowed.getAsBoolean()){
                                    response=route.applyEmbedded(source,choice.profile,token,true,allowed);
                                    PhoneTrace.scopedRoute(response);
                                    if("active".equals(response.get("status"))){
                                        searchDispatched=null;
                                        Map<String,Object> checked=route.checkSearch(source,"embedded",String.valueOf(response.get("searchSelection")),query,true,allowed,RouteMemoryBridge.observe(app,allowed));
                                        searchDispatched=checked.get("searchDispatched") instanceof Boolean?(Boolean)checked.get("searchDispatched"):null;
                                        PhoneTrace.scopedSearch(checked);response.put("searchCheck",checked);
                                    }
                                }
                            }else if(choice.ready())response.put("notice","Сеть изменилась. Повторите проверку.");
                        }catch(Exception e){
                            response=EmbeddedRouteBridge.unavailable(this);
                            response.put("notice","Не удалось подтвердить состояние источника или подключения. Обновите экран.");
                        }
                    }
                    if(observedChoice!=null){
                        observedChoice.putPreflight(response);
                        response.put("preflightSourceId",source);
                        PhoneTrace.sourceProbe(observedChoice,searchDispatched);
                    }
                    if(searchDispatched!=null)response.put("searchDispatched",searchDispatched);
                    if(Boolean.FALSE.equals(searchDispatched)){
                        String notice=String.valueOf(response.getOrDefault("notice",""));
                        response.put("notice",notice+" Запрос поиска в Prowlarr не отправлен.");
                    }
                    Map<String,Object> done=response;ui.post(()->result.success(done));
                });}catch(RejectedExecutionException e){result.error("proxy","Экран закрыт.",null);}
                return;
            }
            case "scopedProxyStatus":case "scopedProxyApply":case "scopedProxyEmbeddedApply":case "scopedProxyRevert":{
                final String method=call.method;
                final int port=ScopedProxyRoute.positive(call.argument("port"),65535);
                final int source=ScopedProxyRoute.positive(call.argument("sourceId"),Integer.MAX_VALUE);
                final boolean exact=Boolean.TRUE.equals(call.argument("sourceSpecific"));
                final Object rawProfile=call.argument("profile");
                final int profile=rawProfile instanceof Number&&((Number)rawProfile).doubleValue()==((Number)rawProfile).intValue()?
                    ((Number)rawProfile).intValue():-1;
                final Object token=call.argument("selection");
                final String selection=token instanceof String?(String)token:"";
                final boolean confirmed=Boolean.TRUE.equals(call.argument("confirmed"));
                final int epoch=ScopedProxyRoute.positive(call.argument("networkEpoch"),Integer.MAX_VALUE);
                final java.util.function.BooleanSupplier allowed=searchAllowed(epoch);
                if(("scopedProxyApply".equals(method)&&(port==0||source==0||!confirmed||!selection.matches("[0-9a-f]{64}")))||
                    ("scopedProxyEmbeddedApply".equals(method)&&(source==0||!EmbeddedByeDpi.validProfile(profile)||!confirmed||!selection.matches("[0-9a-f]{64}")))||
                    ("scopedProxyRevert".equals(method)&&(!confirmed||exact))||
                    (exact&&source==0)||(("scopedProxyApply".equals(method)||"scopedProxyEmbeddedApply".equals(method))&&epoch==0)){
                    result.error("proxy","Подтвердите выбранное действие и параметры.",null);return;
                }
                try{worker.execute(()->{
                    Map<String,Object> report;
                    try{
                        ScopedProxyRoute route=EmbeddedRouteBridge.selectedRoute(this,p,source,exact);
                        report="scopedProxyApply".equals(method)?route.apply(source,port,selection,confirmed,allowed):
                            "scopedProxyEmbeddedApply".equals(method)?route.applyEmbedded(source,profile,selection,confirmed,allowed):
                            "scopedProxyRevert".equals(method)?route.revert(confirmed):exact?EmbeddedRouteBridge.sourceStatus(this,p,source):route.explicitStatus();
                     }catch(Exception e){report=EmbeddedRouteBridge.unavailable(this);}
                    PhoneTrace.scopedRoute(report);
                    final Map<String,Object> value=report;ui.post(()->result.success(value));
                });}catch(RejectedExecutionException e){result.error("proxy","Экран закрыт. Проверьте состояние после открытия.",null);}return;
            }
            case "sourceCatalog":
                if(!Hub.parserReady()){result.error("parser","Сначала запустите Prowlarr",null);return;}
                worker.execute(()->{
                    try{
                        String data=new SourceSetup(ManagedRuntime.BASE,p.getString("managedParserKey",""),NetworkDoctor.stamp(getApplicationContext())).catalog().toString();
                        ui.post(()->result.success(data));
                    }catch(Exception e){ui.post(()->result.error("sources","Не удалось загрузить каталог. Попробуйте полный интерфейс Prowlarr.",null));}
                });
                return;
            case "starterSource":
                if(!Hub.parserReady()){result.error("parser","Сначала запустите Prowlarr",null);return;}
                worker.execute(()->{
                    try{
                        p.edit().putBoolean("managedStarterAttemptedV2",true).putString("managedStarterStatus","Подключаем основные источники…").apply();
                        String status=new SourceSetup(ManagedRuntime.BASE,p.getString("managedParserKey","")).starter();
                        Hub.refreshIndexers();
                        p.edit().putString("managedStarterStatus",status).apply();
                        ui.post(()->result.success(status));
                    }catch(Exception e){p.edit().putString("managedStarterStatus","Настройка основных источников не завершена").apply();
                        ui.post(()->result.error("source","Не удалось проверить набор. Повторите позже или откройте каталог.",null));}
                });return;
            // Only a freshly selected catalog origin can be resolved.
            // No search, proxy changes, HTTP to the source, or arbitrary host.
            case "compareSourceDns":{
                final Object idValue=call.argument("id"),tokenValue=call.argument("selection");
                final int source=ScopedProxyRoute.positive(call.argument("sourceId"),Integer.MAX_VALUE);
                final boolean draft=idValue instanceof String&&((String)idValue).length()<=256;
                final boolean exact=Boolean.TRUE.equals(call.argument("sourceSpecific"));
                final int epoch=ScopedProxyRoute.positive(call.argument("networkEpoch"),Integer.MAX_VALUE);
                if(!Boolean.TRUE.equals(call.argument("confirmed"))||!(tokenValue instanceof String)||
                    !((String)tokenValue).matches("[0-9a-f]{64}")||epoch==0||(draft==(source>0))){
                    result.error("source","Подтвердите выбранный источник и текущую сеть.",null);return;
                }
                final String token=(String)tokenValue;
                final Context app=getApplicationContext();
                final java.util.function.BooleanSupplier allowed=searchAllowed(epoch);
                try{worker.execute(()->{
                    Map<String,Object> report=new LinkedHashMap<>();
                    synchronized(SourceSetup.MUTATION){
                        try{
                            if(!allowed.getAsBoolean())throw new IOException("Stale");
                            if(draft){
                                SourceSetup setup=new SourceSetup(ManagedRuntime.BASE,p.getString("managedParserKey",""));
                                ScopedProxyRoute route=EmbeddedRouteBridge.candidateRoute(app,p);
                                JSONObject candidate=setup.draftCandidate((String)idValue,token);
                                route.verifyDirectCandidate(candidate,token,allowed);
                                String host=ScopedProxyRoute.candidateOrigin(candidate,token);
                                if(host==null||!allowed.getAsBoolean())throw new IOException("Stale");
                                report=Hub.sourceDns(app,host,allowed);
                                JSONObject fresh=setup.draftCandidate((String)idValue,token);
                                if(!candidate.toString().equals(fresh.toString())||!host.equals(ScopedProxyRoute.candidateOrigin(fresh,token)))
                                    throw new IOException("Stale");
                                route.verifyDirectCandidate(fresh,token,allowed);
                            }else{
                                ScopedProxyRoute route=EmbeddedRouteBridge.selectedRoute(app,p,source,exact);
                                String host=route.existingOrigin(source,token);
                                if(!allowed.getAsBoolean())throw new IOException("Stale");
                                report=Hub.sourceDns(app,host,allowed);
                                if(!host.equals(route.existingOrigin(source,token)))throw new IOException("Stale");
                            }
                            if(!allowed.getAsBoolean())throw new IOException("Stale");
                        }catch(Exception ignored){
                            report=new LinkedHashMap<>();
                            report.put("valid",false);
                            report.put("summary","Сеть, источник или состояние поиска не подтверждены. Обновите состояние. При паузе дождитесь её окончания.");
                            report.put("rows",Collections.emptyList());
                        }
                    }
                    final Map<String,Object> done=report;ui.post(()->result.success(done));
                });}catch(RejectedExecutionException e){result.error("source","Проверка DNS недоступна.",null);}
                return;
            }
            case "testSourceDraft":{
                final Object idValue=call.argument("id"),selectionValue=call.argument("selection");
                final boolean confirmed=Boolean.TRUE.equals(call.argument("confirmed"));
                if(!Hub.parserReady()||!confirmed||!(idValue instanceof String)||!(selectionValue instanceof String)||
                    !((String)selectionValue).matches("[0-9a-f]{64}")){
                    result.error("source","Подтвердите проверку выбранного черновика.",null);return;
                }
                final String selected=(String)idValue,token=(String)selectionValue;
                Context app=getApplicationContext();
                final java.util.function.BooleanSupplier allowed=searchAllowed(NetworkDoctor.stamp(app));
                try{worker.execute(()->{
                    Map<String,Object> report;
                    synchronized(SourceSetup.MUTATION){
                        try{
                            ScopedProxyRoute route=EmbeddedRouteBridge.candidateRoute(app,p);
                            java.util.function.BooleanSupplier current=()->allowed.getAsBoolean()&&!EmbeddedByeDpi.temporaryActive();
                            report=new SourceSetup(ManagedRuntime.BASE,p.getString("managedParserKey",""))
                                .testDraft(selected,token,confirmed,current,
                                    (candidate,selection)->route.verifyDirectCandidate(candidate,selection,current));
                        }catch(Exception e){
                            report=new LinkedHashMap<>();report.put("tested",false);report.put("saved",false);report.put("testDispatched",false);
                            report.put("message","Обычный маршрут или сервис не подтверждены. Проверка не отправлена.");
                        }
                    }
                    Map<String,Object> done=report;ui.post(()->result.success(done));
                });}catch(RejectedExecutionException e){result.error("source","Экран закрыт. Повторите позже.",null);}
                return;
            }
            case "autoAddSource":{
                if(!Hub.parserReady()){result.error("parser","Сначала запустите Prowlarr",null);return;}
                final Object idValue=call.argument("id"),selectionValue=call.argument("selection");
                final boolean confirmed=Boolean.TRUE.equals(call.argument("confirmed"));
                if(!(idValue instanceof String)||!(selectionValue instanceof String)||!confirmed){
                    result.error("source","Подтвердите проверку выбранного источника.",null);return;
                }
                final String selected=(String)idValue,token=(String)selectionValue;
                try{worker.execute(()->{
                    Map<String,Object> response=new LinkedHashMap<>();
                    response.put("added",false);
                    synchronized(SourceSetup.MUTATION){
                        try{
                            Context app=getApplicationContext();
                            SourceSetup setup=new SourceSetup(ManagedRuntime.BASE,p.getString("managedParserKey",""));
                            ScopedProxyRoute route=EmbeddedRouteBridge.candidateRoute(app,p);
                            JSONObject candidate=setup.prepareCandidate(selected);
                            boolean capacity=route.candidateCapacity(candidate,token);
                            if(EmbeddedByeDpi.temporaryActive())throw new IOException("Existing check");
                            String host=ScopedProxyRoute.candidateOrigin(candidate,token);
                            if(host==null)throw new IOException("Source selection changed");
                            int epoch=NetworkDoctor.stamp(app);
                            java.util.function.BooleanSupplier current=()->epoch>0&&NetworkDoctor.stamp(app)==epoch&&Hub.parserReady()&&
                                !Thread.currentThread().isInterrupted();
                            if(!current.getAsBoolean())throw new IOException("Network not confirmed");
                            // A full managed registry still permits ordinary connections.
                            // Temporary and persistent profiles never evict existing slots.
                            SourceRouteChoice.Result choice=capacity?SourceConnectionCheck.runIndependent(app,host,current):
                                SourceConnectionCheck.runDirect(app,host,current);
                            String acceptedToken=token,acceptedHost=host,acceptedAlternate=null;
                            if(choice.canCheckDeclaredAlternate()&&epoch>0&&NetworkDoctor.stamp(app)==epoch&&Hub.parserReady()&&
                                    !Thread.currentThread().isInterrupted()&&!EmbeddedByeDpi.temporaryActive()){
                                // At most one additional ordinary TLS check, and only
                                // for an HTTPS alternative declared by this definition.
                                // A certificate error, access denial, unknown state or
                                // timeout is not a reason to switch addresses.
                                JSONObject alternate=SourceSetup.alternateCandidate(candidate,token);
                                if(alternate!=null){
                                    String altToken=ScopedProxyRoute.candidateToken(alternate);
                                    String altHost=ScopedProxyRoute.candidateOrigin(alternate,altToken);
                                    String altAddress=SourceSetup.candidateAddress(alternate);
                                    if(altHost!=null&&altAddress!=null){
                                        choice=SourceConnectionCheck.runDirect(app,altHost,()->Hub.parserReady()&&NetworkDoctor.stamp(app)==epoch);
                                        if(choice.ready()){
                                            acceptedToken=altToken;acceptedHost=altHost;acceptedAlternate=altAddress;
                                        }
                                    }
                                }
                            }
                            response.put("message",!capacity&&!choice.ready()&&choice.state!=SourceRouteChoice.State.CERTIFICATE&&
                                choice.state!=SourceRouteChoice.State.CHANGED?
                                choice.message()+" Все три отдельных подключения заняты. Для нового подключения освободите одно в разделе «Подключения источников».":
                                choice.message());
                            if(choice.ready()&&epoch>0&&NetworkDoctor.stamp(app)==epoch&&Hub.parserReady()&&!Thread.currentThread().isInterrupted()){
                                // TLS is only a candidate route check. Re-read the
                                // schema and bind an alternate to its exact declared URL
                                // before the one ordinary Test/Save. No retry on Test failure.
                                candidate=setup.prepareCandidate(selected);
                                if(!host.equals(ScopedProxyRoute.candidateOrigin(candidate,token)))throw new IOException("Source changed");
                                if(acceptedAlternate!=null){
                                    candidate=SourceSetup.alternateCandidate(candidate,token);
                                    if(candidate==null||!acceptedAlternate.equals(SourceSetup.candidateAddress(candidate)))throw new IOException("Alternate address changed");
                                }
                                if(!acceptedHost.equals(ScopedProxyRoute.candidateOrigin(candidate,acceptedToken))||NetworkDoctor.stamp(app)!=epoch||!Hub.parserReady())
                                    throw new IOException("Source or network changed");
                                final JSONObject checkedCandidate=candidate;
                                final String checkedToken=acceptedToken;
                                final boolean stillHasCapacity=route.candidateCapacity(checkedCandidate,checkedToken);
                                if(EmbeddedByeDpi.temporaryActive())throw new IOException("Check cleanup pending");
                                if(choice.profile<0){
                                    setup.addPrepared(checkedCandidate,checkedToken,()->{
                                        route.verifyDirectCandidate(checkedCandidate,checkedToken,
                                            ()->current.getAsBoolean()&&!EmbeddedByeDpi.temporaryActive());
                                    });
                                    response.put("added",true);response.put("message",acceptedAlternate==null?
                                        "Источник проверен и добавлен без дополнительного подключения.":
                                        "Источник проверен и добавлен через резервный адрес из каталога.");
                                }else{
                                    if(!stillHasCapacity||!current.getAsBoolean())throw new IOException("Capacity or network changed");
                                    Map<String,Object> state=route.addEmbedded(checkedCandidate,choice.profile,checkedToken,true,current);
                                    PhoneTrace.scopedRoute(state);
                                    boolean active="active".equals(state.get("status"));
                                    response.put("added",active);response.put("message",active?
                                        "Источник проверен и добавлен. Подключение подобрано; проверьте результаты поиска.":
                                        "Prowlarr не подтвердил добавление. Проверьте состояние источника и подключения; повтор не запущен.");
                                }
                                Hub.refreshIndexers();
                            }else if(choice.ready())response.put("message","Сеть или сервер изменились. Повторите проверку вручную.");
                        }catch(Exception e){
                            response.put("message","Не удалось подтвердить источник или подключение. Проверьте настройки; повторных запросов нет.");
                        }
                    }
                    ui.post(()->result.success(response));
                });}catch(RejectedExecutionException e){result.error("source","Экран закрыт. Повторите позже.",null);}
                return;
            }
            case "diagnoseSavedAlternate":{
                final int source=ScopedProxyRoute.positive(call.argument("sourceId"),Integer.MAX_VALUE);
                final Object token=call.argument("selection");
                final boolean confirmed=Boolean.TRUE.equals(call.argument("confirmed"));
                if(!Hub.parserReady()||source==0||!(token instanceof String)||!((String)token).matches("[0-9a-f]{64}")||!confirmed){
                    result.error("source","Подтвердите проверку выбранного источника.",null);return;
                }
                try{worker.execute(()->{
                    Map<String,Object> response;
                    synchronized(SourceSetup.MUTATION){
                        try{
                            Context app=getApplicationContext();
                            int epoch=NetworkDoctor.stamp(app);
                            java.util.function.BooleanSupplier current=()->epoch>0&&NetworkDoctor.stamp(app)==epoch&&Hub.parserReady()&&
                                !EmbeddedByeDpi.temporaryActive()&&!Thread.currentThread().isInterrupted();
                            ScopedProxyRoute route=EmbeddedRouteBridge.selectedRoute(app,p,source,true);
                            if(!current.getAsBoolean())throw new IOException("Check not ready");
                            response=new SourceSetup(ManagedRuntime.BASE,p.getString("managedParserKey",""),epoch)
                                .diagnoseSavedAlternate(source,(String)token,confirmed,current,
                                    host->SourceConnectionCheck.runDirect(app,host,current),()->route.verifySavedAlternate(source));
                        }catch(Exception e){
                            response=new LinkedHashMap<>();response.put("tested",false);response.put("saved",false);
                            response.put("message","Источник или сеть не подтверждены. Активные профили не менялись; откройте настройки.");
                        }
                    }
                    Map<String,Object> done=response;ui.post(()->result.success(done));
                });}catch(RejectedExecutionException e){result.error("source","Экран закрыт.",null);}
                return;
            }
            case "addSource":
                if(!Hub.parserReady()){result.error("parser","Сначала запустите Prowlarr",null);return;}
                String source=call.argument("id");
                worker.execute(()->{
                    try{
                        new SourceSetup(ManagedRuntime.BASE,p.getString("managedParserKey","")).add(source);
                        Hub.refreshIndexers();
                        ui.post(()->result.success(true));
                    }catch(Exception e){ui.post(()->result.error("source","Источник не прошёл проверку или требует настройки. Откройте полный интерфейс Prowlarr.",null));}
                });
                return;
            case "checkSources":
                if(!parserReturn.check(Boolean.TRUE.equals(call.argument("onlyIfReturned")))){result.success(false);return;}
                if(!Hub.parserReady()){result.success(false);return;}
                worker.execute(()->{
                    Hub.refreshIndexers();
                    ui.post(()->result.success(true));
                });
                return;
            case "parserLogin":
                result.success(Hub.parserLogin());return;
            case "openParser":case "openParserProxy":
                if(!Hub.parserReady()){result.error("parser","Prowlarr ещё не готов",null);return;}
                try{Intent browser=new Intent(Intent.ACTION_VIEW,android.net.Uri.parse(ManagedRuntime.BASE+("openParserProxy".equals(call.method)?"/settings/indexers":"")));browser.addCategory(Intent.CATEGORY_BROWSABLE);parserReturn.opening();startActivity(browser);result.success(true);}
                catch(Exception e){parserReturn.failed();result.error("browser","Нет браузера. Адрес "+ManagedRuntime.BASE,null);}
                return;
            case "discover":discover(result);return;
            case "checkTv":{
                String host=call.argument("host");Integer port=call.argument("port");
                worker.execute(()->{
                    String message=Installer.probe(host,port==null?0:port);
                    ui.post(()->result.success(message));
                });
                return;
            }
            case "cancelAdb":{
                AdbJob j=adbJob;
                if(j!=null){j.interrupt("Операция отменена");timers.execute(j::disconnect);}
                result.success(j!=null);return;
            }
            case "tvChangeHistory":{
                String id=call.argument("id");
                try{result.success(TvChange.history(Installer.changeStore(this,id)));}
                catch(Exception e){result.error("adb","Журнал не прочитан; изменения заблокированы",null);}
                return;
            }
            case "tvRemoteOpen":{
                if(adbJob!=null){result.error("busy","Дождитесь завершения операции ADB",null);return;}
                String id=call.argument("id");Hub.ToolboxTarget target=Hub.toolboxTarget(this,id);
                if(target==null){result.error("adb","Требуется сохранённый привязанный ТВ",null);return;}
                final RemoteRoute route;
                try{route=new RemoteRoute(id,target,RemoteRoute.networkPath(this));}
                catch(java.io.IOException unavailable){result.error("adb",unavailable.getMessage(),null);return;}
                String token=Identity.token();remoteSession.begin(token,route);
                if(remoteExpiry!=null){remoteExpiry.cancel(false);remoteExpiry=null;}
                result.success(token);return;
            }
            case "tvRemoteClose":{
                String token=call.argument("session");
                boolean closed=remoteSession.end(token);
                AdbJob running=adbJob;
                if(closed&&running!=null&&token.equals(running.remoteToken))running.interrupt("Пульт закрыт");
                result.success(closed);return;
            }
            case "tvKey":handleRemoteKey(call,result);return;
            case "deploy":case "pair":case "checkTvClient":case "tvInspect":case "tvSettings":case "tvAppInfo":case "tvAppOpen":
            case "tvChangePrepare":case "tvChangeApply":case "tvChangeRestore":case "personalPlaybackOffer":case "onlinePlaybackOffer":case "personalPlaybackControl":break;
            default:result.notImplemented();return;
        }
        if(adbJob!=null){result.error("busy","Дождитесь завершения операции ADB",null);return;}
        remoteSession.invalidateIdle();
        final boolean clientCheck=call.method.equals("checkTvClient");
        final boolean onlineLaunch=call.method.equals("onlinePlaybackOffer");
        final boolean playbackLaunch=call.method.equals("personalPlaybackOffer")||onlineLaunch;
        final boolean playbackControl=call.method.equals("personalPlaybackControl");
        final boolean playbackAction=playbackLaunch||playbackControl;
        final String controlId=playbackControl?call.argument("controlId"):null;
        final String controlSession=playbackControl?call.argument("sessionId"):null;
        final String controlOp=playbackControl?call.argument("operation"):null;
        final Number controlTarget=playbackControl?call.argument("positionMs"):null;
        if(playbackControl&&(controlId==null||!controlId.matches("[0-9a-f]{32}")||
            controlSession==null||!controlSession.matches("[0-9a-f]{32}")||
            controlOp==null||!controlOp.matches("play|pause|seek")||
            controlTarget==null||controlTarget.longValue()<0||controlTarget.longValue()>86400000L||
            controlTarget.doubleValue()!=controlTarget.longValue()||
            !"seek".equals(controlOp)&&controlTarget.longValue()!=0)){
            result.error("playback","Команда плеера недействительна",null);return;
        }
        final String playbackCommand=playbackLaunch?call.argument("commandId"):null;
        final String playbackResult=playbackLaunch?call.argument("resultId"):null;
        final String playbackReplace=playbackLaunch?call.argument("replace"):null;
        final Number resumePosition=playbackLaunch?call.argument("positionMs"):null;
        final Number onlineQuality=onlineLaunch?call.argument("quality"):null;
        if(onlineLaunch&&(onlineQuality==null||onlineQuality.doubleValue()!=onlineQuality.intValue()||
            !Arrays.asList(0,144,240,360,480,720,1080,1440,2160).contains(onlineQuality.intValue()))){
            result.error("playback","Выберите качество",null);return;
        }

        if(resumePosition!=null&&(resumePosition.longValue()<0||resumePosition.longValue()>86400000L||
            resumePosition.doubleValue()!=resumePosition.longValue())){
            result.error("playback","Позиция просмотра недействительна",null);return;
        }
        if(playbackLaunch&&(playbackCommand==null||!playbackCommand.matches("[0-9a-f]{32}")||
            playbackResult==null||!playbackResult.matches("[0-9a-f]{32}")||playbackReplace==null||
            !playbackReplace.matches("|[0-9a-f]{32}")||!Boolean.TRUE.equals(call.argument("confirmed")))){
            result.error("playback","Подтвердите выбранное видео и телевизор",null);return;
        }
        final String deployMode=call.method.equals("deploy")?call.argument("mode"):null;
        if(call.method.equals("deploy")&&!("install".equals(deployMode)||"update".equals(deployMode)||"link".equals(deployMode))){
            result.error("adb","Сначала проверьте состояние клиента",null);return;
        }
        final boolean change=TvChange.method(call.method);
        final boolean appDetail=call.method.equals("tvAppInfo")||call.method.equals("tvAppOpen");
        final boolean toolbox=playbackAction||change||appDetail||call.method.equals("tvInspect")||call.method.equals("tvKey")||call.method.equals("tvSettings");
        final String toolboxId=toolbox?call.argument("id"):null;
        final TvToolbox.Key toolboxKey=call.method.equals("tvKey")?TvToolbox.key(call.argument("key")):null;
        if(call.method.equals("tvKey")&&toolboxKey==null){result.error("adb","Кнопка недоступна",null);return;}
        final TvToolbox.Settings toolboxSetting=call.method.equals("tvSettings")?TvToolbox.setting(call.argument("setting")):null;
        final String toolboxPackage=call.method.equals("tvSettings")||change||appDetail?call.argument("pkg"):null;
        if(appDetail&&!TvToolbox.packageName(toolboxPackage)){result.error("adb","Некорректное приложение",null);return;}
        if(call.method.equals("tvSettings")&&(toolboxSetting==null||toolboxSetting==TvToolbox.Settings.APP&&!TvToolbox.packageName(toolboxPackage))){result.error("adb","Действие недоступно",null);return;}
        final Hub.ToolboxTarget target=playbackAction?Hub.selectedPlaybackTarget(this,toolboxId):toolbox?Hub.toolboxTarget(this,toolboxId):null;
        if(toolbox&&target==null){result.error("adb","Требуется сохранённый привязанный ТВ. Если его IP изменился, сначала обновите адрес.",null);return;}
        if(change&&!call.method.equals(TvChange.RESTORE)&&!TvChange.allowed(toolboxPackage)){
            result.error("adb","Пакет не входит в ручной пилот",null);return;
        }
        if(change&&!freshToolbox(target,toolboxId)){
            result.error("adb","Откройте NODE01 на привязанном ТВ и дождитесь живой связи для проверки",null);return;
        }
        AdbJob j=new AdbJob();adbJob=j;
        lastAdbStage=j.stage;lastAdbResult="Выполняется";
        worker.execute(()->{
            boolean pair=call.method.equals("pair");
            Object payload=true;String error=null;
            j.thread=Thread.currentThread();
            ScheduledFuture<?> timer=timers.schedule(()->{
                j.interrupt("Истекло время операции");j.disconnect();
            },change?45:appDetail?35:(toolbox||clientCheck)?25:180,TimeUnit.SECONDS);
            try(AdbOperationGate.Lease access=AdbOperationGate.enter();Installer installer=new Installer(getApplicationContext())){
                j.installer=installer;
                if(j.stop.get()!=null)throw new InterruptedException();
                java.util.function.Consumer<String> stage=step->{
                    if(j.stop.get()!=null)throw new CancellationException();
                    j.stage=step;lastAdbStage=step;
                    if(!step.startsWith("Передача APK")||step.endsWith("· 0%"))Hub.event("ADB: "+step);
                };
                if(toolbox){
                    Hub.ToolboxTarget current=Hub.toolboxTarget(getApplicationContext(),toolboxId);
                    if(current==null||!target.same(current))throw new IOException("Проверьте сохранённый телевизор: адрес или привязка изменились");
                    if(playbackControl){
                        if(!target.same(Hub.selectedPlaybackTarget(getApplicationContext(),toolboxId)))throw new IOException("Выбранный ТВ изменился");
                        installer.connectPlayback(target,stage);
                        if(!target.same(Hub.selectedPlaybackTarget(getApplicationContext(),toolboxId))||j.stop.get()!=null)throw new IOException("Связь с выбранным ТВ изменилась");
                        Map<String,Object> offer=Hub.ownerControl(getApplicationContext(),toolboxId,controlId,controlSession,
                            PlaybackCommandStore.Operation.valueOf(controlOp.toUpperCase(Locale.ROOT)),controlTarget.longValue());
                        if(Boolean.TRUE.equals(offer.get("firstOffer"))){
                            stage.accept("Передаём команду плееру");
                            if(!target.same(Hub.selectedPlaybackTarget(getApplicationContext(),toolboxId))||
                                !"pending".equals(Hub.ownerControlStatus(getApplicationContext(),toolboxId,controlId).get("status"))||
                                j.stop.get()!=null){Hub.cancelUnconfirmedPlayback(toolboxId);throw new IOException("Сеанс плеера изменился");}
                            try{installer.signalPersonalControl(controlId);}
                            catch(Exception uncertain){
                                Map<String,Object> last=new HashMap<>(Hub.ownerControlStatus(getApplicationContext(),toolboxId,controlId));
                                last.put("deliveryUncertain",true);payload=last;
                            }
                            if(!(payload instanceof Map))payload=Hub.ownerControlStatus(getApplicationContext(),toolboxId,controlId);
                        }else payload=offer;
                    }else if(playbackLaunch){
                        if(!target.same(Hub.selectedPlaybackTarget(getApplicationContext(),toolboxId)))throw new IOException("Выбранный ТВ изменился");
                        installer.connectPlayback(target,stage);
                        if(!target.same(Hub.selectedPlaybackTarget(getApplicationContext(),toolboxId))||j.stop.get()!=null)throw new IOException("Связь с выбранным ТВ изменилась");
                        Map<String,Object> offer=onlineLaunch?Hub.offerOnlinePlayback(getApplicationContext(),toolboxId,playbackCommand,playbackResult,playbackReplace,onlineQuality.intValue()):
                            Hub.offerPersonalPlayback(getApplicationContext(),toolboxId,playbackCommand,playbackResult,playbackReplace,resumePosition==null?0:resumePosition.longValue(),true);
                        if(Boolean.TRUE.equals(offer.get("firstOffer"))){
                            stage.accept("Открываем подтверждённое видео");
                            if(!target.same(Hub.selectedPlaybackTarget(getApplicationContext(),toolboxId))||
                                !"offered".equals(Hub.ownerPlaybackStatus(getApplicationContext(),toolboxId,playbackCommand).get("status"))||
                                j.stop.get()!=null){Hub.cancelUnconfirmedPlayback(toolboxId);throw new IOException("Выбранный ТВ или команда изменились");}
                            try{if(onlineLaunch)installer.launchOnlinePlayback(playbackCommand);else installer.launchPersonalPlayback(playbackCommand);}
                            catch(Exception uncertain){
                                Map<String,Object> last=new HashMap<>(Hub.ownerPlaybackStatus(getApplicationContext(),toolboxId,playbackCommand));
                                last.put("launchUncertain",true);payload=last;
                            }
                            if(!(payload instanceof Map))payload=Hub.ownerPlaybackStatus(getApplicationContext(),toolboxId,playbackCommand);
                        }else payload=offer;
                    }else if(change){
                        if(!freshToolbox(current,toolboxId))throw new IOException("Связь с привязанным ТВ не подтверждена");
                        payload=installer.change(current,toolboxId,call.method,toolboxPackage,call.argument("permit"),p.getBoolean("nativeMetrics",true),step->{
                            if(!freshToolbox(current,toolboxId)||!current.same(Hub.toolboxTarget(getApplicationContext(),toolboxId)))
                                throw new CancellationException("Привязка или связь изменилась");
                            stage.accept(step);
                        });
                    }else if(appDetail){
                        payload=installer.appDetail(target,toolboxPackage,call.method.equals("tvAppOpen"),stage);
                    }else{
                        payload=installer.toolbox(target.host,target.port,toolboxKey,toolboxSetting,toolboxPackage,p.getBoolean("nativeMetrics",true),stage);
                        if(j.stop.get()==null&&payload instanceof Map)Hub.cacheToolbox(toolboxId,target.key,(Map<String,Object>)payload);
                    }
                }else if(clientCheck)payload=installer.inspectClient(call.argument("host"),call.argument("port"),stage);
                else payload=installer.run(call.argument("host"),call.argument("port"),call.argument("pairPort"),call.argument("code"),call.argument("id"),pair,deployMode,stage);
            }catch(Exception ex){
                String m=ex.getMessage();
                error=m!=null&&m.matches("[А-ЯЁ].*")?m:
                    (pair?"Проверьте код и порт сопряжения":ex instanceof SocketTimeoutException?"ТВ не ответил вовремя. Проверьте Wi-Fi и отладку":"ADB не завершил обмен. Проверьте разрешение на ТВ и сетевую отладку");
            }finally{
                timer.cancel(false);j.thread=null;j.installer=null;
            }
            String stopped=j.stop.get();
            if(stopped!=null)error=stopped;
            final String resultError=error==null?null:j.stage+" · "+error;final Object responsePayload=payload;
            if(toolbox)PhoneTrace.log("phone.tv_toolbox",change?(call.method.equals(TvChange.PREPARE)?30:call.method.equals(TvChange.APPLY)?31:32):toolboxSetting!=null?20+toolboxSetting.ordinal():toolboxKey==null?0:toolboxKey.ordinal()+1,resultError==null?1:0,0);
            ui.post(()->{
                adbJob=null;lastAdbResult=resultError==null?"Успешно":resultError;
                if(resultError==null&&call.method.equals("deploy")&&responsePayload instanceof Map){
                    Map<?,?> report=(Map<?,?>)responsePayload;
                    String id=call.argument("id");
                    if(id!=null&&report.get("linkState") instanceof String){
                        Map<String,Object> info=new HashMap<>();
                        for(Map.Entry<?,?> en:report.entrySet())if(en.getKey() instanceof String)info.put((String)en.getKey(),en.getValue());
                        lastLink.put(id,info);
                        lastAdbResult="confirmed".equals(report.get("linkState"))?
                            "Профиль ТВ подтверждён":"ADB завершён · профиль ТВ не подтверждён";
                    }
                }
                Hub.event("ADB: "+lastAdbResult);
                if(resultError==null)result.success(responsePayload);else result.error("adb",resultError,null);
            });
        });
    }
    private void handleRemoteKey(MethodCall call,MethodChannel.Result result){
        final long requestAt=SystemClock.elapsedRealtime();
        if(adbJob!=null){result.error("busy","Дождитесь завершения операции ADB",null);return;}
        final String id=call.argument("id"),token=call.argument("session");
        final TvToolbox.Key key=TvToolbox.key(call.argument("key"));
        final Hub.ToolboxTarget target=Hub.toolboxTarget(this,id);
        if(key==null||target==null||token==null||!token.matches("[0-9a-f]{64}")){
            result.error("adb","Откройте пульт сохранённого привязанного ТВ",null);return;
        }
        final RemoteKey command=new RemoteKey(key,Hub.prefs(this).getBoolean("nativeMetrics",true));
        final AdbJob j=new AdbJob();j.remoteToken=token;
        j.remoteDisconnect=()->remoteSession.end(token);
        j.stage="Отправляем кнопку пульта";
        adbJob=j;lastAdbStage=j.stage;lastAdbResult="Выполняется";
        try{remoteWorker.execute(()->{
            final long workerAt=SystemClock.elapsedRealtime();
            j.thread=Thread.currentThread();
            ScheduledFuture<?> deadline=null;
            Map<String,Object> reply=null;String error=null;
            try(AdbOperationGate.Lease access=AdbOperationGate.enter()){
                final long readyAt=SystemClock.elapsedRealtime();
                deadline=timers.schedule(()->{
                    j.interrupt("ТВ не подтвердил кнопку вовремя; повтор не отправлен");
                    j.disconnect();
                },8,TimeUnit.SECONDS);
                final Context app=getApplicationContext();
                final RemoteRoute route=new RemoteRoute(id,target,RemoteRoute.networkPath(app));
                reply=remoteSession.send(token,route,command,()->{
                    final Installer installer=new Installer(getApplicationContext());
                    return new TvRemoteSession.Link<RemoteKey>(){
                        private final java.util.concurrent.atomic.AtomicBoolean closed=new java.util.concurrent.atomic.AtomicBoolean();
                        public void connect()throws Exception{
                            installer.connectRemote(target.host,target.port,stage->{
                                if(j.stop.get()!=null)throw new CancellationException();
                                j.stage=stage;lastAdbStage=stage;
                            });
                        }
                        public boolean ready(){return !closed.get()&&installer.isConnected();}
                        public void press(RemoteKey item)throws Exception{
                            j.stage="Отправляем кнопку пульта";lastAdbStage=j.stage;
                            installer.pressRemote(item.key,item.nativeEnabled);
                        }
                        public void close()throws Exception{
                            if(closed.compareAndSet(false,true))installer.closeRemote();
                        }
                    };
                },()->j.stop.get()==null&&route.matches(RemoteRoute.networkPath(app),Hub.toolboxTarget(app,id)));
                reply.put("workerQueueMs",Math.max(0,workerAt-requestAt));
                reply.put("nativeDispatchMs",Math.max(0,readyAt-requestAt));
            }catch(Exception ex){
                String message=ex.getMessage();
                error=message!=null&&message.matches("[А-ЯЁ].*")?message:
                    "ТВ не подтвердил кнопку. Повтор не отправлен";
            }finally{if(deadline!=null)deadline.cancel(false);j.thread=null;}
            if(j.stop.get()!=null)error=j.stop.get();
            final String failure=error;final Map<String,Object> answer=reply;
            ui.post(()->{
                if(adbJob==j)adbJob=null;
                lastAdbResult=failure==null?"Команда подтверждена ADB":failure;
                if(failure==null){
                    if(remoteExpiry!=null)remoteExpiry.cancel(false);
                    try{remoteExpiry=timers.schedule(()->remoteSession.expire(token),TvRemoteSession.IDLE_MS+50,TimeUnit.MILLISECONDS);}
                    catch(RejectedExecutionException closed){remoteSession.end(token);}
                    result.success(answer);
                }else result.error("adb",failure,null);
            });
        });}catch(RejectedExecutionException closed){
            adbJob=null;remoteSession.end(token);result.error("adb","Экран пульта закрыт",null);
        }
    }
    private void stopRemote(){
        remoteSession.endAll();
        if(remoteExpiry!=null){remoteExpiry.cancel(false);remoteExpiry=null;}
        AdbJob j=adbJob;if(j!=null&&j.remoteToken!=null)j.interrupt("Пульт закрыт");
    }
    private static boolean freshToolbox(Hub.ToolboxTarget target,String id){
        if(target==null)return false;
        long age=Hub.seenAge(id,target.key);
        return age>=0&&age<=Presence.TTL_MS&&target.host.equals(Hub.seenPeer(id,target.key));
    }
    @SuppressWarnings("deprecation") private void discover(MethodChannel.Result result){
        NsdManager nsd=getSystemService(NsdManager.class);
        android.net.wifi.WifiManager.MulticastLock lock=null;
        try{
            lock=getApplicationContext().getSystemService(android.net.wifi.WifiManager.class).createMulticastLock("hc-discovery");
            lock.setReferenceCounted(false);lock.acquire();
        }catch(Exception ignored){}
        final android.net.wifi.WifiManager.MulticastLock multicast=lock;
        final java.util.concurrent.atomic.AtomicBoolean done=new java.util.concurrent.atomic.AtomicBoolean();
        Map<String,Integer> found=new ConcurrentHashMap<>();
        List<NsdManager.DiscoveryListener> listeners=new ArrayList<>();
        Queue<NsdServiceInfo> queue=new ArrayDeque<>();
        Runnable resolver=new Runnable(){
            boolean pending;
            public void run(){
                if(done.get()||pending||queue.isEmpty())return;
                pending=true;
                try{nsd.resolveService(queue.remove(),new NsdManager.ResolveListener(){
                    void next(){ui.post(()->{pending=false;run();});}
                    public void onResolveFailed(NsdServiceInfo info,int error){next();}
                    public void onServiceResolved(NsdServiceInfo info){
                        InetAddress address=info.getHost();
                        if(!done.get()&&address instanceof Inet4Address && address.isSiteLocalAddress()){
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
                public void onServiceFound(NsdServiceInfo i){ui.post(()->{if(!done.get()){queue.add(i);resolver.run();}});}
            };
            try{nsd.discoverServices(type,NsdManager.PROTOCOL_DNS_SD,d);listeners.add(d);}catch(Exception ignored){}
        }
        ui.postDelayed(()->{done.set(true);if(multicast!=null&&multicast.isHeld())multicast.release();for(NsdManager.DiscoveryListener d:listeners)try{nsd.stopServiceDiscovery(d);}catch(Exception ignored){}
            result.success(new HashMap<>(found));},5200);
    }
    @Override protected void onResume(){searchVisit=new Object();super.onResume();PhoneTrace.log("phone.lifecycle",2,0,0);}
    @Override protected void onPause(){if(toolkitWatching){Hub.closeToolkitWatch();toolkitWatching=false;}searchVisit=null;dotPreview.clear();stopRemote();setOledScreen(false,false);PhoneTrace.log("phone.lifecycle",3,0,0);super.onPause();}
    @Override protected void onDestroy(){stopRemote();remoteWorker.shutdownNow();remoteCleanup.shutdown();setOledScreen(false,false);if(mediaPicker!=null){mediaPicker.error("media","Экран закрыт",null);mediaPicker=null;}CancellationSignal scan=mediaCancel;if(scan!=null)timers.execute(scan::cancel);mediaWorker.shutdownNow();torrentOwner.set(null);torrentWorker.shutdownNow();onlineOwner.set(null);onlineSearchWorker.shutdownNow();if(backupJob!=null){backupJob.clear();backupJob.result.error("backup","Экран закрыт. Повторите операцию.",null);backupJob=null;}PhoneTrace.cancelActions();PhoneTrace.log("phone.lifecycle",4,0,0);AdbJob j=adbJob;if(j!=null){j.interrupt("Экран закрыт");timers.execute(j::disconnect);}worker.shutdownNow();metricsWorker.shutdownNow();reportWorker.shutdownNow();networkDoctorWorker.shutdownNow();byeStopWorker.shutdownNow();timers.shutdown();super.onDestroy();}
}
