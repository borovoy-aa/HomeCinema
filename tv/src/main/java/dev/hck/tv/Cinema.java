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

public class Cinema extends Activity {
    private static final String ORIGIN="http://localhost";
    final ExecutorService worker=Executors.newSingleThreadExecutor();
    final ExecutorService logWorker=Executors.newSingleThreadExecutor();
    final java.util.concurrent.atomic.AtomicBoolean syncing=new java.util.concurrent.atomic.AtomicBoolean();
    private void syncTrace(){
        if(logWorker.isShutdown()||!syncing.compareAndSet(false,true))return;
        try{logWorker.execute(()->{try{link.syncLogs(journal);}finally{syncing.set(false);}});}catch(RejectedExecutionException e){syncing.set(false);}
    }
    final Handler ui=new Handler(Looper.getMainLooper());
    private final java.util.concurrent.atomic.AtomicLong lastOnlineNotice=new java.util.concurrent.atomic.AtomicLong(-8000);
    private final java.util.concurrent.atomic.AtomicLong lastSearchNotice=new java.util.concurrent.atomic.AtomicLong(-10000);
    private boolean searchDialog,profileDialog;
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
    private void log(String name,long a,long b,long c){if(journal!=null)journal.log(name,a,b,c);}
    WebView web;
    FrameLayout root;
    volatile JSONObject active;
    boolean visible,loading,reopenRequested,lanTesting,lanPrompt;
    volatile String applied="";
    int checks=0;
    String notified="";
    static String profileVersion(JSONObject c){return c.optInt("rev",-1)+"|"+c.optString("torr")+"|"+c.optBoolean("online")+"|"+c.optBoolean("diagnosticMedia");}
    public void onCreate(Bundle b){
        super.onCreate(b);
        link=new Link(this);journal=dev.hck.diag.Journal.open(getFilesDir());dev.hck.diag.Journal.installCrashHandler("tv.crash");log("tv.start",Build.VERSION.SDK_INT,0,0);
        root=new FrameLayout(this);
        root.setBackgroundColor(0xff0a0d17);
        TextView welcome=new TextView(this);
        welcome.setText("NODE01   /   Lampa");welcome.setTextSize(27);
        welcome.setGravity(Gravity.CENTER);welcome.setTextColor(0xffa4b0ff);
        root.addView(welcome);setContentView(root);
        ui.postDelayed(()->{if(active==null&&!isDestroyed())open(link.current());},6500);
    }
    @Override protected void onResume(){super.onResume();visible=true;refresh(true);}
    @Override protected void onNewIntent(android.content.Intent intent){super.onNewIntent(intent);refresh(true);}
    @Override protected void onPause(){visible=false;log("tv.screen",0,0,0);syncTrace();ui.removeCallbacks(tick);super.onPause();}
    final Runnable tick=()->refresh(false);
    void refresh(boolean allowOpen){
        if(isDestroyed()||isFinishing())return;
        if(loading){reopenRequested|=allowOpen;return;}
        loading=true;
        worker.execute(()->{
            boolean failed=false,unchanged=false,recovered=linkState==0;
            try{
                JSONObject current=link.poll();
                repairRequired=false;
                if(linkState!=1){linkState=1;log("tv.link",1,0,0);}
                syncTrace();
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
            JSONObject c=link.current();
            ui.post(()->{
                loading=false;if(isDestroyed()||isFinishing())return;
                boolean applyNow=allowOpen||reopenRequested;reopenRequested=false;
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
                if(applyNow&&!link.p.contains("home"))Toast.makeText(this,"Подключите этот ТВ в NODE01 на телефоне",Toast.LENGTH_LONG).show();
                ui.removeCallbacks(tick);if(visible)ui.postDelayed(tick,60000);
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
        @JavascriptInterface public void exit(){ui.post(()->exitToHome());}
    }
    // Explicit remote-control action. Reuse the existing link worker; never
    // run in the background automatically or allocate the full test payload.
    public final class DiagnosticsBridge {
        @JavascriptInterface public void lanTest(){ui.post(()->runLanTest());}
        @JavascriptInterface public void profileStatus(){ui.post(()->showProfileStatus());}
    }
    private void showProfileStatus(){
        if(!visible||isDestroyed()||isFinishing()||profileDialog||searchDialog||lanPrompt||web==null||!(ORIGIN+"/index.html").equals(web.getUrl()))return;
        JSONObject c=active;
        String profile=c==null||!c.has("rev")?"Не получен":"№ "+c.optInt("rev")+" · "+(applied.equals("ok")?"скрипты загружены":applied.equals("error")?"ошибка применения":"применяется");
        JSONArray rows=c==null?null:c.optJSONArray("plugins");int count=rows==null?0:rows.length();
        String parser=c!=null&&!c.optString("parser").isEmpty()?"Настроен локальный шлюз NODE01. Источники выбираются на телефоне.":"Не включён в профиле телефона.";
        String online=c!=null&&c.optBoolean("online")?"Модуль доступен в профиле; видео отдельно не проверено.":"Не включён или ещё не готов на телефоне.";
        profileDialog=true;
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("NODE01 · Настройка")
            .setMessage("Профиль: "+profile+"\n\nРасширения NODE01: "+count+" выбрано. Управляйте ими на телефоне в разделе «Расширения», а не в штатном магазине Lampa.\n\nПоиск: "+parser+"\n\nОнлайн: "+online+"\n\nПосле изменения профиля вернитесь в Lampa.")
            .setPositiveButton("Закрыть",null)
            .setNeutralButton("Проверить связь",(d,w)->refresh(true)).create();
        dialog.setOnDismissListener(d->profileDialog=false);dialog.show();
    }
    private void runLanTest(){
        if(!visible||isDestroyed()||isFinishing()||lanTesting||lanPrompt)return;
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
                result=String.format(java.util.Locale.US,"Телефон → ТВ: %.1f Мбит/с\nПередано: 8 МиБ за %d мс\nДо начала передачи (соединение/TLS): %d мс\n\nКороткий локальный замер, не скорость интернета и не гарантия 4K. При низком результате сравните 5 ГГц и Ethernet.",sample.mbps(),sample.transferMs,sample.setupMs);
            }catch(Exception e){
                int code=e instanceof Link.Busy?429:e instanceof java.net.SocketTimeoutException?504:503;
                // No new event on failure, so legacy phone builds can still
                // receive the other diagnostic events.
                log("tv.request",11,(System.nanoTime()-started)/1000000,code);
                result=code==429?"Тест уже выполняется. Повторите через 5 секунд.":code==504?"Локальный тест не завершился вовремя. Проверьте Wi-Fi или Ethernet и повторите.":"Нет ответа от NODE01. Проверьте связь и версию клиента ТВ.";
            }
            syncTrace();
            final String message=result;
            ui.post(()->{lanTesting=false;if(visible&&!isDestroyed()&&!isFinishing()&&!lanPrompt){lanPrompt=true;AlertDialog d=new AlertDialog.Builder(this).setTitle("NODE01 · Результат LAN-теста").setMessage(message).setPositiveButton("Закрыть",null).create();d.setOnDismissListener(x->lanPrompt=false);d.show();}});
        });}catch(RejectedExecutionException e){lanTesting=false;}
    }
    void exitToHome(){
        log("tv.exit",1,0,0);syncTrace();
        if(!visible||isFinishing()||isDestroyed())return;
        try{
            android.content.Intent home=new android.content.Intent(android.content.Intent.ACTION_MAIN);
            home.addCategory(android.content.Intent.CATEGORY_HOME);
            home.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(home);
        }catch(Exception ignored){moveTaskToBack(true);}
        finishAndRemoveTask();
    }
    void open(JSONObject config){
        log("tv.profile",config.optInt("rev",-1),config.optBoolean("online")?1:0,0);
        active=config;checks=0;applied="";notified="";playbackBusy=false;recoveryPending=false;
        root.removeAllViews();if(web!=null)web.destroy();
        web=new WebView(this);web.setBackgroundColor(0xff0a0d17);
        WebSettings settings=web.getSettings();
        settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);
        settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new ExitBridge(),"HomeCinemaExit");
        web.addJavascriptInterface(new TraceBridge(),"Node01Trace");
        web.addJavascriptInterface(new DiagnosticsBridge(),"Node01Diagnostics");
        web.setWebChromeClient(new WebChromeClient(){
            @Override public boolean onConsoleMessage(ConsoleMessage msg){
                if(msg.messageLevel()==ConsoleMessage.MessageLevel.ERROR)log("tv.js_error",1,0,0);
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
                log("tv.web_error",error.getErrorCode(),req.isForMainFrame()?1:0,0);
            }
            @Override public void onReceivedHttpError(WebView w,WebResourceRequest req,WebResourceResponse res){
                if(req.isForMainFrame()||res.getStatusCode()>=500)log("tv.web_error",res.getStatusCode(),req.isForMainFrame()?1:0,1);
            }
            public WebResourceResponse shouldInterceptRequest(WebView w,WebResourceRequest request){
                Uri u=request.getUrl();
                if(!"localhost".equals(u.getHost())||!"http".equals(u.getScheme())||u.getPort()!=-1)return null;
                String path=u.getPath();
                try{
                    if("/profile.js".equals(path)){
                        if(!LocalResourcePolicy.allowed(request.getRequestHeaders()))throw new IOException();
                        return text("application/javascript","window.hcProfile="+config.toString()+";");
                    }
                    if("/api/v1/search".equals(path)){
                        if(!"GET".equals(request.getMethod())||u.getEncodedQuery()==null||u.getEncodedQuery().length()>4096)return text("application/json","[]");
                        String origin=request.getRequestHeaders().get("Origin");
                        if(origin!=null&&!ORIGIN.equals(origin))return text("application/json","[]");
                        long started=System.nanoTime();
                        try{String body=link.search(u.getEncodedQuery());log("tv.request",1,(System.nanoTime()-started)/1000000,200);return text("application/json",body);}
                        catch(Exception ex){
                            log("tv.request",1,(System.nanoTime()-started)/1000000,ex instanceof Link.Busy?429:ex instanceof java.net.SocketTimeoutException?504:503);
                            final String reason=ex instanceof Link.NoSources
                                ?"Нет включённых источников. На телефоне: NODE01 → Сервер → Выбрать источники поиска."
                                :ex instanceof Link.Busy?"Поиск занят. Повторите чуть позже."
                                :ex instanceof java.net.SocketTimeoutException?"Источники не ответили вовремя. Повторите поиск."
                                :"Локальный шлюз NODE01 не получил ответ. Проверьте «Сервер → Подготовка кинотеатра» на телефоне.";
                            searchNotice(reason);
                            return new WebResourceResponse("text/plain","utf-8",503,"Search unavailable",null,new ByteArrayInputStream(new byte[0]));
                        }
                    }
                    if(path.startsWith("/hc-diag/")){
                        String name=path.substring("/hc-diag/".length()),origin=request.getRequestHeaders().get("Origin");
                        if(!config.optBoolean("diagnosticMedia")||!"GET".equals(request.getMethod())||u.getEncodedQuery()!=null||!dev.hck.diag.DiagnosticMedia.allowed(name)||origin!=null&&!ORIGIN.equals(origin))throw new IOException();
                        long started=System.nanoTime();
                        try{
                            byte[] data=link.diagnostic(name);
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
                        try{
                            JSONObject result=link.online(path.substring(10),u.getEncodedQuery());
                            String mime=result.getString("mime");
                            if(!java.util.Arrays.asList("application/javascript","text/javascript","application/json","text/html","text/plain").contains(mime))throw new IOException();
                            log("tv.request",route,(System.nanoTime()-started)/1000000,200);
                            return text(mime,result.getString("body"));
                        }catch(Exception ex){
                            int code=ex instanceof Link.Busy?429:ex instanceof java.net.SocketTimeoutException?504:503;
                            log("tv.request",route,(System.nanoTime()-started)/1000000,code);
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
                    return new WebResourceResponse(mime==null?"application/octet-stream":mime,null,getAssets().open(path.equals("/bridge.js")?"bridge.js":"lampa"+path));
                }catch(Exception e){if(path.startsWith("/hc-online/"))log("tv.request",dev.hck.diag.Journal.onlineRoute(path.substring(10)),0,1);return new WebResourceResponse("text/plain","utf-8",404,"Not found",null,new ByteArrayInputStream(new byte[0]));}
            }
            public void onPageFinished(WebView w,String url){if(w==web&&url.equals(ORIGIN+"/index.html"))check(w,config.optInt("rev",-1));}
        });
        root.addView(web);web.requestFocus();web.loadUrl(ORIGIN+"/index.html");
    }
    void check(WebView view,int n){
        if(isDestroyed()||isFinishing()||view!=web||n<0)return;
        view.evaluateJavascript("window.hcResult||'loading'",r->{
            if(isDestroyed()||isFinishing()||view!=web)return;
            if("\"loading\"".equals(r)&&checks++<40){ui.postDelayed(()->check(view,n),1000);return;}
            boolean ok="\"ok\"".equals(r);
            applied=ok?"ok":"error";
            int currentRevision=active==null?n:active.optInt("rev",n);
            log("tv.profile",currentRevision,ok?1:0,1);
            worker.execute(()->link.ack(currentRevision,ok?"ok":"error"));
            if(!ok)Toast.makeText(this,"Проверьте расширения в NODE01",Toast.LENGTH_LONG).show();
        });
    }
    public final class TraceBridge{
        private long window;private int count;
        @JavascriptInterface public synchronized void event(int type,int a,int b,int c){
            long now=SystemClock.elapsedRealtime();if(now-window>=1000){window=now;count=0;}
            if(++count>20||a<0||a>100000||b<0||b>100000||c<0||c>100000)return;
            if(type==1&&(a>13||b>1||c!=0)||type==2&&(a>6||b!=0||c!=0)||
               type==3&&(a<1||a>12||c>4)||type==4&&(a>16384||b>16384||c!=0)||
               type==5&&(a>2||b!=0||c!=0)||type==6&&(a<1||a>3||c<1||c>3)||
               type==7&&(a>4320||b!=0||c!=0)||type==8&&(a<1||a>5||b!=0||c!=0))return;
            String code=type==1?"tv.click":type==2?"tv.screen":type==3?"tv.media":type==4?"tv.playquality":type==5?"tv.js_error":type==6?"tv.buffer":type==7?"tv.quality_requested":type==8?"tv.player_phase":null;
            if(type==8){
                if(a==4)playbackBusy=false;
                else playbackBusy=true;
            }
            if(type==3&&(a==1||a==3||a==4||a==6||a==7||a==8))playbackBusy=true;
            if(code!=null)log(code,a,b,c);
        }
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        int key=e.getKeyCode();
        if(e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0&&
            (key>=KeyEvent.KEYCODE_DPAD_UP&&key<=KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_BACK||key==KeyEvent.KEYCODE_ENTER||
            key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE||key==KeyEvent.KEYCODE_MEDIA_PLAY||key==KeyEvent.KEYCODE_MEDIA_PAUSE||key==KeyEvent.KEYCODE_MEDIA_STOP))
            log("tv.key",key,0,0);
        if(web!=null && e.getKeyCode()==KeyEvent.KEYCODE_BACK){
            if(e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0){
                web.evaluateJavascript("(function(){var e=new KeyboardEvent('keydown',{key:'Escape',code:'Escape',bubbles:true,cancelable:true});Object.defineProperty(e,'keyCode',{get:function(){return 8;}});Object.defineProperty(e,'which',{get:function(){return 8;}});document.dispatchEvent(e);})()",null);
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }
    @Override protected void onDestroy(){
        log("tv.stop",1,0,0);syncTrace();logWorker.shutdown();ui.removeCallbacksAndMessages(null);worker.shutdownNow();
        root.removeAllViews();if(web!=null)web.destroy();super.onDestroy();
    }
}
