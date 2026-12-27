package dev.hck.homecinema;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** Optional second HTTPS socket, not a separate process or scheduled worker.
 * Its lifecycle is driven by the existing Hub supervisor tick. */
final class PanelManager {
    private static PanelSessions sharedSessions;
    private static NodeDrop sharedDrop;
    private static DropQueueInbox sharedQueue;
    private final Context app;
    private final SharedPreferences prefs;
    private final PanelSessions sessions;
    private final NodeDrop drop;
    private final DropQueueInbox queue;
    private final PanelHttp.Backend backend;
    private volatile PanelHttp listener;
    private volatile String status="Выключена",url="",fingerprint="";
    private String observed="";
    private boolean observedEnabled;
    private long lastAttempt,certExpires,issuedMono=-1;
    private int attempts;
    PanelManager(Context context,PanelHttp.Backend backend){
        app=context.getApplicationContext();prefs=Hub.prefs(app);this.backend=backend;
        sessions=sessions(app);drop=drop(app);queue=queue(app);
    }
    static synchronized PanelSessions sessions(Context context){
        if(sharedSessions==null)sharedSessions=new PanelSessions(store(Hub.prefs(context.getApplicationContext())));
        return sharedSessions;
    }
    static synchronized NodeDrop drop(Context c){
        if(sharedDrop==null)sharedDrop=new NodeDrop(new File(c.getApplicationContext().getFilesDir(),"node-drop"));
        return sharedDrop;
    }
    static synchronized DropQueueInbox queue(Context c){
        if(sharedQueue==null)sharedQueue=new DropQueueInbox(new File(c.getApplicationContext().getFilesDir(),"node-drop-queue"));
        return sharedQueue;
    }
    NodeDrop.Consent issueDrop(long limit){return ready()?drop.issue(limit):null;}
    static PanelSessions.Store store(SharedPreferences prefs){
        return new PanelSessions.Store(){
            public String load(){return prefs.getString("panel.sessions","");}
            public boolean save(String value){return prefs.edit().putString("panel.sessions",value).commit();}
        };
    }
    static boolean enabled(Context c){return Hub.prefs(c).getBoolean("panelEnabled",false);}
    boolean ready(){PanelHttp h=listener;return h!=null&&h.isAlive()&&prefs.getBoolean("panelEnabled",false);}
    Map<String,Object> info(){
        Map<String,Object> result=new HashMap<>();
        result.put("panelEnabled",prefs.getBoolean("panelEnabled",false));result.put("panelReady",ready());
        result.put("panelStatus",status);result.put("panelUrl",ready()?url:"");result.put("panelFingerprint",fingerprint);
        result.put("panelClients",sessions.count());result.putAll(drop.info());return result;
    }
    PanelSessions.Pairing pairing(boolean admin){
        if(!ready())return null;
        return sessions.issue(admin);
    }
    boolean revoke(){drop.cancel();queue.cancel();PanelHttp h=listener;if(h!=null){h.cancelCast();h.cancelRemote();}return sessions.revokeAll();}
    File certificate(){File f=PanelIdentity.rootFile(app);return ready()&&f.isFile()?f:null;}
    void retry(){attempts=0;lastAttempt=0;}
    void sync(String local){
        boolean enabled=prefs.getBoolean("panelEnabled",false);
        if(!observed.equals(local)||observedEnabled!=enabled){
            close();observed=local;observedEnabled=enabled;retry();sessions.clearPair();
        }
        if(!enabled){status="Выключена";return;}
        if(local.isEmpty()){status="Ожидаем домашнюю сеть";return;}
        long now=SystemClock.elapsedRealtime(),wall=System.currentTimeMillis();
        boolean alive=ready();
        PanelHttp current=listener;if(current!=null){current.expireCast();current.expireRemote();queue.expire();}
        // Keep a valid TLS listener stable during an explicitly authorized large upload.
        // Expiry, network change, disabling or revocation still closes/cancels as before.
        if(alive&&certExpires>wall&&(drop.transferActive()||queue.transferActive()))return;
        if(!PanelRenewal.needsRenewal(alive,certExpires,wall,issuedMono,now))return;
        // Never discard a still-valid listener merely because a renewal attempt
        // is deferred or the CA cannot issue a new leaf.
        if(alive&&certExpires<=wall){close();alive=false;}
        if(attempts>=3){status=alive?"HTTPS работает · продление сертификата не удалось":"Не удалось запустить HTTPS панели · повторите вручную";return;}
        if(lastAttempt!=0&&now-lastAttempt<30000)return;
        lastAttempt=now;attempts++;status=alive?"Продлеваем сертификат HTTPS":"Готовим отдельный HTTPS";
        PanelHttp candidate=null;
        int stage=1;
        try{
            PanelIdentity identity=PanelIdentity.create(app,local);
            fingerprint=identity.fingerprint;stage=2;
            close(); // Existing listener kept if identity creation failed.
            candidate=new PanelHttp(local,PanelHttp.PORT,sessions,backend,name->app.getAssets().open("panel/"+name),drop,queue);
            candidate.makeSecure(identity.tls.getServerSocketFactory(),new String[]{"TLSv1.2"});
            candidate.start(3000,true);
            if(!prefs.getBoolean("panelEnabled",false)||!backend.available()){candidate.stop();status="Выключена";return;}
            listener=candidate;certExpires=identity.expiresAt;issuedMono=SystemClock.elapsedRealtime();url="https://"+local+":"+PanelHttp.PORT+"/panel/";status="Доступна по HTTPS";PhoneTrace.log("phone.panel_tls",1,0,0);retry();
        }catch(Exception e){
            if(candidate!=null)candidate.stop();
            status=stage==1?"Не удалось создать сертификат панели":"Не удалось открыть порт HTTPS панели";
            PhoneTrace.log("phone.panel_tls",0,stage,0);
        }
    }
    void close(){
        drop.cancel();queue.cancel();
        PanelHttp old=listener;listener=null;url="";
        if(old!=null){old.cancelCast();old.shutRemote();old.stop();}
    }
}
