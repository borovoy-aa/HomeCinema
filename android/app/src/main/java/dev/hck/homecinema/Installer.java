package dev.hck.homecinema;
import android.content.*;
import io.github.muntashirakon.adb.*;
import java.util.concurrent.*;
import java.io.*;
import java.net.*;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import org.json.*;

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
    protected String getDeviceName(){return "HomeCinema";}
    private String shell(String command) throws Exception{
        try(AdbStream s=openStream("shell:"+command)){return Hub.read(s.openInputStream(),65536);}
    }
    private void install() throws Exception{
        int size=0;
        try(InputStream f=app.getAssets().open("tv.apk")){
            byte[] buf=new byte[32768];int n;
            while((n=f.read(buf))>0)size+=n;
        }
        try(InputStream f=app.getAssets().open("tv.apk");
            AdbStream s=openStream("exec:cmd package install -r -S "+size)){
            byte[] buf=new byte[Math.min(32768,getAdbConnection().getMaxData())];int n;
            while((n=f.read(buf))>0)s.write(buf,0,n);
            s.flush();
            String r=Hub.read(s.openInputStream(),8192).trim();
            if(!r.startsWith("Success")){
                String msg=r.contains("INCOMPATIBLE")?"Другая подпись APK. Данные не удалены":
                    r.contains("DOWNGRADE")?"На ТВ уже более новая версия":
                    r.contains("STORAGE")?"Мало места на ТВ":"Установка отклонена телевизором";
                throw new IOException(msg);
            }
        }
        if(!shell("pm path dev.hck.tv").contains("package:"))throw new IOException("Пакет не найден после установки");
    }
    void run(String host,int port,int pairPort,String code,String id,boolean onlyPair) throws Exception{
        if(!host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")||!InetAddress.getByName(host).isSiteLocalAddress()
           ||port<1 || port>65535 || !id.matches("[0-9a-f]{32}"))throw new IOException("Проверьте адрес ТВ");
        if(onlyPair){
            if(pairPort<1||pairPort>65535||!code.matches("[0-9]{6}"))throw new IOException("Нужны порт и 6 цифр кода");
            if(!pair(host,pairPort,code))throw new IOException("Не удалось выполнить сопряжение");
            return;
        }
        if(!Hub.ready || !Hub.ip.equals(Hub.address(app)))throw new IOException("Запустите сервер заново");
        if(!connect(host,port))throw new IOException("Подтвердите доступ на ТВ");
        String sdk=shell("getprop ro.build.version.sdk").trim();
        if(!sdk.matches("[0-9]+")||Integer.parseInt(sdk)<26)throw new IOException("Требуется Android TV 8 или новее");
        install();
        String ticket=Identity.token();
        SharedPreferences p=Hub.prefs(app);
        p.edit().putString("ticket."+ticket,id).putLong("expires."+ticket,System.currentTimeMillis()+120000)
            .remove("ack."+id).apply();
        String out=shell("am broadcast --user current --include-stopped-packages -n dev.hck.tv/.Enroll -a dev.hck.tv.ENROLL --es host "+
            Hub.ip+" --es pin "+Hub.pin+" --es id "+id+" --es ticket "+ticket);
        if(!out.contains("result=42"))throw new IOException("APK установлен. Привязка отклонена, повторите подключение");
        String start=shell("am start --user current -n dev.hck.tv/.Cinema");
        if(start.contains("Error")||start.contains("Exception"))throw new IOException("Откройте Lampa • HomeCinema на ТВ");
    }
}
