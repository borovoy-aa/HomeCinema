package dev.hck.homecinema;
import android.content.*;
import io.github.muntashirakon.adb.*;
import java.util.concurrent.*;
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
        stage.accept("Привязка профиля");
        Hub.Snapshot pairing=Hub.snapshot();
        if(!pairing.ready||!initial.ip.equals(pairing.ip)||!initial.pin.equals(pairing.pin))throw new IOException("Сеть изменилась. Повторите привязку ТВ");
        String ticket=Identity.token();
        SharedPreferences p=Hub.prefs(app);
        Enrollment.issue(p,id,ticket,System.currentTimeMillis());
        String out=shell("am broadcast --user current --include-stopped-packages -n dev.hck.tv/.Enroll -a dev.hck.tv.ENROLL --es host "+
            pairing.ip+" --es pin "+pairing.pin+" --es id "+id+" --es ticket "+ticket);
        if(!out.contains("result=42"))throw new IOException("Привязка отклонена. Повторите подключение");
        stage.accept("Запуск Lampa");
        String start=shell("am start --user current -n dev.hck.tv/.Cinema");
        if(start.contains("Error")||start.contains("Exception"))throw new IOException("Откройте NODE01 TV на ТВ");
        return after.report(mode.equals("link")?"linked":mode.equals("install")?"installed":"updated");
    }
}
