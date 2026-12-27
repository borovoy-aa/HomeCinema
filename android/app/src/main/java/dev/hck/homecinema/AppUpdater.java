package dev.hck.homecinema;

import android.content.*;
import android.content.pm.*;
import android.os.Build;
import android.net.Uri;
import android.provider.Settings;
import androidx.core.content.FileProvider;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import dev.hck.diag.ReadBudget;

/** User-initiated only. No polling, service, account, or external install command. */
final class AppUpdater {
    private final Context ctx;
    AppUpdater(Context ctx){this.ctx=ctx;}
    private volatile UpdateRelease candidate;
    volatile long downloaded,totalBytes;
    static long version(PackageInfo p){return Build.VERSION.SDK_INT>=28?p.getLongVersionCode():p.versionCode;}
    static int flags(){return Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;}
    static String signer(PackageInfo p)throws Exception{
        Signature[] signatures=Build.VERSION.SDK_INT>=28?(p.signingInfo==null?null:p.signingInfo.getApkContentsSigners()):p.signatures;
        if(signatures==null||signatures.length!=1)throw new IOException("Не удалось проверить единственную подпись APK");
        return UpdateRelease.hex(MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray()));
    }
    private PackageInfo current()throws Exception{return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(),flags());}
    private static HttpsURLConnection connect(URL url,int timeout)throws IOException{
        HttpsURLConnection c=(HttpsURLConnection)url.openConnection(Proxy.NO_PROXY);
        c.setInstanceFollowRedirects(false);c.setConnectTimeout(10000);c.setReadTimeout(timeout);
        c.setRequestProperty("User-Agent","NODE01-update");return c;
    }
    Map<String,Object> check()throws Exception{
        candidate=null;downloaded=0;totalBytes=0;PackageInfo info=current();
        HttpsURLConnection c=connect(new URL(UpdateRelease.API),15000);
        c.setRequestProperty("Accept","application/vnd.github+json");
        try{
            if(c.getResponseCode()!=200)throw new IOException("GitHub недоступен или ограничил число запросов");
            String body=ReadBudget.text(c.getInputStream(),2*1024*1024,ReadBudget.deadline(15000));
            candidate=UpdateRelease.choose(body,version(info));
            Map<String,Object> m=new HashMap<>();m.put("current",info.versionName);m.put("available",candidate!=null);
            if(candidate!=null){m.put("tag",candidate.tag);m.put("size",candidate.size);m.put("code",candidate.code);}
            return m;
        }finally{c.disconnect();}
    }
    File download(long requestedCode)throws Exception{
        OwnedTempCleanup.UPDATE_LOCK.lockInterruptibly();
        try{return downloadLocked(requestedCode);}finally{OwnedTempCleanup.UPDATE_LOCK.unlock();}
    }
    private File downloadLocked(long requestedCode)throws Exception{
        UpdateRelease release=candidate;
        if(release==null||requestedCode!=release.code)throw new IOException("Сначала проверьте обновления");
        PackageInfo installed=current();
        if(release.code<=version(installed))throw new IOException("Версия уже установлена");
        if(!UpdateRelease.OWNER_CERT.equals(signer(installed)))throw new IOException("Установленная сборка не подписана исходным ключом владельца");
        File dir=new File(ctx.getCacheDir(),"updates");
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Не удалось открыть папку обновлений");
        File tmp=new File(dir,"node01.partial"),ready=new File(dir,"NODE01.apk");
        java.nio.file.Files.deleteIfExists(tmp.toPath());java.nio.file.Files.deleteIfExists(ready.toPath());
        if(dir.getUsableSpace()<release.size+128L*1024*1024)throw new IOException("Недостаточно места для обновления");
        URL url=new URL(release.url);
        totalBytes=release.size;downloaded=0;
        try{
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.MINUTES.toNanos(10);
            for(int hops=0;hops<4;hops++){
                HttpsURLConnection c=connect(url,30000);
                try{
                    int status=c.getResponseCode();
                    if(status==301||status==302||status==303||status==307||status==308){
                        String where=c.getHeaderField("Location");
                        if(where==null)throw new IOException("GitHub не вернул адрес файла");
                        URL next=new URL(url,where);
                        if(!UpdateRelease.redirectAllowed(next))throw new IOException("Неожиданный адрес загрузки");
                        url=next;continue;
                    }
                    if(status!=200)throw new IOException("Не удалось скачать APK");
                    long length=c.getContentLengthLong();
                    if(length>0&&length!=release.size)throw new IOException("Размер обновления не совпадает");
                    try(InputStream in=c.getInputStream();FileOutputStream out=new FileOutputStream(tmp)){
                        UpdateRelease.transfer(in,new FilterOutputStream(out){
                            @Override public void write(byte[] b,int off,int len)throws IOException{out.write(b,off,len);downloaded+=len;}
                        },release.size,release.sha,deadline);out.getFD().sync();
                    }
                    // Android needs a .apk extension for reliable archive inspection.
                    java.nio.file.Files.move(tmp.toPath(),ready.toPath());
                    PackageInfo apk=ctx.getPackageManager().getPackageArchiveInfo(ready.getAbsolutePath(),flags());
                    if(apk==null||!ctx.getPackageName().equals(apk.packageName)||version(apk)!=release.code
                        ||!signer(installed).equals(signer(apk)))throw new IOException("APK не соответствует приложению, версии или подписи");
                    return ready;
                }finally{c.disconnect();}
            }
            throw new IOException("Слишком много переадресаций GitHub");
        }catch(Exception e){
            java.nio.file.Files.deleteIfExists(ready.toPath());throw e;
        }finally{java.nio.file.Files.deleteIfExists(tmp.toPath());totalBytes=0;downloaded=0;}
    }
    boolean permission(){return ctx.getPackageManager().canRequestPackageInstalls();}
    Intent permissionIntent(){return new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+ctx.getPackageName()));}
    Intent installIntent(File file){
        Uri uri=FileProvider.getUriForFile(ctx,ctx.getPackageName()+".update",file);
        Intent intent=new Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri,"application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newRawUri("NODE01 update",uri));
        return intent;
    }
}
