package dev.hck.tv;
import android.app.*;
import android.os.*;
import android.webkit.*;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import org.json.*;
import dev.hck.diag.ActionTrace;

public class Cinema extends Activity {
    private static final String ORIGIN="http://localhost";
    private final TvHubNavigation hubNavigation=new TvHubNavigation();
    private volatile String pendingOnline;
    private volatile long onlineDeadline;
    private volatile boolean onlineLoading;
    private Link.PlaybackStart ownerOnlineSession;
    private WebView ownerOnlineView;
    private boolean ownerOnlineProven;
    private dev.hck.diag.PlaybackTiming ownerOnlineTiming;
    private String ownerControlId;
    private final Runnable ownerControlTimeout=()->finishOwnerControl(false);
    static boolean deliverOnlineControl(String id){
        Cinema c=resumed.get();return c!=null&&c.queueOwnerControl(id);
    }
    private boolean queueOwnerControl(String id){
        Link.PlaybackStart start=ownerOnlineSession;WebView view=ownerOnlineView;
        if(!visible||start==null||!ownerOnlineProven||view!=web||ownerControlId!=null||id==null||!id.matches("[0-9a-f]{32}"))return false;
        ownerControlId=id;
        try{worker.execute(()->{
            Link.PlaybackControl claimed=null;
            try{claimed=Link.claimPlaybackControl(start,id);}catch(Exception ignored){}
            final Link.PlaybackControl control=claimed;
            ui.post(()->{
                if(!id.equals(ownerControlId)||start!=ownerOnlineSession||!visible||view!=web){if(control!=null)worker.execute(()->{try{Link.finishPlaybackControl(start,id,false);}catch(Exception ignored){}});return;}
                if(control==null){ownerControlId=null;return;}
                ui.removeCallbacks(ownerControlTimeout);ui.postDelayed(ownerControlTimeout,8000);
                try{
                    view.evaluateJavascript("window.hcOwnerOnlineControl&&window.hcOwnerOnlineControl("+JSONObject.quote(start.session)+","+JSONObject.quote(id)+","+JSONObject.quote(control.operation)+","+control.position+")",answer->{
                        if(id.equals(ownerControlId)&&!"true".equals(answer))finishOwnerControl(false);
                    });
                }catch(RuntimeException unavailable){finishOwnerControl(false);}
            });
        });return true;}catch(RejectedExecutionException unavailable){ownerControlId=null;return false;}
    }
    private void finishOwnerControl(boolean applied){
        Link.PlaybackStart start=ownerOnlineSession;String id=ownerControlId;ownerControlId=null;
        ui.removeCallbacks(ownerControlTimeout);
        if(start!=null&&id!=null&&!worker.isShutdown())worker.execute(()->{try{Link.finishPlaybackControl(start,id,applied);}catch(Exception ignored){}});
    }
    private final Runnable onlineTimeout=()->{
        if(ownerOnlineSession!=null&&!ownerOnlineProven)finishOwnerOnline("failed","timeout");
    };
    private void acceptOnline(android.content.Intent intent){
        if(intent==null||!"dev.hck.tv.INTERNAL_ONLINE".equals(intent.getAction()))return;
        String command=OnlinePlaybackLaunch.consume();
        if(command==null)return;
        pendingOnline=command;onlineDeadline=SystemClock.elapsedRealtime()+50000;
        pumpOwnerOnline();
    }
    private void pumpOwnerOnline(){
        String command=pendingOnline;WebView view=web;
        if(command==null||onlineLoading||!visible||view==null||!LocalResourcePolicy.localIndex(view.getUrl())||!"ok".equals(applied))return;
        if(SystemClock.elapsedRealtime()>onlineDeadline){pendingOnline=null;return;}
        if(playbackBusy&&ownerOnlineSession==null){
            pendingOnline=null;Toast.makeText(this,"Закройте текущий просмотр на ТВ и повторите.",Toast.LENGTH_LONG).show();return;
        }
        onlineLoading=true;
        worker.execute(()->{
            Link.PlaybackStart start=null;JSONObject data=null;
            try{
                start=link.beginOnlinePlayback(command,()->visible&&view==web&&command.equals(pendingOnline)&&SystemClock.elapsedRealtime()<=onlineDeadline);
                data=Link.onlineDescriptor(start);
            }catch(Exception unavailable){
                if(start!=null)try{Link.reportPlayback(start,"failed",0,0,0,false,"network");}catch(Exception ignored){}
                start=null;
            }
            final Link.PlaybackStart ready=start;final JSONObject descriptor=data;
            ui.post(()->{
                onlineLoading=false;
                if(!visible||view!=web||!command.equals(pendingOnline)||SystemClock.elapsedRealtime()>onlineDeadline){
                    if(ready!=null)worker.execute(()->{try{Link.reportPlayback(ready,"failed",0,0,0,false,"player");}catch(Exception ignored){}});
                    pumpOwnerOnline();return;
                }
                pendingOnline=null;
                if(ready==null||descriptor==null){Toast.makeText(this,"Не удалось принять онлайн-видео.",Toast.LENGTH_LONG).show();return;}
                finishOwnerControl(false);ownerOnlineSession=ready;ownerOnlineView=view;ownerOnlineProven=false;ownerOnlineTiming=new dev.hck.diag.PlaybackTiming(SystemClock.elapsedRealtime());
                ui.removeCallbacks(onlineTimeout);ui.postDelayed(onlineTimeout,45000);
                try{
                    view.evaluateJavascript("window.hcStartOwnerOnline&&window.hcStartOwnerOnline("+JSONObject.quote(ready.session)+","+descriptor.toString()+")",response->{
                        if(ownerOnlineSession==ready&&!"true".equals(response))finishOwnerOnline("failed","player");
                    });
                }catch(RuntimeException failure){finishOwnerOnline("failed","player");}
            });
        });
    }
    private void stopOwnerHeartbeat(Link.PlaybackStart start,WebView view){
        if(start!=null&&view!=null&&view==web)try{
            view.evaluateJavascript("window.hcStopOwnerOnline&&window.hcStopOwnerOnline("+JSONObject.quote(start.session)+")",null);
        }catch(RuntimeException ignored){}
    }
    private void finishOwnerOnline(String state,String reason){
        finishOwnerControl(false);Link.PlaybackStart start=ownerOnlineSession;stopOwnerHeartbeat(start,ownerOnlineView);ownerOnlineSession=null;ownerOnlineView=null;ownerOnlineProven=false;ownerOnlineTiming=null;
        ui.removeCallbacks(onlineTimeout);
        if(start!=null&&!worker.isShutdown())worker.execute(()->{try{Link.reportPlayback(start,state,0,0,0,false,reason);}catch(Exception ignored){}});
    }

    private void acceptOrigin(android.content.Intent intent){
        try{hubNavigation.launch(intent==null?null:intent.getStringExtra(TvHubNavigation.EXTRA_ORIGIN));}
        catch(RuntimeException invalidExtra){hubNavigation.launch(null);}
    }
    // Same serial workers, but an idle stopped Activity no longer retains
    // two Java thread stacks. Existing loading/sync gates bound work creation.
    private static ExecutorService idleWorker(String name){
        return new ThreadPoolExecutor(0,1,15,TimeUnit.SECONDS,new LinkedBlockingQueue<>(),r->{
            Thread t=new Thread(r,name);t.setDaemon(true);return t;
        });
    }
    final ExecutorService worker=idleWorker("node01-tv-link");
    final ExecutorService logWorker=idleWorker("node01-tv-logs");
    private final java.util.concurrent.atomic.AtomicBoolean flushing=new java.util.concurrent.atomic.AtomicBoolean();
    final java.util.concurrent.atomic.AtomicBoolean syncing=new java.util.concurrent.atomic.AtomicBoolean();
    private void syncTrace(){syncTrace(false);}
    private void syncTrace(boolean manual){
        if(logWorker.isShutdown()||!syncing.compareAndSet(false,true))return;
        final ActionTrace span=manual?ActionTrace.begin(this::log,ActionTrace.Channel.TV_ACTION,300,0):null;
        try{logWorker.execute(()->{
            boolean ok=false;
            try{ok=link.syncLogs(journal,manual);}finally{
                syncing.set(false);if(span!=null)span.end(ok?ActionTrace.RETURNED:ActionTrace.ERROR);
                if(manual){final boolean done=ok;ui.post(()->{if(visible&&!isDestroyed())Toast.makeText(this,done?"Журнал передан телефону":"Журнал сохранён локально. Повторите после восстановления связи.",Toast.LENGTH_LONG).show();});}
            }
        });}catch(RejectedExecutionException e){syncing.set(false);if(span!=null)span.end(ActionTrace.CANCELLED);}
    }
    private void flushTrace(){
        if(journal==null||logWorker.isShutdown()||!flushing.compareAndSet(false,true))return;
        try{logWorker.execute(()->{try{journal.flush();}catch(IOException ignored){}finally{flushing.set(false);}});}
        catch(RejectedExecutionException ignored){flushing.set(false);}
    }
    final Handler ui=new Handler(Looper.getMainLooper());
    private final java.util.concurrent.atomic.AtomicLong lastOnlineNotice=new java.util.concurrent.atomic.AtomicLong(-8000);
    private final java.util.concurrent.atomic.AtomicLong lastSearchNotice=new java.util.concurrent.atomic.AtomicLong(-10000);
    private boolean searchDialog,profileDialog;
    private boolean videoPrompt,videoStarting;
    private volatile Link.DiagnosticPlayback videoTrial;
    private WebView videoOwner;
    private int videoSequence;
    private final java.util.concurrent.atomic.AtomicBoolean contentSending=new java.util.concurrent.atomic.AtomicBoolean();
    private volatile ContentTrial contentTrial;
    private volatile WebView lastContentOwner;private volatile int lastContentSequence;
    private static final class ContentTrial {
        final WebView owner;final int sequence,revision,engine,format;final long started=SystemClock.elapsedRealtime();
        Link.ContentPlayback remote;int[] result;boolean attempted;
        ContentTrial(WebView owner,int sequence,int revision,int engine,int format){this.owner=owner;this.sequence=sequence;this.revision=revision;this.engine=engine;this.format=format;}
    }
    // One bounded timeout, only while a user-requested local test is running.
    private final Runnable videoTimeout=()->finishVideoCheck(4,0);
    private void searchNotice(String message){
        long now=SystemClock.elapsedRealtime(),old=lastSearchNotice.get();
        if(now-old<10000||!lastSearchNotice.compareAndSet(old,now))return;
        ui.post(()->{
            if(!visible||isFinishing()||isDestroyed()||searchDialog||lanPrompt)return;
            searchDialog=true;
            AlertDialog d=new AlertDialog.Builder(this).setTitle("Поиск NODE01")
                .setMessage(message+"\n\nАдрес localhost — встроенный шлюз клиента. IP телефона и API-ключ вводить вручную не нужно.")
                .setPositiveButton("Закрыть",null).create();
            d.setOnDismissListener(x->searchDialog=false);d.show();
        });
    }

    private void onlineNotice(String message){
        long now=SystemClock.elapsedRealtime(),old=lastOnlineNotice.get();
        if(now-old<8000||!lastOnlineNotice.compareAndSet(old,now))return;
        ui.post(()->{if(!isFinishing()&&!isDestroyed())Toast.makeText(this,message,Toast.LENGTH_LONG).show();});
    }
    Link link;
    dev.hck.diag.Journal journal;
    private volatile int linkState=-1;
    private volatile boolean playbackBusy;
    private volatile boolean repairRequired;
    private boolean recoveryPending;
    private AlertDialog connectionDialog;
    private volatile int connectionVisit;
    private void log(String name,long a,long b,long c){if(journal!=null)journal.log(name,a,b,c);}
    private ActionTrace pendingClick;private int pendingKind;
    private synchronized void beginClick(int kind){
        if(!visible||kind<1||kind>14)return;
        if(pendingClick!=null)pendingClick.end(ActionTrace.UNOBSERVED);
        pendingClick=ActionTrace.begin(this::log,ActionTrace.Channel.TV_ACTION,kind,0);pendingKind=kind;
    }
    private synchronized void finishClick(int outcome){
        if(pendingClick!=null){pendingClick.end(outcome);pendingClick=null;}
    }
    // Only an observed response of the relevant kind is linked to the last click;
    // no promise of rendering or successful playback from DOM dispatch alone.
    private synchronized long observeClick(int response,int outcome){
        if(pendingClick==null)return 0;
        if(pendingClick.ageMs()>15000){finishClick(ActionTrace.UNOBSERVED);return 0;}
        boolean nav=pendingKind<=8&&pendingKind!=8||pendingKind==11||pendingKind==12||pendingKind==13||pendingKind==14;
        boolean play=pendingKind==8||pendingKind==9||pendingKind==10;
        boolean match=response==1&&nav||response==2&&play||response==3&&pendingKind==4||response==4&&(pendingKind==8||pendingKind==9);
        if(!match)return 0;
        long id=pendingClick.id;finishClick(outcome);return id;
    }
    volatile WebView web;
    private final SearchMoreWindow searchMoreWindow=new SearchMoreWindow();
    private static String requestHeader(WebResourceRequest request,String name){
        for(java.util.Map.Entry<String,String> header:request.getRequestHeaders().entrySet())
            if(name.equalsIgnoreCase(header.getKey()))return header.getValue()==null?"":header.getValue();
        return "";
    }
    private static WebResourceResponse searchUnavailable(){
        return new WebResourceResponse("text/plain","utf-8",403,"Search context unavailable",null,new ByteArrayInputStream(new byte[0]));
    }
    private static String retryHint(int seconds){
        return seconds>0?" Повторить вручную через "+seconds+" с.":" Срок повтора не указан.";
    }
    private void noticeLinkWait(Link.SearchReply r){
        StringBuilder text=new StringBuilder(r.failureNotice());
        if(text.length()>0)text.append(" ");
        if(r.partial())text.append("Ответили ").append(r.answered).append(" из ").append(r.total).append(" групп. ");
        if(r.groupStatus!=0)text.append("Часть источников временно недоступна (")
            .append(r.groupStatus<0?"429/503":Integer.toString(r.groupStatus)).append(").").append(retryHint(r.groupRetry));
        if(r.linkStatus!=0)text.append(" Получение ссылок приостановлено (").append(r.linkStatus).append(").").append(retryHint(r.linkRetry));
        if(r.serviceStatus!=0)text.append(" Не удалось проверить состояние индексаторов (").append(r.serviceStatus).append(").").append(retryHint(r.serviceRetry));
        if(text.length()>0)searchNotice(text.toString().trim());
    }
    private WebResourceResponse searchPage(Link.SearchReply reply,String handle)throws JSONException{
        JSONObject page=new JSONObject().put("rows",new JSONArray(reply.body)).put("more",handle)
            .put("answered",reply.answered).put("total",reply.total).put("notice",reply.failureNotice());
        return text("application/json",page.toString());
    }
    FrameLayout root;
    private boolean stopped=true,trimPending,webPaused,rendererFailed;
    private WebView checkingView;
    private int checkSequence;
    volatile JSONObject active;
    volatile boolean visible;boolean loading,reopenRequested,lanTesting,lanPrompt;
    private final Runnable initialOpen=()->{
        if(visible&&!rendererFailed&&web==null&&!isDestroyed()&&!isFinishing())open(link.current());
    };
    private final Runnable profileTick=()->{
        WebView view=web;JSONObject c=active;
        if(view!=null&&c!=null)check(view,c.optInt("rev",-1));
    };
    volatile String applied="";
    int checks=0;
    String notified="";
    static String profileVersion(JSONObject c){return c.optInt("rev",-1)+"|"+c.optString("torr")+"|"+c.optBoolean("online")+"|"+c.optBoolean("diagnosticMedia")+"|"+c.optBoolean("contentEvidence")+"|"+c.optBoolean("searchContinuation");}
    public void onCreate(Bundle b){
        super.onCreate(b);
        if(b!=null&&b.containsKey(TvHubNavigation.SAVED_RETURN))hubNavigation.restore(b.getBoolean(TvHubNavigation.SAVED_RETURN));
        else {acceptOrigin(getIntent());acceptOnline(getIntent());}
        link=new Link(this);journal=dev.hck.diag.Journal.open(getFilesDir());dev.hck.diag.Journal.installCrashHandler("tv.crash");log("tv.start",Build.VERSION.SDK_INT,0,0);
        root=new FrameLayout(this);
        root.setBackgroundColor(0xff0a0d17);
        showPlaceholder(false);setContentView(root);
    }
    private void showPlaceholder(boolean retry){
        root.removeAllViews();
        LinearLayout content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER);content.setPadding(32,24,32,24);
        TextView welcome=new TextView(this);
        welcome.setText(retry?"Кинотеатр остановлен системой.":"NODE01   /   Lampa");
        welcome.setTextSize(27);welcome.setGravity(Gravity.CENTER);welcome.setTextColor(0xffa4b0ff);
        content.addView(welcome);
        if(retry){
            TextView note=new TextView(this);note.setText("Откройте заново. Настройки и привязка сохранены.");
            note.setTextSize(17);note.setTextColor(0xffeff2fa);note.setGravity(Gravity.CENTER);content.addView(note);
            Button button=new Button(this);button.setText("Открыть кинотеатр");button.setAllCaps(false);
            button.setOnClickListener(v->{
                if(!visible||isDestroyed()||isFinishing()||web!=null)return;
                rendererFailed=false;showPlaceholder(false);scheduleInitial();refresh(true);
            });
            content.addView(button);button.requestFocus();
            root.addView(content,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
            button.requestFocus();
        }else root.addView(content,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
    }
    private void scheduleInitial(){
        ui.removeCallbacks(initialOpen);
        if(visible&&web==null&&!rendererFailed)ui.postDelayed(initialOpen,6500);
    }
    private static volatile java.lang.ref.WeakReference<Cinema> resumed=new java.lang.ref.WeakReference<>(null);
    static boolean refreshIfVisible(){
        Cinema c=resumed.get();if(c==null)return false;
        c.ui.post(()->{if(c.visible&&!c.isDestroyed()&&!c.isFinishing())c.refresh(true);});
        return true;
    }
    @Override protected void onResume(){
        super.onResume();visible=true;connectionVisit++;stopped=false;trimPending=false;resumed=new java.lang.ref.WeakReference<>(this);
        if(web!=null){
            if(webPaused){try{web.onResume();}catch(RuntimeException ignored){}webPaused=false;}
            if(applied.isEmpty()&&active!=null&&LocalResourcePolicy.localIndex(web.getUrl()))check(web,active.optInt("rev",-1));
        }else{showPlaceholder(rendererFailed);scheduleInitial();}
        refresh(true);pumpOwnerOnline();
    }
    @Override protected void onNewIntent(android.content.Intent intent){
        super.onNewIntent(intent);setIntent(intent);acceptOrigin(intent);acceptOnline(intent);refresh(true);
    }
    @Override protected void onSaveInstanceState(Bundle state){
        state.putBoolean(TvHubNavigation.SAVED_RETURN,hubNavigation.save());
        super.onSaveInstanceState(state);
    }
    @Override protected void onPause(){
        pendingOnline=null;finishOwnerOnline("failed","player");
        connectionVisit++;if(connectionDialog!=null){connectionDialog.dismiss();connectionDialog=null;}
        finishVideoCheck(5,0);contentTrial=null;if(resumed.get()==this)resumed.clear();visible=false;searchMoreWindow.clear();finishClick(ActionTrace.UNOBSERVED);log("tv.screen",0,0,0);flushTrace();
        ui.removeCallbacks(tick);ui.removeCallbacks(initialOpen);ui.removeCallbacks(profileTick);checkingView=null;checkSequence++;super.onPause();
    }
    @Override protected void onStop(){
        stopped=true;
        // Do not interrupt an active/paused/buffering player or an external player.
        // A hidden idle WebView can yield disposable UI resources.
        if(web!=null&&!playbackBusy){
            try{web.onPause();webPaused=true;}catch(RuntimeException ignored){}
            ActivityManager manager=getSystemService(ActivityManager.class);
            if(trimPending||manager!=null&&manager.isLowRamDevice())releaseHiddenIdle();
        }
        super.onStop();
    }
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);
        if(!visible&&level>=android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW){trimPending=true;releaseHiddenIdle();}
    }
    @Override public void onLowMemory(){super.onLowMemory();if(!visible){trimPending=true;releaseHiddenIdle();}}
    private void releaseHiddenIdle(){
        final WebView old;
        synchronized(this){
            if(!stopped||visible||playbackBusy||web==null)return;
            old=web;web=null; // atomically reject late state transitions from this bridge
        }
        disposeDetached(old);active=null;applied="";notified="";recoveryPending=false;
    }
    private void disposeWeb(){
        final WebView old;
        synchronized(this){old=web;web=null;}
        disposeDetached(old);
    }
    private void disposeDetached(WebView old){
        searchMoreWindow.clear();
        if(old!=null&&old==videoOwner)finishVideoCheck(5,0);
        if(old!=null&&lastContentOwner==old){contentTrial=null;lastContentOwner=null;lastContentSequence=0;}
        ui.removeCallbacks(profileTick);checkingView=null;checkSequence++;webPaused=false;
        if(old==null)return;
        android.view.ViewParent parent=old.getParent();
        if(parent instanceof ViewGroup)((ViewGroup)parent).removeView(old);
        try{old.stopLoading();}catch(RuntimeException ignored){}
        try{old.removeJavascriptInterface("HomeCinemaExit");old.removeJavascriptInterface("Node01Trace");old.removeJavascriptInterface("Node01Diagnostics");}catch(RuntimeException ignored){}
        // No clearCache/clearHistory, no global pauseTimers and no System.gc:
        // other process resources, persistent user data and active viewing stay intact.
        try{old.destroy();}catch(RuntimeException ignored){}
    }
    /** Explicit repair prompt on an unsuccessful open, never during playback
     * or a periodic background check. Retain cached Cinema and saved keys. */
    private void showConnectionRepair(){
        if(!visible||isDestroyed()||isFinishing()||playbackBusy||connectionDialog!=null||profileDialog||lanPrompt||searchDialog)return;
        try{if(!Link.validHome(link.home()))return;}catch(Exception ignored){return;}
        final EditText field=new EditText(this);field.setSingleLine(true);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        field.setHint("192.168.1.10");
        LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(24,8,24,4);
        TextView hint=new TextView(this);
        hint.setText("Убедитесь, что телефон и ТВ в одной домашней сети и сервер NODE01 запущен. Если обнаружение не работает, введите адрес телефона из экрана подключения. Гостевая сеть или изоляция устройств может мешать связи. Привязка и локальные настройки сохраняются.");
        body.addView(hint);body.addView(field);
        TextView error=new TextView(this);error.setVisibility(View.GONE);body.addView(error);
        final int visit=connectionVisit;
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Нет связи с телефоном").setView(body)
            .setNegativeButton("Оставить локальные настройки",null).setPositiveButton("Проверить адрес",null).create();
        java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean();
        connectionDialog=dialog;dialog.setOnDismissListener(d->{cancelled.set(true);if(connectionDialog==dialog)connectionDialog=null;});
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String host=field.getText().toString().trim();
            if(!Link.manualHost(host)){error.setText("Введите локальный IPv4-адрес телефона, например 192.168.1.10.");error.setVisibility(View.VISIBLE);return;}
            if(loading||!visible||playbackBusy)return;
            // Keep the action bounded and cancellable by leaving the screen.
            loading=true;dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            field.setEnabled(false);error.setText("Проверяем сохранённую привязку…");error.setVisibility(View.VISIBLE);
            worker.execute(()->{
                boolean accepted=false;
                try{link.reconnectAt(host,()->visible&&!playbackBusy&&!cancelled.get()&&connectionVisit==visit);accepted=true;}
                catch(Exception ignored){}
                final boolean ok=accepted;
                ui.post(()->{
                    loading=false;
                    if(!visible||isDestroyed()||isFinishing()||connectionVisit!=visit||cancelled.get())return;
                    if(ok){
                        if(connectionDialog==dialog)dialog.dismiss();
                        recoveryPending=true;searchMoreWindow.clear();
                        Toast.makeText(this,"Связь с сохранённым телефоном восстановлена",Toast.LENGTH_SHORT).show();
                        refresh(true);
                    }else if(connectionDialog==dialog){
                        field.setEnabled(true);dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                        error.setText("Связь с сохранённым телефоном не подтверждена. Проверьте адрес и сеть. Если привязка отозвана, восстановите её в NODE01 на телефоне.");
                    }
                });
            });
        });
    }
    final Runnable tick=()->refresh(false);
    void refresh(boolean allowOpen){
        if(isDestroyed()||isFinishing()||!visible||rendererFailed)return;
        if(loading){reopenRequested|=allowOpen;return;}
        loading=true;
        worker.execute(()->{
            boolean failed=false,unchanged=false,recovered=linkState==0;
            JSONObject current=null;
            try{
                current=link.poll();
                repairRequired=false;
                if(linkState!=1){linkState=1;log("tv.link",1,0,0);}
                if(link.hasTraceRequest())syncTrace();
                JSONObject a=active;
                String outcome=applied;
                boolean sameRevision=a!=null&&profileVersion(a).equals(profileVersion(current));
                unchanged=a!=null&&!sameRevision&&ProfileContent.same(a,current);
                if((sameRevision||unchanged)&&!outcome.isEmpty())
                    link.ack(current.optInt("rev",-1),outcome);
            }catch(Exception e){
                failed=true;repairRequired=e instanceof Link.RepairRequired;
                if(linkState!=0){linkState=0;log("tv.link",0,repairRequired?1:0,0);}
            }
            boolean error=failed,noContentChange=unchanged;
            // poll() already returns the persisted profile. Do not parse the
            // same potentially multi-MiB script bundle a second time.
            JSONObject c=current!=null&&!failed?current:link.current();
            ui.post(()->{
                loading=false;if(isDestroyed()||isFinishing())return;
                boolean applyNow=allowOpen||reopenRequested;reopenRequested=false;
                if(!visible||rendererFailed)return;
                int n=c.optInt("rev",-1);
                if(recovered&&!error)recoveryPending=true;
                if(active==null)open(c);
                else if(!profileVersion(c).equals(profileVersion(active))){
                    if(noContentChange){active=c;notified="";recoveryPending=false;} // A different TV changed; keep this WebView and its playback.
                    else if((applyNow||recoveryPending&&!error)&&visible&&!playbackBusy&&
                        (!recoveryPending||!applied.isEmpty()))open(c);
                    else if(!notified.equals(profileVersion(c))){
                        notified=profileVersion(c);worker.execute(()->link.ack(n,"pending"));
                        Toast.makeText(this,"Новые настройки при следующем открытии Lampa",Toast.LENGTH_SHORT).show();
                    }
                }
                else if(!error)recoveryPending=false;
                if(applyNow&&error)Toast.makeText(this,repairRequired
                    ?"Привязка недействительна. В NODE01 на телефоне выберите «Восстановить связь»."
                    :"Нет связи с телефоном. Загружены локальные настройки",Toast.LENGTH_LONG).show();
                if(applyNow&&error&&!repairRequired&&!playbackBusy)showConnectionRepair();
                if(applyNow&&!link.p.contains("home"))Toast.makeText(this,"Подключите этот ТВ в NODE01 на телефоне",Toast.LENGTH_LONG).show();
                ui.removeCallbacks(tick);if(visible)ui.postDelayed(tick,60000);pumpOwnerOnline();
            });
        });
    }
    WebResourceResponse text(String type,String data){
        WebResourceResponse r=new WebResourceResponse(type,"UTF-8",new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)));
        java.util.Map<String,String> headers=new java.util.HashMap<>();
        headers.put("Cache-Control","no-store");headers.put("Cross-Origin-Resource-Policy","same-origin");
        r.setResponseHeaders(headers);return r;
    }
    // Only an exit command, no general native access or sensitive data.
    public final class ExitBridge {
        private final WebView owner;
        ExitBridge(WebView owner){this.owner=owner;}
        @JavascriptInterface public void exit(){ui.post(()->{if(owner==web)exitToHome();});}
    }
    // Explicit remote-control action. Reuse the existing link worker; never
    // run in the background automatically or allocate the full test payload.
    public final class DiagnosticsBridge {
        private final WebView owner;
        DiagnosticsBridge(WebView owner){this.owner=owner;}
        @JavascriptInterface public void lanTest(){ui.post(()->{if(owner==web)runLanTest();});}
        @JavascriptInterface public void syncLogs(){ui.post(()->{if(owner==web&&visible&&!isDestroyed()&&LocalResourcePolicy.localIndex(owner.getUrl()))syncTrace(true);});}
        @JavascriptInterface public void videoCheck(){ui.post(()->{if(owner==web)chooseVideoCheck(owner);});}
        @JavascriptInterface public void videoResult(int sequence,int outcome,int frames){
            if(outcome<1||outcome>5||frames<0||frames>10000||outcome<=2&&frames<2||outcome>=3&&frames!=0)return;
            ui.post(()->{if(owner==web&&owner==videoOwner&&sequence==videoSequence&&visible)finishVideoCheck(outcome,frames);});
        }
        @JavascriptInterface public void benchmarkVideoResult(int sequence,int frames,int first,int stalls,int wait){
            if(frames<2||frames>10000||first<0||first>32000||stalls<0||stalls>100||wait<0||wait>32000)return;
            ui.post(()->{if(owner==web&&owner==videoOwner&&sequence==videoSequence&&visible&&videoTrial!=null&&videoTrial.benchmark)
                finishVideoCheck(1,frames,new int[]{first,stalls,wait});});
        }
        @JavascriptInterface public boolean contentStart(int sequence,int engine,int format){
            JSONObject profile=active;
            if(owner!=web||!visible||profile==null||!profile.optBoolean("contentEvidence")||sequence<=0||!dev.hck.diag.ContentPlaybackReport.route(engine,format))return false;
            ui.post(()->beginContent(owner,sequence,engine,format));return true;
        }
        @JavascriptInterface public void contentResult(int sequence,int outcome,int mask,int frames,int width,int height,int failure,int http,int elapsed){
            if(sequence<=0||owner!=web||!visible||(!dev.hck.diag.ContentPlaybackReport.result(1,outcome,mask,frames,width,height,failure,http,elapsed)&&
                !dev.hck.diag.ContentPlaybackReport.result(2,outcome,mask,frames,width,height,failure,http,elapsed)))return;
            ui.post(()->{
                ContentTrial t=contentTrial;
                if(t==null||t.owner!=owner||owner!=web||sequence!=t.sequence||!visible||t.result!=null||
                    !dev.hck.diag.ContentPlaybackReport.result(t.format,outcome,mask,frames,width,height,failure,http,elapsed))return;
                t.result=new int[]{outcome,mask,frames,width,height,failure,http,elapsed};
                finishContentIfReady(t);
            });
        }
        @JavascriptInterface public void ownerOnlineControlResult(String token,String id,int applied){
            if(token==null||id==null||!token.matches("[0-9a-f]{32}")||!id.matches("[0-9a-f]{32}")||applied<0||applied>1)return;
            ui.post(()->{
                Link.PlaybackStart start=ownerOnlineSession;
                if(start!=null&&visible&&owner==web&&owner==ownerOnlineView&&token.equals(start.session)&&id.equals(ownerControlId))finishOwnerControl(applied==1);
            });
        }
        @JavascriptInterface public void ownerOnlineTiming(String token,String event,int paused){
            if(token==null||!token.matches("[0-9a-f]{32}")||event==null||!event.matches("waiting|stalled|playing|pause|seeking|seeked")||paused<0||paused>1)return;
            ui.post(()->{
                Link.PlaybackStart start=ownerOnlineSession;dev.hck.diag.PlaybackTiming timing=ownerOnlineTiming;
                if(start==null||timing==null||!ownerOnlineProven||owner!=web||owner!=ownerOnlineView||!visible||!token.equals(start.session))return;
                long now=SystemClock.elapsedRealtime();
                switch(event){
                    case "waiting":case "stalled":if(paused==0)timing.bufferingStart(now);break;
                    case "playing":timing.bufferingEnd(now);timing.resume(now);break;
                    case "pause":timing.pause(now);break;
                    case "seeking":timing.seek(now);break;
                    case "seeked":if(paused==0)timing.resume(now);break;
                }
            });
        }
        @JavascriptInterface public void ownerOnlineResult(String token,String state,long position,long duration,int height,int frame,String reason,String rates){
            if(token==null||!token.matches("[0-9a-f]{32}")||state==null||!state.matches("playing|paused|ended|failed")||
                position<0||position>86400000L||duration<0||duration>86400000L||height<0||height>4320||
                frame<0||frame>1||rates==null||rates.length()>256||reason==null||!reason.matches("|network|decode|access|unsupported|player|timeout"))return;
            ui.post(()->{
                Link.PlaybackStart start=ownerOnlineSession;
                if(start==null||owner!=web||owner!=ownerOnlineView||!visible||!token.equals(start.session))return;
                if("playing".equals(state)&&frame==1&&height>0){if(!ownerOnlineProven&&ownerOnlineTiming!=null)ownerOnlineTiming.firstFrame(SystemClock.elapsedRealtime());ownerOnlineProven=true;ui.removeCallbacks(onlineTimeout);}
                else if("playing".equals(state)||"paused".equals(state)&&!ownerOnlineProven)return;
                boolean terminal="failed".equals(state)||"ended".equals(state);
                if(terminal&&ownerOnlineTiming!=null)ownerOnlineTiming.pause(SystemClock.elapsedRealtime());
                String timing=ownerOnlineTiming==null?"":ownerOnlineTiming.snapshot(SystemClock.elapsedRealtime()).wire();
                if(terminal){finishOwnerControl(false);ownerOnlineSession=null;ownerOnlineView=null;ownerOnlineProven=false;ownerOnlineTiming=null;ui.removeCallbacks(onlineTimeout);}
                long sequence=start.reportSequence.incrementAndGet();
                worker.execute(()->{try{Link.reportPlayback(start,state,position,duration,height,frame==1,reason,rates,timing,sequence);}
                    catch(Link.PlaybackSessionGone retired){ui.post(()->{
                        if(ownerOnlineSession==start){finishOwnerControl(false);stopOwnerHeartbeat(start,ownerOnlineView);
                            ownerOnlineSession=null;ownerOnlineView=null;ownerOnlineProven=false;ownerOnlineTiming=null;ui.removeCallbacks(onlineTimeout);}
                    });}catch(Exception ignored){}});
            });
        }
        @JavascriptInterface public void profileStatus(String status){
            if(status!=null&&status.length()<=1024)ui.post(()->{if(owner==web)showProfileStatus(status);});
        }
    }
    private void beginContent(WebView owner,int sequence,int engine,int format){
        JSONObject profile=active;
        if(owner!=web||!visible||isFinishing()||isDestroyed()||!LocalResourcePolicy.localIndex(owner.getUrl())||
            profile==null||!profile.optBoolean("contentEvidence"))return;
        if(lastContentOwner!=owner){lastContentOwner=owner;lastContentSequence=0;}
        if(sequence<=lastContentSequence)return;
        lastContentSequence=sequence;
        contentTrial=new ContentTrial(owner,sequence,profile.optInt("rev",-1),engine,format);
        pumpContent();
    }
    private void pumpContent(){
        ContentTrial t=contentTrial;
        if(t==null||!visible||t.owner!=web)return;
        if(t.remote!=null){finishContentIfReady(t);return;}
        // Latest route replaces any pending one. The existing serial log lane
        // gets at most one start/finish from this observer, no extra worker.
        if(t.attempted||!contentSending.compareAndSet(false,true))return;
        t.attempted=true;
        try{logWorker.execute(()->{
            Link.ContentPlayback remote=null;
            try{if(contentTrial==t&&visible&&SystemClock.elapsedRealtime()-t.started<=5000)remote=link.startContent(t.revision,t.engine,t.format);}
            catch(Exception unavailable){}
            final Link.ContentPlayback result=remote;
            ui.post(()->{
                contentSending.set(false);
                if(contentTrial==t&&t.owner==web&&visible){t.remote=result;if(result==null)contentTrial=null;}
                pumpContent();
            });
        });}catch(RejectedExecutionException closed){contentSending.set(false);if(contentTrial==t)contentTrial=null;}
    }
    private void finishContentIfReady(ContentTrial t){
        if(contentTrial!=t||t.remote==null||t.result==null||!contentSending.compareAndSet(false,true))return;
        Link.ContentPlayback remote=t.remote;int[] result=t.result;contentTrial=null;
        try{logWorker.execute(()->{
            try{if(visible&&t.owner==web&&t.owner==lastContentOwner&&t.sequence==lastContentSequence)link.finishContent(remote,result);}
            finally{ui.post(()->{contentSending.set(false);pumpContent();});}
        });}catch(RejectedExecutionException closed){contentSending.set(false);}
    }
    private void chooseVideoCheck(WebView owner){
        if(!visible||isDestroyed()||isFinishing()||owner!=web||!LocalResourcePolicy.localIndex(owner.getUrl())
            ||active==null||!active.optBoolean("diagnosticMedia")||videoPrompt||videoStarting||videoTrial!=null)return;
        if(searchDialog||profileDialog||lanPrompt)return;
        videoPrompt=true;
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("NODE01 · Проверка видео")
            .setItems(new String[]{"360p · быстрый тест","1080p · Full HD","2160p · 4K","Замер после обновления · 360p / 6 с"},
                (d,w)->startVideoCheck(owner,new int[]{360,1080,2160,360}[w],w==3))
            .setNegativeButton("Отмена",null).create();
        dialog.setOnDismissListener(d->videoPrompt=false);dialog.show();
    }
    private void startVideoCheck(WebView owner,int height,boolean benchmark){
        if(!visible||owner!=web||videoStarting||videoTrial!=null||isFinishing()||isDestroyed())return;
        videoStarting=true;videoOwner=owner;final int sequence=++videoSequence;
        try{worker.execute(()->{
            Link.DiagnosticPlayback trial=null;
            try{trial=link.startPlayback(height,benchmark);}catch(Exception unavailable){}
            final Link.DiagnosticPlayback started=trial;
            ui.post(()->{
                videoStarting=false;
                if(sequence!=videoSequence||!visible||owner!=web||owner!=videoOwner||isFinishing()||isDestroyed()){
                    if(started!=null)try{logWorker.execute(()->link.finishPlayback(started,5,0));}catch(RejectedExecutionException ignored){}
                    return;
                }
                if(started==null){
                    videoOwner=null;
                    Toast.makeText(this,"Не удалось начать тест. Проверьте связь и обновите NODE01 на телефоне.",Toast.LENGTH_LONG).show();return;
                }
                videoTrial=started;ui.postDelayed(videoTimeout,32000);
                owner.evaluateJavascript("window.hcStartDiagnosticVideo&&window.hcStartDiagnosticVideo("+height+","+sequence+","+benchmark+")",null);
            });
        });}catch(RejectedExecutionException closed){videoOwner=null;videoStarting=false;}
    }
    private void finishVideoCheck(int outcome,int frames){finishVideoCheck(outcome,frames,null);}
    private void finishVideoCheck(int outcome,int frames,int[] benchmark){
        Link.DiagnosticPlayback trial=videoTrial;
        videoTrial=null;videoOwner=null;ui.removeCallbacks(videoTimeout);
        if(trial==null)return;
        // A JS clock/playing event alone never turns into a successful result;
        // the phone also requires this attempt's fetched manifest and segment.
        // Clear any outstanding frame callback even on local timeout.
        if(web!=null&&visible&&!isDestroyed())try{
            web.evaluateJavascript("window.hcStopDiagnosticVideo&&window.hcStopDiagnosticVideo("+videoSequence+")",null);
        }catch(RuntimeException ignored){}
        try{logWorker.execute(()->{
            int pss=-1;
            if(benchmark!=null)try{
                Debug.MemoryInfo mem=new Debug.MemoryInfo();Debug.getMemoryInfo(mem);pss=mem.getTotalPss();
            }catch(RuntimeException ignored){}
            boolean delivered=benchmark!=null?link.finishBenchmark(trial,frames,benchmark[0],benchmark[1],benchmark[2],pss)
                :link.finishPlayback(trial,outcome,frames);
            log("tv.diag_playback",trial.height,outcome,frames);
            if(outcome!=5)ui.post(()->{
                if(!visible||isDestroyed()||isFinishing())return;
                String message=!delivered?"Телефон не подтвердил результат теста. Повторите проверку.":
                    benchmark!=null?"Контрольный ролик завершён. Откройте «После обновления» на телефоне.":
                    outcome==1?"Тестовый ролик: кадры выведены "+trial.height+"p":
                    outcome==2?"Тестовый ролик: декодирование подтверждено "+trial.height+"p":
                    outcome==3?"Тестовый ролик: ошибка плеера":"Тестовый ролик: результат не подтверждён";
                Toast.makeText(this,message,Toast.LENGTH_LONG).show();
            });
        });}catch(RejectedExecutionException ignored){}
    }
    private static String addonState(int code){
        switch(code){
            case 1:return "Скрипт загружен";
            case 2:return "Ошибка загрузки";
            case 3:return "Не ответил вовремя";
            default:return "Ожидает загрузки";
        }
    }
    private void showProfileStatus(String raw){
        if(!visible||isDestroyed()||isFinishing()||web==null||!LocalResourcePolicy.localIndex(web.getUrl()))return;
        if(profileDialog)return;
        if(searchDialog||lanPrompt){Toast.makeText(this,"Закройте текущее окно и откройте расширения",Toast.LENGTH_SHORT).show();return;}
        profileDialog=true;
        JSONArray states;
        try{states=new JSONArray(raw==null?"[]":raw);}catch(Exception e){states=new JSONArray();}
        JSONObject c=active;
        JSONArray rows=c==null?null:c.optJSONArray("plugins");
        int count=rows==null?0:rows.length();
        String profile=c==null||!c.has("rev")?"Настройки не получены":"Профиль № "+c.optInt("rev")+" · "+(linkState==1?"телефон на связи":"нет связи с телефоном");
        StringBuilder summary=new StringBuilder(profile).append("\n");
        summary.append(count).append(" расширений NODE01. Загруженные скрипты не дублируются в магазине Lampa.\n");
        for(int i=0;i<Math.min(count,100);i++){
            JSONObject row=rows.optJSONObject(i);
            String name=row==null?"":row.optString("name");
            if(name.isEmpty())name="Расширение "+(i+1);
            name=name.replaceAll("[\\p{Cntrl}]"," ").trim();
            if(name.length()>80)name=name.substring(0,80);
            summary.append("\n").append(name).append(" · ").append(addonState(states.optInt(i,0)));
        }
        if(c!=null&&c.optBoolean("online"))summary.append("\nОнлайн · ").append(addonState(states.optInt(count,0)));
        summary.append("\n\nУправление наборами — в NODE01 на телефоне. Загрузка скрипта ещё не означает, что его сервис доступен.");
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("NODE01 · Расширения")
            .setMessage(summary.toString()).setPositiveButton("Закрыть",null)
            .setNeutralButton("Проверить связь",(d,w)->refresh(true)).create();
        dialog.setOnDismissListener(d->profileDialog=false);dialog.show();
    }
    private void runLanTest(){
        if(!visible||isDestroyed()||isFinishing()||lanTesting||lanPrompt||web==null||!LocalResourcePolicy.localIndex(web.getUrl()))return;
        lanPrompt=true;
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("NODE01 · Локальная сеть")
            .setMessage("Телефон → ТВ: 8 МиБ по домашней сети, без интернета. Остановите видео перед проверкой. Это не встроенный тест скорости интернета Lampa.")
            .setNegativeButton("Отмена",null)
            .setPositiveButton("Начать",(d,w)->performLanTest()).create();
        dialog.setOnDismissListener(d->lanPrompt=false);dialog.show();
    }
    private void performLanTest(){
        if(!visible||isDestroyed()||isFinishing()||lanTesting)return;
        lanTesting=true;
        Toast.makeText(this,"Проверяем скорость от телефона до ТВ (8 МиБ)…",Toast.LENGTH_SHORT).show();
        try{worker.execute(()->{
            long started=System.nanoTime();
            String result;
            try{
                dev.hck.diag.LanProbe.Result sample=link.lanTest();
                log("tv.lan_test",sample.bytes,sample.transferMs,sample.setupMs);
                result=String.format(java.util.Locale.US,"Средняя скорость: %.1f Мбит/с\nСамый медленный участок (2 МиБ): %.1f Мбит/с\nПередано: 8 МиБ за %d мс\nПодключение: %d мс\n\nЭто скорость от телефона до ТВ. Для 4K важна устойчивая скорость выше битрейта видео; тест не измеряет интернет. Сравните 5 ГГц или Ethernet.",sample.mbps(),sample.minimumWindowMbps(),sample.transferMs,sample.setupMs);
            }catch(Exception e){
                int code=e instanceof Link.Busy?429:e instanceof java.net.SocketTimeoutException?504:503;
                // No new event on failure, so legacy phone builds can still
                // receive the other diagnostic events.
                log("tv.request",11,(System.nanoTime()-started)/1000000,code);
                result=code==429?"Тест уже выполняется. Повторите через 5 секунд.":code==504?"Локальный тест не завершился вовремя. Проверьте Wi-Fi или Ethernet и повторите.":"Нет ответа от NODE01. Проверьте связь и версию клиента ТВ.";
            }
            try{logWorker.execute(()->link.syncLanResult(journal));}catch(RejectedExecutionException ignored){}
            final String message=result;
            ui.post(()->{lanTesting=false;if(visible&&!isDestroyed()&&!isFinishing()&&!lanPrompt){lanPrompt=true;AlertDialog d=new AlertDialog.Builder(this).setTitle("NODE01 · Результат LAN-теста").setMessage(message).setPositiveButton("Закрыть",null).create();d.setOnDismissListener(x->lanPrompt=false);d.show();}});
        });}catch(RejectedExecutionException e){lanTesting=false;}
    }
    void exitToHome(){
        log("tv.exit",1,0,0);finishClick(ActionTrace.UNOBSERVED);flushTrace();
        if(!visible||isFinishing()||isDestroyed())return;
        if(hubNavigation.exitTarget()==TvHubNavigation.ExitTarget.HUB){
            try{
                android.content.Intent hub=new android.content.Intent(this,TvHome.class);
                hub.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK|android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(hub);
                finishAndRemoveTask(); // Cinema owns a separate task.
                return;
            }catch(RuntimeException ignored){/* established Android Home exit remains the fallback */}
        }
        // Direct launch returns to the previous Android task, rather than
        // unconditionally stealing focus for the launcher. Never remove an
        // unrelated caller's task. HOME remains only the failure fallback.
        try{
            if(isTaskRoot())finishAndRemoveTask();else finish();
            return;
        }catch(RuntimeException ignored){}
        try{
            android.content.Intent home=new android.content.Intent(android.content.Intent.ACTION_MAIN);
            home.addCategory(android.content.Intent.CATEGORY_HOME);
            home.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(home);
        }catch(Exception ignored){moveTaskToBack(true);}
        finishAndRemoveTask();
    }
    void open(JSONObject config){
        if(!visible||isFinishing()||isDestroyed()||rendererFailed)return;
        ui.removeCallbacks(initialOpen);disposeWeb();
        log("tv.profile",config.optInt("rev",-1),config.optBoolean("online")?1:0,0);
        active=config;checks=0;applied="";notified="";playbackBusy=false;recoveryPending=false;
        root.removeAllViews();
        try{web=new WebView(this);}
        catch(RuntimeException unavailable){rendererFailed=true;active=null;showPlaceholder(true);return;}
        final WebView owner=web;web.setBackgroundColor(0xff0a0d17);
        WebSettings settings=web.getSettings();
        settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);
        settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new ExitBridge(owner),"HomeCinemaExit");
        web.addJavascriptInterface(new TraceBridge(owner),"Node01Trace");
        web.addJavascriptInterface(new DiagnosticsBridge(owner),"Node01Diagnostics");
        web.setWebChromeClient(new WebChromeClient(){
            @Override public boolean onConsoleMessage(ConsoleMessage msg){
                if(owner!=web)return true;
                if(msg.messageLevel()==ConsoleMessage.MessageLevel.ERROR){
                    log("tv.js_error",1,0,0);
                    // Chromium may expose CORS/TLS/media errors only in the console.
                    // Classify, never persist source URL, error text or credentials.
                    if(playbackBusy){
                        String m=msg.message().toLowerCase(java.util.Locale.ROOT);
                        int kind=m.contains("cors policy")||m.contains("access-control-allow-origin")?1:
                            m.contains("err_cert")||m.contains("err_ssl")||m.contains("mixed content")?2:
                            m.contains("err_connection")||m.contains("err_name_not_resolved")||m.contains("err_timed_out")?3:
                            m.contains("media_err_src_not_supported")||m.contains("demuxer_error")?4:0;
                        if(kind!=0)mediaEvent("tv.media_console",kind,0,0);
                    }
                }
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient(){
            public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){
                if(r.isForMainFrame()&&"homecinema://exit".equals(r.getUrl().toString())&&w==web
                    &&(ORIGIN+"/index.html").equals(w.getUrl())){
                    exitToHome();return true;
                }
                return r.isForMainFrame()&&!r.getUrl().toString().equals(ORIGIN+"/index.html");
            }
            @Override public void onReceivedError(WebView w,WebResourceRequest req,WebResourceError error){
                if(w!=web)return;
                log("tv.web_error",error.getErrorCode(),req.isForMainFrame()?1:0,0);
                int kind=mediaRequestKind(req);if(kind!=0)mediaEvent("tv.media_http",error.getErrorCode(),kind,mediaRequestFlags(req)|4);
            }
            @Override public void onReceivedHttpError(WebView w,WebResourceRequest req,WebResourceResponse res){
                if(w!=web)return;
                if(req.isForMainFrame()||res.getStatusCode()>=500)log("tv.web_error",res.getStatusCode(),req.isForMainFrame()?1:0,1);
                int kind=mediaRequestKind(req);if(kind!=0)mediaEvent("tv.media_http",res.getStatusCode(),kind,mediaRequestFlags(req));
            }
            @Override public boolean onRenderProcessGone(WebView w,RenderProcessGoneDetail detail){
                if(w!=web)return true;
                log("tv.web_error",detail.didCrash()?1:2,1,2);
                rendererFailed=true;disposeWeb();playbackBusy=false;active=null;applied="";
                if(visible&&!isFinishing()&&!isDestroyed())showPlaceholder(true);
                return true;
            }
            public WebResourceResponse shouldInterceptRequest(WebView w,WebResourceRequest request){
                if(w!=web)return new WebResourceResponse("text/plain","utf-8",410,"Old page",null,new ByteArrayInputStream(new byte[0]));
                Uri u=request.getUrl();
                if(!"localhost".equals(u.getHost())||!"http".equals(u.getScheme())||u.getPort()!=-1)return null;
                String path=u.getPath();
                try{
                    if("/profile.js".equals(path)){
                        if(!LocalResourcePolicy.allowed(request.getRequestHeaders()))throw new IOException();
                        return text("application/javascript","window.hcProfile="+config.toString()+";");
                    }
                    if("/hc-search-more".equals(path)){
                        if(!config.optBoolean("searchContinuation")||!visible||w!=web||!"GET".equals(request.getMethod())||u.getEncodedQuery()!=null||!LocalResourcePolicy.allowed(request.getRequestHeaders()))return searchUnavailable();
                        String group=requestHeader(request,"X-Node01-Search-Group"),handle=requestHeader(request,"X-Node01-Search-Handle");
                        int revision=config.optInt("rev",-1);String scope=link.searchScope(revision);
                        SearchMoreWindow.Claim claim=searchMoreWindow.take(group,scope,handle);
                        if(claim==null){log("tv.search_more",3,0,0);return searchUnavailable();}
                        long moreStarted=System.nanoTime();log("tv.search_more",1,0,0);
                        try{
                            Link.SearchReply result=link.searchMore(revision,claim.remote,scope);
                            if(!visible||owner!=web||!scope.equals(link.searchScope(revision))||!searchMoreWindow.current(claim.slot,scope)){
                                searchMoreWindow.discard(claim.slot);log("tv.search_more",4,0,0);return searchUnavailable();
                            }
                            String next=searchMoreWindow.offer(claim.slot,scope,result.continuation);
                            log("tv.search_more",2,result.body.length(),(System.nanoTime()-moreStarted)/1000000);
                            noticeLinkWait(result);return searchPage(result,next);
                        }catch(Exception failure){searchMoreWindow.discard(claim.slot);log("tv.search_more",3,0,(System.nanoTime()-moreStarted)/1000000);return searchUnavailable();}
                    }
                    if("/hc-search-clear".equals(path)){
                        if(!config.optBoolean("searchContinuation")||!visible||w!=web||!"GET".equals(request.getMethod())||u.getEncodedQuery()!=null||!LocalResourcePolicy.allowed(request.getRequestHeaders()))return searchUnavailable();
                        searchMoreWindow.cancel(requestHeader(request,"X-Node01-Search-Group"));
                        return text("application/json","{}");
                    }
                    if("/api/v1/search".equals(path)){
                        if(!"GET".equals(request.getMethod())||u.getEncodedQuery()==null||u.getEncodedQuery().length()>4096)return text("application/json","[]");
                        String origin=request.getRequestHeaders().get("Origin");
                        if(origin!=null&&!ORIGIN.equals(origin))return text("application/json","[]");
                        String group=requestHeader(request,"X-Node01-Search-Group");
                        boolean opted=!group.isEmpty();
                        int revision=config.optInt("rev",-1);
                        if(opted&&(!config.optBoolean("searchContinuation")||!SearchMoreWindow.validToken(group)||!visible||w!=web||!LocalResourcePolicy.allowed(request.getRequestHeaders())))return searchUnavailable();
                        String scope=opted?link.searchScope(revision):"";
                        if(opted&&scope.isEmpty())return searchUnavailable();
                        SearchMoreWindow.Slot slot=opted?searchMoreWindow.begin(group,scope):null;
                        if(opted&&slot==null)return searchUnavailable();
                        if(!opted)searchMoreWindow.clear();
                        long started=System.nanoTime();
                        int trace=java.util.concurrent.ThreadLocalRandom.current().nextInt(1,1000000000);
                        log("tv.search_trace",trace,1,0);
                        ActionTrace call=ActionTrace.begin(Cinema.this::log,ActionTrace.Channel.TV_REQUEST,1,observeClick(3,ActionTrace.OBSERVED));
                        try{
                            Link.SearchReply result=opted?link.searchWithContinuation(u.getEncodedQuery(),trace,revision,group,scope):link.search(u.getEncodedQuery(),trace);
                            if(opted&&(!visible||owner!=web||!scope.equals(link.searchScope(revision))||!searchMoreWindow.current(slot,scope))){
                                searchMoreWindow.discard(slot);return searchUnavailable();
                            }
                            log("tv.request",1,(System.nanoTime()-started)/1000000,result.partial()?206:200);call.end(result.partial()?206:200);
                            noticeLinkWait(result);
                            if(opted){
                                String handle=searchMoreWindow.offer(slot,scope,result.continuation);
                                return searchPage(result,handle);
                            }
                            return text("application/json",result.body);
                        }
                        catch(Exception ex){
                            if(opted)searchMoreWindow.discard(slot);
                            int code=ex instanceof Link.SearchLocalFailure&&"LOCAL_RATE_LIMIT".equals(((Link.SearchLocalFailure)ex).code)?429:ex instanceof Link.SourceBackoff?424:ex instanceof Link.Busy?429:ex instanceof Link.SearchUpstreamTimeout?504:ex instanceof Link.SearchApiAuthorization?401:ex instanceof Link.SearchApiMalformed?422:ex instanceof Link.SearchApiTimeout||ex instanceof Link.SearchApiError||ex instanceof Link.SearchError?502:ex instanceof java.net.SocketTimeoutException?408:503;
                            log("tv.request",1,(System.nanoTime()-started)/1000000,code);call.end(code);
                            final String reason=ex instanceof Link.NoSources
                                ?"Нет включённых источников. На телефоне: NODE01 → Сервер → Выбрать источники поиска."
                                 :ex instanceof Link.SourceBackoff?"Prowlarr приостановил недоступные источники после ошибок. На телефоне откройте «Сервер → Источники → Полные настройки Prowlarr», чтобы проверить их состояние."
                                :ex instanceof Link.RouteRestored?"Старое подключение восстановлено. Повторите поиск один раз."
                                :ex instanceof Link.RoutePending?"Подключение не подтверждено. На телефоне откройте NODE01 → Кино → Проверить поиск."
                                :ex instanceof Link.Busy?"Поиск занят. Повторите чуть позже."
                                :ex instanceof Link.SearchUpstreamTimeout?"NODE01 получил тайм-аут поиска от Prowlarr. Ни одна группа результатов не получена вовремя."
                                :ex instanceof Link.SearchApiTimeout?"Телефон не получил ответ локального Prowlarr при проверке источников."
                                :ex instanceof Link.PauseUnknown?"Поиск не отправлен: обновите состояние источников на телефоне."
                                :ex instanceof Link.SearchLocalFailure?("LOCAL_RATE_LIMIT".equals(((Link.SearchLocalFailure)ex).code)?"Локальный Prowlarr ограничил частоту запросов (429). "+(((Link.SearchLocalFailure)ex).retry>0?"Повтор не ранее чем через "+((Link.SearchLocalFailure)ex).retry+" с.":"Повторите позже."):"Локальный Prowlarr не смог завершить поиск. "+(((Link.SearchLocalFailure)ex).retry>0?"Повтор не ранее чем через "+((Link.SearchLocalFailure)ex).retry+" с.":"Проверьте состояние на телефоне."))
                                :ex instanceof Link.SearchApiAuthorization?"Локальный Prowlarr отклонил доступ. Проверьте настройки службы на телефоне."
                                :ex instanceof Link.SearchApiMalformed?"Prowlarr вернул непонятный формат ответа. Повторите проверку позже."
                                :ex instanceof Link.SearchApiError?"Локальный Prowlarr не вернул корректный список источников. Проверьте его на телефоне."
                                :ex instanceof Link.SearchError?"Поисковый API Prowlarr вернул ошибку. Проверьте журнал NODE01."
                                :ex instanceof java.net.SocketTimeoutException?"ТВ не дождался ответа NODE01. Проверьте связь с телефоном."
                                :"Локальный шлюз NODE01 не получил ответ. Проверьте «Сервер → Подготовка кинотеатра» на телефоне.";
                            searchNotice(reason);
                            return new WebResourceResponse("text/plain","utf-8",503,"Search unavailable",null,new ByteArrayInputStream(new byte[0]));
                        }finally{
                            if(opted&&(!visible||owner!=web))searchMoreWindow.discard(slot);
                            call.end(ActionTrace.UNOBSERVED);log("tv.search_trace",trace,2,Math.min(100000,(System.nanoTime()-started)/1000000));
                        }
                    }
                    if(path.startsWith("/hc-diag/")){
                        String name=path.substring("/hc-diag/".length()),origin=request.getRequestHeaders().get("Origin");
                        if(!config.optBoolean("diagnosticMedia")||!"GET".equals(request.getMethod())||u.getEncodedQuery()!=null||!dev.hck.diag.DiagnosticMedia.allowed(name)||origin!=null&&!ORIGIN.equals(origin))throw new IOException();
                        long started=System.nanoTime();
                        try{
                            Link.DiagnosticPlayback trial=videoTrial;
                            byte[] data=trial!=null&&owner==web&&dev.hck.diag.DiagnosticMedia.kind(name)==trial.height
                                ?link.diagnostic(name,trial):link.diagnostic(name);
                            log("tv.diag_media",dev.hck.diag.DiagnosticMedia.kind(name),(System.nanoTime()-started)/1000000,200);
                            WebResourceResponse r=new WebResourceResponse(dev.hck.diag.DiagnosticMedia.mime(name),null,new ByteArrayInputStream(data));
                            r.setResponseHeaders(java.util.Collections.singletonMap("Cache-Control","no-store"));return r;
                        }catch(Exception offline){
                            log("tv.diag_media",dev.hck.diag.DiagnosticMedia.kind(name),0,503);
                            return new WebResourceResponse("text/plain","utf-8",503,"Diagnostic unavailable",null,new ByteArrayInputStream(new byte[0]));
                        }
                    }
                    if(path.startsWith("/hc-online/")){
                        String origin=request.getRequestHeaders().get("Origin");
                        if(!config.optBoolean("online")||!"GET".equals(request.getMethod())||origin!=null&&!ORIGIN.equals(origin))throw new IOException();
                        long started=System.nanoTime();int route=dev.hck.diag.Journal.onlineRoute(path.substring(10));
                        long parent=observeClick(4,ActionTrace.OBSERVED);
                        ActionTrace call=parent>0?ActionTrace.begin(Cinema.this::log,ActionTrace.Channel.TV_REQUEST,route,parent):null;
                        try{
                            JSONObject result=link.online(path.substring(10),u.getEncodedQuery());
                            String mime=result.getString("mime");
                            if(!java.util.Arrays.asList("application/javascript","text/javascript","application/json","text/html","text/plain").contains(mime))throw new IOException();
                            log("tv.request",route,(System.nanoTime()-started)/1000000,200);if(call!=null)call.end(200);
                            return text(mime,result.getString("body"));
                        }catch(Exception ex){
                            int code=ex instanceof Link.Busy?429:ex instanceof java.net.SocketTimeoutException?504:503;
                            log("tv.request",route,(System.nanoTime()-started)/1000000,code);if(call!=null)call.end(code);
                            onlineNotice(code==429?"Онлайн занят. Повторите чуть позже.":code==504?"Онлайн-источник не ответил вовремя.":"Онлайн недоступен. Проверьте Lampac в NODE01.");
                            return new WebResourceResponse("text/plain","utf-8",503,"Online unavailable",null,new ByteArrayInputStream(new byte[0]));
                        }
                    }
                    if(path.startsWith("/addon/")){
                        if(!LocalResourcePolicy.allowed(request.getRequestHeaders()))throw new IOException();
                        int i=Integer.parseInt(path.substring(7));
                        return text("application/javascript",config.getJSONArray("plugins").getJSONObject(i).getString("source"));
                    }
                    if(path.contains("..")||path.contains("\\"))throw new IOException();
                    String mime=path.endsWith(".js")?"application/javascript":path.endsWith(".css")?"text/css":
                        path.endsWith(".html")?"text/html":path.endsWith(".svg")?"image/svg+xml":path.endsWith(".json")?"application/json":
                        android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(MimeTypeMap.getFileExtensionFromUrl(path));
                    return new WebResourceResponse(mime==null?"application/octet-stream":mime,null,getAssets().open(path.equals("/bridge.js")?"bridge.js":path.equals("/search_more.js")?"search_more.js":"lampa"+path));
                }catch(Exception e){if(path.startsWith("/hc-online/"))log("tv.request",dev.hck.diag.Journal.onlineRoute(path.substring(10)),0,1);return new WebResourceResponse("text/plain","utf-8",404,"Not found",null,new ByteArrayInputStream(new byte[0]));}
            }
            public void onPageFinished(WebView w,String url){if(w==web&&url.equals(ORIGIN+"/index.html"))check(w,config.optInt("rev",-1));}
        });
        root.addView(web);web.requestFocus();web.loadUrl(ORIGIN+"/index.html");
    }
    void check(WebView view,int n){
        if(!visible||isDestroyed()||isFinishing()||view!=web||n<0||checkingView!=null)return;
        ui.removeCallbacks(profileTick);checkingView=view;final int sequence=++checkSequence;
        try{view.evaluateJavascript("window.hcResult||'loading'",r->{
            if(checkingView!=view||sequence!=checkSequence)return;
            checkingView=null;
            if(!visible||isDestroyed()||isFinishing()||view!=web)return;
            if("\"loading\"".equals(r)&&checks++<40){ui.postDelayed(profileTick,1000);return;}
            boolean ok="\"ok\"".equals(r);
            applied=ok?"ok":"error";
            int currentRevision=active==null?n:active.optInt("rev",n);
            log("tv.profile",currentRevision,ok?1:0,1);
            worker.execute(()->link.ack(currentRevision,ok?"ok":"error"));
            if(!ok)Toast.makeText(this,"Проверьте расширения в NODE01",Toast.LENGTH_LONG).show();else pumpOwnerOnline();
        });}catch(RuntimeException unavailable){if(checkingView==view&&sequence==checkSequence)checkingView=null;}
    }
    private long mediaEventWindow;private int mediaEventCount;
    private synchronized void mediaEvent(String event,int a,int b,int c){
        long now=SystemClock.elapsedRealtime();
        if(now-mediaEventWindow>=1000){mediaEventWindow=now;mediaEventCount=0;}
        if(++mediaEventCount<=8)log(event,a,b,c);
    }
    private static int mediaRequestKind(WebResourceRequest req){
        String path=req.getUrl().getPath();
        if(path!=null){
            path=path.toLowerCase(java.util.Locale.ROOT);
            if(path.matches(".*\\.(mp4|m4v|mkv|webm|mov|avi|flv|wmv|mpeg|mpg)$"))return 1;
            if(path.endsWith(".m3u8")||path.endsWith(".mpd")||path.endsWith(".ts")||path.endsWith(".m4s"))return 2;
        }
        for(java.util.Map.Entry<String,String> h:req.getRequestHeaders().entrySet())
            if("sec-fetch-dest".equalsIgnoreCase(h.getKey())&&"video".equalsIgnoreCase(h.getValue()))return 3;
        return 0;
    }
    private static int mediaRequestFlags(WebResourceRequest req){
        Uri u=req.getUrl();
        return ("https".equals(u.getScheme())?2:0)|(!"localhost".equals(u.getHost())||u.getPort()!=-1?1:0);
    }
    public final class TraceBridge{
        private final WebView owner;
        TraceBridge(WebView owner){this.owner=owner;}
        private long window;private int count;
        @JavascriptInterface public synchronized void event(int type,int a,int b,int c){
            if(owner!=web||a<0||a>100000||b<0||b>100000||c<0||c>100000)return;
            // Control state is not telemetry: a busy log burst must not lose
            // a player start/destroy transition and cause an idle eviction.
            synchronized(Cinema.this){
                if(owner!=web)return;
                if(type==8&&a>=1&&a<=5&&b==0&&c==0)playbackBusy=a!=4;
                if(type==11&&a>=1&&a<=6&&b<=3&&c<=63)playbackBusy=true; // includes embedded/external media route
                if(type==3&&(a==1||a==3||a==4||a==6||a==7||a==8)&&c<=4)playbackBusy=true;
            }
            long now=SystemClock.elapsedRealtime();if(now-window>=1000){window=now;count=0;}
            if(++count>20)return;
            if(type==1&&(a>14||b>1||c!=0)||type==2&&(a>6||b!=0||c!=0)||
               type==3&&(a<1||a>12||c>4)||type==4&&(a>16384||b>16384||c!=0)||
               type==5&&(a>2||b!=0||c!=0)||type==6&&(a<1||a>3||c<1||c>3)||
               type==7&&(a>4320||b!=0||c!=0)||type==8&&(a<1||a>5||b!=0||c!=0)||
               type==9&&(a<1||a>11||b!=0&&(b<100||b>599)||c>7)||
               type==10&&(a<1||a>3||b!=0&&(b<100||b>599)||c>6||(c&1)!=0)||
               type==11&&(a<1||a>6||b>3||c>63)||type==12&&(a>4||b>5||c!=0))return;
            String code=type==1?"tv.click":type==2?"tv.screen":type==3?"tv.media":type==4?"tv.playquality":type==5?"tv.js_error":type==6?"tv.buffer":type==7?"tv.quality_requested":type==8?"tv.player_phase":type==9?"tv.hls_error":type==10?"tv.hls_stage":type==11?"tv.play_route":type==12?"tv.media_error":null;
            if(type==1&&a>0)beginClick(a);
            if(type==2&&a>0)observeClick(1,ActionTrace.OBSERVED);
            if(type==8&&(a==1||a==2||a==3||a==5))observeClick(2,ActionTrace.OBSERVED);
            if(type==3&&a==11)observeClick(2,ActionTrace.ERROR);
            if(code!=null)log(code,a,b,c);
        }
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        int key=e.getKeyCode();
        boolean meaningful=e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0&&
            (key>=KeyEvent.KEYCODE_DPAD_UP&&key<=KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_BACK||key==KeyEvent.KEYCODE_ENTER||
            key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||key==KeyEvent.KEYCODE_MEDIA_PLAY||key==KeyEvent.KEYCODE_MEDIA_PAUSE||key==KeyEvent.KEYCODE_MEDIA_STOP);
        ActionTrace span=meaningful?ActionTrace.begin(this::log,ActionTrace.Channel.TV_ACTION,100+key,0):null;
        try{
            boolean handled;
            if(web!=null&&key==KeyEvent.KEYCODE_BACK){
                if(e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0){
                    web.evaluateJavascript("(function(){var e=new KeyboardEvent('keydown',{key:'Escape',code:'Escape',bubbles:true,cancelable:true});Object.defineProperty(e,'keyCode',{get:function(){return 8;}});Object.defineProperty(e,'which',{get:function(){return 8;}});document.dispatchEvent(e);})()",null);
                }
                handled=true;
            }else handled=super.dispatchKeyEvent(e);
            if(span!=null)span.end(handled?ActionTrace.HANDLED:ActionTrace.IGNORED);
            return handled;
        }catch(RuntimeException error){if(span!=null)span.end(ActionTrace.ERROR);throw error;}
    }
    @Override protected void onDestroy(){
        finishVideoCheck(5,0);contentTrial=null;log("tv.stop",1,0,0);finishClick(ActionTrace.UNOBSERVED);flushTrace();logWorker.shutdown();ui.removeCallbacksAndMessages(null);worker.shutdownNow();
        disposeWeb();active=null;root.removeAllViews();super.onDestroy();
    }
}
