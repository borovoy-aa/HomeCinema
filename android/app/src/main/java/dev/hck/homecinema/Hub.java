package dev.hck.homecinema;
import android.app.*;
import android.content.*;
import android.os.*;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import fi.iki.elonen.NanoHTTPD;
import org.json.*;
import java.io.*;
import java.util.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.*;
import java.util.concurrent.*;
import static fi.iki.elonen.NanoHTTPD.Response.Status.*;

public class Hub extends Service {
    static final int PORT = 18761;
    static final ProfileReadCache profileReads=new ProfileReadCache();
    // Lifecycle callbacks are short; every slow gateway/process transition is
    // serialized on one worker, also across Service stop/start.
    private static final ServiceWork MONITOR=new ServiceWork();
    private static volatile Hub current;
    private static volatile ManagedRuntime retiring;
    private static final java.util.concurrent.atomic.AtomicInteger pendingRetirements=new java.util.concurrent.atomic.AtomicInteger();
    private volatile String status="Запуск сервера", ip="", pin="", torrStatus="Выключен";
    private volatile boolean ready, torrHealthy, active, destroyed, runtimeStarted;
    private volatile OwnedProcess torrent;
    private ManagedRuntime runtime;
    private PanelManager panel;
    private DefaultNetworkWatch defaultNetworkWatch;
    private final PanelHistory panelHistory=new PanelHistory();
    private final HealthGuard healthGuard=new HealthGuard();
    private final TvToolboxCache toolboxCache=new TvToolboxCache();
    private int healthTrace=-1;
    private final java.util.concurrent.atomic.AtomicBoolean panelCommandQueued=new java.util.concurrent.atomic.AtomicBoolean();
    private ScheduledFuture<?> periodic;
    private final java.util.concurrent.atomic.AtomicBoolean applyQueued=new java.util.concurrent.atomic.AtomicBoolean();
    private final RetryBudget torrentBudget=new RetryBudget(), networkBudget=new RetryBudget(),
        parserBudget=new RetryBudget(),onlineBudget=new RetryBudget();
    private long startedAt,lastNetworkProbe;
    private int misses;
    private volatile boolean parserRequested;
    private volatile boolean parserPending;
    private boolean dnsRefreshPending;
    private volatile String torrentIp="", observedIp="";
    private volatile String observedNetwork="";
    private SSLContext tls;
    private volatile NsdManager.RegistrationListener advertisement;
    private static final ArrayDeque<String> journal=new ArrayDeque<>();
    static synchronized void event(String message){
        if(journal.size()>=30)journal.removeFirst();
        journal.addLast(message);PhoneTrace.event(message);
    }
    static synchronized String events(){return String.join("\n", journal);}
    static String discoveryName(String fingerprint){return "hc-"+fingerprint.substring(0,16);}

    // External callers only see the current owner, never a retiring instance.
    static final class Snapshot {
        final String status, ip, pin, torrStatus;
        final boolean active, ready;
        final long gatewayGeneration;
        Snapshot(Hub hub){
            if(hub==null||hub.destroyed){
                ManagedRuntime old=retiring;
                status=pendingRetirements.get()>0||old!=null&&(old.busy()||old.onlineProbeBusy())?"Останавливается":"Выключен";
                ip="";pin="";torrStatus=status;active=false;ready=false;gatewayGeneration=0;
            }else{
                status=hub.status;ip=hub.ip;pin=hub.pin;torrStatus=hub.torrStatus;
                active=hub.active;ready=active&&hub.ready;
                Presence session=hub.session;gatewayGeneration=session==null?0:session.generation;
            }
        }
    }
    static Snapshot snapshot(){return new Snapshot(current);}
    private static ManagedRuntime currentRuntime(Hub h){return h!=null&&h.active&&!h.destroyed&&h.runtimeStarted?h.runtime:null;}
    private static ManagedRuntime currentRuntime(){return currentRuntime(current);}
    static Map<String,Object> parserProgress(){ManagedRuntime r=currentRuntime();return r==null?Collections.emptyMap():r.parserProgress();}
    static String parserStatus(){ManagedRuntime r=currentRuntime();return r==null?"Выключен":r.status();}
    static String guestDnsWarning(){ManagedRuntime r=currentRuntime();return r==null?"":r.dnsWarning();}
    static Map<String,Object> networkDoctor(Context c){return NetworkDoctor.run(c,currentRuntime());}
    static Map<String,Object> sourceDns(Context c,String verifiedHost,java.util.function.BooleanSupplier valid){
        ManagedRuntime runtime=currentRuntime();
        return NetworkDoctor.sourceDns(c,runtime,verifiedHost,()->runtime!=null&&runtime==currentRuntime()&&valid.getAsBoolean());
    }
    static Map<String,Object> localProxyDoctor(Context c,int port){return NetworkDoctor.proxy(c,currentRuntime(),port);}
    private static boolean live(Hub h){return h!=null&&h.active&&!h.destroyed;}
    private static boolean waitingNetwork(Hub h){return live(h)&&"Ожидаем домашнюю сеть".equals(h.status);}
    private boolean torrentWanted(){return prefs(this).getBoolean("wantedTorrent",true);}
    static boolean torrentWanted(Context c){return prefs(c).getBoolean("wantedTorrent",true);}
    static boolean setTorrentWanted(Context c,boolean wanted){
        if(!prefs(c).edit().putBoolean("wantedTorrent",wanted).commit())return false;
        Hub h=current;
        if(live(h))MONITOR.execute(()->{
            if(!live(h)||current!=h)return;
            if(!h.torrentWanted()){h.stopTorrent();h.torrentBudget.reset();h.torrStatus="Выключен владельцем";}
            else if(wanted){h.torrentBudget.reset();h.misses=0;h.monitoredTick();}
        });
        return true;
    }
    private static Map<String,Object> torrentReadiness(Hub h){
        boolean active=live(h);
        if(active&&!h.torrentWanted())return RuntimeReadiness.row("disabled","Передача торрентов выключена владельцем.");
        return RuntimeReadiness.torrent(active,active&&h.runtimeStarted,waitingNetwork(h),
            active&&h.isTorrReady(),active&&h.isRunning(),active&&h.healthDefers(),active?h.torrStatus:"Выключен");
    }
    /** Snapshot only existing local service state; no probes/downloads/start side effects. */
    static Map<String,Object> networkReadiness(Context c){
        Hub h=current;boolean active=live(h),initialized=active&&h.runtimeStarted;
        ManagedRuntime r=initialized?h.runtime:null;
        boolean parserReady=r!=null&&r.ready();
        boolean busy=r!=null&&r.busy(),onlineBusy=r!=null&&r.onlineProbeBusy();
        ParserSearch.Sources sources=parserReady?r.indexers():new ParserSearch.Sources(-1,-1);
        Map<String,Object> data=new LinkedHashMap<>();
        data.put("hub",RuntimeReadiness.hub(prefs(c).getBoolean("wanted",false),active,initialized,
            active&&h.ready,active?h.status:"Выключен"));
        boolean guestPrepared=r!=null&&r.guestPrepared();
        data.put("guest",RuntimeReadiness.guest(ManagedRuntime.guestInstalled(c),guestPrepared,
            !guestPrepared&&(busy||onlineBusy)));
        data.put("parser",RuntimeReadiness.parser(active,initialized,active&&h.parserRequested,waitingNetwork(h),
            parserReady,busy,active&&h.parserPending,active&&h.healthDefers(),r==null?"Выключен":r.diagnostic()));
        data.put("torrent",torrentReadiness(h));
        if(r!=null)data.put("parserProgress",r.parserProgress());
        data.put("online",RuntimeReadiness.online(active,initialized,prefs(c).getBoolean("wantedOnline",false),
            waitingNetwork(h),r!=null&&r.onlineReady(),onlineBusy,active&&h.healthDefers(),r==null?"Выключен":r.onlineProbeStatus()));
        int[] tv=tvCounts(prefs(c));
        data.put("tv",RuntimeReadiness.tv(tv[0],tv[1]));
        // Only volatile reports from the currently authenticated gateway session.
        // Never aggregate a successful port/profile ACK as playback.
        List<Map<String,Object>> videoChecks=new ArrayList<>();
        for(Map.Entry<String,?> e:prefs(c).getAll().entrySet())if(e.getKey().startsWith("key.")&&e.getValue() instanceof String){
            Map<String,Object> sample=playbackResult(e.getKey().substring(4),(String)e.getValue());
            if(sample!=null)videoChecks.add(sample);
        }
        data.put("playbackChecks",videoChecks);
        if(initialized){
            data.put("recovery",recoveryInfo());
        }
        data.put("sourcesEnabled",sources.enabled);data.put("sourcesTotal",sources.total);data.put("sourcesPaused",sources.paused);
        return data;
    }
    static Map<String,Object> recoveryInfo(){
        Hub h=current;if(!live(h))return Collections.emptyMap();
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("hub",h.recoveryState(h.networkBudget));result.put("torrent",h.recoveryState(h.torrentBudget));
        result.put("parser",h.recoveryState(h.parserBudget));result.put("online",h.recoveryState(h.onlineBudget));
        return result;
    }
    private Map<String,Object> recoveryState(RetryBudget budget){
        Map<String,Object> state=new LinkedHashMap<>();state.put("attempts",budget.attempts());
        state.put("exhausted",budget.exhausted());state.put("waitMs",budget.waitMillis(SystemClock.elapsedRealtime()));return state;
    }
    static Map<String,Object> p2pMeasure(Context c,int label){
        Hub h=current;
        String reason=RuntimeReadiness.torrentReason(torrentReadiness(h));
        if(!reason.isEmpty())return traceP2p(label,P2pMeasure.unavailable(label,reason));
        OwnedProcess owned=h.torrent;String address=h.torrentIp;
        NetworkSnapshot network=NetworkSnapshot.read(c);
        if(network.network==null)return traceP2p(label,P2pMeasure.unavailable(label,"wait_network"));
        java.util.function.BooleanSupplier unchanged=()->current==h&&h.active&&!h.destroyed&&h.isTorrReady()&&
            owned!=null&&owned==h.torrent&&owned.alive()&&address.equals(h.torrentIp)&&
            network.same(NetworkSnapshot.read(c));
        Map<String,Object> report=P2pMeasure.run(label,()->{
            if(!unchanged.getAsBoolean())throw new IOException();
            return P2pMeasure.fetch(new URL("http",address,18090,"/torrents"),prefs(h).getString("tsPass",""));
        },unchanged);
        return traceP2p(label,report);
    }
    private static Map<String,Object> traceP2p(int label,Map<String,Object> report){
        int status=((Number)report.get("status")).intValue();
        long elapsed=report.get("elapsedMs") instanceof Number?((Number)report.get("elapsedMs")).longValue():0;
        PhoneTrace.log("phone.p2p_test",label,status,elapsed);
        PhoneTrace.log("phone.p2p_reason",label,P2pMeasure.reasonCode(report),0);
        if(status==P2pMeasure.COMPLETE){
            long bytes=((Number)report.get("bytes")).longValue();
            int peers=((Number)report.get("peers")).intValue();
            // Bounded numeric projection only; no identifiers or user labels.
            PhoneTrace.log("phone.p2p_transfer",Math.min(bytes/1024,1073741824L),elapsed,peers);
        }
        return report;
    }
    static String parserDiagnostic(){ManagedRuntime r=currentRuntime();return r==null?"Выключен":r.diagnostic();}
    static boolean parserReady(){ManagedRuntime r=currentRuntime();return r!=null&&r.ready();}
    static boolean parserBusy(){ManagedRuntime r=currentRuntime();return r!=null&&r.busy();}
    static volatile String lastSearch="";
    static ParserSearch.Sources indexers(){ManagedRuntime r=currentRuntime();return r==null?new ParserSearch.Sources(-1,-1):r.indexers();}
    static void refreshIndexers(){ManagedRuntime r=currentRuntime();if(r!=null)r.refreshIndexers();}
    static String parserLogin(){ManagedRuntime r=currentRuntime();return r==null?"":r.loginPassword();}
    static boolean retryModule(String module){
        Hub h=current;ManagedRuntime runtime=currentRuntime(h);
        if(runtime==null||h.healthDefers()||h.observedIp.isEmpty())return false;
        if(!"parser".equals(module)&&!"torrent".equals(module))return false;
        if("parser".equals(module)&&(!h.parserRequested||runtime.ready()||runtime.busy()))return false;
        if("torrent".equals(module)&&(!h.torrentWanted()||h.isTorrReady()||h.isRunning()))return false;
        MONITOR.execute(()->{
            if(!live(h)||current!=h||h.healthDefers()||h.observedIp.isEmpty())return;
            if("parser".equals(module)&&h.parserRequested&&!runtime.ready()&&!runtime.busy()){
                h.parserBudget.reset();h.parserPending=true;h.monitoredTick();
            }else if("torrent".equals(module)&&h.torrentWanted()&&!h.isTorrReady()&&!h.isRunning()){
                h.torrentBudget.reset();h.misses=0;h.monitoredTick();
            }
        });
        return true;
    }
    static void stopOnlineProbe(){Hub h=current;ManagedRuntime r=currentRuntime(h);if(r!=null){r.disableOnline();h.onlineBudget.reset();}}
    static boolean startOnlineProbe(){Hub h=current;ManagedRuntime r=currentRuntime(h);if(r==null||h.healthDefers()||!r.startOnlineProbe())return false;h.onlineBudget.markStarted();return true;}
    private boolean healthDefers(){return healthGuard.defers(SystemClock.elapsedRealtime(),prefs(this).getBoolean("healthGuard",false));}
    static boolean healthDeferred(){Hub h=current;return h!=null&&h.active&&!h.destroyed&&h.healthDefers();}
    static Map<String,Object> healthInfo(Context c){
        Hub h=current;boolean enabled=prefs(c).getBoolean("healthGuard",false);
        return h==null||!h.active||h.destroyed?new HealthGuard().info(SystemClock.elapsedRealtime(),enabled):h.healthGuard.info(SystemClock.elapsedRealtime(),enabled);
    }
    static String onlineProbeStatus(){ManagedRuntime r=currentRuntime();return r==null?"Не проверено":r.onlineProbeStatus();}
    static boolean onlineReady(){ManagedRuntime r=currentRuntime();return r!=null&&r.onlineReady();}
    static boolean onlineProbeBusy(){ManagedRuntime r=currentRuntime();return r!=null&&r.onlineProbeBusy();}
    static boolean torrReady(){Hub h=current;return h!=null&&h.active&&!h.destroyed&&h.isTorrReady();}
    private boolean isTorrReady(){return torrentWanted()&&isRunning()&&torrHealthy;}
    static OwnedProcess[] moduleProcesses(){
        Hub h=current;ManagedRuntime r=currentRuntime(h);
        return new OwnedProcess[]{h==null||h.destroyed?null:h.torrent,r==null?null:r.parserProcess(),r==null?null:r.onlineProcess()};
    }
    private volatile NanoHTTPD http;
    private volatile Presence session;
    private volatile String notificationText="";
    private int traceState=-1,traceParser=-1,traceOnline=-1,traceBackend=-1;
    private volatile long lastTraceMetrics;
    private volatile String lastMetricSummary="";
    private volatile Map<String,Object> latestMetrics=Collections.emptyMap();
    private final DeviceMetrics traceMetrics=new DeviceMetrics();
    private static long traceNumber(Map<String,Object> m,String key){Object v=m.get(key);return v instanceof Number?Math.round(((Number)v).doubleValue()):-1;}
    private void traceHealth(){
        int mask=(active?1:0)|(ready?2:0)|(torrReady()?4:0)|(parserReady()?8:0)|(onlineReady()?16:0);
        int parser=PhoneTrace.parser(parserStatus()),online=PhoneTrace.online(onlineProbeStatus());
        if(mask!=traceState){traceState=mask;PhoneTrace.log("phone.network",mask,0,0);}
        if(parser!=traceParser){traceParser=parser;PhoneTrace.log("phone.parser",parser,0,0);}
        if(online!=traceOnline){traceOnline=online;PhoneTrace.log("phone.online",online,0,0);}
        long now=android.os.SystemClock.elapsedRealtime();
        if(active&&(lastTraceMetrics==0||now-lastTraceMetrics>=48000)){
            // Reuse the existing HomeDroid-inspired lightweight sample, only while
            // the foreground service runs, and no faster than every 48 seconds.
            lastTraceMetrics=now;
            try{
                Map<String,Object> m=traceMetrics.sample(this);
                lastMetricSummary=StatusMetrics.describe(m);latestMetrics=Collections.unmodifiableMap(new HashMap<>(m));
                HealthPolicy.Assessment assessment=healthGuard.update(now,m,prefs(this).getBoolean("nativeMetrics",true));
                int signature=assessment.warning|(assessment.critical<<8)|(assessment.known<<16);
                if(signature!=healthTrace){healthTrace=signature;PhoneTrace.log("phone.health_guard",assessment.warning,assessment.critical,assessment.known);}
                if(PanelManager.enabled(this))panelHistory.add(now,m);else panelHistory.clear();
                int backend="rust".equals(m.get("metricsBackend"))?1:"java".equals(m.get("metricsBackend"))?0:-1;
                if(backend!=traceBackend){traceBackend=backend;PhoneTrace.log("phone.metrics_backend",backend,0,0);}
                PhoneTrace.log("phone.metrics",traceNumber(m,"ramFreeMb"),traceNumber(m,"appCpu"),traceNumber(m,"batteryTemp"));
                PhoneTrace.log("phone.metrics_io",traceNumber(m,"diskFreeMb"),traceNumber(m,"rxMbps"),traceNumber(m,"txMbps"));
                PhoneTrace.log("phone.metrics_memory",traceNumber(m,"appRssMb"),traceNumber(m,"appProcessCount"),m.get("lowMemory") instanceof Boolean?Boolean.TRUE.equals(m.get("lowMemory"))?1:0:-1);
                PhoneTrace.moduleMetrics(m);
            }catch(Exception ignored){lastMetricSummary="";latestMetrics=Collections.emptyMap();}
        }
    }
    static long seenAge(String id,String key){Hub h=current;Presence p=h==null?null:h.session;return h!=null&&h.active&&!h.destroyed&&h.ready&&p!=null?p.age(id,key):-1;}
    static Map<String,Object> linkEvidence(Context c,String id,long since){
        Hub h=current;Presence session=h==null?null:h.session;
        if(h==null||!h.active||h.destroyed||!h.ready||session==null)return Collections.emptyMap();
        SharedPreferences p=prefs(c);
        try{
            int rev=profileReads.header(p.getString("config","{}")).revision;
            String key=p.getString("key."+id,"");
            if(!key.matches("[0-9a-f]{64}"))return Collections.emptyMap();
            Map<String,Object> evidence=session.linkEvidence(id,key,rev,since);
            return h==current&&h.ready&&h.session==session?evidence:Collections.emptyMap();
        }catch(Exception ignored){return Collections.emptyMap();}
    }
    static Presence.TvEvidence viewingTvEvidence(String id,String key,int revision){
        Hub h=current;Presence session=h==null?null:h.session;
        if(h==null||!h.active||h.destroyed||!h.ready||session==null)return null;
        Presence.TvEvidence evidence=session.panelEvidence(id,key,revision,true,Presence.now());
        return h==current&&h.ready&&h.session==session?evidence:null;
    }
    static String seenPeer(String id,String key){Hub h=current;Presence p=h==null?null:h.session;return h!=null&&h.active&&!h.destroyed&&h.ready&&p!=null?p.peer(id,key):"";}
    static Map<String,Object> lanResult(String id,String key){
        Hub h=current;Presence p=h==null?null:h.session;
        return h!=null&&h.active&&!h.destroyed&&h.ready&&p!=null?p.lanResult(id,key):null;
    }
    static Map<String,Object> playbackResult(String id,String key){
        Hub h=current;Presence session=h==null?null:h.session;
        if(h==null||!h.active||h.destroyed||!h.ready||session==null)return null;
        PlaybackEvidence currentAttempt=session.playbackAttempt(id);
        if(currentAttempt==null||!currentAttempt.visible(key,Presence.now()))return null;
        try{
            int revision=profileReads.header(prefs(h).getString("config","{}")).revision;
            int epoch=NetworkDoctor.stamp(h.getApplicationContext());
            Map<String,Object> sample=session.playbackResult(id,key,revision,epoch);
            return h==current&&h.ready&&h.session==session?sample:null;
        }catch(Exception unavailable){return null;}
    }
    static Map<String,Object> contentResult(String id,String key){
        Hub h=current;Presence session=h==null?null:h.session;
        if(h==null||!h.active||h.destroyed||!h.ready||session==null)return null;
        ContentPlaybackEvidence attempt=session.contentAttempt(id);
        if(attempt==null||!attempt.visible(key,Presence.now()))return null;
        try{
            int revision=profileReads.header(prefs(h).getString("config","{}")).revision;
            int epoch=NetworkDoctor.stamp(h.getApplicationContext());
            Map<String,Object> sample=session.contentResult(id,key,revision,epoch);
            return h==current&&h.ready&&h.session==session?sample:null;
        }catch(Exception unavailable){return null;}
    }
    static void forgetSeen(String id){
        Hub h=current;Presence p=h==null?null:h.session;if(p!=null)p.forget(id);if(h!=null)h.toolboxCache.remove(id);
        API gateway=fileGateway();
        if(gateway!=null){gateway.playbackStreams.invalidate(id);synchronized(gateway.playback){gateway.playback.invalidate(id,Presence.now());}}
    }
    static void forgetPersonalPlayback(){
        API gateway=fileGateway();if(gateway==null)return;
        synchronized(gateway.playback){gateway.playback.invalidateAll(Presence.now());}
        gateway.playbackStreams.abortAll();
    }
    static final class ToolboxTarget {
        final String host,key;final int port;
        ToolboxTarget(String host,int port,String key){this.host=host;this.port=port;this.key=key;}
        boolean same(ToolboxTarget other){return other!=null&&host.equals(other.host)&&port==other.port&&key.equals(other.key);}
    }
    // Only existing saved TVs, never an arbitrary host from a remote command.
    // Recent authenticated presence contradicting the saved address must be resolved first.
    static ToolboxTarget toolboxTarget(Context c,String id){
        if(id==null||!id.matches("[0-9a-f]{32}"))return null;
        SharedPreferences p=prefs(c);String key=p.getString("key."+id,"");
        if(!key.matches("[0-9a-f]{64}"))return null;
        try{
            String raw=p.getString("tvs","[]");if(raw.length()>65536)return null;
            JSONArray rows=new JSONArray(raw);
            for(int i=0;i<Math.min(rows.length(),16);i++){
                JSONObject row=rows.optJSONObject(i);if(row==null||!id.equals(row.optString("id")))continue;
                String host=row.optString("host");int port=row.optInt("port",-1);
                if(!host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")||!InetAddress.getByName(host).isSiteLocalAddress()||port<1||port>65535)return null;
                long age=seenAge(id,key);String peer=seenPeer(id,key);
                if(age>=0&&age<=Presence.TTL_MS&&!host.equals(peer))return null;
                return new ToolboxTarget(host,port,key);
            }
        }catch(Exception ignored){}
        return null;
    }
    static void closeToolkitWatch(){
        Hub h=current;Presence session=h==null?null:h.session;
        if(session!=null)session.closeToolkit();
    }
    // Read existing authenticated observations and register interest in the
    // next ordinary /profile. No request is sent to the TV or to any source.
    static Map<String,Object> toolkitSnapshot(Context c,String id,String host,int port,String phoneVersion){
        Hub h=current;Presence session=h==null?null:h.session;
        if(!live(h)||!h.ready||session==null)return Collections.emptyMap();
        try{
            ToolboxTarget target=toolboxTarget(c,id);
            int epoch=NetworkDoctor.stamp(c);
            if(target==null||!target.host.equals(host)||target.port!=port||phoneVersion.isEmpty()||!NetworkDoctor.toolkitLan(epoch,h.observedNetwork)){
                session.closeToolkit();return Collections.emptyMap();
            }
            SharedPreferences p=prefs(c);
            String config=p.getString("config","{}");
            int rev=profileReads.header(config).revision;
            if(rev<=0){session.closeToolkit();return Collections.emptyMap();}
            long now=Presence.now();
            Presence.ToolkitWatch watch=session.watchToolkit(id,target.key,target.host,target.port,rev,epoch,phoneVersion,now);
            if(current!=h||!h.ready||h.destroyed||session!=h.session||epoch!=NetworkDoctor.stamp(c)||
                !NetworkDoctor.toolkitLan(epoch,h.observedNetwork)||!target.same(toolboxTarget(c,id))||
                !config.equals(p.getString("config","{}"))){session.closeToolkit();return Collections.emptyMap();}
            Map<String,Object> out=session.readToolkit(watch,Presence.now());
            if(out==null)return Collections.emptyMap();
            out.put("id",id);out.put("generation",session.generation);
            out.put("epoch",epoch);out.put("revision",rev);out.put("phoneVersion",phoneVersion);
            return out;
        }catch(Exception unavailable){session.closeToolkit();return Collections.emptyMap();}
    }
    static void cacheToolbox(String id,String key,Map<String,Object> data){
        Hub h=current;if(h!=null&&h.active&&!h.destroyed&&key.equals(prefs(h).getString("key."+id,"")))
            h.toolboxCache.put(id,key,data,SystemClock.elapsedRealtime());
    }
    static int[] tvCounts(SharedPreferences prefs){
        int linked=0,fresh=0;
        for(Map.Entry<String,?> entry:prefs.getAll().entrySet()){
            if(!entry.getKey().startsWith("key.")||!(entry.getValue() instanceof String))continue;
            linked++;
            long age=seenAge(entry.getKey().substring(4),(String)entry.getValue());
            if(age>=0&&age<=Presence.TTL_MS)fresh++;
        }
        return new int[]{fresh,linked};
    }
    private String publicMetricSummary(){
        if(!"true".equals(prefs(this).getString("lockMetrics","false")))return "";
        long age=android.os.SystemClock.elapsedRealtime()-lastTraceMetrics;
        return lastMetricSummary.isEmpty()||age>=96000?"Ожидаем замер":lastMetricSummary;
    }
    /** Standard system layout, no custom views/extra polling. The existing ID and
     * low-priority channel remain stable. Only the approved public metrics are
     * exposed on a locked device; service/search/TV details remain private. */
    private Notification notification(ServerNotice notice,String publicSummary){
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class).putExtra("node01.noticeRoute",notice.route),
            PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.InboxStyle expanded=new Notification.InboxStyle().setBigContentTitle(notice.title);
        for(String row:notice.rows)expanded.addLine(row);
        if(!notice.footer.isEmpty())expanded.setSummaryText(notice.footer);
        Notification.Builder builder=new Notification.Builder(this,"sync").setSmallIcon(R.drawable.hc_status)
            .setContentTitle(notice.title).setContentText(notice.collapsed).setStyle(expanded)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE).setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(new Notification.Action.Builder(R.drawable.hc_status,"Открыть NODE01",open).build());
        // Public version is always explicitly redacted, even with no opt-in metrics.
        Notification.Builder safe=new Notification.Builder(this,"sync").setSmallIcon(R.drawable.hc_status)
            .setContentTitle(publicSummary.isEmpty()?"NODE01 · Фоновая работа":"NODE01 · Нагрузка")
            .setContentText(publicSummary.isEmpty()?"Откройте приложение для подробностей":publicSummary)
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC);
        if(!publicSummary.isEmpty())safe.setStyle(new Notification.BigTextStyle().bigText(publicSummary));
        builder.setPublicVersion(safe.build());
        return builder.build();
    }
    private void updateNotification(){
        if(!active||destroyed||current!=this)return;
        SharedPreferences p=prefs(this);
        int[] tv=tvCounts(p);
        boolean network=!observedIp.isEmpty(),guard=healthDefers(),parserReadyNow=parserReady();
        int enabledSources=parserReadyNow?indexers().enabled:-1;
        boolean panelWanted=PanelManager.enabled(this),panelReadyNow=panel!=null&&panel.ready();
        String panelStatus=panelWanted&&!panelReadyNow&&panel!=null?String.valueOf(panel.info().get("panelStatus")):"";
        ServerNotice notice=ServerNotice.project(ServerNotice.gateway(ready,status),
            torrentWanted()?ServerNotice.torrent(network,torrReady(),isRunning(),guard,torrStatus):ServerNotice.State.OFF,
            ServerNotice.parser(parserRequested,network,parserReadyNow,enabledSources,parserBusy(),parserPending,guard,parserDiagnostic()),enabledSources,
            ServerNotice.online(p.getBoolean("wantedOnline",false),network,onlineReady(),onlineProbeBusy(),guard,onlineProbeStatus()),
            ServerNotice.panel(panelWanted,network,panelReadyNow,panelStatus),tv[0],tv[1],guard);
        try{
            Map<String,JSONObject> choices=new LinkedHashMap<>();
            String raw=p.getString("tvs","[]");
            if(raw.length()<=65536){
                JSONArray rows=new JSONArray(raw);
                for(int i=0;i<Math.min(rows.length(),16);i++){
                    JSONObject row=rows.optJSONObject(i);
                    if(row!=null&&row.optString("id").matches("[0-9a-f]{32}"))choices.putIfAbsent(row.optString("id"),row);
                }
            }
            String preferred="";
            try{preferred=new JSONObject(p.getString("deviceScope","{}")).optString("id");}catch(Exception ignored){}
            String selected=PanelStatus.selectedId(choices.keySet(),preferred);
            JSONObject device=choices.get(selected);
            if(device!=null){
                String key=p.getString("key."+selected,"");long age=seenAge(selected,key);
                String last=age>Presence.TTL_MS?new java.text.SimpleDateFormat("HH:mm",Locale.getDefault()).format(new java.util.Date(System.currentTimeMillis()-age)):"";
                ParserSearch.Sources sourceInfo=parserReadyNow?indexers():new ParserSearch.Sources(-1,-1);
                notice=notice.withSelected(device.optString("name","Телевизор"),age,last,
                    enabledSources>0&&sourceInfo.paused==enabledSources);
            }
        }catch(Exception ignored){}
        String summary=publicMetricSummary(),sig=notice.signature(summary);
        if(!sig.equals(notificationText)){
            notificationText=sig;
            getSystemService(NotificationManager.class).notify(29,notification(notice,summary));
        }
    }

    static Map<String,Object> panelInfo(Context c){
        Hub h=current;
        if(h!=null&&h.panel!=null)return h.panel.info();
        Map<String,Object> out=new HashMap<>();
        out.put("panelEnabled",PanelManager.enabled(c));out.put("panelReady",false);
        out.put("panelStatus","Запустите сервер NODE01");out.putAll(PanelManager.drop(c).info());return out;
    }
    static boolean panelToggle(Context c,boolean enable){
        Hub h=current;
        if(enable&&(h==null||!h.active||h.destroyed))return false;
        SharedPreferences p=prefs(c);
        // The enabled flag and invalidated credentials must become durable
        // together. A failed revocation must not resurrect old browser sessions
        // on the next process start or re-enable.
        if(!enable){PanelManager.drop(c).cancel();PanelManager.queue(c).cancel();}
        if(!enable||!p.getBoolean("panelEnabled",false)){
            if(!PanelManager.sessions(c).resetForToggle(()->p.edit().putBoolean("panelEnabled",enable)
                    .putString("panel.sessions","").commit()))return false;
        }
        if(h!=null&&h.panel!=null)MONITOR.execute(()->{
            if(!h.destroyed){h.panel.retry();h.panel.sync(h.observedIp);}
        });
        return true;
    }
    static boolean panelRetry(){
        Hub h=current;
        if(h==null||h.destroyed||!h.active||!PanelManager.enabled(h))return false;
        MONITOR.execute(()->{if(!h.destroyed){h.panel.retry();h.panel.sync(h.observedIp);}});return true;
    }
    static PanelSessions.Pairing panelPair(boolean admin){
        Hub h=current;return h==null||h.destroyed||h.panel==null?null:h.panel.pairing(admin);
    }
    static boolean panelRevoke(Context c){
        Hub h=current;
        PanelManager.drop(c).cancel();PanelManager.queue(c).cancel();
        return h!=null&&h.panel!=null?h.panel.revoke():PanelManager.sessions(c).revokeAll();
    }
    static NodeDrop.Consent dropIssue(long limit){
        Hub h=current;return h==null||h.destroyed||h.panel==null?null:h.panel.issueDrop(limit);
    }
    private static API fileGateway(){
        Hub h=current;NanoHTTPD gateway=h==null?null:h.http;
        return live(h)&&h.ready&&gateway instanceof API?(API)gateway:null;
    }
    static String playbackSelected(SharedPreferences p){
        try{return new JSONObject(p.getString("deviceScope","{}")).optString("id","");}
        catch(Exception invalid){return "";}
    }
    static ToolboxTarget selectedPlaybackTarget(Context c,String id){
        if(id==null||!id.equals(playbackSelected(prefs(c))))return null;
        ToolboxTarget target=toolboxTarget(c,id);
        if(target==null)return null;
        long age=seenAge(id,target.key);
        return age>=0&&age<=Presence.TTL_MS&&target.host.equals(seenPeer(id,target.key))?target:null;
    }
    /** Snapshot only for the explicit selected-file inspection. No probe or
     * external request; both observations are scoped to this live gateway. */
    static Map<String,Object> ownerTvFit(Context c,String id,Map<String,Object> media){
        API gateway=fileGateway();ToolboxTarget target=selectedPlaybackTarget(c,id);
        if(gateway==null||target==null)return TvFitAdvisor.assess(media,null,null,false);
        PlaybackCommandStore.Scope scope=gateway.playbackScope(id,target.key,true);
        Map<String,Object> fit=gateway.tvFit(scope,id,target.key,media,false);
        return gateway==fileGateway()&&target.same(selectedPlaybackTarget(c,id))?fit:TvFitAdvisor.assess(media,null,null,false);
    }
    static Map<String,Object> preparePersonalPlayback(Context c,String id,PersonalMediaLibrary.PlaybackFile file){
        API gateway=fileGateway();ToolboxTarget target=selectedPlaybackTarget(c,id);
        if(gateway==null||target==null)return Collections.singletonMap("status","tv_unready");
        Map<String,Object> reply=gateway.preparePersonal(id,target.key,file);
        if("ready".equals(reply.get("status")))reply.put("commandId",Identity.token().substring(0,32));
        return reply;
    }
    static Map<String,Object> ownerOnlineSearch(Context c,String id,String client,String query,int year,java.util.function.BooleanSupplier live){
        API gateway=fileGateway();ToolboxTarget target=selectedPlaybackTarget(c,id);
        return gateway==null||target==null?OnlineOwnerSearch.status("tv_unready"):gateway.onlineSearch(id,target.key,client,query,year,live);
    }
    static Map<String,Object> ownerOnlinePrepare(Context c,String id,String client,String search,String result,java.util.function.BooleanSupplier live){
        API gateway=fileGateway();ToolboxTarget target=selectedPlaybackTarget(c,id);
        if(gateway==null||target==null)return OnlineOwnerSearch.status("tv_unready");
        Map<String,Object> row=gateway.onlinePrepare(id,target.key,client,search,result,live);
        if("ready".equals(row.get("status")))row.put("commandId",Identity.token().substring(0,32));
        return row;
    }
    static Map<String,Object> offerOnlinePlayback(Context c,String id,String command,String result,String replacement,int quality){
        API gateway=fileGateway();ToolboxTarget target=selectedPlaybackTarget(c,id);
        return gateway==null||target==null?OnlineOwnerSearch.status("tv_unready"):gateway.offerOnline(id,target.key,command,result,replacement,quality);
    }
    static void ownerOnlineCancel(String tv,String client){
        API gateway=fileGateway();if(gateway!=null)gateway.onlineCandidates.clear(tv,client);
    }
    static Map<String,Object> ownerTorrentSearch(Context c,String id,String client,String query){
        API gateway=fileGateway();ToolboxTarget target=selectedPlaybackTarget(c,id);
        return gateway==null||target==null?Collections.singletonMap("status","tv_unready"):gateway.torrentSearch(id,target.key,client,query);
    }
    static Map<String,Object> ownerTorrentSearchSelected(Context c,String id,String client,String search,String query,
            int source,String fingerprint,java.util.function.BooleanSupplier ownerLive){
        API a=fileGateway();ToolboxTarget t=selectedPlaybackTarget(c,id);
        if(a==null||t==null)return Collections.singletonMap("status","tv_unready");
        java.util.function.BooleanSupplier live=()->ownerLive.getAsBoolean()&&a==fileGateway()&&t.same(selectedPlaybackTarget(c,id));
        return a.torrentSearchSelected(id,t.key,client,search,query,source,fingerprint,live);
    }
    static boolean ownerTorrentLeaseCurrent(Context c,String id,String client,String search,String query){
        API a=fileGateway();ToolboxTarget t=selectedPlaybackTarget(c,id);if(a==null||t==null)return false;
        TorrentCandidates.Lease lease=a.torrentCandidates.current(search,client,a.torrentScope(id,t.key));
        return lease!=null&&!lease.context.isEmpty()&&lease.context.equals(a.queryContext(id,t.key,query));
    }
    static void ownerTorrentCompareCancel(String tv,String client){
        API gateway=fileGateway();if(gateway!=null)gateway.searchComparison.cancel(tv,client);
    }
    static Map<String,Object> ownerTorrentCompare(Context c,String id,String client,boolean arm){
        API gateway=fileGateway();ToolboxTarget target=selectedPlaybackTarget(c,id);
        return gateway==null||target==null?Collections.singletonMap("status","stale"):gateway.searchComparison.view(id,client,gateway.comparisonScope(id,target.key),arm);
    }
    static Map<String,Object> ownerTorrentMore(Context c,String id,String client,String search,String token){
        API gateway=fileGateway();ToolboxTarget target=selectedPlaybackTarget(c,id);
        return gateway==null||target==null?Collections.singletonMap("status","tv_unready"):gateway.torrentMore(id,target.key,client,search,token);
    }
    static Map<String,Object> ownerTorrentMetadata(Context c,String id,String search,String result,boolean start){
        API gateway=fileGateway();ToolboxTarget target=selectedPlaybackTarget(c,id);
        if(gateway==null||target==null)return Collections.singletonMap("status","tv_unready");
        Map<String,Object> row=gateway.torrentMetadata(id,target.key,search,result,start);
        if(gateway!=fileGateway()||!target.same(selectedPlaybackTarget(c,id)))return Collections.singletonMap("status","stale");
        return row;
    }
    static Map<String,Object> ownerTorrentPrepare(Context c,String id,String search,String result,int index){
        API gateway=fileGateway();ToolboxTarget target=selectedPlaybackTarget(c,id);
        if(gateway==null||target==null)return Collections.singletonMap("status","tv_unready");
        Map<String,Object> row=gateway.torrentPrepare(id,target.key,search,result,index);
        if("ready".equals(row.get("status")))row.put("commandId",Identity.token().substring(0,32));
        return row;
    }
    static void ownerTorrentCancel(String tv,String client){
        API gateway=fileGateway();if(gateway!=null){
            gateway.phoneSearchContinuations.cancelGroup(tv,client);
            gateway.searchComparison.cancel(tv,client);
            synchronized(gateway.torrentCandidates){if(gateway.torrentCandidates.clear(tv,client)){
                gateway.torrentSelection=null;gateway.recoveryLease=null;gateway.recoveryOffer=null;
            }}
        }
    }
    /** Private phone snapshot only. No title in notification, browser or log.
     * Avoid Android network checks if no active local player exists. */
    static Map<String,Object> ownerPlaybackSummary(Context c){
        String id=playbackSelected(prefs(c));API gateway=fileGateway();
        if(gateway==null)return Collections.emptyMap();
        synchronized(gateway.playback){if(!gateway.playback.hasActive(id,Presence.now()))return Collections.emptyMap();}
        Map<String,Object> value=ownerPlaybackStatus(c,id,null);
        return Arrays.asList("loading","playing","paused").contains(value.get("status"))?value:Collections.emptyMap();
    }
    static Map<String,Object> ownerPlaybackStatus(Context c,String id,String command){
        API gateway=fileGateway();ToolboxTarget target=toolboxTarget(c,id);
        if(gateway==null||target==null||!id.equals(playbackSelected(prefs(c))))return Collections.singletonMap("status","tv_unready");
        PlaybackCommandStore.Scope scope=gateway.playbackScope(id,target.key,false);
        if(scope==null)return Collections.singletonMap("status","tv_unready");
        synchronized(gateway.playback){return command==null?gateway.playback.active(scope,Presence.now()):gateway.playback.status(scope,command,Presence.now());}
    }
    static Map<String,Object> offerPersonalPlayback(Context c,String id,String command,String result,String replacement,long position,boolean confirmed){
        API gateway=fileGateway();ToolboxTarget target=selectedPlaybackTarget(c,id);
        if(gateway==null||target==null)return Collections.singletonMap("status","tv_unready");
        return gateway.offerPersonal(id,target.key,command,result,replacement,position,confirmed);
    }
    static Map<String,Object> ownerControlStatus(Context c,String id,String control){
        API gateway=fileGateway();ToolboxTarget target=toolboxTarget(c,id);
        if(gateway==null||target==null||!id.equals(playbackSelected(prefs(c))))return Collections.singletonMap("status","tv_unready");
        PlaybackCommandStore.Scope scope=gateway.playbackScope(id,target.key,false);
        if(scope==null)return Collections.singletonMap("status","tv_unready");
        synchronized(gateway.playback){return gateway.playback.controlStatus(scope,control,Presence.now());}
    }
    static Map<String,Object> ownerControl(Context c,String id,String control,String session,PlaybackCommandStore.Operation operation,long position){
        API gateway=fileGateway();ToolboxTarget target=selectedPlaybackTarget(c,id);
        if(gateway==null||target==null)return Collections.singletonMap("status","tv_unready");
        PlaybackCommandStore.Scope scope=gateway.playbackScope(id,target.key,false);
        if(scope==null)return Collections.singletonMap("status","tv_unready");
        synchronized(gateway.playback){return gateway.playback.control(scope,control,session,operation,position,true,Presence.now());}
    }
    static void cancelUnconfirmedPlayback(String id){
        API gateway=fileGateway();if(gateway==null)return;
        synchronized(gateway.playback){gateway.playback.cancelUnconfirmed(id,Presence.now());}
    }
    static Map<String,Object> tvFileInfo(){
        API gateway=fileGateway();
        return gateway==null?Collections.singletonMap("tvFileState","idle"):gateway.tvFiles.info();
    }
    static boolean offerFile(Context c,String id){
        API gateway=fileGateway();
        if(gateway==null||id==null||!id.matches("[0-9a-f]{32}"))return false;
        SharedPreferences bindings=prefs(c.getApplicationContext());
        String key=bindings.getString("key."+id,"");
        NodeDrop inbox=PanelManager.drop(c.getApplicationContext());
        File receipt=inbox.receipt();
        boolean ok=gateway.tvFiles.issue(id,key,receipt,()->fileGateway()==gateway&&receipt!=null&&inbox.receipt()==receipt&&key.equals(bindings.getString("key."+id,"")));
        PhoneTrace.log("phone.tv_file",1,ok?1:0,0);return ok;
    }
    /** Phone owner only, selected saved TV. No new endpoint or listener.
     * Gateway/key, selection and network changes retire this personal offer. */
    static Map<String,Object> offerPersonalFile(Context c,String id,PersonalMediaLibrary.CopyFile file){
        API gateway=fileGateway();Context app=c.getApplicationContext();
        SharedPreferences bindings=prefs(app);
        if(id==null||!id.equals(playbackSelected(bindings))||gateway==null)
            return Collections.singletonMap("status","tv_unready");
        ToolboxTarget target=toolboxTarget(app,id);
        if(target==null)return Collections.singletonMap("status","tv_unready");
        if(file==null||!dev.hck.diag.TvFileFormat.size(file.size())||
            !file.mime().equals(dev.hck.diag.TvFileFormat.mime(file.name)))
            return Collections.singletonMap("status","unsupported");
        String savedScope=bindings.getString("deviceScope","{}"),savedTvs=bindings.getString("tvs","[]");
        int epoch=NetworkDoctor.stamp(app);
        if(epoch<=0||!id.equals(playbackSelected(bindings))||!target.same(toolboxTarget(app,id)))
            return Collections.singletonMap("status","tv_unready");
        boolean ok=gateway.tvFiles.issueCopy(id,target.key,file.name,file,
            ()->fileGateway()==gateway&&file.currentGrant()&&target.key.equals(bindings.getString("key."+id,""))&&
                savedScope.equals(bindings.getString("deviceScope","{}"))&&savedTvs.equals(bindings.getString("tvs","[]")),
            ()->NetworkDoctor.stamp(app)==epoch);
        PhoneTrace.log("phone.tv_file",1,ok?1:0,0);
        return Collections.singletonMap("status",ok?"offered":"not_offered");
    }
    static void cancelPersonalFile(){API gateway=fileGateway();if(gateway!=null)gateway.tvFiles.cancelPersonal();}
    static void cancelReceiptFile(){API gateway=fileGateway();if(gateway!=null)gateway.tvFiles.cancelReceipt();PhoneTrace.log("phone.tv_file",2,0,0);}
    static void cancelFile(){API gateway=fileGateway();if(gateway!=null)gateway.tvFiles.cancel();PhoneTrace.log("phone.tv_file",2,0,0);}
    static File panelCertificate(){
        Hub h=current;return h==null||h.destroyed||h.panel==null?null:h.panel.certificate();
    }
    private static long panelLong(Map<String,Object> data,String key){
        Object value=data.get(key);return value instanceof Number?((Number)value).longValue():-1;
    }
    private static double panelDouble(Map<String,Object> data,String key){
        Object value=data.get(key);return value instanceof Number?((Number)value).doubleValue():-1;
    }
    /** Browser remote cannot select or edit a target; require the chosen saved TV
     * and a recent authenticated NODE01 reply from the same address. */
    private PanelRemote.Target panelRemoteTarget(){
        if(!active||destroyed||current!=this||!ready||!PanelManager.enabled(this))return null;
        SharedPreferences p=prefs(this);
        try{
            String lan=observedIp,network=observedNetwork;Presence evidence=session;
            // A physical LAN can change while retaining the same private IPv4.
            // Require the same currently present Android network and gateway generation.
            if(evidence==null||lan.isEmpty()||network.isEmpty()||!network.equals(networkIdentity(this,lan)))return null;
            String raw=p.getString("tvs","[]");if(raw.length()>65536)return null;
            JSONArray rows=new JSONArray(raw);
            String preferred="";
            try{preferred=new JSONObject(p.getString("deviceScope","{}")).optString("id");}catch(Exception ignored){}
            Map<String,JSONObject> choices=new LinkedHashMap<>();
            for(int i=0;i<Math.min(rows.length(),16);i++){
                JSONObject row=rows.optJSONObject(i);
                if(row==null||!row.optString("id").matches("[0-9a-f]{32}"))continue;
                choices.putIfAbsent(row.optString("id"),row);
            }
            String id=PanelStatus.selectedId(choices.keySet(),preferred);
            JSONObject chosen=choices.get(id);
            if(chosen==null)return null;
            ToolboxTarget target=toolboxTarget(this,id);
            if(target==null)return null;
            long age=evidence.age(id,target.key);
            if(age<0||age>Presence.TTL_MS||!target.host.equals(evidence.peer(id,target.key))||evidence!=session||
               !lan.equals(observedIp)||!network.equals(observedNetwork)||!ready)return null;
            String name=chosen.optString("name","Телевизор").replaceAll("[\\p{Cc}\\p{Cf}]"," ").trim();
            if(name.isEmpty())name="Телевизор";
            if(name.length()>80)name=name.substring(0,80);
            return new PanelRemote.Target(id,target.host,target.port,target.key,name,evidence.generation);
        }catch(Exception ignored){return null;}
    }
    private List<PanelStatus.Tv> panelTvs(){
        List<PanelStatus.Tv> result=new ArrayList<>();
        SharedPreferences p=prefs(this);
        try{
            String raw=p.getString("tvs","[]");if(raw.length()>65536)return result;
            JSONArray rows=new JSONArray(raw);Set<String> ids=new LinkedHashSet<>();
            for(int i=0;i<Math.min(rows.length(),16);i++){
                JSONObject row=rows.optJSONObject(i);if(row!=null&&row.optString("id").matches("[0-9a-f]{32}"))ids.add(row.optString("id"));
            }
            String selected="";int rev=-1;
            try{selected=new JSONObject(p.getString("deviceScope","{}")).optString("id");}catch(Exception ignored){}
            try{rev=profileReads.header(p.getString("config","{}")).revisionOrUnknown;}catch(Exception ignored){}
            selected=PanelStatus.selectedId(ids,selected);
            Presence observed=session;long now=Presence.now();
            for(int i=0;i<Math.min(rows.length(),16);i++){
                JSONObject row=rows.optJSONObject(i);if(row==null)continue;
                String id=row.optString("id"),name=row.optString("name","Телевизор "+(i+1));
                if(!ids.remove(id))continue;
                String key=p.getString("key."+id,"");boolean linked=key.matches("[0-9a-f]{64}");
                boolean gateway=active&&!destroyed&&current==this&&ready&&observed!=null&&session==observed;
                Presence.TvEvidence evidence=linked&&gateway?observed.panelEvidence(id,key,rev,true,now):
                    new Presence.TvEvidence(gateway,-1,-1,rev,-1,null,-1);
                Map<String,Object> last=linked&&gateway?observed.lanResult(id,key):null;
                // Do not publish active evidence if network generation or identity changed mid-read.
                if(!key.equals(p.getString("key."+id,""))||observed!=session){
                    linked=key.equals(p.getString("key."+id,""))&&linked;
                    evidence=new Presence.TvEvidence(false,-1,-1,rev,-1,null,-1);last=null;
                }
                result.add(new PanelStatus.Tv(name,linked,id.equals(selected),last==null?-1:panelDouble(last,"mbps"),
                    linked?toolboxCache.get(id,key,SystemClock.elapsedRealtime()):Collections.emptyMap(),evidence));
            }
        }catch(Exception ignored){}
        return result;
    }
    private PanelStatus panelSnapshot(){
        JSONArray history;try{history=panelHistory.snapshot(SystemClock.elapsedRealtime());}catch(Exception bad){history=new JSONArray();}
        long age=lastTraceMetrics==0?-1:SystemClock.elapsedRealtime()-lastTraceMetrics;
        Map<String,Object> metrics=age>=0&&age<96000?latestMetrics:Collections.emptyMap();
        int[] tv=tvCounts(prefs(this));
        return new PanelStatus(ready,isTorrReady(),runtime.ready(),runtime.onlineReady(),runtime.onlineProbeBusy(),
            prefs(this).getBoolean("wantedOnline",false),parserRequested,tv[0],tv[1],metrics.isEmpty()?-1:age/1000,
            panelLong(metrics,"diskFreeMb"),panelLong(metrics,"ramFreeMb"),panelLong(metrics,"ramTotalMb"),panelLong(metrics,"appRssMb"),
            panelLong(metrics,"batteryPercent"),panelDouble(metrics,"appCpu"),panelDouble(metrics,"batteryTemp"),panelTvs(),
            history,torrStatus,runtime.diagnostic(),runtime.onlineProbeStatus(),
            prefs(this).getBoolean("autoBoot",false),prefs(this).getBoolean("nativeMetrics",true),prefs(this).getBoolean("nativeTorrent",true),healthInfo(this),torrentWanted());
    }
    private boolean panelCommand(PanelHttp.Command command){
        if(destroyed||!active||current!=this||!runtimeStarted||!PanelManager.enabled(this)||!panelCommandQueued.compareAndSet(false,true))return false;
        if(healthDefers()&&PanelHttp.heavy(command)||(command==PanelHttp.Command.RETRY_TORRENT||command==PanelHttp.Command.RESTART_TORRENT)&&!torrentWanted()||
           command==PanelHttp.Command.RETRY_TORRENT&&isTorrReady()||
           command==PanelHttp.Command.RETRY_PARSER&&(!parserRequested||runtime.ready()||runtime.busy())){
            panelCommandQueued.set(false);return false;
        }
        MONITOR.execute(()->{
            try{
                if(destroyed||!active||current!=this||!PanelManager.enabled(this))return;
                boolean accepted=false;
                if(healthDefers()&&PanelHttp.heavy(command)){PhoneTrace.log("phone.panel_command",command.ordinal()+1,0,0);return;}
                switch(command){
                    case START_ONLINE:accepted=!runtime.onlineReady()&&runtime.startOnlineProbe();if(accepted)onlineBudget.markStarted();break;
                    case STOP_ONLINE:runtime.disableOnline();onlineBudget.reset();accepted=true;break;
                    case RETRY_PARSER:if(parserRequested&&!runtime.ready()&&!runtime.busy()){parserBudget.reset();parserPending=true;accepted=true;}break;
                    case RETRY_TORRENT:if(torrentWanted()&&!isTorrReady()){stopTorrent();torrentBudget.reset();misses=0;accepted=true;}break;
                    case RESTART_ONLINE:runtime.restartOnline();onlineBudget.reset();accepted=true;break;
                    case RESTART_PARSER:if(parserRequested){runtime.stopParser();parserBudget.reset();parserPending=true;accepted=true;}break;
                    case RESTART_TORRENT:if(torrentWanted()){stopTorrent();torrentBudget.reset();misses=0;accepted=true;}break;
                    case HEALTH_ON:case HEALTH_OFF:accepted=prefs(this).edit().putBoolean("healthGuard",command==PanelHttp.Command.HEALTH_ON).commit();break;
                    case AUTOBOOT_ON:case AUTOBOOT_OFF:accepted=prefs(this).edit().putBoolean("autoBoot",command==PanelHttp.Command.AUTOBOOT_ON).commit();break;
                    case METRICS_RUST_ON:case METRICS_RUST_OFF:accepted=prefs(this).edit().putBoolean("nativeMetrics",command==PanelHttp.Command.METRICS_RUST_ON).commit();break;
                    case TORRENT_RUST_ON:case TORRENT_RUST_OFF:
                        boolean nativeMode=command==PanelHttp.Command.TORRENT_RUST_ON;
                        accepted=prefs(this).edit().putBoolean("nativeTorrent",nativeMode).commit();
                        if(accepted)NativeTorrent.setEnabled(nativeMode);break;
                }
                PhoneTrace.log("phone.panel_command",command.ordinal()+1,accepted?1:0,0);
                if(accepted&&command.ordinal()<7)monitoredTick();
            }finally{panelCommandQueued.set(false);}
        });
        return true;
    }

    static SharedPreferences prefs(Context c){return c.getSharedPreferences("hc",MODE_PRIVATE);}
    static boolean physicalLan(android.net.NetworkCapabilities cap){
        return cap!=null&&!cap.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)&&
            (cap.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)||cap.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET));
    }
    static String networkIdentity(Context c,String ip){
        if(ip.isEmpty())return "";
        android.net.ConnectivityManager cm=c.getSystemService(android.net.ConnectivityManager.class);
        SortedSet<String> ids=new TreeSet<>();
        for(android.net.Network n:cm.getAllNetworks()){
            android.net.NetworkCapabilities cap=cm.getNetworkCapabilities(n);
            android.net.LinkProperties lp=cm.getLinkProperties(n);
            if(lp==null||!physicalLan(cap))continue;
            for(android.net.LinkAddress a:lp.getLinkAddresses())
                if(ip.equals(a.getAddress().getHostAddress()))ids.add(n.toString());
        }
        return String.join(",",ids);
    }
    static String address(Context c) throws Exception {
        android.net.ConnectivityManager cm=c.getSystemService(android.net.ConnectivityManager.class);
        SortedSet<String> addresses=new TreeSet<>();
        for(android.net.Network network:cm.getAllNetworks()){
            android.net.NetworkCapabilities cap=cm.getNetworkCapabilities(network);
            android.net.LinkProperties lp=cm.getLinkProperties(network);
            if(lp==null||!physicalLan(cap))continue;
            for(android.net.LinkAddress addr:lp.getLinkAddresses()){
                InetAddress a=addr.getAddress();
                if(a instanceof Inet4Address && a.isSiteLocalAddress())addresses.add(a.getHostAddress());
            }
        }
        String preferred=snapshot().ip;
        // Prefer the user's active physical LAN when available. Do not bind a
        // gateway to VPN/mobile interfaces or switch to a per-TV address silently.
        android.net.Network active=cm.getActiveNetwork();
        android.net.NetworkCapabilities caps=active==null?null:cm.getNetworkCapabilities(active);
        android.net.LinkProperties activeLink=active==null?null:cm.getLinkProperties(active);
        if(activeLink!=null&&physicalLan(caps)){
            SortedSet<String> activeAddresses=new TreeSet<>();
            for(android.net.LinkAddress a:activeLink.getLinkAddresses())
                if(addresses.contains(a.getAddress().getHostAddress()))activeAddresses.add(a.getAddress().getHostAddress());
            if(activeAddresses.contains(preferred))return preferred;
            if(!activeAddresses.isEmpty())return activeAddresses.first();
        }
        if(addresses.contains(preferred))return preferred;
        if(!addresses.isEmpty())return addresses.first();
        throw new IOException("Wi-Fi");
    }
    static Map<String,Object> routeHint(Context c,String gateway,String tv){
        Map<String,Object> result=new HashMap<>();
        result.put("gatewayIp",gateway);result.put("tvIp",tv);
        Integer observedPrefix=null;
        try{
            android.net.ConnectivityManager cm=c.getSystemService(android.net.ConnectivityManager.class);
            for(android.net.Network n:cm.getAllNetworks()){
                android.net.NetworkCapabilities cap=cm.getNetworkCapabilities(n);
                android.net.LinkProperties lp=cm.getLinkProperties(n);
                if(lp==null||!physicalLan(cap))continue;
                for(android.net.LinkAddress a:lp.getLinkAddresses())
                    if(gateway.equals(a.getAddress().getHostAddress()))observedPrefix=a.getPrefixLength();
            }
        }catch(Exception ignored){}
        // A connected datagram socket asks the kernel for its local source
        // address; we never send a datagram or change network binding.
        String route="";
        try(DatagramSocket socket=new DatagramSocket()){
            if(!tv.matches("[0-9]{1,3}([.][0-9]{1,3}){3}"))throw new IOException();
            InetAddress peer=InetAddress.getByName(tv);
            if(!peer.isSiteLocalAddress())throw new IOException();
            socket.connect(peer,9);route=socket.getLocalAddress().getHostAddress();
        }catch(Exception ignored){}
        result.put("routeHint",RouteAssessment.hint(gateway,observedPrefix==null?-1:observedPrefix,tv,route));
        if(observedPrefix!=null)result.put("gatewayPrefix",observedPrefix);
        return result;
    }
    static String read(InputStream is,int max) throws IOException{
        try(InputStream s=is;ByteArrayOutputStream o=new ByteArrayOutputStream()){
            byte[] buf=new byte[16384];int n;
            while((n=s.read(buf))!=-1){if(o.size()+n>max)throw new IOException();o.write(buf,0,n);}
            return o.toString("UTF-8");
        }
    }
    public IBinder onBind(Intent i){return null;}
    public int onStartCommand(Intent intent,int flags,int id){
        NotificationManager m=getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel("sync","Домашняя сеть",NotificationManager.IMPORTANCE_LOW));
        notificationText="";
        startForeground(29,notification(ServerNotice.startup(),publicMetricSummary()));
        if(!prefs(this).getBoolean("wanted",false)){stopSelf();return START_NOT_STICKY;}
        active=true;
        if(applyQueued.compareAndSet(false,true))MONITOR.execute(()->{
            applyQueued.set(false);
            if(!active||destroyed)return;
            torrentBudget.reset();networkBudget.reset();parserBudget.reset();onlineBudget.reset();misses=0;
            status="Запуск сервера";
            event("Запрошен запуск / применение настроек");
            try{
                JSONObject config=new JSONObject(prefs(this).getString("config","{}"));
                parserRequested=config.optBoolean("managedParser");
                parserPending=parserRequested;
                if(!parserRequested)runtime.stopParser();
            }catch(Exception e){event("Ошибка профиля");}
            monitoredTick();
        });
        return START_STICKY;
    }
    @Override public void onCreate(){
        super.onCreate();
        PhoneTrace.init(this);PhoneTrace.log("phone.start",1,0,0);
        EmbeddedRouteBridge.installEngine(getApplicationContext());
        runtime=new ManagedRuntime(this);
        defaultNetworkWatch=new DefaultNetworkWatch(getSystemService(android.net.ConnectivityManager.class));
        final PanelRemote remote=new PanelRemote(new PanelRemote.Provider(){
            public PanelRemote.Target current(){return panelRemoteTarget();}
            public TvRemoteSession.Link<TvToolbox.Key> link(PanelRemote.Target target)throws Exception{
                final Installer installer=new Installer(Hub.this.getApplicationContext());
                return new TvRemoteSession.Link<TvToolbox.Key>(){
                    private final java.util.concurrent.atomic.AtomicBoolean closed=new java.util.concurrent.atomic.AtomicBoolean();
                    public void connect()throws Exception{installer.connectRemote(target.host,target.port,step->{});}
                    public boolean ready(){return !closed.get()&&installer.isConnected();}
                    public void press(TvToolbox.Key key)throws Exception{installer.pressRemote(key,prefs(Hub.this).getBoolean("nativeMetrics",true));}
                    public void close()throws Exception{if(closed.compareAndSet(false,true))installer.closeRemote();}
                };
            }
        },SystemClock::elapsedRealtime);
        panel=new PanelManager(this,new PanelHttp.Backend(){
            public PanelRemote remote(){return remote;}
            public PanelStatus status(){return panelSnapshot();}
            public boolean command(PanelHttp.Command command){return panelCommand(command);}
            public boolean available(){return active&&!destroyed&&current==Hub.this&&PanelManager.enabled(Hub.this);}
            public byte[] logs()throws IOException{return PhoneTrace.report(Hub.this);}
            public Map<String,Object> pulse(){return PhoneTrace.pulse(Hub.this);}
        });
        current=this;lastSearch="";NativeTorrent.setEnabled(prefs(this).getBoolean("nativeTorrent",true));
        periodic=MONITOR.repeat(this::monitoredTick,5,8,TimeUnit.SECONDS);
    }
    private void monitoredTick(){
        if(!active||destroyed||current!=this)return;
        try{
            ManagedRuntime old=retiring;
            if(old!=null&&(old.busy()||old.onlineProbeBusy())){
                status="Ожидаем завершение предыдущего запуска";
                return;
            }
            retiring=null;
            runtimeStarted=true;
            if(prefs(this).getBoolean("healthGuard",false))traceHealth();
            tick();
        }catch(Exception e){status="Ошибка проверки сервера";event("Ошибка проверки");}
        finally{if(!destroyed&&current==this){traceHealth();updateNotification();panel.sync(observedIp);}}
    }
    private void closeGateway(){
        ready=false;session=null;
        if(http!=null){if(http instanceof API)((API)http).tvFiles.cancel();http.stop();http=null;}
        if(advertisement!=null){
            try{getSystemService(NsdManager.class).unregisterService(advertisement);}catch(Exception ignored){}
            advertisement=null;
        }
    }
    private void advertise(){
        try{
            NsdServiceInfo info=new NsdServiceInfo();
            info.setServiceName(discoveryName(pin));info.setServiceType("_homecinema._tcp.");info.setPort(PORT);
            advertisement=new NsdManager.RegistrationListener(){
                public void onServiceRegistered(NsdServiceInfo x){
                    if(advertisement!=this){
                        try{getSystemService(NsdManager.class).unregisterService(this);}catch(Exception ignored){}
                    }else event("Обнаружение в сети включено");
                }
                public void onRegistrationFailed(NsdServiceInfo x,int err){event("mDNS недоступен");}
                public void onServiceUnregistered(NsdServiceInfo x){}
                public void onUnregistrationFailed(NsdServiceInfo x,int err){}
            };
            getSystemService(NsdManager.class).registerService(info,NsdManager.PROTOCOL_DNS_SD,advertisement);
        }catch(Exception e){event("mDNS недоступен");advertisement=null;}
    }
    private void bindGateway(String local)throws Exception{
        closeGateway();
        if(tls==null){
            Identity identity=Identity.load(this,"sync");pin=identity.pin();
            KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            km.init(identity.store,identity.password);
            SSLContext ctx=SSLContext.getInstance("TLS");ctx.init(km.getKeyManagers(),null,null);tls=ctx;
        }
        // Each listener serves only its bound address, even while the LAN changes.
        if(destroyed)return;
        API candidate=new API(local,prefs(this),ManagedRuntime.BASE,runtime::ready,this::isTorrReady,runtime::onlineReady,runtime::onlineLocalAccess);
        candidate.accepting=()->active&&!destroyed&&current==this;
        candidate.searchGuard=()->EmbeddedRouteBridge.beforeSearch(getApplicationContext(),prefs(this));
        candidate.continuationDirect=()->EmbeddedRouteBridge.continuationDirect(getApplicationContext());
        candidate.continuationManaged=()->EmbeddedRouteBridge.continuationManaged(getApplicationContext(),prefs(this));
        candidate.diagnosticEpoch=()->NetworkDoctor.stamp(getApplicationContext());
        candidate.playbackHistory=PlaybackHistoryStore.get(getApplicationContext());
        candidate.diagnosticMedia=name->getAssets().open("diagnostic-media/"+name);
        try{
            candidate.makeSecure(tls.getServerSocketFactory(),new String[]{"TLSv1.2"});
            candidate.start(3000,true);
        }catch(Exception e){candidate.stop();throw e;}
        if(destroyed){candidate.stop();return;}
        http=candidate;session=candidate.presence;ip=local;ready=true;status="Работает";advertise();
        event("HTTPS готов");
    }
    private void tick(){
        long now=SystemClock.elapsedRealtime();
        String local="";
        try{local=address(this);}catch(Exception ignored){}
        String network=networkIdentity(this,local);
        if(!local.equals(observedIp)||!network.equals(observedNetwork)){
            observedNetwork=network;observedIp=local;lastNetworkProbe=now;networkBudget.unhealthy();dnsRefreshPending=true;
            closeGateway();
            event(local.isEmpty()?"Локальная сеть пропала":"Локальная сеть изменилась");
        }
        if(local.isEmpty()){
            // Keep the installed parser and owned streaming process alive during a transient outage.
            closeGateway();ip="";status="Ожидаем домашнюю сеть";
            networkBudget.unhealthy();torrentBudget.unhealthy();parserBudget.unhealthy();onlineBudget.unhealthy();return;
        }
        // Let Wi-Fi settle before rebinding following a change, including initial connection.
        if(!ready && now-lastNetworkProbe<2000){status="Подключаемся к домашней сети";return;}
        if(destroyed)return;
        boolean defaultChanged=defaultNetworkWatch!=null&&defaultNetworkWatch.consume();
        if(dnsRefreshPending||defaultChanged){runtime.refreshDns();dnsRefreshPending=false;}
        if(destroyed)return;
        boolean allowStarts=!healthDefers();
        if(runtime.ready())parserBudget.healthy(now);
        else {
            parserBudget.unhealthy();
            if(allowStarts&&parserRequested&&!runtime.busy()){
                if(parserPending){if(parserBudget.take(now)&&runtime.start())parserPending=false;}
                else if(runtime.parserRecoverable()&&parserBudget.take(now)&&runtime.startRecovery())
                    event("Prowlarr: локальное восстановление "+parserBudget.attempts()+"/3");
            }
        }
        boolean wantedOnline=prefs(this).getBoolean("wantedOnline",false);
        if(runtime.onlineReady())onlineBudget.healthy(now);
        else{
            onlineBudget.unhealthy();
            if(allowStarts&&wantedOnline&&!runtime.onlineProbeBusy()){
                if(!runtime.onlineAttempted()){if(onlineBudget.take(now))runtime.startWantedOnline();}
                else if(runtime.onlineRecoverable()&&onlineBudget.take(now)&&runtime.startOnlineRecovery())
                    event("Lampac: локальное восстановление "+onlineBudget.attempts()+"/3");
            }
        }
        if(destroyed)return;
        if(!local.equals(torrentIp)){
            stopTorrent();torrentIp=local;torrentBudget.unhealthy();misses=0;
            event("Сетевой адрес TorrServer обновлён");
        }
        if(http==null||!local.equals(ip)||!http.isAlive()){
            closeGateway();
            if(networkBudget.take(now)){
                try{bindGateway(local);}
                catch(Exception e){status="Не удалось открыть HTTPS · повтор позже";event("Не удалось открыть HTTPS");}
            }else if(networkBudget.exhausted())status="HTTPS: лимит повторов. Нажмите повтор";
        }else {networkBudget.healthy(now);status="Работает";}
        if(!torrentWanted()){
            if(torrent!=null)stopTorrent();
            torrStatus="Выключен владельцем";return;
        }
        // API readiness and retry budget are independent from the parser and the HTTPS listener.
        if(isRunning()){
            torrHealthy=probeTorrent();
            if(torrHealthy){
                torrentBudget.healthy(now);misses=0;
                torrStatus="Работает · API отвечает";return;
            }
            torrentBudget.unhealthy();torrStatus="Процесс работает · ожидаем API";
            if(now-startedAt>=60000&&++misses>=4)torrStatus="API недоступен · процесс сохранён; повторите запуск вручную";
            // A stalled control API does not prove that the stream stopped.
            // Do not kill an owned live player transport blindly.
            return;
        }
        torrHealthy=false;torrentBudget.unhealthy();
        if(!allowStarts){torrStatus="Запуск отложен · Health Guard";return;}
        if(getFilesDir().getUsableSpace()<128L*1024*1024){torrStatus="Мало места · освободите не менее 128 МБ";return;}
        if(torrentBudget.take(now)){startTorrent();misses=0;}
        else if(torrentBudget.exhausted())torrStatus="Ошибка запуска · лимит повторов; запустите вручную";
        else torrStatus="Ожидаем восстановление TorrServer";
    }
    private boolean isRunning(){OwnedProcess p=torrent;return p!=null&&p.alive();}
    static boolean running(){Hub h=current;return h!=null&&h.active&&!h.destroyed&&h.isRunning();}
    private void startTorrent(){
        if(destroyed||!torrentWanted()||isRunning())return;
        startedAt=SystemClock.elapsedRealtime();
        if(torrent!=null){torrent.stop();torrent=null;}
        try{
            File dir=new File(getFilesDir(),"ts");dir.mkdirs();
            String pass=prefs(this).getString("tsPass",null);
            if(pass==null){
                pass=Identity.token();
                if(!prefs(this).edit().putString("tsPass",pass).commit())throw new IOException();
            }
            try(FileOutputStream s=new FileOutputStream(new File(dir,"accs.db"))){
                s.write(new JSONObject().put("home",pass).toString().getBytes(StandardCharsets.UTF_8));
            }
            try(ServerSocket test=new ServerSocket(18090,1,InetAddress.getByName(torrentIp))){}
            List<String> cmd=Arrays.asList(getApplicationInfo().nativeLibraryDir+"/libtorrserver.so",
                "--ip",torrentIp,"--port","18090","--path",dir.getAbsolutePath(),"--httpauth","--dontkill");
            Map<String,String> env=new HashMap<>();
            env.put("HOME",dir.getAbsolutePath());env.put("TMPDIR",getCacheDir().getAbsolutePath());
            torrent=new OwnedProcess(cmd,env,dir,new File("/dev/null"));torrStatus="Процесс запущен";event("TorrServer запущен");
        }catch(Exception e){torrStatus="Ошибка запуска или занят порт 18090";event("Ошибка запуска TorrServer");}
    }
    private boolean probeTorrent(){
        if(torrentIp.isEmpty())return false;
        try{
            HttpURLConnection c=(HttpURLConnection)new URL("http://"+torrentIp+":18090/echo").openConnection(Proxy.NO_PROXY);
            c.setConnectTimeout(1200);c.setReadTimeout(1200);c.setInstanceFollowRedirects(false);
            String login="home:"+prefs(this).getString("tsPass","");
            c.setRequestProperty("Authorization","Basic "+java.util.Base64.getEncoder().encodeToString(login.getBytes(StandardCharsets.UTF_8)));
            try{
                if(c.getResponseCode()!=200)return false;
                String body=dev.hck.diag.ReadBudget.text(c.getInputStream(),4096,dev.hck.diag.ReadBudget.deadline(1200));
                return body.contains("MatriX")||body.contains("TorrServer");
            }finally{c.disconnect();}
        }catch(Exception e){return false;}
    }
    private void stopTorrent(){
        torrHealthy=false;
        if(torrent!=null){torrent.stop();torrent=null;}
        torrStatus="Выключен";
    }
    @Override public void onDestroy(){
        // Never wait for a socket, process or disk on Android's main thread.
        destroyed=true;active=false;ready=false;runtimeStarted=false;
        if(current==this)current=null;
        pendingRetirements.incrementAndGet();
        if(periodic!=null)periodic.cancel(false);
        if(defaultNetworkWatch!=null)defaultNetworkWatch.close();
        MONITOR.execute(()->{
            try{
                try{closeGateway();}finally{panel.close();}
            }finally{
                try{
                    try{EmbeddedRouteBridge.stopForShutdown(getApplicationContext(),prefs(this),runtime.ready());}
                    finally{runtime.stop();}
                    if(runtime.busy()||runtime.onlineProbeBusy())retiring=runtime;
                }finally{
                    try{stopTorrent();}
                    finally{
                        pendingRetirements.decrementAndGet();
                        event("Служба остановлена");PhoneTrace.log("phone.stop",1,0,0);
                    }
                }
            }
        });
        super.onDestroy();
    }
    static final class API extends NanoHTTPD{
        final SharedPreferences p;
        final Presence presence=new Presence();
        final TvFileShare tvFiles=new TvFileShare();
        final PlaybackCommandStore playback=new PlaybackCommandStore();
        final TorrentCandidates torrentCandidates=new TorrentCandidates(Presence::now);
        final SearchContinuationRegistry phoneSearchContinuations=new SearchContinuationRegistry();
        // Only the most recent empty owner projection can hold a selected-source offer.
        // Object identity and the ORIGINAL candidate TTL are required on use.
        private TorrentCandidates.Lease recoveryLease;
        private ParserSearch.SelectedRecovery recoveryOffer;
        final SearchComparison searchComparison=new SearchComparison(()->System.nanoTime()/1000000);
        final OnlineCandidates onlineCandidates=new OnlineCandidates(Presence::now);
        private volatile TorrentSelection torrentSelection;
        private final java.util.concurrent.atomic.AtomicBoolean torrentMetadataBusy=new java.util.concurrent.atomic.AtomicBoolean();
        private static final class TorrentSelection{
            final PlaybackCommandStore.Scope scope;final String search,result;
            final TorrentLocalApi api;final TorrentCandidates.Candidate candidate;
            volatile TorrentLocalApi.Snapshot snapshot;
            TorrentSelection(PlaybackCommandStore.Scope scope,String search,String result,TorrentLocalApi api,TorrentCandidates.Candidate candidate){
                this.scope=scope;this.search=search;this.result=result;this.api=api;this.candidate=candidate;
            }
            boolean matches(PlaybackCommandStore.Scope other,String search,String result){return scope.same(other)&&this.search.equals(search)&&this.result.equals(result);}
        }
        final PlaybackStreams playbackStreams=new PlaybackStreams();
        volatile PlaybackHistoryStore playbackHistory;
        private final SearchContinuationRegistry searchContinuations=new SearchContinuationRegistry();
        // Only exact direct or read-only verified app-owned managed inventory.
        volatile java.util.function.BooleanSupplier continuationDirect=()->false;
        volatile java.util.function.Supplier<ParserSearch.RoutePolicy> continuationManaged=()->null;
        @Override public void stop(){playbackStreams.close();searchContinuations.close();phoneSearchContinuations.close();searchComparison.clear();torrentCandidates.clear();torrentSelection=null;onlineCandidates.begin(null,null);super.stop();}
        private final dev.hck.diag.LanProbe.Gate lanProbe=dev.hck.diag.LanProbe.sharedGate();
        volatile java.util.function.BooleanSupplier accepting=()->true;
        volatile java.util.function.Supplier<ScopedProxyRoute.SearchGuard> searchGuard=()->ScopedProxyRoute.SearchGuard.READY;
        volatile dev.hck.diag.DiagnosticMedia.Source diagnosticMedia;
        // Local diagnostic only; not a new polling loop. A synthetic API fixture uses epoch zero.
        volatile java.util.function.IntSupplier diagnosticEpoch=()->0;
        int diagnosticRevision()throws JSONException{return profileReads.header(p.getString("config","{}")).revision;}
        private final String managedBase, boundHost;
        private final java.util.function.BooleanSupplier parserAvailable;
        private final java.util.function.BooleanSupplier torrAvailable;
        private final java.util.function.BooleanSupplier onlineAvailable;
        private final java.util.function.Supplier<String> onlineLocalAccess;
        API(String host,SharedPreferences p){
            this(host,p,ManagedRuntime.BASE,Hub::parserReady,Hub::torrReady,Hub::onlineReady,()->{ManagedRuntime r=currentRuntime();return r==null?"":r.onlineLocalAccess();});
        }
        // Fixed loopback endpoint injected by the local protocol test only.
        API(String host,SharedPreferences p,String managedBase,java.util.function.BooleanSupplier parserAvailable,java.util.function.BooleanSupplier torrAvailable){
            this(host,p,managedBase,parserAvailable,torrAvailable,()->false);
        }
        API(String host,SharedPreferences p,String managedBase,java.util.function.BooleanSupplier parserAvailable,java.util.function.BooleanSupplier torrAvailable,java.util.function.BooleanSupplier onlineAvailable){
            this(host,p,managedBase,parserAvailable,torrAvailable,onlineAvailable,()->"");
        }
        API(String host,SharedPreferences p,String managedBase,java.util.function.BooleanSupplier parserAvailable,java.util.function.BooleanSupplier torrAvailable,java.util.function.BooleanSupplier onlineAvailable,java.util.function.Supplier<String> onlineLocalAccess){
            super(host,PORT);setAsyncRunner(new BoundedHttpRunner(16));this.p=p;this.boundHost=host;this.managedBase=managedBase;this.parserAvailable=parserAvailable;this.torrAvailable=torrAvailable;this.onlineAvailable=onlineAvailable;this.onlineLocalAccess=onlineLocalAccess;
        }
        @Override protected ClientHandler createClientHandler(java.net.Socket socket,InputStream input){
            return BoundedHttpRunner.socketHandler(this,socket,input);
        }
        Response json(String s){Response r=newFixedLengthResponse(OK,"application/json; charset=utf-8",s);r.addHeader("Cache-Control","no-store");return r;}
        Response deny(){return newFixedLengthResponse(FORBIDDEN,"text/plain","Forbidden");}
        Response enroll(String ticket,String id) throws Exception{
            String key=Enrollment.redeem(p,id,ticket,System.currentTimeMillis());
            return key==null?deny():json(new JSONObject().put("key",key).toString());
        }
        PlaybackCommandStore.Scope playbackScope(String id,String key,boolean requireRecent){
            try{
                if(!accepting.getAsBoolean()||id==null||!id.matches("[0-9a-f]{32}")||key==null||
                    !key.matches("[0-9a-f]{64}")||!key.equals(p.getString("key."+id,"")))return null;
                int revision=diagnosticRevision(),epoch=diagnosticEpoch.getAsInt();
                if(revision<=0||epoch<=0||!presence.playbackCapable(id,key,revision,epoch))return null;
                if(requireRecent&&!"confirmed".equals(presence.panelEvidence(id,key,revision,true,Presence.now()).profileState())&&
                    !presence.recentPlayback(id,key,revision,epoch))return null;
                String hash=Identity.hex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(key.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
                return new PlaybackCommandStore.Scope(id,hash,presence.generation,epoch,revision);
            }catch(Exception invalid){return null;}
        }
        private Map<String,Object> torrentStatus(String status){return new HashMap<>(Collections.singletonMap("status",status));}
        private PlaybackCommandStore.Scope torrentScope(String id,String key){
            PlaybackCommandStore.Scope scope=playbackScope(id,key,true);
            return scope!=null&&id.equals(playbackSelected(p))&&presence.torrentCapable(id,key,scope.revision,scope.network)?scope:null;
        }
        Map<String,Object> onlineSearch(String id,String key,String client,String query,int year,java.util.function.BooleanSupplier ownerLive){
            PlaybackCommandStore.Scope scope=playbackScope(id,key,true);
            if(scope==null||!id.equals(playbackSelected(p)))return OnlineOwnerSearch.status("tv_unready");
            String access=onlineLocalAccess.get();
            if(!onlineAvailable.getAsBoolean()||!OnlineRelay.validLocalAccess(access))return OnlineOwnerSearch.status("online_unready");
            java.util.function.BooleanSupplier live=()->{
                if(!ownerLive.getAsBoolean()||!accepting.getAsBoolean()||!onlineAvailable.getAsBoolean()||
                    !access.equals(onlineLocalAccess.get())||!id.equals(playbackSelected(p)))return false;
                PlaybackCommandStore.Scope current=playbackScope(id,key,true);
                return current!=null&&scope.same(current);
            };
            return OnlineOwnerSearch.run(onlineCandidates,scope,client,query,year,live,
                (path,parameters)->OnlineRelay.fetch(ManagedRuntime.ONLINE_BASE,path,parameters,access));
        }
        Map<String,Object> onlinePrepare(String id,String key,String client,String search,String result,java.util.function.BooleanSupplier ownerLive){
            PlaybackCommandStore.Scope scope=playbackScope(id,key,true);
            if(scope==null||!id.equals(playbackSelected(p)))return OnlineOwnerSearch.status("tv_unready");
            String access=onlineLocalAccess.get();
            if(!onlineAvailable.getAsBoolean()||!OnlineRelay.validLocalAccess(access))return OnlineOwnerSearch.status("online_unready");
            OnlineCandidates.Candidate row=onlineCandidates.get(search,result,scope);
            if(row==null||!ownerLive.getAsBoolean())return OnlineOwnerSearch.status("stale");
            try{
                OnlineDescriptor descriptor=OnlineDescriptor.resolve(row,(path,query)->OnlineRelay.fetch(ManagedRuntime.ONLINE_BASE,path,query,access));
                PlaybackCommandStore.Scope current=playbackScope(id,key,true);
                if(current==null||!scope.same(current)||!id.equals(playbackSelected(p))||!ownerLive.getAsBoolean()||
                    !access.equals(onlineLocalAccess.get())||!onlineAvailable.getAsBoolean()||
                    onlineCandidates.get(search,result,current)!=row)return OnlineOwnerSearch.status("stale");
                synchronized(playback){
                    long now=Presence.now();
                    String token=playback.register(scope,PlaybackCommandStore.Media.online(row.title,descriptor.qualities,descriptor.json),now);
                    if(token==null)return OnlineOwnerSearch.status("busy");
                    Map<String,Object> out=OnlineOwnerSearch.status("ready");
                    out.put("resultId",token);out.put("title",row.title);out.put("source",row.source.label);
                    out.put("qualities",new ArrayList<>(descriptor.qualities));out.put("active",playback.active(scope,now));return out;
                }
            }catch(Exception unsupported){return OnlineOwnerSearch.status("unsupported_source");}
        }
        String comparisonScope(String id,String key){
            PlaybackCommandStore.Scope scope=torrentScope(id,key);
            if(scope==null)return null;
            try{return ParserSearch.fingerprint(scope.tv+"\n"+scope.binding+"\n"+scope.gateway+"\n"+scope.network+"\n"+scope.revision
                +"\n"+p.getString("managedParserKey","")+"\n"+p.getString("config","{}"));}
            catch(Exception unavailable){return null;}
        }
        Map<String,Object> torrentSearch(String id,String key,String client,String query){
            String scope=comparisonScope(id,key);
            SearchComparison.Window comparison=searchComparison.startPhone(id,client,scope,query==null?null:query.trim());
            Map<String,Object> result=torrentSearchRun(id,key,client,query);
            if(comparison!=null){
                Map<String,Object> observed=new HashMap<>(result);
                Object rows=result.get("items");
                if(rows instanceof List)observed.put("selectable",((List<?>)rows).size());
                if(searchComparison.finishPhone(comparison,comparisonScope(id,key),observed))result.put("compareAvailable",true);
            }
            return result;
        }
        private String queryContext(String id,String key,String query){
            String scope=comparisonScope(id,key);
            try{return scope==null||query==null?"":ParserSearch.fingerprint(scope+"\n"+query.trim());}
            catch(Exception unavailable){return "";}
        }
        private Map<String,Object> previousAfterFailure(Map<String,Object> outcome,TorrentCandidates.Previous old,
                TorrentCandidates.Lease lease,String id,String key,String query){
            PlaybackCommandStore.Scope scope=torrentScope(id,key);
            if(parserAvailable.getAsBoolean()&&searchGuard.get()==ScopedProxyRoute.SearchGuard.READY&&
                torrentCandidates.restore(old,lease,scope,queryContext(id,key,query))){
                outcome.put("retainedSearchId",old.lease.id);
                outcome.put("leaseRemainingMs",torrentCandidates.remaining(old.lease,scope));
            }
            return outcome;
        }
        private Map<String,Object> torrentSearchRun(String id,String key,String client,String query){
            PlaybackCommandStore.Scope scope=torrentScope(id,key);if(scope==null)return torrentStatus("tv_upgrade");
            if(query==null||query.trim().isEmpty()||query.length()>120||query.codePoints().anyMatch(Character::isISOControl))return torrentStatus("invalid_query");
            if(!parserAvailable.getAsBoolean())return torrentStatus("parser_unready");
            String localKey=p.getString("managedParserKey","");
            if(localKey.isEmpty())return torrentStatus("parser_unready");
            String context=queryContext(id,key,query);
            TorrentCandidates.Previous old;
            TorrentCandidates.Lease lease;
            phoneSearchContinuations.cancelDevice(id);
            synchronized(torrentCandidates){
                // Snapshot and reserve this generation atomically. No network I/O under this lock.
                recoveryLease=null;recoveryOffer=null;
                old=torrentCandidates.previous(scope,client,context);
                lease=torrentCandidates.begin(scope,client);
                if(lease!=null)lease.context=context;
            }
            if(old==null)torrentSelection=null;
            if(lease==null)return torrentStatus("invalid_query");
            SearchContinuationRegistry.Lease retained=null;boolean offered=false;
            try{
                if(searchGuard.get()!=ScopedProxyRoute.SearchGuard.READY)return torrentStatus("route_pending");
                ParserSearch.RoutePolicy route=continuationDirect.getAsBoolean()?ParserSearch.directPolicy(continuationDirect):continuationManaged.get();
                if(route!=null){
                    String profileFingerprint=ParserSearch.fingerprint(p.getString("config","{}"));
                    retained=phoneSearchContinuations.begin(id,client,()->{
                        try{return torrentCandidates.current(lease,torrentScope(id,key))&&parserAvailable.getAsBoolean()&&
                            localKey.equals(p.getString("managedParserKey",""))&&profileFingerprint.equals(ParserSearch.fingerprint(p.getString("config","{}")))&&route.live();}
                        catch(Exception unavailable){return false;}
                    });
                }
                ParserSearch.Result found=retained==null?ParserSearch.searchTraced(managedBase,localKey,query.trim(),"search",Collections.emptyList(),0):
                    ParserSearch.searchRetained(managedBase,localKey,query.trim(),"search",Collections.emptyList(),0,route);
                if(!localKey.equals(p.getString("managedParserKey",""))||!parserAvailable.getAsBoolean())return torrentStatus("stale");
                if(!context.equals(queryContext(id,key,query))||searchGuard.get()!=ScopedProxyRoute.SearchGuard.READY)return torrentStatus("stale");
                // Only commit a new generation once its outcome is known. A partial fresh result
                // replaces the old page, it never mixes IDs from different candidate stores.
                if(SearchResults.readyRows(found.rows)==0&&found.partial()&&found.authFailures==0&&
                    !found.accounting.linkAuth&&!"auth".equals(found.accounting.healthReason)&&
                    !"paused".equals(found.accounting.failureReason())&&!"not_found".equals(found.accounting.failureReason())&&
                    torrentCandidates.restore(old,lease,torrentScope(id,key),context)){
                    Map<String,Object> prior=torrentStatus(found.outcome(0));
                    prior.putAll(searchCounters(found));prior.put("retainedSearchId",old.lease.id);
                    prior.put("leaseRemainingMs",torrentCandidates.remaining(old.lease,torrentScope(id,key)));return prior;
                }
                Map<String,Object> out=torrentProjection(lease,torrentScope(id,key),found,false);
                if(found.recovery!=null&&out.get("items") instanceof List&&((List<?>)out.get("items")).isEmpty()){
                    synchronized(torrentCandidates){
                        if(torrentCandidates.current(lease,torrentScope(id,key))){
                            recoveryLease=lease;recoveryOffer=found.recovery;
                            out.put("recoverableSourceIds",new ArrayList<>(found.recovery.choices.keySet()));
                        }
                    }
                }
                if(retained!=null&&out.containsKey("items")&&((List<?>)out.get("items")).size()<TorrentCandidates.MAX_ROWS){
                    String token=phoneSearchContinuations.offer(retained,found);
                    if(!token.isEmpty()){out.put("moreToken",token);offered=true;}
                }
                return out;
            }catch(ParserSearch.NoSources e){Map<String,Object> m=torrentStatus(e.sources.total==0?"no_sources":"sources_disabled");m.put("enabledSources",e.sources.enabled);return m;}
            catch(ParserSearch.SourceBackoff e){Map<String,Object> m=torrentStatus("source_backoff");m.put("enabledSources",e.enabled);m.put("pausedSources",e.blocked);return m;}
            catch(ParserSearch.PauseUnknown e){return previousAfterFailure(torrentStatus("pause_unknown"),old,lease,id,key,query);}
            catch(ParserSearch.GroupFailure e){Map<String,Object> m=torrentStatus(e.code());m.put("detail",e.report.label());m.put("retryAfterSeconds",e.report.retryAfter);m.put("retryScope",e.report.sourceGroups?"groups":"service");
                if(e.report.sourceGroups)m.put("groupRetrySeconds",e.report.retryAfter);
                return e.report.count("auth")==0?previousAfterFailure(m,old,lease,id,key,query):m;}
            catch(ParserSearch.Busy e){return previousAfterFailure(torrentStatus("busy"),old,lease,id,key,query);}
            catch(ParserSearch.ApiAuthorization e){return torrentStatus("parser_auth");}
            catch(ParserSearch.ApiMalformed e){return torrentStatus("parser_malformed");}
            catch(java.net.SocketTimeoutException e){return previousAfterFailure(torrentStatus("timeout"),old,lease,id,key,query);}
            catch(ParserSearch.ApiError|ParserSearch.SearchError e){return previousAfterFailure(torrentStatus("search_error"),old,lease,id,key,query);}
            catch(Exception unavailable){return torrentStatus("search_error");}
            finally{if(retained!=null&&!offered)phoneSearchContinuations.remove(retained);}
        }
        Map<String,Object> torrentSearchSelected(String id,String key,String client,String search,String query,int source,
                String fingerprint,java.util.function.BooleanSupplier ownerLive){
            PlaybackCommandStore.Scope scope=torrentScope(id,key);
            TorrentCandidates.Lease lease=torrentCandidates.current(search,client,scope);
            if(lease==null||query==null||query.length()>120||lease.context.isEmpty()||
                !lease.context.equals(queryContext(id,key,query)))return torrentStatus("stale");
            String localKey=p.getString("managedParserKey","");
            java.util.function.BooleanSupplier live=()->ownerLive.getAsBoolean()&&parserAvailable.getAsBoolean()&&
                searchGuard.get()==ScopedProxyRoute.SearchGuard.READY&&torrentCandidates.current(lease,torrentScope(id,key))&&
                lease.context.equals(queryContext(id,key,query))&&localKey.equals(p.getString("managedParserKey",""));
            if(localKey.isEmpty()||!live.getAsBoolean())return torrentStatus("stale");
            ParserSearch.SelectedRecovery offer;String localIdentity;
            synchronized(torrentCandidates){
                if(lease!=recoveryLease||recoveryOffer==null||fingerprint==null)return torrentStatus("stale");
                localIdentity=recoveryOffer.choices.get(source);
                try{if(localIdentity==null||!fingerprint.equals(SavedSourceAlternate.scopedIdentity(localIdentity)))return torrentStatus("stale");}
                catch(Exception unavailable){return torrentStatus("stale");}
                offer=recoveryOffer;recoveryOffer=null;recoveryLease=null;
            }
            try{
                ParserSearch.Result found=offer.run(managedBase,localKey,query.trim(),source,localIdentity,live);
                if(!live.getAsBoolean())return torrentStatus("stale");
                Map<String,Object> out=torrentProjection(lease,torrentScope(id,key),found,true);
                if(out.containsKey("items"))out.put("selectedSourceId",source);
                return out;
            }catch(ParserSearch.SourceBackoff e){return torrentStatus("source_backoff");}
            catch(ParserSearch.PauseUnknown e){return torrentStatus("pause_unknown");}
            catch(ParserSearch.GroupFailure e){
                Map<String,Object> out=torrentStatus(e.code());out.put("retryAfterSeconds",e.report.retryAfter);
                out.put("retryScope",e.report.sourceGroups?"groups":"service");return out;
            }catch(ParserSearch.ApiAuthorization e){return torrentStatus(torrentCandidates.revoke(lease,torrentScope(id,key))?"parser_auth":"stale");}
            catch(ParserSearch.Busy e){return torrentStatus("busy");}
            catch(java.net.SocketTimeoutException e){return torrentStatus("timeout");}
            catch(ParserSearch.ApiError stale){return torrentStatus("stale");}
            catch(Exception unavailable){return torrentStatus("search_error");}
        }
        Map<String,Object> torrentMore(String id,String key,String client,String search,String token){
            PlaybackCommandStore.Scope scope=torrentScope(id,key);
            TorrentCandidates.Lease lease=torrentCandidates.current(search,client,scope);
            if(lease==null)return torrentStatus("stale");
            SearchContinuationRegistry.Lease retained=phoneSearchContinuations.take(id,client,token);
            if(retained==null)return torrentStatus("stale");
            boolean offered=false;
            try{
                if(searchGuard.get()!=ScopedProxyRoute.SearchGuard.READY)return torrentStatus("route_pending");
                ParserSearch.Continuation pending=retained.pending;
                if(pending==null||!retained.current())return torrentStatus("stale");
                ParserSearch.Result found=pending.resume(managedBase,p.getString("managedParserKey",""),retained::current);
                if(!retained.current())return torrentStatus("stale");
                Map<String,Object> out=torrentProjection(lease,torrentScope(id,key),found,true);
                if(out.containsKey("items")&&((List<?>)out.get("items")).size()<TorrentCandidates.MAX_ROWS){
                    String next=phoneSearchContinuations.offer(retained,found);
                    if(!next.isEmpty()){out.put("moreToken",next);offered=true;}
                }
                return out;
            }catch(ParserSearch.ApiAuthorization denied){
                return torrentStatus(torrentCandidates.revoke(lease,torrentScope(id,key))?"parser_auth":"stale");
            }catch(ParserSearch.Busy busy){return torrentStatus("busy");}
            catch(Exception unavailable){return torrentStatus("stale");}
            finally{if(!offered)phoneSearchContinuations.remove(retained);}
        }
        Map<String,Object> torrentProjection(TorrentCandidates.Lease lease,PlaybackCommandStore.Scope scope,ParserSearch.Result found,boolean resume){
            List<TorrentCandidates.Raw> input=TorrentCandidates.fromSearchRows(found.rows);
            TorrentCandidates.Projection selected=torrentCandidates.project(lease,scope,input,resume);
            if(selected==null)return torrentStatus("stale");
            Map<String,Object> out=torrentStatus(found.outcome(selected.items.size()));
            out.put("searchId",lease.id);out.put("leaseRemainingMs",torrentCandidates.remaining(lease,scope));out.put("items",selected.items);
            out.putAll(searchCounters(found));
            out.put("finalRejected",selected.rejected);out.put("finalDuplicates",selected.duplicates);
            out.put("truncated",selected.truncated+found.rows.length()-input.size());
            return out;
        }
        private Map<String,Object> searchCounters(ParserSearch.Result found){
            Map<String,Object> out=new LinkedHashMap<>();
            SearchResults.Projection a=found.accounting;
            out.put("input",a.input+found.rejectedScope);out.put("rejectedScope",found.rejectedScope);out.put("torrentRows",a.torrents);out.put("returned",found.rows.length());
            out.put("invalid",a.invalid);out.put("conversionFailed",a.failed);out.put("skipped",a.skipped);
            out.put("duplicates",a.duplicates());out.put("groups",found.groups);out.put("responded",found.responded);
            if(found.report!=null){
                out.put("groupStates",Arrays.asList(found.report.states));out.put("groupDetail",found.report.label());
                out.put("retryAfterSeconds",found.report.retryAfter);
                out.put("groupLimit",found.report.groupStatus());out.put("groupRetrySeconds",Math.max(0,found.report.groupRetry));
                out.put("serviceStatus",found.report.serviceStatus);out.put("serviceRetrySeconds",found.report.serviceRetry);
            }
            out.put("failureStage",a.failureStage());out.put("failureReason",a.failureReason());
            out.put("deferred",a.deferred);out.put("linkErrors",new LinkedHashMap<>(a.linkErrors));
            out.put("groupsPartial",found.groupsPartial());
            out.put("identityConflicts",a.identityConflicts);
            if(a.resolverLimited()){
                out.put("resolverStatus",found.resolverStatus());out.put("resolverRetrySeconds",a.resolverRetry);
            }
            out.put("pauseKnown",found.pausedSources>=0);
            out.put("timedOut",found.timedOut);out.put("enabledSources",found.enabledSources);out.put("pausedSources",found.pausedSources);
            return out;
        }
        Map<String,Object> tvFit(PlaybackCommandStore.Scope scope,String id,String key,Map<String,Object> media,boolean relay){
            if(scope==null||!id.equals(playbackSelected(p)))return TvFitAdvisor.assess(media,null,null,relay);
            Map<String,Object> clip=presence.playbackResult(id,key,scope.revision,scope.network);
            Map<String,Object> active;
            synchronized(playback){active=playback.active(scope,Presence.now());}
            // Playback scope includes network epoch, revision and pairing key.
            if(!scope.same(playbackScope(id,key,true))||!id.equals(playbackSelected(p)))
                return TvFitAdvisor.assess(media,null,null,relay);
            return TvFitAdvisor.assess(media,clip,active,relay);
        }
        private boolean currentTorrentSelection(TorrentSelection selection,String id,String key){
            if(Thread.currentThread().isInterrupted()||torrentSelection!=selection||!torrAvailable.getAsBoolean())return false;
            PlaybackCommandStore.Scope scope=torrentScope(id,key);
            return selection.scope.same(scope)&&torrentCandidates.selected(selection.search,selection.result,scope)==selection.candidate;
        }
        Map<String,Object> torrentMetadata(String id,String key,String search,String result,boolean start){
            // Single in-flight metadata action; a duplicate confirmation may not
            // race a missing-proof/re-add or first explicit ADD. No blocking UI lock.
            if(!torrentMetadataBusy.compareAndSet(false,true))return torrentStatus("busy");
            try{
                PlaybackCommandStore.Scope scope=torrentScope(id,key);if(scope==null)return torrentStatus("tv_upgrade");
                if(!torrAvailable.getAsBoolean())return torrentStatus("torrent_unready");
                TorrentCandidates.Candidate selected=torrentCandidates.selected(search,result,scope);
                if(selected==null)return torrentStatus("stale");
                TorrentSelection s=torrentSelection;
                TorrentLocalApi.Snapshot fresh;
                if(s==null||!s.matches(scope,search,result)){
                    if(!start)return torrentStatus("stale");
                    String pass=p.getString("tsPass","");
                    TorrentLocalApi api=new TorrentLocalApi(boundHost,18090,pass,()->accepting.getAsBoolean()&&
                        key.equals(p.getString("key."+id,""))&&pass.equals(p.getString("tsPass","")));
                    s=new TorrentSelection(scope,search,result,api,selected);torrentSelection=s;
                    // Retain attempted selection even on ambiguous lost ACK;
                    // a later operation will reconcile by read, not blind ADD.
                    final TorrentSelection attempt=s;
                    if(!currentTorrentSelection(attempt,id,key))return torrentStatus("stale");
                    fresh=api.add(selected,()->currentTorrentSelection(attempt,id,key));
                }else{
                    // Continuation can recreate the object while preserving its
                    // exact scoped ID, canonical magnet, title and size. Rebind
                    // that equivalent choice without issuing an initial ADD.
                    if(s.candidate!=selected){
                        if(torrentSelection!=s||torrentCandidates.selected(search,result,scope)!=selected||
                            !s.candidate.id.equals(selected.id)||!s.candidate.hash.equals(selected.hash)||
                            !s.candidate.magnet.equals(selected.magnet)||!s.candidate.title.equals(selected.title)||
                            s.candidate.size!=selected.size)return torrentStatus("stale");
                        TorrentSelection rebound=new TorrentSelection(scope,search,result,s.api,selected);
                        rebound.snapshot=s.snapshot;s=rebound;torrentSelection=rebound;
                    }
                    if(!currentTorrentSelection(s,id,key))return torrentStatus("stale");
                    try{fresh=s.api.read(selected.hash);}
                    catch(TorrentLocalApi.MissingTorrent missing){
                        if(torrentSelection==s)s.snapshot=null;
                        if(!start)return torrentStatus("metadata_error"); // refresh is read-only
                        if(!torrAvailable.getAsBoolean())return torrentStatus("torrent_unready");
                        final TorrentSelection attempt=s;
                        if(!currentTorrentSelection(attempt,id,key))return torrentStatus("stale");
                        // One new user-confirmed ADD only after this fresh exact
                        // lookup proved absence (not 401/503/nonempty 404/timeout).
                        fresh=s.api.add(selected,()->currentTorrentSelection(attempt,id,key));
                    }
                }
                if(!currentTorrentSelection(s,id,key))return torrentStatus("stale");
                s.snapshot=fresh;
                Map<String,Object> meta=fresh.view();
                if("files_ready".equals(meta.get("status")))meta.put("tvFit",tvFit(scope,id,key,null,true));
                return meta;
            }catch(Exception unavailable){return torrentStatus("metadata_error");}
            finally{torrentMetadataBusy.set(false);}
        }
        Map<String,Object> torrentPrepare(String id,String key,String search,String result,int index){
            PlaybackCommandStore.Scope scope=torrentScope(id,key);if(scope==null)return torrentStatus("tv_upgrade");
            TorrentSelection s=torrentSelection;
            if(s==null||!s.matches(scope,search,result)||torrentCandidates.selected(search,result,scope)!=s.candidate||s.snapshot==null)return torrentStatus("stale");
            if(!torrAvailable.getAsBoolean())return torrentStatus("torrent_unready");
            try{
                TorrentLocalApi.Snapshot fresh=s.api.read(s.candidate.hash);
                TorrentLocalApi.FileChoice initial=s.snapshot.choice(index),current=fresh.choice(index);
                if(initial==null||current==null||initial.bytes!=current.bytes||!initial.title.equals(current.title)||!initial.mime.equals(current.mime)||
                    torrentSelection!=s||torrentCandidates.selected(search,result,torrentScope(id,key))!=s.candidate)return torrentStatus("stale");
                PlaybackContent content=s.api.content(fresh,index);if(content==null)return torrentStatus("media_unavailable");
                synchronized(playback){
                    long now=Presence.now();
                    String token=playback.register(scope,new PlaybackCommandStore.Media(PlaybackCommandStore.Kind.TORRENT,"selected",current.title,Collections.emptySet(),content),now);
                    if(token==null)return torrentStatus("busy");
                    Map<String,Object> row=torrentStatus("ready");row.put("resultId",token);row.put("title",current.title);row.put("bytes",current.bytes);row.put("active",playback.active(scope,now));return row;
                }
            }catch(Exception unavailable){return torrentStatus("metadata_error");}
        }
        private boolean playbackAccess(String id,String key,PlaybackCommandStore.Scope scope,String sessionId,PlaybackCommandStore.Media media,long[] checked){
            try{
                if(!accepting.getAsBoolean()||!key.equals(p.getString("key."+id,""))||
                    diagnosticRevision()!=scope.revision||!presence.playbackCapable(id,key,scope.revision,scope.network))return false;
                long now=Presence.now();
                // NetworkSnapshot uses Android connectivity binder calls. Do
                // not query system networking or hash binding on each 32KiB.
                // Gateway closure already aborts all sockets on network change.
                if(now<checked[0]||now-checked[0]>=250){
                    if(diagnosticEpoch.getAsInt()!=scope.network)return false;checked[0]=now;
                }
                synchronized(playback){return playback.source(scope,sessionId,Presence.now())==media;}
            }catch(Exception closed){return false;}
        }
        // Owner-only local entry point (not exposed over HTTP). UI must prepare
        // an exact selected file/TV and then explicitly confirm the offer.
        Map<String,Object> preparePersonal(String id,String key,PersonalMediaLibrary.PlaybackFile file){
            PlaybackCommandStore.Scope scope=playbackScope(id,key,true);
            if(scope==null)return Collections.singletonMap("status","tv_unready");
            if(file==null||!file.permitted())return Collections.singletonMap("status","media_unavailable");
            synchronized(playback){
                long now=Presence.now();
                PlaybackHistoryStore history=playbackHistory;
                PlaybackHistory.Position resume=history!=null&&history.enabled()?history.find(file.historyKey()):null;
                String result=playback.register(scope,new PlaybackCommandStore.Media(PlaybackCommandStore.Kind.PERSONAL,
                    "personal",file.name,Collections.emptySet(),file,resume==null?0:resume.position),now);
                if(result==null)return Collections.singletonMap("status","busy");
                Map<String,Object> row=new HashMap<>();row.put("status","ready");row.put("resultId",result);
                row.put("title",file.name);row.put("mime",file.mime);row.put("bytes",file.size);
                row.put("active",playback.active(scope,now));
                if(resume!=null){row.put("resumePositionMs",resume.position);row.put("resumeDurationMs",resume.duration);}
                return row;
            }
        }
        Map<String,Object> offerPersonal(String id,String key,String command,String result,String replacement,boolean confirmed){
            return offerPersonal(id,key,command,result,replacement,0,confirmed);
        }
        Map<String,Object> offerPersonal(String id,String key,String command,String result,String replacement,long position,boolean confirmed){
            PlaybackCommandStore.Scope scope=playbackScope(id,key,true);
            if(scope==null)return Collections.singletonMap("status","tv_unready");
            synchronized(playback){
                long now=Presence.now();
                Map<String,Object> existing=playback.status(scope,command,now);
                if(!"unknown".equals(existing.get("status")))
                    return playback.offer(scope,command,result,0,replacement,position,confirmed,now);
                PlaybackCommandStore.Media selected=playback.resultMedia(scope,result,now);
                if(selected!=null&&selected.kind==PlaybackCommandStore.Kind.ONLINE)return OnlineOwnerSearch.status("unsupported_source");
                if(selected!=null&&selected.kind==PlaybackCommandStore.Kind.TORRENT&&
                    (!presence.torrentCapable(id,key,scope.revision,scope.network)||selected.content==null||!selected.content.permitted()))
                    return torrentStatus("tv_upgrade");
                if(position>0){
                    PlaybackCommandStore.Media media=selected;
                    PlaybackHistoryStore history=playbackHistory;
                    PlaybackHistory.Position resume=media!=null&&media.content!=null&&history!=null?history.find(media.content.historyKey()):null;
                    if(resume==null||resume.position!=position)return Collections.singletonMap("status","stale_resume");
                }
                return playback.offer(scope,command,result,0,replacement,position,confirmed,now);
            }
        }
        Map<String,Object> offerOnline(String id,String key,String command,String result,String replacement,int quality){
            PlaybackCommandStore.Scope scope=playbackScope(id,key,true);
            if(scope==null||!id.equals(playbackSelected(p)))return OnlineOwnerSearch.status("tv_unready");
            if(!presence.onlineCapable(id,key,scope.revision,scope.network))return OnlineOwnerSearch.status("tv_upgrade");
            if(!onlineAvailable.getAsBoolean())return OnlineOwnerSearch.status("online_unready");
            synchronized(playback){
                long now=Presence.now();
                Map<String,Object> existing=playback.status(scope,command,now);
                if(!"unknown".equals(existing.get("status")))return playback.offer(scope,command,result,quality,replacement,true,now);
                PlaybackCommandStore.Media media=playback.resultMedia(scope,result,now);
                if(media==null||media.kind!=PlaybackCommandStore.Kind.ONLINE||media.onlineDescriptor==null)return OnlineOwnerSearch.status("stale_result");
                return playback.offer(scope,command,result,quality,replacement,true,now);
            }
        }
        private Response playbackRequest(IHTTPSession req,String id,String key)throws Exception{
            if(req.getMethod()!=Method.GET||!req.getParms().isEmpty()||
                req.getQueryParameterString()!=null&&!req.getQueryParameterString().isEmpty())return deny();
            PlaybackCommandStore.Scope scope=playbackScope(id,key,false);
            if(scope==null||!Integer.toString(scope.revision).equals(req.getHeaders().get("x-rev")))return deny();
            String command=req.getHeaders().getOrDefault("x-playback-command","");
            String sid=req.getHeaders().getOrDefault("x-playback-session","");
            String path=req.getUri();
            if(path.equals("/playback/online")){
                if(req.getHeaders().containsKey("range")||!presence.onlineCapable(id,key,scope.revision,scope.network)||
                    !onlineAvailable.getAsBoolean()||!accepting.getAsBoolean())return deny();
                synchronized(playback){
                    PlaybackCommandStore.Media media=playback.source(scope,sid,Presence.now());
                    if(media==null||media.kind!=PlaybackCommandStore.Kind.ONLINE||media.onlineDescriptor==null)return deny();
                    Response r=json(media.onlineDescriptor);r.addHeader("Cache-Control","no-store");return r;
                }
            }
            if(path.equals("/playback/media")){
                PlaybackCommandStore.Media media;
                synchronized(playback){media=playback.source(scope,sid,Presence.now());}
                if(media==null||media.content==null||!media.content.permitted())return deny();
                MediaRange range=MediaRange.parse(req.getHeaders().get("range"),media.content.size());
                if(range==null){
                    Response invalid=newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE,"text/plain","Range unavailable");
                    invalid.addHeader("Content-Range","bytes */"+media.content.size());return invalid;
                }
                Runnable abort=BoundedHttpRunner.currentSocketAbort();
                if(abort==null)return deny();
                PlaybackStreams.Lease lease=playbackStreams.acquire(id,sid,abort);
                if(lease==null)return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","Media busy");
                try{
                    long[] checked={Presence.now()};
                    InputStream body=media.content.open(range,()->lease.live()&&playbackAccess(id,key,scope,sid,media,checked));
                    Response response=newFixedLengthResponse(range.partial?PARTIAL_CONTENT:OK,media.content.mime(),lease.wrap(body),range.length);
                    response.addHeader("Accept-Ranges","bytes");response.addHeader("Content-Encoding","identity");
                    response.addHeader("Cache-Control","no-store");
                    if(range.partial)response.addHeader("Content-Range",range.contentRange());
                    return response;
                }catch(Exception unavailable){lease.close();return deny();}
            }
            if(req.getHeaders().containsKey("range"))return deny();
            Map<String,Object> result;
            PlaybackContent historyContent=null;
            synchronized(playback){
                long now=Presence.now();
                switch(path){
                    case "/playback/claim":result=playback.claim(scope,command,now);result.put("reportSequenceVersion",1);result.put("renditionEvidenceVersion",1);result.put("bufferEvidenceVersion",1);break;
                    case "/playback/begin":{
                        Object previous=playback.active(scope,now).get("sessionId");
                        result=playback.begin(scope,command,sid,now);
                        if("loading".equals(result.get("status"))&&previous instanceof String&&!sid.equals(previous))
                            playbackStreams.invalidateSession(id,(String)previous);
                        break;
                    }
                    case "/playback/status":result=playback.status(scope,command,now);break;
                    case "/playback/report":{
                        String[] f=req.getHeaders().getOrDefault("x-playback-report","").split(":",-1);
                        if((f.length!=6&&f.length!=7)||!f[0].matches("playing|paused|ended|failed")||
                            !f[1].matches("[0-9]{1,9}")||!f[2].matches("[0-9]{1,9}")||
                            !f[3].matches("[0-9]{1,4}")||!f[4].matches("[0-9]{1,8}")||
                            !f[5].matches("|network|decode|access|unsupported|player|timeout")||
                            f.length==7&&!f[6].matches("[1-9][0-9]{0,17}"))return deny();
                        PlaybackCommandStore.Media selected=playback.reportSource(scope,sid,now);
                        result=playback.report(scope,sid,PlaybackCommandStore.State.valueOf(f[0].toUpperCase(Locale.ROOT)),
                            Long.parseLong(f[1]),Long.parseLong(f[2]),Integer.parseInt(f[3]),Integer.parseInt(f[4]),f[5],now,req.getHeaders().get("x-playback-timing"),f.length==7?Long.parseLong(f[6]):0,req.getHeaders().get("x-playback-rates"));
                        if(f[0].equals(result.get("status"))){
                            presence.recordPlayback(id,key,req.getRemoteIpAddress(),scope.revision,scope.network);
                            if(selected!=null)historyContent=selected.content;
                        }break;
                    }
                    case "/playback/control":result=playback.claimControl(scope,command,now);break;
                    case "/playback/control-result":{
                        String outcome=req.getHeaders().getOrDefault("x-result","");
                        if(!outcome.equals("applied")&&!outcome.equals("failed"))return deny();
                        result=playback.controlResult(scope,command,outcome.equals("applied"),now);break;
                    }
                    default:return deny();
                }
            }
            PlaybackHistoryStore history=playbackHistory;
            if(history!=null&&historyContent!=null)try{history.record(historyContent,result);}catch(RuntimeException ignored){}
            return json(new JSONObject(result).toString());
        }
        public Response serve(IHTTPSession req){
            // The connection limit must not be occupied by idle keep-alive
            // sockets from old TV clients (which create one TLS context/request).
            Response response=serveRequest(req);
            response.closeConnection(true);
            return response;
        }
        private Response serveRequest(IHTTPSession req){
            try{
                if(!accepting.getAsBoolean())return deny();
                boolean telemetry=req.getUri().equals("/telemetry")&&req.getMethod()==Method.POST;
                if(req.getMethod()!=Method.GET&&!telemetry)return deny();
                String id=req.getHeaders().getOrDefault("x-device","");
                if(!id.matches("[0-9a-f]{32}"))return deny();
                String key=req.getHeaders().getOrDefault("x-access","");
                if(req.getUri().equals("/enroll-probe")){
                    if(!req.getParms().isEmpty()||!Enrollment.ticketValid(p,id,key,System.currentTimeMillis()))return deny();
                    return json("{}");
                }
                if(req.getUri().equals("/enroll"))return enroll(key,id);
                int authority=Enrollment.authorize(p,id,key,System.currentTimeMillis());
                if(authority==0)return deny();
                if(authority==2){presence.forget(id);searchContinuations.cancelDevice(id);phoneSearchContinuations.cancelDevice(id);searchComparison.cancelTv(id);playbackStreams.invalidate(id);synchronized(playback){playback.invalidate(id,Presence.now());}}
                // Capture identity of the selected watch before processing this
                // request, so a response from an earlier A→B→A visit cannot win.
                Presence.ToolkitWatch watch=null;long received=0;
                if(req.getUri().equals("/profile")&&presence.toolkitWatching()){
                    received=Presence.now();watch=presence.toolkitRequest(id,key,req.getRemoteIpAddress(),received);
                }
                if(req.getUri().startsWith("/playback/"))return playbackRequest(req,id,key);
                if(req.getUri().startsWith("/tv-file/")){
                    if(req.getMethod()!=Method.GET||!req.getParms().isEmpty()||(req.getQueryParameterString()!=null&&!req.getQueryParameterString().isEmpty())||!key.equals(p.getString("key."+id,"")))return deny();
                    switch(req.getUri()){
                        case "/tv-file/offer":return json(new JSONObject(tvFiles.offer(id,key)).toString());
                        case "/tv-file/body":{
                            if(req.getHeaders().containsKey("range"))return deny();
                            TvFileShare.Open opened=tvFiles.open(id,key,req.getHeaders().get("x-file-ticket"),BoundedHttpRunner.currentSocketAbort());
                            PhoneTrace.log("phone.tv_file",3,opened==null?0:1,0);
                            if(opened==null)return deny();
                            Response response=newFixedLengthResponse(OK,opened.mime,opened.body,opened.size);
                            response.addHeader("Cache-Control","no-store");return response;
                        }
                        case "/tv-file/verify":{
                            boolean match=tvFiles.verify(id,key,req.getHeaders().get("x-file-ticket"),req.getHeaders().get("x-file-digest"));
                            PhoneTrace.log("phone.tv_file",4,match?1:0,0);return match?json("{}"):deny();
                        }
                        default:return deny();
                    }
                }
                if(req.getUri().equals("/diagnostic-lan")){
                    if(!req.getParms().isEmpty())return deny();
                    Runnable abort=BoundedHttpRunner.currentSocketAbort();
                    if(abort==null)return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","LAN_BUSY");
                    InputStream stream=lanProbe.open(abort,()->accepting.getAsBoolean()&&key.equals(p.getString("key."+id,"")));
                    if(stream==null)return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","LAN_BUSY");
                    Response result=newFixedLengthResponse(OK,"application/octet-stream",stream,dev.hck.diag.LanProbe.BYTES);
                    result.addHeader("Cache-Control","no-store");
                    return result;
                }
                // Scoped local telemetry from the supported built-in online player.
                // No media relay/download or content URL is involved.
                if(req.getUri().startsWith("/content-attempt/")){
                    if(req.getMethod()!=Method.GET||!req.getParms().isEmpty()||!key.equals(p.getString("key."+id,"")))return deny();
                    int revision=diagnosticRevision(),epoch=diagnosticEpoch.getAsInt();
                    if(revision<=0||epoch<=0||!Integer.toString(revision).equals(req.getHeaders().get("x-rev")))return deny();
                    String value=req.getHeaders().getOrDefault("x-result","");
                    if(req.getUri().equals("/content-attempt/start")){
                        if(!onlineAvailable.getAsBoolean()||!value.matches("1:1|2:2"))return deny();
                        String token=presence.startContent(id,key,revision,epoch,value.charAt(0)-'0',value.charAt(2)-'0');
                        if(token==null)return deny();
                        ContentPlaybackEvidence sample=presence.contentAttempt(id);
                        if(sample!=null&&token.equals(sample.token))PhoneTrace.log("phone.content_attempt",sample.attemptId,1,0);
                        return json(new JSONObject().put("attempt",token).toString());
                    }
                    if(req.getUri().equals("/content-attempt/result")){
                        if(!value.matches("[a-f0-9]{32}:[1-5]:[0-9]{1,2}:[0-9]{1,5}:[0-9]{1,5}:[0-9]{1,5}:[0-9]{1,2}:[0-9]{1,3}:[0-9]{1,5}"))return deny();
                        String[] parts=value.split(":");int[] n=new int[8];for(int i=0;i<8;i++)n[i]=Integer.parseInt(parts[i+1]);
                        ContentPlaybackEvidence sample=presence.contentAttempt(id);
                        if(sample==null||!sample.finish(key,parts[0],revision,epoch,n[0],n[1],n[2],n[3],n[4],n[5],n[6],n[7],Presence.now()))return deny();
                        PhoneTrace.log("phone.content_attempt",sample.attemptId,n[0]+1,n[7]);
                        PhoneTrace.log("phone.content_stages",sample.attemptId,n[1],sample.format);
                        if(n[0]<=2)PhoneTrace.log("phone.content_size",sample.attemptId,n[3],n[4]);
                        if(n[0]==3)PhoneTrace.log("phone.content_error",sample.attemptId,n[5],n[6]);
                        return json("{}");
                    }
                    return deny();
                }
                if(req.getUri().startsWith("/diagnostic-playback/")){
                    if(diagnosticMedia==null||!req.getParms().isEmpty()||!key.equals(p.getString("key."+id,"")))return deny();
                    String value=req.getHeaders().getOrDefault("x-result","");
                    if(req.getUri().equals("/diagnostic-playback/start")){
                        if(!value.matches("360|1080|2160|360:benchmark1"))return deny();
                        boolean benchmark=value.equals("360:benchmark1");
                        String token=presence.startPlayback(id,key,benchmark?360:Integer.parseInt(value),diagnosticRevision(),diagnosticEpoch.getAsInt(),benchmark);
                        PlaybackEvidence started=presence.playbackAttempt(id);
                        if(token!=null&&started!=null&&token.equals(started.token))PhoneTrace.log("phone.diag_attempt",started.attemptId,1,0);
                        return token==null?deny():json(new JSONObject().put("attempt",token).toString());
                    }
                    if(req.getUri().equals("/diagnostic-playback/result")){
                        if(value.matches("[0-9a-f]{32}:b1:[0-9]{1,5}:[0-9]{1,5}:[0-9]{1,3}:[0-9]{1,5}:(-1|[0-9]{1,8})")){
                            String[] m=value.split(":");PlaybackEvidence attempt=presence.playbackAttempt(id);
                            if(attempt==null||!attempt.context(diagnosticRevision(),diagnosticEpoch.getAsInt())||
                                !attempt.finishBenchmark(key,m[0],Integer.parseInt(m[2]),Integer.parseInt(m[3]),
                                    Integer.parseInt(m[4]),Integer.parseInt(m[5]),Integer.parseInt(m[6]),Presence.now()))return deny();
                            PhoneTrace.log("phone.diag_playback",360,1,Integer.parseInt(m[2]));
                            return json("{}");
                        }
                        if(!value.matches("[0-9a-f]{32}:[1-5]:[0-9]{1,5}"))return deny();
                        String[] parts=value.split(":");
                        PlaybackEvidence attempt=presence.playbackAttempt(id);
                        int outcome=Integer.parseInt(parts[1]),frames=Integer.parseInt(parts[2]);
                        if(attempt==null||!attempt.context(diagnosticRevision(),diagnosticEpoch.getAsInt())||
                            !attempt.finish(key,parts[0],outcome,frames,Presence.now()))return deny();
                        PhoneTrace.log("phone.diag_playback",attempt.height,outcome,frames);
                        PhoneTrace.log("phone.diag_attempt",attempt.attemptId,outcome+1,Math.min(45000,Math.max(0,Presence.now()-attempt.started)));
                        return json("{}");
                    }
                    return deny();
                }
                if(req.getUri().startsWith("/diagnostic-media/")){
                    String name=req.getUri().substring("/diagnostic-media/".length());
                    if(diagnosticMedia==null||!dev.hck.diag.DiagnosticMedia.allowed(name)||!req.getParms().isEmpty())return deny();
                    String attemptToken=req.getHeaders().getOrDefault("x-result","");
                    PlaybackEvidence attempt=attemptToken.isEmpty()?null:presence.playbackAttempt(id);
                    if(!attemptToken.isEmpty()&&(attempt==null||!attempt.context(diagnosticRevision(),diagnosticEpoch.getAsInt())||
                        !attempt.permits(key,attemptToken,name,Presence.now())))return deny();
                    long start=System.nanoTime();
                    try{
                        byte[] data=dev.hck.diag.DiagnosticMedia.read(diagnosticMedia.open(name),dev.hck.diag.DiagnosticMedia.MAX_BYTES);
                        Response r=newFixedLengthResponse(OK,dev.hck.diag.DiagnosticMedia.mime(name),new ByteArrayInputStream(data),data.length);
                        r.addHeader("Cache-Control","no-store");
                        if(attempt!=null)attempt.delivered(key,attemptToken,name,Presence.now());
                        PhoneTrace.log("phone.diag_media",dev.hck.diag.DiagnosticMedia.kind(name),(System.nanoTime()-start)/1000000,200);
                        return r;
                    }catch(IOException bad){
                        PhoneTrace.log("phone.diag_media",dev.hck.diag.DiagnosticMedia.kind(name),0,503);
                        return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","Diagnostic unavailable");
                    }
                }
                if(telemetry){
                    if(PhoneTrace.files==null)return deny();
                    int size=Integer.parseInt(req.getHeaders().getOrDefault("content-length","0"));
                    if(size<=0||size>24576)return deny();
                    Map<String,String> body=new HashMap<>();req.parseBody(body);
                    JSONArray batch=new JSONArray(body.getOrDefault("postData","[]"));
                    if(batch.length()>128)return deny();
                    if(batch.length()==0){String token=req.getHeaders().get("x-result");
                        if(token==null||!token.matches("[1-9][0-9]{0,14}")||!PhoneTrace.traceComplete(id,Long.parseLong(token)))return deny();
                        return json(new JSONObject().put("accepted",0).toString());
                    }
                    List<String> rows=new ArrayList<>();
                    for(int i=0;i<batch.length();i++)rows.add(batch.getString(i));
                    dev.hck.diag.Journal.appendRemote(PhoneTrace.files,PhoneTrace.slot(p,id),rows);
                    for(String row:rows)presence.recordLan(id,key,row);
                    return json(new JSONObject().put("accepted",batch.length()).toString());
                }
                final boolean searchRequest=req.getUri().equals("/search");
                String searchTraceHeader=searchRequest?req.getHeaders().getOrDefault("x-node01-search-trace",""):"";
                int searchTrace=searchTraceHeader.matches("[1-9][0-9]{0,8}")?Integer.parseInt(searchTraceHeader):0;
                long searchArrived=System.nanoTime();
                if(searchTrace>0)PhoneTrace.log("phone.search_trace",searchTrace,1,0);
                if(watch!=null){
                    watch=presence.recordProfileAndWatch(watch,id,key,req.getRemoteIpAddress(),req.getHeaders().get("x-node01-client-code"),received);
                }else if(Arrays.asList("/profile","/ack","/search").contains(req.getUri()))
                    presence.record(id,key,req.getRemoteIpAddress(),req.getHeaders().get("x-node01-client-code"));
                // Capture one exact preferences value. Status, ACK, and search
                // do not need to allocate the complete plugin tree on every call.
                String profileRaw=p.getString("config","{}");
                ProfileReadCache.Header header=profileReads.header(profileRaw);
                boolean online=onlineAvailable.getAsBoolean();
                if(req.getUri().startsWith("/online/")){
                    if(!online){PhoneTrace.log("phone.online_request",dev.hck.diag.Journal.onlineRoute(req.getUri().substring(7)),0,503);return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","Online unavailable");}
                    long ts=System.nanoTime();String route=req.getUri().substring(7);int kind=dev.hck.diag.Journal.onlineRoute(route);
                    try{Response result=json(OnlineRelay.fetch(ManagedRuntime.ONLINE_BASE,route,req.getQueryParameterString(),onlineLocalAccess.get()).toString());PhoneTrace.log("phone.online_request",kind,(System.nanoTime()-ts)/1000000,200);return result;}
                    catch(SocketTimeoutException timeout){PhoneTrace.log("phone.online_request",kind,(System.nanoTime()-ts)/1000000,504);return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","ONLINE_TIMEOUT");}
                    catch(OnlineRelay.Busy busy){PhoneTrace.log("phone.online_request",kind,(System.nanoTime()-ts)/1000000,429);return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","ONLINE_BUSY");}
                    catch(Exception unavailable){PhoneTrace.log("phone.online_request",kind,(System.nanoTime()-ts)/1000000,503);return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","Online unavailable");}
                }
                int rev=header.revision;
                if(req.getUri().equals("/search-more")){
                    if(!req.getParms().isEmpty()||(req.getQueryParameterString()!=null&&!req.getQueryParameterString().isEmpty())||
                        rev<=0||!Integer.toString(rev).equals(req.getHeaders().get("x-rev"))||
                        !key.equals(p.getString("key."+id,"")))return deny();
                    SearchContinuationRegistry.Lease lease=searchContinuations.take(id,req.getHeaders().getOrDefault("x-node01-search-more",""));
                    if(lease==null)return deny();
                    boolean offered=false;
                    try{
                        ParserSearch.Result result=lease.pending.resume(managedBase,p.getString("managedParserKey",""),lease::current);
                        if(!lease.current())return deny();
                        Response response=searchResponse(result);
                        String next=searchContinuations.offer(lease,result);
                        if(!next.isEmpty()){
                            response.addHeader("X-Node01-Search-More",next);offered=true;
                        }
                        return response;
                    }catch(Exception failure){return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","SEARCH_MORE_UNAVAILABLE");}
                    finally{if(!offered)searchContinuations.remove(lease);}
                }
                if(searchRequest){
                    long ts=System.nanoTime();
                    try{Response response=search(header.managedParser,p.getString("managedParserKey",""),req,searchTrace,id,key,profileRaw,rev);PhoneTrace.log("phone.search",response.getStatus().getRequestStatus(),(System.nanoTime()-ts)/1000000,0);return response;}
                    finally{if(searchTrace>0)PhoneTrace.log("phone.search_trace",searchTrace,2,Math.min(100000,(System.nanoTime()-searchArrived)/1000000));}
                }
                if(req.getUri().equals("/ack")){
                    int n=Integer.parseInt(req.getHeaders().get("x-rev"));
                    String result=req.getHeaders().get("x-result");
                    if(n==rev && Arrays.asList("ok","pending","error").contains(result)){
                        presence.ack(id,key,n,result);
                        p.edit().putString("ack."+id,n+":"+result).apply();
                    }
                    return json("{}");
                }
                if(!req.getUri().equals("/profile"))return deny();
                presence.profile(id,key,req.getRemoteIpAddress());
                int profileEpoch=diagnosticEpoch.getAsInt();
                if(watch!=null)presence.observeToolkit(watch,req.getHeaders().get("x-node01-client-code"),header.revision,profileEpoch,received);
                presence.playbackCapability(id,key,header.revision,profileEpoch,
                    "1".equals(req.getHeaders().get("x-node01-playback-capability")),"1".equals(req.getHeaders().get("x-node01-torrent-capability")),
                    "1".equals(req.getHeaders().get("x-node01-online-capability")));
                boolean torr=torrAvailable.getAsBoolean();
                String last=req.getHeaders().getOrDefault("x-result","");
                boolean hadOnline=last.equals("online")||last.startsWith("online.");
                boolean hadTorr=!last.endsWith(".no-torr"); // old client assumes its last TorrServer was available
                boolean contentCapable="1".equals(req.getHeaders().get("x-node01-content-capability"));
                boolean moreCapable="1".equals(req.getHeaders().get("x-node01-search-capability"));
                long traceRequest=PhoneTrace.traceOffer(id);
                if(Integer.toString(rev).equals(req.getHeaders().get("x-rev"))&&online==hadOnline&&torr==hadTorr&&(diagnosticMedia!=null)==last.contains(".diag.")&&(!contentCapable||last.contains(".content."))&&(!moreCapable||last.contains(".more."))){
                    JSONObject unchanged=new JSONObject();if(traceRequest>0)unchanged.put("traceRequest",traceRequest);
                    if(contentCapable)unchanged.put("contentEvidence",true);
                    if(moreCapable)unchanged.put("searchContinuation",true);
                    return json(unchanged.toString());
                }
                // Full profile is request-local. No projected settings or plugin
                // arrays are shared across authenticated TV clients.
                JSONObject profile=profileReads.full(profileRaw);
                profile.put("online",online);
                profile.put("diagnosticMedia",diagnosticMedia!=null);
                if(contentCapable)profile.put("contentEvidence",true);else profile.remove("contentEvidence");
                if(moreCapable)profile.put("searchContinuation",true);else profile.remove("searchContinuation");
                profile.remove("apiKey");
                profile.put("parser",header.managedParser?managedBase:"");
                profile.put("embedded",true);profile.remove("torr");
                ProfileProjection.apply(profile,id,online);
                if(traceRequest>0)profile.put("traceRequest",traceRequest);
                profile.put("torr",torr?"http://"+boundHost+":18090":"").put("pass",torr?p.getString("tsPass",""):"");
                return json(profile.toString());
            }catch(Exception ex){return newFixedLengthResponse(BAD_REQUEST,"text/plain","Request unavailable");}
        }
        Response search(boolean managedParser,String key,IHTTPSession req)throws Exception{
            return search(managedParser,key,req,0,"","","",0);
        }
        private Response searchResponse(ParserSearch.Result result){
            Response response=json(result.rows.toString());
            SearchResults.Projection a=result.accounting;
            if(result.identityRejected()){
                response.addHeader("X-Node01-Failure-Stage","link");
                response.addHeader("X-Node01-Failure-Reason","identity_conflict");
            }else if(a.hasFailure()){
                response.addHeader("X-Node01-Failure-Stage",a.failureStage());response.addHeader("X-Node01-Failure-Reason",a.failureReason());
                response.addHeader("X-Node01-Deferred",Integer.toString(a.deferred));
                response.addHeader("X-Node01-Resolve-Failed",Integer.toString(a.failed));
            }
            if(result.groupsPartial())response.addHeader("X-Node01-Search-Partial",result.responded+"/"+result.groups);
            if(result.report!=null){
                String code=result.report.groupStatus();
                if(!code.isEmpty()){
                    response.addHeader("X-Node01-Group-Status",code);
                    if(result.report.groupRetry>0)response.addHeader("X-Node01-Group-Retry",Integer.toString(result.report.groupRetry));
                }
                if(!result.report.serviceStatus.isEmpty()){
                    response.addHeader("X-Node01-Service-Status",result.report.serviceStatus.equals("local_rate_limit")?"429":"503");
                    if(result.report.serviceRetry>0)response.addHeader("X-Node01-Service-Retry",Integer.toString(result.report.serviceRetry));
                }
                if(result.report.retryAfter>0)response.addHeader("Retry-After",Integer.toString(result.report.retryAfter));
            }
            if(result.accounting.resolverLimited()){
                response.addHeader("X-Node01-Link-Status",Integer.toString(result.accounting.resolverCode));
                if(result.accounting.resolverRetry>0)response.addHeader("X-Node01-Link-Retry",Integer.toString(result.accounting.resolverRetry));
            }
            return response;
        }
        Response search(boolean managedParser,String key,IHTTPSession req,int trace,String id,String tvKey,String profileRaw,int rev)throws Exception{
            String base=managedBase,q=req.getParms().get("query");
            String group=req.getHeaders().getOrDefault("x-node01-search-continuation","");
            if(!id.isEmpty())searchContinuations.supersede(id,group.matches("[0-9a-f]{32}")?group:"");
            if(!managedParser||q==null||q.length()>256||q.isEmpty())return deny();
            long started=System.nanoTime();
            SearchComparison.Window comparison=searchComparison.armed()?searchComparison.beginTv(id,comparisonScope(id,tvKey),q,
                req.getParms().get("type"),req.getParameters().getOrDefault("categories",Collections.emptyList())):null;
            Map<String,Object> comparisonResult=new HashMap<>();
            if(key.isEmpty()||!parserAvailable.getAsBoolean()){
                comparisonResult.put("status","parser_unready");
                if(comparison!=null)searchComparison.finishTv(comparison,comparisonScope(id,tvKey),comparisonResult);
                lastSearch="Локальный Prowlarr не готов";
                PhoneTrace.log("phone.search_result",1,-1,0);
                return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","Parser unavailable");
            }
            SearchContinuationRegistry.Lease lease=null;
            boolean offered=false;
            try{
                ScopedProxyRoute.SearchGuard guard=searchGuard.get();
                if(guard!=ScopedProxyRoute.SearchGuard.READY){
                    comparisonResult.put("status","route_pending");
                    if(!id.isEmpty())searchContinuations.cancelDevice(id);
                    lastSearch=guard==ScopedProxyRoute.SearchGuard.RESTORED?
                        "Старое подключение восстановлено. Повторите поиск.":"Подключение не подтверждено. Откройте проверку поиска в NODE01.";
                    PhoneTrace.log("phone.search_result",guard==ScopedProxyRoute.SearchGuard.RESTORED?10:11,-1,(System.nanoTime()-started)/1000000);
                    return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain",guard==ScopedProxyRoute.SearchGuard.RESTORED?
                        "ROUTE_RESTORED":"ROUTE_PENDING");
                }
                int epoch=diagnosticEpoch.getAsInt();
                ParserSearch.RoutePolicy route=null;
                if(!id.isEmpty()&&group.matches("[0-9a-f]{32}")&&rev>0&&epoch>0&&
                    Integer.toString(rev).equals(req.getHeaders().get("x-rev"))&&tvKey.equals(p.getString("key."+id,""))){
                    route=continuationDirect.getAsBoolean()?ParserSearch.directPolicy(continuationDirect):continuationManaged.get();
                }
                if(route!=null){
                    final ParserSearch.RoutePolicy pinnedRoute=route;
                    final String profileFingerprint=ParserSearch.fingerprint(profileRaw),tvFingerprint=ParserSearch.fingerprint(tvKey),
                        parserFingerprint=ParserSearch.fingerprint(key);
                    lease=searchContinuations.begin(id,group,()->{
                        try{return accepting.getAsBoolean()&&parserAvailable.getAsBoolean()&&diagnosticEpoch.getAsInt()==epoch&&
                            profileFingerprint.equals(ParserSearch.fingerprint(p.getString("config","{}")))&&
                            tvFingerprint.equals(ParserSearch.fingerprint(p.getString("key."+id,"")))&&
                            parserFingerprint.equals(ParserSearch.fingerprint(p.getString("managedParserKey","")))&&pinnedRoute.live();}
                        catch(Exception unavailable){return false;}
                    });
                }else if(!id.isEmpty())searchContinuations.cancelDevice(id);
                ParserSearch.Result result=lease==null?ParserSearch.searchTraced(base,key,q,req.getParms().get("type"),
                    req.getParameters().getOrDefault("categories",Collections.emptyList()),trace):
                    ParserSearch.searchRetained(base,key,q,req.getParms().get("type"),
                        req.getParameters().getOrDefault("categories",Collections.emptyList()),trace,route);
                lastSearch=result.status;
                if(comparison!=null){
                    comparisonResult.putAll(searchCounters(result));
                    comparisonResult.put("status",result.outcome(result.rows.length()));
                }
                PhoneTrace.log("phone.search_result",result.partial()?6:0,result.rows.length(),(System.nanoTime()-started)/1000000);
                PhoneTrace.log("phone.search_groups",result.groups,result.responded,result.timedOut);
                Response response=searchResponse(result);
                if(lease!=null){
                    String token=searchContinuations.offer(lease,result);
                    if(!token.isEmpty()){response.addHeader("X-Node01-Search-More",token);offered=true;}
                }
                return response;
            }catch(ParserSearch.PauseUnknown e){
                comparisonResult.put("status","pause_unknown");lastSearch="Статус пауз неизвестен. Обновите состояние источников: поиск не отправлен.";
                return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","PAUSE_UNKNOWN");
            }catch(ParserSearch.GroupFailure e){
                comparisonResult.put("status",e.code());lastSearch=e.report.label();
                Response response=newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain",e.code().toUpperCase(Locale.ROOT));
                if(e.report.retryAfter>0)response.addHeader("Retry-After",Integer.toString(e.report.retryAfter));
                return response;
            }catch(ParserSearch.NoSources e){
                comparisonResult.put("status",e.sources.total==0?"no_sources":"sources_disabled");
                comparisonResult.put("enabledSources",e.sources.enabled);
                lastSearch=e.sources.label();
                PhoneTrace.log("phone.search_result",2,-1,(System.nanoTime()-started)/1000000);
                return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","NO_SOURCES");
            }catch(ParserSearch.SourceBackoff e){
                comparisonResult.put("status","source_backoff");comparisonResult.put("enabledSources",e.enabled);comparisonResult.put("pausedSources",e.blocked);
                lastSearch=e.label();
                PhoneTrace.log("phone.search_result",9,-1,(System.nanoTime()-started)/1000000);
                return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","SOURCE_BACKOFF");
            }catch(ParserSearch.Busy e){
                comparisonResult.put("status","busy");
                lastSearch="Поиск занят другими запросами · повторите позже";
                PhoneTrace.log("phone.search_result",3,-1,(System.nanoTime()-started)/1000000);
                return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","SEARCH_BUSY");
            }catch(ParserSearch.ApiTimeout e){
                comparisonResult.put("status","timeout");
                lastSearch="Локальный API Prowlarr не ответил на проверку источников";
                PhoneTrace.log("phone.search_result",7,-1,(System.nanoTime()-started)/1000000);
                return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","SEARCH_API_TIMEOUT");
            }catch(ParserSearch.ApiAuthorization e){
                comparisonResult.put("status","parser_auth");
                lastSearch="Локальный Prowlarr отклонил доступ. Проверьте настройки службы.";
                PhoneTrace.log("phone.search_result",12,-1,(System.nanoTime()-started)/1000000);
                return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","SEARCH_API_AUTH");
            }catch(ParserSearch.ApiMalformed e){
                comparisonResult.put("status","parser_malformed");
                lastSearch="Prowlarr вернул непонятный формат ответа. Повторите проверку позже.";
                PhoneTrace.log("phone.search_result",13,-1,(System.nanoTime()-started)/1000000);
                return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","SEARCH_API_FORMAT");
            }catch(ParserSearch.ApiError e){
                comparisonResult.put("status","search_error");
                lastSearch="Локальный API Prowlarr не вернул корректный список источников";
                PhoneTrace.log("phone.search_result",8,-1,(System.nanoTime()-started)/1000000);
                return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","SEARCH_API_ERROR");
            }catch(ParserSearch.SourcesTimeout e){
                comparisonResult.put("status","timeout");comparisonResult.put("groups",e.groups);comparisonResult.put("responded",0);comparisonResult.put("timedOut",e.timedOut);
                lastSearch="Поисковый API не вернул ни одной группы результатов вовремя";
                PhoneTrace.log("phone.search_result",4,-1,(System.nanoTime()-started)/1000000);
                PhoneTrace.log("phone.search_groups",e.groups,0,e.timedOut);
                return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","SEARCH_TIMEOUT");
            }catch(Exception e){
                comparisonResult.put("status","search_error");
                if(e instanceof ParserSearch.SearchError)PhoneTrace.log("phone.search_groups",((ParserSearch.SearchError)e).groups,0,0);
                lastSearch="Ошибка поискового API Prowlarr";
                PhoneTrace.log("phone.search_result",5,-1,(System.nanoTime()-started)/1000000);
                return newFixedLengthResponse(SERVICE_UNAVAILABLE,"text/plain","SEARCH_ERROR");
            }finally{
                if(!offered)searchContinuations.remove(lease);
                if(comparison!=null)searchComparison.finishTv(comparison,comparisonScope(id,tvKey),comparisonResult);
            }
        }
    }
}
