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
    final Handler ui=new Handler(Looper.getMainLooper());
    Link link;
    WebView web;
    FrameLayout root;
    volatile JSONObject active;
    boolean visible,loading,reopenRequested;
    volatile String applied="";
    int checks=0;
    String notified="";
    static String profileVersion(JSONObject c){return c.optInt("rev",-1)+"|"+c.optString("torr")+"|"+c.optBoolean("online");}
    public void onCreate(Bundle b){
        super.onCreate(b);
        link=new Link(this);
        root=new FrameLayout(this);
        root.setBackgroundColor(0xff0b1720);
        TextView welcome=new TextView(this);
        welcome.setText("NODE01   /   Lampa");welcome.setTextSize(27);
        welcome.setGravity(Gravity.CENTER);welcome.setTextColor(0xff62e6bb);
        root.addView(welcome);setContentView(root);
        ui.postDelayed(()->{if(active==null&&!isDestroyed())open(link.current());},6500);
    }
    @Override protected void onResume(){super.onResume();visible=true;refresh(true);}
    @Override protected void onNewIntent(android.content.Intent intent){super.onNewIntent(intent);refresh(true);}
    @Override protected void onPause(){visible=false;ui.removeCallbacks(tick);super.onPause();}
    final Runnable tick=()->refresh(false);
    void refresh(boolean allowOpen){
        if(isDestroyed()||isFinishing())return;
        if(loading){reopenRequested|=allowOpen;return;}
        loading=true;
        worker.execute(()->{
            boolean failed=false;
            try{
                JSONObject current=link.poll();
                JSONObject a=active;
                String outcome=applied;
                if(a!=null&&profileVersion(a).equals(profileVersion(current))&&!outcome.isEmpty())
                    link.ack(current.optInt("rev",-1),outcome);
            }catch(Exception e){failed=true;}
            boolean error=failed;
            JSONObject c=link.current();
            ui.post(()->{
                loading=false;if(isDestroyed()||isFinishing())return;
                boolean applyNow=allowOpen||reopenRequested;reopenRequested=false;
                int n=c.optInt("rev",-1);
                if(active==null)open(c);
                else if(!profileVersion(c).equals(profileVersion(active))){
                    if(applyNow&&visible)open(c);
                    else if(!notified.equals(profileVersion(c))){
                        notified=profileVersion(c);worker.execute(()->link.ack(n,"pending"));
                        Toast.makeText(this,"Новые настройки при следующем открытии Lampa",Toast.LENGTH_SHORT).show();
                    }
                }
                if(applyNow&&error)Toast.makeText(this,"Нет связи с телефоном. Загружены локальные настройки",Toast.LENGTH_LONG).show();
                if(applyNow&&!link.p.contains("home"))Toast.makeText(this,"Подключите этот ТВ в NODE01 на телефоне",Toast.LENGTH_LONG).show();
                ui.removeCallbacks(tick);if(visible)ui.postDelayed(tick,60000);
            });
        });
    }
    WebResourceResponse text(String type,String data){
        WebResourceResponse r=new WebResourceResponse(type,"UTF-8",new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)));
        r.setResponseHeaders(java.util.Collections.singletonMap("Cache-Control","no-store"));return r;
    }
    // Only an exit command, no general native access or sensitive data.
    public final class ExitBridge {
        @JavascriptInterface public void exit(){ui.post(()->exitToHome());}
    }
    void exitToHome(){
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
        active=config;checks=0;applied="";notified="";
        root.removeAllViews();if(web!=null)web.destroy();
        web=new WebView(this);web.setBackgroundColor(0xff0b1720);
        WebSettings settings=web.getSettings();
        settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);
        settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new ExitBridge(),"HomeCinemaExit");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient(){
            public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){
                if(r.isForMainFrame()&&"homecinema://exit".equals(r.getUrl().toString())&&w==web
                    &&(ORIGIN+"/index.html").equals(w.getUrl())){
                    exitToHome();return true;
                }
                return r.isForMainFrame()&&!r.getUrl().toString().equals(ORIGIN+"/index.html");
            }
            public WebResourceResponse shouldInterceptRequest(WebView w,WebResourceRequest request){
                Uri u=request.getUrl();
                if(!"localhost".equals(u.getHost())||!"http".equals(u.getScheme())||u.getPort()!=-1)return null;
                String path=u.getPath();
                try{
                    if("/profile.js".equals(path))return text("application/javascript","window.hcProfile="+config.toString()+";");
                    if("/api/v1/search".equals(path)){
                        if(!"GET".equals(request.getMethod())||u.getEncodedQuery()==null||u.getEncodedQuery().length()>4096)return text("application/json","[]");
                        String origin=request.getRequestHeaders().get("Origin");
                        if(origin!=null&&!ORIGIN.equals(origin))return text("application/json","[]");
                        try{return text("application/json",link.search(u.getEncodedQuery()));}
                        catch(Exception ex){
                            final String reason=ex instanceof Link.NoSources
                                ?"Поиск не настроен: добавьте источник Prowlarr на телефоне."
                                :"Поиск недоступен. Проверьте Prowlarr в NODE01.";
                            ui.post(()->{if(!isFinishing()&&!isDestroyed())
                                Toast.makeText(Cinema.this,reason,Toast.LENGTH_LONG).show();});
                            return new WebResourceResponse("text/plain","utf-8",503,"Search unavailable",null,new ByteArrayInputStream(new byte[0]));
                        }
                    }
                    if(path.startsWith("/hc-online/")){
                        String origin=request.getRequestHeaders().get("Origin");
                        if(!config.optBoolean("online")||!"GET".equals(request.getMethod())||origin!=null&&!ORIGIN.equals(origin))throw new IOException();
                        JSONObject result=link.online(path.substring(10),u.getEncodedQuery());
                        String mime=result.getString("mime");
                        if(!java.util.Arrays.asList("application/javascript","text/javascript","application/json","text/html","text/plain").contains(mime))throw new IOException();
                        return text(mime,result.getString("body"));
                    }
                    if(path.startsWith("/addon/")){
                        int i=Integer.parseInt(path.substring(7));
                        return text("application/javascript",config.getJSONArray("plugins").getJSONObject(i).getString("source"));
                    }
                    if(path.contains("..")||path.contains("\\"))throw new IOException();
                    String mime=path.endsWith(".js")?"application/javascript":path.endsWith(".css")?"text/css":
                        path.endsWith(".html")?"text/html":path.endsWith(".svg")?"image/svg+xml":path.endsWith(".json")?"application/json":
                        android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(MimeTypeMap.getFileExtensionFromUrl(path));
                    return new WebResourceResponse(mime==null?"application/octet-stream":mime,null,getAssets().open(path.equals("/bridge.js")?"bridge.js":"lampa"+path));
                }catch(Exception e){return new WebResourceResponse("text/plain","utf-8",404,"Not found",null,new ByteArrayInputStream(new byte[0]));}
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
            worker.execute(()->link.ack(n,ok?"ok":"error"));
            if(!ok)Toast.makeText(this,"Проверьте расширения в NODE01",Toast.LENGTH_LONG).show();
        });
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        if(web!=null && e.getKeyCode()==KeyEvent.KEYCODE_BACK){
            if(e.getAction()==KeyEvent.ACTION_DOWN&&e.getRepeatCount()==0){
                web.evaluateJavascript("(function(){var e=new KeyboardEvent('keydown',{key:'Escape',code:'Escape',bubbles:true,cancelable:true});Object.defineProperty(e,'keyCode',{get:function(){return 8;}});Object.defineProperty(e,'which',{get:function(){return 8;}});document.dispatchEvent(e);})()",null);
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }
    @Override protected void onDestroy(){
        ui.removeCallbacksAndMessages(null);worker.shutdownNow();
        root.removeAllViews();if(web!=null)web.destroy();super.onDestroy();
    }
}
