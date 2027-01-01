package dev.hck.homecinema;
import android.content.*;
import io.github.muntashirakon.adb.*;
import java.util.concurrent.*;
import java.util.*;
import java.io.*;
import java.net.*;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import org.json.*;
import java.util.function.Consumer;

final class Installer extends AbsAdbConnectionManager {
    private final Identity keys;
    private final Context app;
    Installer(Context context) throws Exception {
        app=context;
        keys=Identity.load(app,"adb");
        setApi(28);
        setTimeout(65,TimeUnit.SECONDS);
    }
    protected PrivateKey getPrivateKey(){return keys.key;}
    protected Certificate getCertificate(){return keys.cert;}
    protected String getDeviceName(){return "NODE01";}
    private AdbWire.Reply command(String command) throws Exception {
        String marker="__HC_"+Identity.token().substring(0,16);
        try(AdbStream s=openStream("shell:"+AdbWire.command(command,marker))){
            return AdbWire.shell(s.openInputStream(),marker,65536);
        }
    }
    private String shell(String command) throws Exception {
        AdbWire.Reply reply=command(command);
        if(reply.status!=0)throw new IOException("Команда на ТВ завершилась с кодом "+reply.status);
        return reply.text;
    }
    private void install(String id,Consumer<String> stage) throws Exception{
        long size=0;
        try(InputStream f=app.getAssets().open("tv.apk")){
            byte[] buf=new byte[32768];int n;
            while((n=f.read(buf))>0)size+=n;
        }
        String path="/data/local/tmp/hc-"+id+".apk";
        stage.accept("Передача APK · 0%");
        shell("rm -f "+path);
        try {
            try(InputStream f=app.getAssets().open("tv.apk");AdbStream s=openStream("sync:")){
                AdbWire.push(f,size,s.openInputStream(),getAdbConnection().getMaxData(),path,
                    s::write,pct->stage.accept("Передача APK · "+pct+"%"));
            }
            stage.accept("Установка APK на ТВ");
            AdbWire.Reply reply=command("pm install -r "+path);
            String r=reply.text.trim();
            if(reply.status!=0||!r.startsWith("Success")){
                String msg=r.contains("INCOMPATIBLE")?"Другая подпись APK. Данные не удалены":
                    r.contains("DOWNGRADE")?"На ТВ уже более новая версия":
                    r.contains("STORAGE")?"Мало места на ТВ":"Установка отклонена телевизором";
                throw new IOException(msg);
            }
            if(!shell("pm path dev.hck.tv").contains("package:"))throw new IOException("Пакет не найден после установки");
            shell("rm -f "+path);
        }catch(Exception e){
            // A new attempt removes this same temporary file. Do not mask the original failure.
            throw e;
        }
    }
    static String probe(String host,int port){
        try{
            if(host==null||!host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")||
                !InetAddress.getByName(host).isSiteLocalAddress()||port<1||port>65535)return "Проверьте локальный IP и порт ТВ";
            try(Socket socket=new Socket()){
                socket.connect(new InetSocketAddress(host,port),2500);
            }
            return "";
        }catch(SocketTimeoutException|NoRouteToHostException e){
            return "Порт ТВ не отвечает. Проверьте общую сеть и изоляцию Wi-Fi";
        }catch(ConnectException e){
            return "Порт ТВ закрыт или недоступен. Проверьте сетевую отладку и порт";
        }catch(Exception e){return "Не удалось связаться с портом ТВ";}
    }
    static TvChange.Store changeStore(Context app,String id){
        if(id==null||!id.matches("[0-9a-f]{32}"))throw new IllegalArgumentException("Требуется сохранённый ТВ");
        SharedPreferences prefs=app.getSharedPreferences("node01_tv_changes",Context.MODE_PRIVATE);
        final String key="change."+id;
        return new TvChange.Store(){
            public String read(){return prefs.getString(key,"");}
            public void write(String value)throws IOException{
                if(!prefs.edit().putString(key,value).commit())throw new IOException("Не удалось сохранить журнал; операция прервана");
            }
        };
    }
    Object change(Hub.ToolboxTarget target,String id,String method,String pkg,String permit,boolean nativeEnabled,Consumer<String> stage)throws Exception{
        setTimeout(12,TimeUnit.SECONDS);
        stage.accept("Проверка сетевого порта ТВ");
        String problem=probe(target.host,target.port);if(!problem.isEmpty())throw new IOException(problem);
        stage.accept("Подключение ADB");if(!connect(target.host,target.port))throw new IOException("Подтвердите доступ на ТВ");
        return TvChange.execute(this::shell,changeStore(app,id),target.key,method,pkg,permit,nativeEnabled,
            android.os.SystemClock.elapsedRealtime(),stage);
    }
    Object toolbox(String host,int port,TvToolbox.Key key,TvToolbox.Settings setting,String pkg,boolean nativeEnabled,Consumer<String> stage)throws Exception{
        setTimeout(12,TimeUnit.SECONDS);
        stage.accept("Проверка сетевого порта ТВ");
        String problem=probe(host,port);if(!problem.isEmpty())throw new IOException(problem);
        stage.accept("Подключение ADB");if(!connect(host,port))throw new IOException("Подтвердите доступ на ТВ");
        stage.accept(setting!=null?"Открываем настройки ТВ":key==null?"Читаем паспорт ТВ":"Отправляем кнопку пульта");
        if(setting!=null){
            String output=shell(TvToolbox.settingsCommand(setting,pkg));
            if(output.contains("Error")||output.contains("Exception")||output.contains("unable to resolve"))throw new IOException("Телевизор не поддерживает этот экран настроек");
            return true;
        }
        if(key!=null){shell(TvToolbox.command(key,nativeEnabled));return true;}
        return TvToolbox.parse(shell(TvToolbox.script()),nativeEnabled);
    }
    void connectPlayback(Hub.ToolboxTarget target,Consumer<String> stage)throws Exception{
        setTimeout(8,TimeUnit.SECONDS);
        stage.accept("Проверяем выбранный ТВ");
        String problem=probe(target.host,target.port);if(!problem.isEmpty())throw new IOException(problem);
        stage.accept("Подключение ADB");if(!connect(target.host,target.port))throw new IOException("Подтвердите доступ на ТВ");
    }
    void launchPersonalPlayback(String commandId)throws Exception{
        if(commandId==null||!commandId.matches("[0-9a-f]{32}"))throw new IOException("Команда недействительна");
        String out=shell("am start --user current -n dev.hck.tv/.TvPlayback -a dev.hck.tv.PLAY_PERSONAL --es commandId "+commandId);
        if(out.contains("Error")||out.contains("Exception")||out.contains("unable to resolve"))throw new IOException("ТВ не подтвердил открытие плеера");
    }
    void launchOnlinePlayback(String commandId)throws Exception{
        if(commandId==null||!commandId.matches("[0-9a-f]{32}"))throw new IOException("Команда недействительна");
        String out=shell("am start --user current -n dev.hck.tv/.OnlinePlaybackLaunch -a dev.hck.tv.PLAY_ONLINE --es commandId "+commandId);
        if(out.contains("Error")||out.contains("Exception")||out.contains("unable to resolve"))throw new IOException("ТВ не подтвердил команду онлайн");
    }
    void signalPersonalControl(String id)throws Exception{
        if(id==null||!id.matches("[0-9a-f]{32}"))throw new IOException("Команда недействительна");
        String out=shell("am broadcast --user current -n dev.hck.tv/.PlaybackControlReceiver -a dev.hck.tv.PLAYBACK_CONTROL --es controlId "+id);
        if(!out.contains("Broadcast completed: result=1")||out.contains("Error")||out.contains("Exception"))
            throw new IOException("ТВ не подтвердил получение команды плеера");
    }
    private boolean remoteFast;
    private final TvRemoteSession.Dial remoteDial=new TvRemoteSession.Dial(()->{
        try{disconnect();}finally{close();}
    });
    void closeRemote()throws Exception{remoteDial.cancel();}
    void connectRemote(String host,int port,Consumer<String> stage)throws Exception{
        // Probe/auth/identity setup only for a cold foreground remote lease.
        setTimeout(5,TimeUnit.SECONDS);
        stage.accept("Подключаем пульт");
        String problem=probe(host,port);if(!problem.isEmpty())throw new IOException(problem);
        if(!remoteDial.open(()->connect(host,port)))throw new IOException("Подтвердите доступ на ТВ");
        // Help is non-mutating; use the binder input command only when the
        // actual TV advertises keyevent. Android 11 may need legacy input.
        stage.accept("Проверяем возможности пульта");
        AdbWire.Reply help=command("cmd input help");
        remoteFast=RemoteInput.supports(help.status,help.text);
    }
    void pressRemote(TvToolbox.Key key,boolean nativeEnabled)throws Exception{
        AdbWire.Reply reply=command(RemoteInput.command(TvToolbox.command(key,nativeEnabled),remoteFast));
        if(!RemoteInput.accepted(reply.status,reply.text))
            throw new IOException("ТВ не подтвердил выполнение кнопки; повтор не отправлен");
    }
    private void checkInstalledPackage(String pkg)throws Exception{
        if(!TvToolbox.packageName(pkg)||!TvAppInfo.containsPackage(shell("pm list packages --user 0 "+pkg),pkg))
            throw new IOException("Приложение больше не найдено на выбранном ТВ");
    }
    private String launcherComponent(String pkg)throws Exception{
        for(String category:new String[]{"android.intent.category.LEANBACK_LAUNCHER","android.intent.category.LAUNCHER"}){
            try{
                String launcher=TvAppInfo.launcher(shell("cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c "+category+" -p "+pkg),pkg);
                if(!launcher.isEmpty())return launcher;
            }catch(IOException unavailable){}
        }
        return "";
    }
    Object appDetail(Hub.ToolboxTarget target,String pkg,boolean open,Consumer<String> stage)throws Exception{
        setTimeout(10,TimeUnit.SECONDS);
        connectClient(target.host,target.port,stage);
        stage.accept("Проверяем приложение на ТВ");
        checkInstalledPackage(pkg);
        String enabled="unknown";
        try{
            if(TvAppInfo.containsPackage(shell("pm list packages -e --user 0 "+pkg),pkg))enabled="enabled";
            else if(TvAppInfo.containsPackage(shell("pm list packages -d --user 0 "+pkg),pkg))enabled="disabled";
        }catch(IOException ignored){}
        boolean userApp=false;
        try{userApp=TvAppInfo.containsPackage(shell("pm list packages -3 --user 0 "+pkg),pkg);}catch(IOException ignored){}
        String launcher=userApp&&"enabled".equals(enabled)?launcherComponent(pkg):"";
        if(open){
            if(launcher.isEmpty())throw new IOException("Не найден допустимый экран запуска приложения");
            stage.accept("Открываем приложение на ТВ");
            String result=shell("am start --user 0 -n '"+launcher+"'");
            if(result.contains("Error")||result.contains("Exception")||result.contains("unable to resolve"))
                throw new IOException("ТВ не подтвердил открытие приложения");
            return true;
        }
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("package",pkg);result.put("enabledState",enabled);result.put("canOpen",!launcher.isEmpty());result.put("userApp",userApp);
        stage.accept("Читаем версию и объём APK");
        try{result.putAll(TvAppInfo.version(shell("dumpsys package "+pkg+" | grep -E '^[[:space:]]*(versionCode=|versionName=)' | head -n 8")));}catch(Exception ignored){}
        try{
            List<String> paths=TvAppInfo.apkPaths(shell("pm path --user 0 "+pkg));
            if(!paths.isEmpty()){
                long bytes=TvAppInfo.apkBytes(shell("stat -c %s "+String.join(" ",paths)),paths.size());
                if(bytes>=0)result.put("apkBytes",bytes);
            }
        }catch(Exception ignored){}
        // Optional last-known system report, not a live scan of private app data.
        stage.accept("Проверяем доступные сведения о данных");
        try{result.putAll(TvAppInfo.cachedStorage(shell("dumpsys diskstats | grep -E '^[[:space:]]*(Package Names:|App Data Sizes:|Cache Sizes:)'"),pkg));}
        catch(Exception ignored){}
        return result;
    }
    private TvClientVersion clientVersion() throws Exception{
        long target=AppUpdater.version(app.getPackageManager().getPackageInfo(app.getPackageName(),0));
        boolean installed=TvClientVersion.installed(shell("pm list packages --user current "+TvClientVersion.PACKAGE));
        long current=installed?TvClientVersion.code(shell("dumpsys package "+TvClientVersion.PACKAGE)):0;
        return new TvClientVersion(current,target);
    }
    private void connectClient(String host,int port,Consumer<String> stage)throws Exception{
        stage.accept("Проверка сетевого порта ТВ");
        String problem=probe(host,port);if(!problem.isEmpty())throw new IOException(problem);
        stage.accept("Подключение ADB · подтвердите доступ на ТВ");
        if(!connect(host,port))throw new IOException("Подтвердите доступ на ТВ");
        stage.accept("ADB подключён · проверка Android");
        String sdk=shell("getprop ro.build.version.sdk").trim();
        if(!sdk.matches("[0-9]+")||Integer.parseInt(sdk)<26)throw new IOException("Требуется Android TV 8 или новее");
    }
    private void verifyInstalledApk()throws Exception{
        String output=shell("pm path --user current "+TvClientVersion.PACKAGE).trim();
        if(!output.startsWith("package:"))throw new IOException("Не удалось прочитать APK клиента");
        String path=output.substring(8);
        if(!path.matches("/data/app/[A-Za-z0-9_./=+~-]+/base[.]apk")||path.contains("/../"))
            throw new IOException("Не удалось подтвердить путь установленного клиента");
        String digest=shell("sha256sum "+path).trim();
        java.security.MessageDigest local=java.security.MessageDigest.getInstance("SHA-256");
        try(InputStream in=app.getAssets().open("tv.apk")){
            byte[] buf=new byte[32768];int n;while((n=in.read(buf))>0)local.update(buf,0,n);
        }
        String expected=UpdateRelease.hex(local.digest());
        if(!digest.equals(expected+"  "+path)&&!digest.equals(expected+" *"+path))
            throw new IOException("Установленный APK не совпадает с подписанным клиентом NODE01. Привязка заблокирована");
    }
    Object inspectClient(String host,int port,Consumer<String> stage)throws Exception{
        setTimeout(12,TimeUnit.SECONDS);
        connectClient(host,port,stage);
        stage.accept("Проверка установленного клиента");
        return clientVersion().report("checked");
    }
    Object run(String host,int port,int pairPort,String code,String id,boolean onlyPair,String mode,Consumer<String> stage) throws Exception{
        if(!host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")||!InetAddress.getByName(host).isSiteLocalAddress()
           ||port<1 || port>65535 || !id.matches("[0-9a-f]{32}"))throw new IOException("Проверьте адрес ТВ");
        if(onlyPair){
            if(pairPort<1||pairPort>65535||!code.matches("[0-9]{6}"))throw new IOException("Нужны порт и 6 цифр кода");
            stage.accept("Сопряжение ADB");
            if(!pair(host,pairPort,code))throw new IOException("Не удалось выполнить сопряжение");
            return true;
        }
        Hub.Snapshot initial=Hub.snapshot();
        if(!initial.ready || !initial.ip.equals(Hub.address(app)))throw new IOException("Запустите сервер заново");
        connectClient(host,port,stage);
        stage.accept("Проверка установленного клиента");
        TvClientVersion before=clientVersion();
        // Always recheck the live package before any write. If the result differs from
        // the chosen operation, return the newer observation and require a new choice.
        if(!before.permits(mode))return before.report("changed");
        if("link".equals(mode)){
            stage.accept("Проверяем подпись уже установленного клиента");
            verifyInstalledApk();
        }else{
            install(id,stage);
            stage.accept("Проверка установленной версии");
            TvClientVersion afterInstall=clientVersion();
            if(afterInstall.current!=afterInstall.target)throw new IOException("Не удалось подтвердить установленную версию");
        }
        TvClientVersion after=clientVersion();
        if(after.current!=after.target)throw new IOException("Версия клиента изменилась; повторите проверку");
        Hub.Snapshot pairing=Hub.snapshot();
        Map<String,Object> report=after.report(mode.equals("link")?"link_pending":mode.equals("install")?"installed":"updated");
        report.putAll(Hub.routeHint(app,pairing.ip,host));
        report.put("gatewayGeneration",pairing.gatewayGeneration);
        long since=Presence.now();
        report.put("linkSince",since);report.put("linkState","unknown");report.put("probeState","unknown");
        String selected="";
        try{selected=Hub.address(app);}catch(Exception ignored){}
        if(!pairing.ready||!initial.ip.equals(pairing.ip)||!initial.pin.equals(pairing.pin)||
            !pairing.ip.equals(selected)||initial.gatewayGeneration!=pairing.gatewayGeneration){
            report.put("linkState","network_changed");report.put("probeState","network_changed");return report;
        }
        SharedPreferences p=Hub.prefs(app);
        // Current gateway and runtime ACK are needed, not a persisted success from a
        // prior Wi-Fi. If the chosen TV already applied this profile, don't reopen it.
        if("link".equals(mode)){
            Map<String,Object> evidence=Hub.linkEvidence(app,id,0);
            String knownKey=p.getString("key."+id,"");
            if("confirmed".equals(evidence.get("linkState"))&&host.equals(Hub.seenPeer(id,knownKey))){
                report.putAll(evidence);report.put("linkSince",0L);report.put("probeState","unknown");
                report.put("result","linked");report.put("appOpened",false);return report;
            }
        }
        stage.accept("Передаём параметры привязки");
        String ticket=Identity.token();
        Enrollment.issue(p,id,ticket,System.currentTimeMillis());
        String out=shell("am broadcast --user current --include-stopped-packages -n dev.hck.tv/.Enroll -a dev.hck.tv.ENROLL --es host "+
            pairing.ip+" --es pin "+pairing.pin+" --es id "+id+" --es ticket "+ticket);
        int probe=dev.hck.diag.EnrollProbe.parse(out);
        String probeState=dev.hck.diag.EnrollProbe.state(probe);
        report.put("probeState",probeState);report.put("linkState",probeState);report.put("appOpened",false);
        // The TV persisted parameters even if it could not reach the gateway.
        // Opening its UI on a known broken route only creates a false local fallback.
        boolean reverseVerified=probe==dev.hck.diag.EnrollProbe.PINNED||probe==dev.hck.diag.EnrollProbe.REFRESHED;
        boolean launch=dev.hck.diag.EnrollProbe.launch(probe);
        if(launch){
            stage.accept("Открываем Lampa для подтверждения профиля");
            String start=shell("am start --user current -n dev.hck.tv/.Cinema");
            if(start.contains("Error")||start.contains("Exception")){
                report.put("openFailed",true);return report;
            }
            report.put("appOpened",true);
        }
        stage.accept("Ожидаем подтверждение профиля");
        // Single explicit bounded wait. Delayed TV ACK is shown by the already
        // existing state refresh; no new background polling or permanent worker.
        // A periodic poll might already have consumed the ticket while the
        // reverse probe ran; let authenticated profile evidence supersede it.
        long deadline=Presence.now()+(reverseVerified||launch?8000:1000);
        do{
            Hub.Snapshot live=Hub.snapshot();
            if(!live.ready||!pairing.ip.equals(live.ip)||!pairing.pin.equals(live.pin)||pairing.gatewayGeneration!=live.gatewayGeneration){
                report.put("linkState","network_changed");return report;
            }
            Map<String,Object> evidence=Hub.linkEvidence(app,id,since);
            if(!evidence.isEmpty()){
                report.putAll(evidence);
                if("confirmed".equals(evidence.get("linkState"))){
                    if("link".equals(mode))report.put("result","linked");
                    return report;
                }
                if("profile_error".equals(evidence.get("linkState")))return report;
            }
            Thread.sleep(250);
        }while(Presence.now()<deadline);
        return report;
    }
}
