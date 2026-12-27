package dev.hck.homecinema;

// SPDX-License-Identifier: GPL-3.0-or-later
// PRoot launch, rootfs staging and Prowlarr layout adapted from HomeDroid v2.0.0
// Alpine.kt and assets/media-stack.sh (ba756391b9d5cbc088d4f21810c7d7e621843dfe).
import android.app.ActivityManager;
import dev.hck.diag.ReadBudget;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import org.json.*;

final class ManagedRuntime {
    static final int PORT=19696;
    static final String BASE="http://127.0.0.1:"+PORT;
    static final String VERSION="3.1.0.5799";
    private static final String ROOT_SHA="d5b86450b26f7c28fd3a9384615e5b7054d1fb16addcabd8444478598dfb7672";
    private static final String APP_SHA="39b4c106ea0540204954f1f61570635b17c151009de679ef76a4ee1e718d3aec";
    private final Context ctx;
    private final SharedPreferences prefs;
    private final File home,root,tmp,proc,libs;
    private volatile Thread thread;
    private volatile OwnedProcess process;
    private volatile boolean stopping,parserStopping;
    private final RuntimeGate gate=new RuntimeGate();

    private volatile boolean ready,guestPrepared;
    private volatile String status="Выключен";
    private volatile ParserSearch.Sources indexers=new ParserSearch.Sources(-1,-1);
    private volatile long lastIndexerCheck;
    ParserSearch.Sources indexers(){return ready()?indexers:new ParserSearch.Sources(-1,-1);}
    private synchronized void checkIndexers(){
        long now=System.nanoTime();
        if(lastIndexerCheck!=0&&now-lastIndexerCheck<java.util.concurrent.TimeUnit.SECONDS.toNanos(45))return;
        lastIndexerCheck=now;
        try{indexers=ParserSearch.localStatus(BASE,key());}
        catch(Exception e){indexers=new ParserSearch.Sources(-1,-1);}
    }
    synchronized ParserSearch.Sources refreshIndexers(){
        lastIndexerCheck=0;
        if(ready())checkIndexers();
        return indexers();
    }
    private volatile String onlineProbeStatus="Выключен";
    static final String ONLINE_BASE="http://127.0.0.1:19118";
    private volatile boolean onlineReady;
    private volatile String onlineAccess="";
    String onlineLocalAccess(){return onlineReady()?onlineAccess:"";}
    private volatile boolean onlineAttempted,onlineRecoverable,parserRecoverable;
    boolean onlineAttempted(){return onlineAttempted;}
    boolean onlineRecoverable(){return onlineRecoverable;}
    boolean parserRecoverable(){return parserRecoverable;}
    boolean onlineReady(){OwnedProcess p=onlineProbeProcess;return onlineReady&&p!=null&&p.alive();}
    private volatile Thread onlineProbeThread;
    private volatile OwnedProcess onlineProbeProcess;
    String onlineProbeStatus(){return onlineProbeStatus;}
    boolean onlineProbeBusy(){Thread t=onlineProbeThread;return t!=null&&t.isAlive();}
    synchronized boolean startOnlineProbe(){return startOnline(false);}
    private boolean startOnline(boolean recovery){
        if(stopping||onlineProbeBusy())return false;
        onlineAttempted=true;onlineRecoverable=false;
        prefs.edit().putBoolean("wantedOnline",true).apply();
        onlineProbeStatus="Проверяем ресурсы";
        onlineProbeThread=new Thread(recovery?this::runOnlineRecovered:this::runOnlineProbe,"hc-online-probe");
        onlineProbeThread.setDaemon(true);onlineProbeThread.start();return true;
    }
    synchronized void startWantedOnline(){
        if(!onlineAttempted&&prefs.getBoolean("wantedOnline",false))startOnlineProbe();
    }
    synchronized boolean startOnlineRecovery(){
        return prefs.getBoolean("wantedOnline",false)&&startOnline(true);
    }
    synchronized void disableOnline(){onlineRecoverable=false;prefs.edit().putBoolean("wantedOnline",false).apply();stopOnlineProbe();}
    synchronized void restartOnline(){
        if(stopping)return;
        prefs.edit().putBoolean("wantedOnline",true).apply();
        onlineAttempted=false;onlineRecoverable=false;stopOnlineProbe();
    }
    void stopOnlineProbe(){
        onlineReady=false;onlineAccess="";Thread t=onlineProbeThread;if(t!=null)t.interrupt();
        OwnedProcess p=onlineProbeProcess;if(p!=null)p.stop();
    }
    private OwnedProcess spawnOnlineProbe(String... argv)throws Exception{
        cancelled();requireGuestDns();
        OwnedProcess p=new OwnedProcess(command(argv),environment(),home,new File("/dev/null"));
        onlineProbeProcess=p;
        if(stopping||Thread.currentThread().isInterrupted()){p.stop();throw new InterruptedException();}
        return p;
    }
    private void runOnlineRecovered(){
        try{
            if(!guestPrepared||!guestInstalled(ctx))throw new IOException();
            ActivityManager.MemoryInfo mem=new ActivityManager.MemoryInfo();
            ctx.getSystemService(ActivityManager.class).getMemoryInfo(mem);
            if(mem.availMem<512L*1024*1024){onlineProbeStatus="Нужно не менее 512 МБ свободной RAM";return;}
            if(ctx.getFilesDir().getUsableSpace()<512L*1024*1024){onlineProbeStatus="Нужно не менее 512 МБ свободного места";return;}
            runOnlineCore(true);
        }catch(InterruptedException stopped){onlineProbeStatus="Онлайн остановлен";}
        catch(Exception failure){onlineProbeStatus="Онлайн: ошибка восстановления; запустите вручную";}
        finally{onlineReady=false;onlineAccess="";OwnedProcess p=onlineProbeProcess;if(p!=null)p.stop();onlineProbeProcess=null;}
    }
    private void runOnlineProbe(){
        try{
            ActivityManager.MemoryInfo mem=new ActivityManager.MemoryInfo();
            ctx.getSystemService(ActivityManager.class).getMemoryInfo(mem);
            if(mem.availMem<512L*1024*1024){onlineProbeStatus="Нужно не менее 512 МБ свободной RAM";return;}
            if(ctx.getFilesDir().getUsableSpace()<512L*1024*1024){onlineProbeStatus="Нужно не менее 512 МБ свободного места";return;}
            ensureGuest(true);cancelled();
            File dir=new File(root,"opt/homecinema-online-probe");
            if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException();
            for(String file:new String[]{"HomeCinema.OnlineProbe.dll","HomeCinema.OnlineProbe.runtimeconfig.json","HomeCinema.OnlineProbe.deps.json"}){
                try(InputStream in=ctx.getAssets().open("runtime/online-probe/"+file);
                    OutputStream out=new FileOutputStream(new File(dir,file))){
                    byte[] b=new byte[4096];int n;while((n=in.read(b))>0){cancelled();out.write(b,0,n);}
                }
            }
            onlineProbeStatus="Ожидаем установку системных пакетов";
            gate.lockPackages();
            try{
            cancelled();
            onlineProbeStatus="Устанавливаем ASP.NET 10 из подписанного Alpine репозитория";
            OwnedProcess install=spawnOnlineProbe("/bin/sh","-c",
                "apk info -e aspnetcore10-runtime icu-libs icu-data-full ca-certificates fontconfig glib libjpeg-turbo libpng libwebp >/dev/null 2>&1 || apk --repository https://dl-cdn.alpinelinux.org/alpine/v3.25/community add --no-cache aspnetcore10-runtime icu-libs icu-data-full ca-certificates fontconfig glib libjpeg-turbo libpng libwebp");
            try{
                if(!install.process.waitFor(600,TimeUnit.SECONDS)){
                    onlineProbeStatus="ASP.NET 10: время установки истекло";return;
                }
                if(install.process.exitValue()!=0){onlineProbeStatus="ASP.NET 10 не установлен: сеть или пакет недоступны";return;}
            }finally{install.stop();onlineProbeProcess=null;}
            }finally{gate.unlockPackages();}
            cancelled();
            try(ServerSocket socket=new ServerSocket(19797,1,InetAddress.getByName("127.0.0.1"))){}
            catch(IOException conflict){onlineProbeStatus="Порт локальной пробы занят";return;}
            String nonce=Identity.token().substring(0,32);
            onlineProbeStatus="Проверяем ASP.NET 10 в PRoot";
            boolean probeOk=false;
            OwnedProcess running=spawnOnlineProbe("/usr/bin/dotnet","/opt/homecinema-online-probe/HomeCinema.OnlineProbe.dll",nonce);
            try{
                for(int i=0;i<45&&running.alive();i++){
                    cancelled();
                    HttpURLConnection c=null;
                    try{
                        c=(HttpURLConnection)new URL("http://127.0.0.1:19797/health").openConnection(java.net.Proxy.NO_PROXY);
                        c.setConnectTimeout(1000);c.setReadTimeout(1000);c.setInstanceFollowRedirects(false);
                        if(c.getResponseCode()==200&&("homecinema-online-probe:"+nonce).equals(ReadBudget.text(c.getInputStream(),128,ReadBudget.deadline(1000)))){
                            probeOk=true;Hub.event("Проверка ASP.NET 10 прошла");break;
                        }
                    }catch(IOException ignored){}finally{if(c!=null)c.disconnect();}
                    Thread.sleep(1000);
                }
                if(!probeOk)onlineProbeStatus="ASP.NET 10: HTTP-проба не прошла";
            }finally{running.stop();onlineProbeProcess=null;}
            if(probeOk)runOnlineCore(false);
        }catch(InterruptedException stopped){onlineProbeStatus="Онлайн остановлен";}
        catch(Exception e){onlineProbeStatus=e instanceof IOException&&e.getMessage()!=null&&e.getMessage().startsWith("DNS Linux:")?e.getMessage():"Онлайн: ошибка подготовки или запуска";}
        finally{onlineReady=false;onlineAccess="";OwnedProcess p=onlineProbeProcess;if(p!=null)p.stop();onlineProbeProcess=null;}
    }
    private String onlineGet(String path,int max)throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL(ONLINE_BASE+path).openConnection(java.net.Proxy.NO_PROXY);
        try{
            c.setConnectTimeout(2000);c.setReadTimeout(3000);c.setInstanceFollowRedirects(false);
            if(c.getResponseCode()!=200)throw new IOException("HTTP");
            return ReadBudget.text(c.getInputStream(),max,ReadBudget.deadline(3000));
        }finally{c.disconnect();}
    }
    private void runOnlineCore(boolean recovery)throws Exception{
        cancelled();
        try(ServerSocket socket=new ServerSocket(19118,1,InetAddress.getByName("127.0.0.1"))){}
        catch(IOException conflict){onlineProbeStatus="Онлайн: порт 19118 занят";return;}
        String sha;
        try(InputStream in=ctx.getAssets().open("runtime/lampac-core.sha256")){sha=Hub.read(in,128).trim();}
        if(!sha.matches("[0-9a-f]{64}"))throw new IOException("Invalid runtime digest");
        File opt=new File(root,"opt");if(!opt.isDirectory()&&!opt.mkdirs())throw new IOException();
        String leaf="node01-lampac-"+sha.substring(0,16);
        Path dir=new File(opt,leaf).toPath(),stage=new File(opt,leaf+".stage").toPath();
        if(!Files.isRegularFile(dir.resolve(".verified"))||!sha.equals(new String(Files.readAllBytes(dir.resolve(".verified")),StandardCharsets.US_ASCII))){
            if(recovery)throw new IOException("Local package changed");
            onlineProbeStatus="Распаковываем проверенный Lampac";
            GuestTar.remove(stage);Files.createDirectory(stage);
            try{
                RuntimeZip.extract(ctx.getAssets().open("runtime/lampac-core.zip"),stage,sha);
                Files.write(stage.resolve(".verified"),sha.getBytes(StandardCharsets.US_ASCII));
                if(Files.exists(dir))GuestTar.remove(dir);
                Files.move(stage,dir);
            }finally{GuestTar.remove(stage);}
        }
        // Core reads its private "passwd" on startup. Rotate for each owned
        // process; do not edit provider accounts, expose it to TV, or disable
        // Lampac access control. The runtime directory is app-private.
        String access=Identity.token();
        if(!OnlineRelay.validLocalAccess(access))throw new IOException();
        Path passfile=dir.resolve("passwd");
        Path passstage=Files.createTempFile(dir,".node01-access-",".tmp");
        try{
            Files.write(passstage,access.getBytes(StandardCharsets.US_ASCII));
            Files.move(passstage,passfile,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(passstage);}
        onlineProbeStatus="Запускаем Lampac · проверяем API и локальный доступ";
        OwnedProcess running=spawnOnlineProbe("/bin/sh","-c","cd /opt/"+leaf+" && exec /usr/bin/env DOTNET_GCConserveMemory=7 DOTNET_GCHeapHardLimit=0x18000000 /usr/bin/dotnet Core.dll");
        onlineRecoverable=true;
        int success=0,misses=0;
        try{
            for(int attempt=0;attempt<120&&running.alive();attempt++){
                cancelled();
                try{
                    if(!"LOTR: The Two Towers".equals(onlineGet("/version?type=name",128)))throw new IOException();
                    if(onlineGet("/online.js",2*1024*1024).length()<32)throw new IOException();
                    OnlineRelay.verifySession(ONLINE_BASE,access);
                    success=1;break;
                }catch(Exception failure){if(failure instanceof InterruptedException)throw failure;}
                Thread.sleep(1000);
            }
            if(success==0){onlineProbeStatus="Lampac: API или локальный доступ не готов";return;}
            cancelled();onlineAccess=access;onlineReady=true;onlineProbeStatus="Lampac запущен · локальный доступ проверен";
            Hub.event("Lampac Core отвечает локально");
            while(running.alive()){
                Thread.sleep(30000);cancelled();
                try{
                    OnlineRelay.verifySession(ONLINE_BASE,access);
                    cancelled();misses=0;onlineAccess=access;onlineReady=true;onlineProbeStatus="Lampac запущен · локальный доступ проверен";
                }catch(Exception failure){
                    if(failure instanceof InterruptedException)throw failure;
                    if(failure instanceof OnlineRelay.Busy)continue; // active TV requests take priority; not a health fault
                    onlineReady=false;onlineAccess="";onlineProbeStatus="Lampac: API или локальный доступ временно недоступны";
                    if(++misses>=3)onlineProbeStatus="Lampac: API не отвечает; работающий процесс сохранён";
                }
            }
            onlineProbeStatus="Lampac остановился · можно повторить запуск";
        }finally{onlineReady=false;onlineAccess="";running.stop();onlineProbeProcess=null;}
    }
    private volatile boolean plainPtrace;
    ManagedRuntime(Context c){
        ctx=c.getApplicationContext();prefs=Hub.prefs(c);
        home=new File(c.getFilesDir(),"runtime");root=new File(home,"alpine");tmp=new File(home,"tmp");
        proc=new File(home,"proc");libs=new File(c.getApplicationInfo().nativeLibraryDir);
    }
    String status(){return status;}
    Map<String,Object> parserProgress(){
        if(!busy()||!status.startsWith("Загрузка и установка Prowlarr"))return Collections.emptyMap();
        Map<String,Object> value=new LinkedHashMap<>();value.put("phase","packages");
        File stage=new File(root,"opt/.homecinema-prowlarr-new"),phase=new File(stage,"phase");
        try{
            if(!phase.isFile()||phase.length()!=1)return value;
            String step=new String(Files.readAllBytes(phase.toPath()),StandardCharsets.US_ASCII);
            String name="1".equals(step)?"download":"2".equals(step)?"verify":"3".equals(step)?"unpack":"4".equals(step)?"activate":"packages";
            value.put("phase",name);
            if("download".equals(name)){
                File partial=new File(stage,"app.tgz");
                long bytes=partial.isFile()?partial.length():0;
                // GitHub pinned release asset metadata for musl arm64, SHA256
                // remains authoritative for package validation.
                long total=99280338L;
                if(bytes>=0&&bytes<=total){value.put("bytes",bytes);value.put("total",total);}
            }
        }catch(Exception ignored){}
        return value;
    }
    String diagnostic(){
        String s=status;
        for(String prefix:new String[]{"Выключен","Подготовка","Ожидаем Linux-среду","Ожидаем установку системных пакетов","Распаковка Alpine","Проверка PRoot","Загрузка и установка Prowlarr","Запуск Prowlarr","Работает","API отвечает","API временно не отвечает","Повтор запуска","Ошибка запуска","Linux не запустился","Prowlarr: не удалось установить библиотеки","Prowlarr: загрузка не удалась","Prowlarr: неверная контрольная сумма","Prowlarr: ошибка распаковки","Prowlarr: неподходящая структура архива","Prowlarr: ошибка замены файлов","Prowlarr: несовместимая архитектура","Установка Prowlarr не завершена","Освободите","Порт","Wi-Fi не предоставил DNS","DNS Linux:","Повреждён Alpine","Незавершённая Linux-среда"})
            if(s.startsWith(prefix))return prefix;
        return "Неизвестная ошибка среды";
    }
    boolean ready(){OwnedProcess p=process;return ready&&p!=null&&p.alive();}
    static boolean guestInstalled(Context c){
        return guestInstalled(new File(c.getFilesDir(),"runtime/alpine"));
    }
    private static boolean guestInstalled(File root){
        return new File(root,".hc-alpine-3.25.0").isFile()&&new File(root,"etc/alpine-release").isFile();
    }
    boolean guestPrepared(){return guestPrepared;}

    String key(){return prefs.getString("managedParserKey","");}
    String loginPassword(){return prefs.getBoolean("managedParserLoginReady",false)?prefs.getString("managedParserPassword",""):"";}
    boolean busy(){Thread t=thread;return t!=null&&t.isAlive();}
    OwnedProcess parserProcess(){return process;}
    OwnedProcess onlineProcess(){return onlineProbeProcess;}
    synchronized boolean start(){return start(false);}
    synchronized boolean startRecovery(){return start(true);}
    private boolean start(boolean recovery){
        if(stopping)return false;
        if(busy())return !parserStopping;
        parserStopping=false;parserRecoverable=false;status="Подготовка";ready=false;
        thread=new Thread(()->run(recovery),"hc-prowlarr");thread.setDaemon(true);thread.start();return true;
    }
    synchronized void stop(){stopping=true;stopOnlineProbe();stopParser();}
    void stopParser(){
        parserStopping=true;parserRecoverable=false;ready=false;
        Thread t=thread;
        if(t!=null)t.interrupt();
        OwnedProcess p=process;if(p!=null)p.stop();
        status="Выключен";
    }
    private void cancelled()throws InterruptedException{if(stopping||Thread.currentThread()==thread&&parserStopping||Thread.currentThread().isInterrupted())throw new InterruptedException();}
    private static void write(File f,String value)throws IOException{
        f.getParentFile().mkdirs();
        Files.write(f.toPath(),value.getBytes(StandardCharsets.UTF_8));
    }
    private void unpack(boolean online)throws Exception{
        if(!home.isDirectory()&&!home.mkdirs())throw new IOException("Нет хранилища");
        tmp.mkdirs();proc.mkdirs();
        if(new File(root,".hc-alpine-3.25.0").isFile()&&new File(root,"etc/alpine-release").isFile())return;
        if(root.exists())throw new IOException("Незавершённая Linux-среда: требуется восстановление");
        if(home.getUsableSpace()<768L*1024*1024)throw new IOException("Освободите не менее 768 МБ для Linux");
        stage(online,"Распаковка Alpine 3.25");
        File stage=new File(home,"alpine.partial"),archive=new File(tmp,"alpine.tgz");
        GuestTar.remove(stage.toPath());
        try{
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(InputStream in=ctx.getAssets().open("alpine-rootfs.bin");OutputStream out=new FileOutputStream(archive)){
                byte[] b=new byte[32768];int n;while((n=in.read(b))>0){cancelled();digest.update(b,0,n);out.write(b,0,n);}
            }
            if(!ROOT_SHA.equals(Identity.hex(digest.digest())))throw new IOException("Повреждён Alpine");
            try(InputStream in=new GZIPInputStream(new FileInputStream(archive))){new GuestTar(stage.toPath()).extract(in);}
            cancelled();write(new File(stage,".hc-alpine-3.25.0"),ROOT_SHA);
            if(!stage.renameTo(root))throw new IOException("Не удалось сохранить Alpine");
        }finally{archive.delete();GuestTar.remove(stage.toPath());}
    }
    private volatile NetworkSnapshot guestDns;
    private volatile long dnsRevision;
    private void writeDns()throws Exception{
        guestDns=null;dnsRevision++;
        NetworkSnapshot active=NetworkSnapshot.read(ctx);
        if(!active.dns.allowed())throw new IOException("DNS Linux: "+active.dns.label());
        File resolv=new File(root,"etc/resolv.conf"),part=new File(root,"etc/.hc-resolv");
        try{
            Files.deleteIfExists(part.toPath());write(part,active.dns.resolv());
            if(!active.same(NetworkSnapshot.read(ctx)))throw new IOException("DNS Linux: сеть изменилась");
            Files.move(part.toPath(),resolv.toPath(),StandardCopyOption.REPLACE_EXISTING);
            if(!active.same(NetworkSnapshot.read(ctx))||!active.dns.matches(resolv))throw new IOException("DNS Linux: сеть или файл изменились");
            guestDns=active;
        }finally{Files.deleteIfExists(part.toPath());}
    }
    synchronized boolean refreshDns(){
        if(!new File(root,".hc-alpine-3.25.0").isFile()){guestDns=null;dnsRevision++;return false;}
        try{writeDns();return true;}catch(Exception ignored){guestDns=null;return false;}
    }
    private synchronized void requireGuestDns()throws Exception{
        NetworkSnapshot current=NetworkSnapshot.read(ctx);
        if(!current.dns.allowed())throw new IOException("DNS Linux: "+current.dns.label());
        if(!probeDnsMatches(current))writeDns();
    }
    String dnsWarning(){
        if(!new File(root,".hc-alpine-3.25.0").isFile())return "";
        NetworkSnapshot current=NetworkSnapshot.read(ctx);
        boolean running=ready()||onlineReady()||busy()||onlineProbeBusy();
        String suffix=running?". Уже запущенные службы не остановлены; их соответствие DNS-политике не гарантируется. При необходимости остановите Linux-службы.":". Новый запуск Linux требует совместимой DNS-политики.";
        if(!current.dns.allowed())return "DNS Linux: "+current.dns.label()+suffix;
        try{if(probeDnsMatches(current))return "";}catch(IOException ignored){}
        return "DNS Linux: текущая сеть или файл DNS ещё не подтверждены для среды"+suffix;
    }
    private boolean probeDnsMatches(NetworkSnapshot expected)throws IOException{
        if(stopping||!expected.dns.allowed()||!expected.same(guestDns)||!expected.same(NetworkSnapshot.read(ctx)))return false;
        long revision=dnsRevision;
        return expected.dns.matches(new File(root,"etc/resolv.conf"))&&revision==dnsRevision&&expected.same(guestDns)&&expected.same(NetworkSnapshot.read(ctx));
    }
    /** Returns a freshness token, not resolver contents. A failed refresh or
     * changed file invalidates an in-flight comparison, including ABA policy. */
    long sourceDnsRevision(NetworkSnapshot expected){
        long revision=dnsRevision;
        try{return revision>0&&probeDnsMatches(expected)&&revision==dnsRevision?revision:0;}
        catch(IOException e){return 0;}
    }
    GuestDnsPlan.Observation sourceDns(NetworkSnapshot expected,long revision,String verifiedHost,java.util.function.BooleanSupplier current){
        if(!GuestDnsPlan.sourceHost(verifiedHost)||revision<=0||!current.getAsBoolean())return GuestDnsPlan.Observation.unavailable("changed");
        if(!OwnedTempCleanup.PROBE_LOCK.tryLock())return GuestDnsPlan.Observation.unavailable("busy");
        OwnedProcess owned=null;
        try{
            if(!guestInstalled(root)||!new File(root,"bin/busybox").isFile())return GuestDnsPlan.Observation.unavailable("unavailable");
            if(sourceDnsRevision(expected)!=revision||!current.getAsBoolean())return GuestDnsPlan.Observation.unavailable("changed");
            // The approved host is passed as a positional shell argument, not
            // interpolated into the command. No HTTP, public resolver override,
            // route change, file write or indexer request. The awk filter keeps
            // at most 32 numeric records in a pipe, with no names or error text.
            String script="{ /bin/busybox nslookup \"$1\" 2>&1; printf '\\nHC_EXIT:%s\\n' \"$?\"; } | /bin/busybox awk '"+GuestDnsPlan.SOURCE_FILTER+"'";
            owned=new OwnedProcess(command("/bin/sh","-c",script,"node01-source-dns",verifiedHost),environment(),home,null);
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            while(!owned.process.waitFor(200,TimeUnit.MILLISECONDS)){
                // Check policy and file throughout this short operation. Stop if
                // another runtime changes the resolver or the selection expires.
                if(sourceDnsRevision(expected)!=revision||!current.getAsBoolean())return GuestDnsPlan.Observation.unavailable("changed");
                if(System.nanoTime()>=deadline)return GuestDnsPlan.Observation.unavailable("timeout");
            }
            if(sourceDnsRevision(expected)!=revision||!current.getAsBoolean())return GuestDnsPlan.Observation.unavailable("changed");
            // Child has exited; never wait for an inherited pipe writer. The
            // bounded filter cannot fill the pipe. Unexpected output is unknown.
            ByteArrayOutputStream data=new ByteArrayOutputStream();InputStream input=owned.process.getInputStream();
            byte[] buffer=new byte[512];int available;
            while((available=input.available())>0){
                int n=input.read(buffer,0,Math.min(buffer.length,available));
                if(n<0)break;
                if(n==0||data.size()+n>4096||System.nanoTime()>=deadline||!current.getAsBoolean())return GuestDnsPlan.Observation.unavailable("unknown");
                data.write(buffer,0,n);
            }
            if(sourceDnsRevision(expected)!=revision||!current.getAsBoolean())return GuestDnsPlan.Observation.unavailable("changed");
            return GuestDnsPlan.Observation.guest(owned.process.exitValue(),new String(data.toByteArray(),StandardCharsets.UTF_8));
        }catch(InterruptedException e){Thread.currentThread().interrupt();return GuestDnsPlan.Observation.unavailable("changed");}
        catch(Exception e){return GuestDnsPlan.Observation.unavailable("unknown");}
        finally{if(owned!=null){owned.stop();try{owned.process.getInputStream().close();}catch(IOException ignored){}}OwnedTempCleanup.PROBE_LOCK.unlock();}
    }
    // Manual diagnostic processes do not occupy or modify either service slot.
    NetworkCheck networkProbe(NetworkSnapshot expected,int stage){
        return networkProbe(expected,stage,0);
    }
    NetworkCheck localProxyProbe(NetworkSnapshot expected,int stage,int port){
        if(!LocalProxyProbe.stage(stage)||LocalProxyProbe.port(port)==0)return new NetworkCheck(stage,NetworkCheck.OTHER,0);
        return networkProbe(expected,stage,port);
    }
    private NetworkCheck networkProbe(NetworkSnapshot expected,int stage,int port){
        if(!OwnedTempCleanup.PROBE_LOCK.tryLock())return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,6);
        try{return networkProbeLocked(expected,stage,port);}finally{OwnedTempCleanup.PROBE_LOCK.unlock();}
    }
    private NetworkCheck networkProbeLocked(NetworkSnapshot expected,int stage,int port){
        File out=null;OwnedProcess owned=null;
        try{
            if(!guestInstalled(root))return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,2);
            if(!expected.same(NetworkSnapshot.read(ctx)))return new NetworkCheck(stage,NetworkCheck.CHANGED,0);
            if(!probeDnsMatches(expected))return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,4);
            List<String> args=new ArrayList<>();
            if(stage==3){
                if(!new File(root,"bin/busybox").isFile())return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,5);
                // Do not expose resolver/server addresses. BusyBox prints its resolver
                // first; count only answer records following a Name line.
                args.addAll(Arrays.asList("/bin/sh","-c","{ /bin/busybox nslookup "+NetworkDoctor.HOST+
                    " 2>/dev/null; printf '\\nHC_STATUS:%s\\n' \"$?\"; } | /bin/busybox awk '"+NetworkCheck.DNS_FILTER+"'"));
            }else{
                if(!NetworkCheck.guestHttps(stage)||!new File(root,"usr/bin/curl").isFile())return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,5);
                if(LocalProxyProbe.stage(stage))args.addAll(LocalProxyProbe.command(stage,port));
                else{
                    args.addAll(Arrays.asList("/usr/bin/curl","--disable","--head","--silent","--output","/dev/null","--write-out",NetworkCheck.CURL_FORMAT,"--connect-timeout","2","--max-time","4","--proto","=https"));
                    if(stage==5)args.add("--ipv4");else if(stage==6)args.add("--ipv6");
                    args.add(stage==NetworkCheck.GUEST_CONTROL?NetworkDoctor.CONTROL_URL:NetworkDoctor.URL);
                }
            }
            out=File.createTempFile("net-doctor-",".tmp",tmp);
            if(!probeDnsMatches(expected))return new NetworkCheck(stage,NetworkCheck.CHANGED,0);
            owned=new OwnedProcess(command(args.toArray(new String[0])),environment(),home,out);
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            while(!owned.process.waitFor(200,TimeUnit.MILLISECONDS)){
                if(stopping||!expected.same(NetworkSnapshot.read(ctx)))return new NetworkCheck(stage,NetworkCheck.CHANGED,0);
                if(System.nanoTime()>=deadline)return new NetworkCheck(stage,NetworkCheck.TIMEOUT,0);
            }
            if(!probeDnsMatches(expected))return new NetworkCheck(stage,NetworkCheck.CHANGED,0);
            String output=out.length()<=128?new String(Files.readAllBytes(out.toPath()),StandardCharsets.UTF_8).trim():"";
            return stage==3?NetworkCheck.guestDns(owned.process.exitValue(),output):NetworkCheck.curl(stage,owned.process.exitValue(),output);
        }catch(InterruptedException e){Thread.currentThread().interrupt();return new NetworkCheck(stage,NetworkCheck.UNAVAILABLE,6);}
        catch(Exception e){return new NetworkCheck(stage,NetworkCheck.OTHER,0);}
        finally{if(owned!=null)owned.stop();if(out!=null)out.delete();}
    }
    private void prepareGuest()throws Exception{
        synchronized(this){writeDns();}
        ActivityManager.MemoryInfo mem=new ActivityManager.MemoryInfo();ctx.getSystemService(ActivityManager.class).getMemoryInfo(mem);
        write(new File(proc,"meminfo"),"MemTotal: "+mem.totalMem/1024+" kB\nMemFree: "+mem.availMem/1024+" kB\nMemAvailable: "+mem.availMem/1024+" kB\nBuffers: 0 kB\nCached: 0 kB\nSwapTotal: 0 kB\nSwapFree: 0 kB\n");
        write(new File(proc,"loadavg"),"0.00 0.00 0.00 1/100 1\n");
        write(new File(proc,"stat"),"cpu 0 0 0 1 0 0 0 0\ncpu0 0 0 0 1 0 0 0 0\nintr 0\nctxt 0\nbtime 0\nprocesses 1\nprocs_running 1\nprocs_blocked 0\n");
        write(new File(proc,"uptime"),android.os.SystemClock.elapsedRealtime()/1000+".00 0.00\n");
        write(new File(proc,"version"),"Linux version 6.1.0-homecinema\n");
        write(new File(proc,"vmstat"),"nr_free_pages 0\npgpgin 0\npgpgout 0\npswpin 0\npswpout 0\n");
        try(InputStream in=ctx.getAssets().open("runtime/prowlarr-install.sh");OutputStream out=new FileOutputStream(new File(root,"root/prowlarr-install.sh"))){
            byte[] b=new byte[4096];int n;while((n=in.read(b))>0)out.write(b,0,n);
        }
    }
    private List<String> command(String... argv){
        List<String> cmd=new ArrayList<>(Arrays.asList(new File(libs,"libproot.so").getPath(),"-0","--link2symlink","--kill-on-exit","-r",root.getPath(),"-w","/root"));
        for(String bind:new String[]{"/dev","/proc","/sys"}){cmd.add("-b");cmd.add(bind);}
        for(String f:new String[]{"meminfo","loadavg","stat","uptime","version","vmstat"}){cmd.add("-b");cmd.add(new File(proc,f).getPath()+":/proc/"+f);}
        cmd.addAll(Arrays.asList("/usr/bin/env","-i","HOME=/root","USER=root","LANG=C.UTF-8","TMPDIR=/tmp","PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin","DOTNET_gcServer=0","DOTNET_GCHeapHardLimitPercent=0x19"));
        cmd.addAll(Arrays.asList(argv));return cmd;
    }
    private Map<String,String> environment(){
        Map<String,String> e=new HashMap<>();
        e.put("PROOT_LOADER",new File(libs,"libproot-loader.so").getPath());e.put("PROOT_LOADER_32",new File(libs,"libproot-loader32.so").getPath());e.put("PROOT_TMP_DIR",tmp.getPath());
        if(plainPtrace)e.put("PROOT_NO_SECCOMP","1");return e;
    }
    private OwnedProcess spawn(File out,String... argv)throws Exception{
        cancelled();requireGuestDns();
        OwnedProcess p=new OwnedProcess(command(argv),environment(),home,out);
        process=p;
        if(stopping||parserStopping||Thread.currentThread().isInterrupted()){p.stop();throw new InterruptedException();}
        return p;
    }
    private int execute(File output,int timeout,String... args)throws Exception{
        OwnedProcess p=spawn(output,args);
        try{
            if(!p.process.waitFor(timeout,TimeUnit.SECONDS))throw new IOException("Linux: время ожидания истекло");
            return p.process.exitValue();
        }finally{p.stop();process=null;}
    }
    private void stage(boolean online,String text){if(online)onlineProbeStatus=text;else status=text;}
    // Shared root preparation is serialized and interruptible; neither module
    // owns the other's process slot. apk operations are separately serialized.
    private void ensureGuest(boolean online)throws Exception{
        stage(online,"Ожидаем Linux-среду");
        NetworkSnapshot active=NetworkSnapshot.read(ctx);
        if(!active.dns.allowed())throw new IOException("DNS Linux: "+active.dns.label());
        gate.prepare(()->{
            cancelled();
            unpack(online);cancelled();prepareGuest();
            stage(online,"Проверка PRoot");
            if(!probe(online)){cancelled();plainPtrace=true;if(!probe(online))throw new IOException("Linux не запустился на этом Android");}
        });
        cancelled();requireGuestDns();guestPrepared=true;
    }
    private boolean probe(boolean online)throws InterruptedException{
        File out=new File(tmp,"probe");OwnedProcess owned=null;
        try{
            cancelled();
            owned=new OwnedProcess(command("/bin/sh","-c","/bin/true; /bin/true; date +%s"),environment(),home,out);
            if(online)onlineProbeProcess=owned;else process=owned;
            cancelled();
            if(!owned.process.waitFor(25,TimeUnit.SECONDS)||owned.process.exitValue()!=0||out.length()>32768)return false;
            String[] lines=new String(Files.readAllBytes(out.toPath()),StandardCharsets.UTF_8).trim().split("\\R");
            long epoch=Long.parseLong(lines[lines.length-1]);
            return Math.abs(epoch-System.currentTimeMillis()/1000)<86400;
        }catch(InterruptedException e){throw e;}
        catch(Exception e){return false;}
        finally{if(owned!=null)owned.stop();if(online)onlineProbeProcess=null;else process=null;out.delete();}
    }
    private void configuration()throws Exception{
        String key=key();if(key.isEmpty()){key=Identity.token().substring(0,32);if(!prefs.edit().putString("managedParserKey",key).commit())throw new IOException("Не удалось сохранить ключ");}
        File config=new File(root,"var/lib/prowlarr/config.xml");
        if(!config.isFile()){
            String xml="<Config><BindAddress>127.0.0.1</BindAddress><Port>"+PORT+"</Port><EnableSsl>False</EnableSsl><UrlBase></UrlBase><ApiKey>"+key+"</ApiKey><AuthenticationMethod>Forms</AuthenticationMethod><AuthenticationRequired>Enabled</AuthenticationRequired><LaunchBrowser>False</LaunchBrowser><UpdateMechanism>External</UpdateMechanism><AnalyticsEnabled>False</AnalyticsEnabled><LogLevel>error</LogLevel></Config>";
            File part=new File(config.getPath()+".new");write(part,xml);
            if(!part.renameTo(config))throw new IOException("Не удалось сохранить конфигурацию");
        }
    }
    private boolean healthy(){
        try{
            HttpURLConnection con=(HttpURLConnection)new URL(BASE+"/api/v1/system/status").openConnection(java.net.Proxy.NO_PROXY);
            con.setConnectTimeout(1500);con.setReadTimeout(2000);con.setInstanceFollowRedirects(false);con.setRequestProperty("X-Api-Key",key());
            try{return con.getResponseCode()==200&&"Prowlarr".equalsIgnoreCase(new JSONObject(ReadBudget.text(con.getInputStream(),65536,ReadBudget.deadline(2000))).optString("appName"));}
            finally{con.disconnect();}
        }catch(Exception e){return false;}
    }
    private JSONObject hostSettings(String method,JSONObject body)throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL(BASE+"/api/v1/config/host/1").openConnection(java.net.Proxy.NO_PROXY);
        c.setRequestMethod(method);c.setConnectTimeout(3000);c.setReadTimeout(5000);
        c.setInstanceFollowRedirects(false);c.setRequestProperty("X-Api-Key",key());
        try{
            if(body!=null){c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");
                try(OutputStream o=c.getOutputStream()){o.write(body.toString().getBytes(StandardCharsets.UTF_8));}}
            if(c.getResponseCode()<200||c.getResponseCode()>=300)throw new IOException("Host config");
            return new JSONObject(ReadBudget.text(c.getInputStream(),262144,ReadBudget.deadline(5000)));
        }finally{c.disconnect();}
    }
    private void initialLogin(){
        if(prefs.getBoolean("managedParserLoginReady",false))return;
        try{
            JSONObject host=hostSettings("GET",null);
            if(host.optInt("id")!=1||!host.optString("username").isEmpty()||
                !"forms".equalsIgnoreCase(host.optString("authenticationMethod"))||
                !"enabled".equalsIgnoreCase(host.optString("authenticationRequired")))return;
            String password=prefs.getString("managedParserPassword","");
            if(password.isEmpty()){password=Identity.token().substring(0,32);
                if(!prefs.edit().putString("managedParserPassword",password).commit())return;}
            host.put("username","homecinema").put("password",password).put("passwordConfirmation",password);
            hostSettings("PUT",host);
            prefs.edit().putBoolean("managedParserLoginReady",true).apply();
        }catch(Exception ignored){/* do not print settings or credentials */}
    }
    // One automatic migration/initialization after Prowlarr becomes ready.
    // No retry on every start, no permanent extra worker, no stored credentials.
    private void initialSources(){
        if(prefs.getBoolean("managedStarterAttemptedV2",false)||stopping||parserStopping)return;
        if(!prefs.edit().putBoolean("managedStarterAttemptedV2",true)
                .putString("managedStarterStatus","Подключаем основные источники…").commit())return;
        try{
            String status=new SourceSetup(BASE,key()).starter(()->stopping||parserStopping);
            prefs.edit().putString("managedStarterStatus",status).apply();
        }catch(Exception e){prefs.edit().putString("managedStarterStatus",
            "Настройка основных источников не завершена. Можно повторить вручную.").apply();}
        lastIndexerCheck=0;checkIndexers();
    }
    private void run(boolean recovery){
        try{
            if(recovery&&(!guestPrepared||!guestInstalled(ctx)))throw new IOException("Linux не запустился");
            ensureGuest(false);cancelled();
            File marker=new File(root,"opt/Prowlarr/.homecinema-build");
            boolean current=marker.isFile()&&APP_SHA.equals(new String(Files.readAllBytes(marker.toPath()),StandardCharsets.UTF_8).trim());
            if(!current){
                if(recovery)throw new IOException("Установка Prowlarr не завершена");
                if(home.getUsableSpace()<768L*1024*1024)throw new IOException("Освободите не менее 768 МБ для Prowlarr");
                status="Ожидаем установку системных пакетов";
                gate.lockPackages();
                try{
                    cancelled();
                    status="Загрузка и установка Prowlarr (до 15–25 мин)";
                    int result=execute(new File("/dev/null"),1500,"/bin/sh","/root/prowlarr-install.sh");
                    if(result!=0)throw new IOException(InstallResult.message(result));
                }finally{gate.unlockPackages();}
            }
            configuration();
            {
                cancelled();ready=false;
                try(ServerSocket test=new ServerSocket(PORT,1,InetAddress.getByName("127.0.0.1"))){}
                catch(IOException e){throw new IOException("Порт "+PORT+" занят. Остановите конфликтующий сервис");}
                status="Запуск Prowlarr";
                OwnedProcess p=spawn(new File("/dev/null"),"/opt/Prowlarr/Prowlarr","-nobrowser","-data=/var/lib/prowlarr");
                parserRecoverable=true;
                try{
                    int polls=0,misses=0;
                    while(p.alive()&&!stopping&&!parserStopping){
                        boolean ok=healthy();
                        if(ok){boolean first=!ready;if(first){initialLogin();lastIndexerCheck=0;}ready=true;misses=0;polls=0;status="API отвечает · "+VERSION;checkIndexers();if(first)initialSources();}
                        else if(!ready){if(++polls>=60)break;}
                        else if(++misses>=3){ready=false;status="API временно не отвечает";}
                        Thread.sleep(ready?15000:2000);
                    }
                }finally{p.stop();process=null;ready=false;}
                cancelled();
            }
            status="Ошибка запуска · процесс завершился";
        }catch(InterruptedException e){status="Выключен";}
        catch(Exception e){status=stopping||parserStopping?"Выключен":e instanceof IOException&&e.getMessage()!=null?e.getMessage():"Не удалось запустить Linux/Prowlarr"; }
        finally{ready=false;OwnedProcess p=process;process=null;if(p!=null)p.stop();if(stopping||parserStopping)status="Выключен";}
    }
}
