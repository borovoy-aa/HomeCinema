package dev.hck.tv;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** Native personal-video screen. Only an explicit, scoped command may launch
 * it; no arbitrary URI, shell arguments, embedded browser or public port. */
public final class TvPlayback extends Activity implements SurfaceHolder.Callback {
    static final String ACTION="dev.hck.tv.PLAY_PERSONAL";
    private static java.lang.ref.WeakReference<TvPlayback> foreground=new java.lang.ref.WeakReference<>(null);
    static boolean deliverControl(String controlId){
        TvPlayback player=foreground.get();
        return player!=null&&player.queueControl(controlId);
    }
    private static final long HEARTBEAT=15000L;
    private static final int BG=0xff101523,TEXT=0xffeff2fa,DIM=0xffa3afca,ACCENT=0xffb0b9ff;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final HandlerThread playerThread=new HandlerThread("node01-native-player");
    private Handler player;
    private final ThreadPoolExecutor wire=new ThreadPoolExecutor(0,1,10,TimeUnit.SECONDS,new ArrayBlockingQueue<>(4),r->{
        Thread t=new Thread(r,"node01-playback-wire");t.setDaemon(true);return t;
    });
    private Link link;
    private SurfaceView surfaceView;
    private TextView heading,status;
    private LinearLayout controlsPanel;
    private Button toggle,back;
    private volatile Surface surface;
    private volatile boolean visible,closed;
    private final Runnable hideControls=()->{
        if(controlsPanel!=null&&visible&&!closed)controlsPanel.setVisibility(View.INVISIBLE);
    };
    private boolean autoHide;
    private void refreshHideDeadline(){
        ui.removeCallbacks(hideControls);
        if(autoHide)ui.postDelayed(hideControls,4500);
    }
    private volatile int launchGeneration;
    private String pendingCommand="",lastCommand="";
    // Player state is owned exclusively by playerThread.
    private volatile Session active;
    private static final class Session {
        final Link.PlaybackStart start;
        final dev.hck.diag.PlaybackTiming timing=new dev.hck.diag.PlaybackTiming(SystemClock.elapsedRealtime());
        MediaPlayer media;
        TvPlaybackDataSource data;
        boolean prepared,frame,playing,retired,initialSeek;
        Runnable firstFrameDeadline,seekDeadline;
        Link.PlaybackControl pendingSeek;
        Session(Link.PlaybackStart start){this.start=start;}
    }
    private static final class Report{
        final Link.PlaybackStart start;final String state,reason,rates,timing;final long position,duration,sequence;final int height;final boolean frame,terminal;
        Report(Link.PlaybackStart start,String state,String reason,long position,long duration,int height,boolean frame,boolean terminal){
            this(start,state,reason,position,duration,height,frame,terminal,"","");
        }
        Report(Link.PlaybackStart start,String state,String reason,long position,long duration,int height,boolean frame,boolean terminal,String rates,String timing){
            this.start=start;this.sequence=start.reportSequence.incrementAndGet();this.state=state;this.reason=reason;this.position=position;this.duration=duration;this.height=height;this.frame=frame;this.terminal=terminal;this.rates=rates;this.timing=timing;
        }
    }
    private final AtomicReference<Report> lastReport=new AtomicReference<>();
    private final java.util.concurrent.atomic.AtomicBoolean draining=new java.util.concurrent.atomic.AtomicBoolean();
    private int dp(float value){return Math.round(value*getResources().getDisplayMetrics().density);}
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);link=new Link(this);playerThread.start();player=new Handler(playerThread.getLooper());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root=new FrameLayout(this);root.setBackgroundColor(Color.BLACK);
        surfaceView=new SurfaceView(this);root.addView(surfaceView,new FrameLayout.LayoutParams(-1,-1));surfaceView.getHolder().addCallback(this);
        LinearLayout panel=new LinearLayout(this);controlsPanel=panel;panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(24),dp(16),dp(24),dp(16));panel.setBackgroundColor(0xdb101523);
        TextView brand=new TextView(this);brand.setText("NODE01  /  ВИДЕО");brand.setTextColor(ACCENT);brand.setTextSize(13);panel.addView(brand);
        heading=new TextView(this);heading.setTextColor(TEXT);heading.setTextSize(24);heading.setMaxLines(1);heading.setEllipsize(android.text.TextUtils.TruncateAt.END);panel.addView(heading);
        status=new TextView(this);status.setTextColor(DIM);status.setTextSize(17);panel.addView(status);
        LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);
        toggle=button("Пауза");toggle.setEnabled(false);toggle.setOnClickListener(v->player.post(this::toggle));row.addView(toggle);
        back=button("Закрыть");back.setOnClickListener(v->finish());row.addView(back);panel.addView(row);
        FrameLayout.LayoutParams overlay=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);
        root.addView(panel,overlay);setContentView(root);back.requestFocus();
        if(saved!=null){paint("Просмотр не восстановлен","Откройте видео с телефона ещё раз.",false,false);}
        else acceptIntent(getIntent());
    }
    private Button button(String title){
        Button b=new Button(this);b.setText(title);b.setAllCaps(false);b.setTextSize(16);b.setTextColor(TEXT);
        // The drawable already provides immediate focus. Avoid a second
        // elevation transition on every D-pad step over the video surface.
        b.setStateListAnimator(null);b.setElevation(0);
        android.graphics.drawable.GradientDrawable normal=new android.graphics.drawable.GradientDrawable();normal.setColor(0xff253049);normal.setCornerRadius(dp(10));
        android.graphics.drawable.GradientDrawable focus=new android.graphics.drawable.GradientDrawable();focus.setColor(0xff46527f);focus.setCornerRadius(dp(10));focus.setStroke(dp(2),ACCENT);
        android.graphics.drawable.StateListDrawable bg=new android.graphics.drawable.StateListDrawable();bg.addState(new int[]{android.R.attr.state_focused},focus);bg.addState(new int[]{},normal);b.setBackground(bg);
        b.setPadding(dp(22),0,dp(22),0);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(50));lp.setMargins(0,dp(10),dp(12),0);b.setLayoutParams(lp);return b;
    }
    private void paint(String title,String text,boolean usable,boolean playing){
        if(closed)return;
        if(!title.contentEquals(heading.getText()))heading.setText(title);
        if(!text.contentEquals(status.getText()))status.setText(text);
        String action=playing?"Пауза":"Воспроизвести";
        if(!action.contentEquals(toggle.getText()))toggle.setText(action);
        if(toggle.isEnabled()!=usable)toggle.setEnabled(usable);
        if(controlsPanel.getVisibility()!=View.VISIBLE)controlsPanel.setVisibility(View.VISIBLE);
        if(usable&&!toggle.hasFocus()&&!back.hasFocus())toggle.requestFocus();
        autoHide=usable&&playing;
        refreshHideDeadline();
    }
    private void render(Session s,String text){
        boolean playing=s.playing,usable=s.frame&&!s.retired;
        ui.post(()->{if(!closed&&visible&&active==s)paint(s.start.title,text,usable,playing);});
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getKeyCode()!=KeyEvent.KEYCODE_BACK&&
            controlsPanel!=null){
            if(autoHide)refreshHideDeadline();
            if(controlsPanel.getVisibility()!=View.VISIBLE){
                controlsPanel.setVisibility(View.VISIBLE);toggle.requestFocus();
                return true; // first press reveals controls, never toggles blindly
            }
        }
        return super.dispatchKeyEvent(event);
    }
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);acceptIntent(intent);}
    private void acceptIntent(Intent intent){
        String command=intent==null?null:intent.getStringExtra("commandId");
        if(intent==null||!ACTION.equals(intent.getAction())||command==null||!command.matches("[0-9a-f]{32}")){
            if(lastCommand.isEmpty())paint("Нет команды","Выберите видео на телефоне.",false,false);return;
        }
        if(command.equals(lastCommand)||command.equals(pendingCommand))return;
        // Fill the first layout before surfaceCreated. Avoid measuring an
        // empty header, then resizing the overlay during the first traversal.
        if(active==null)paint("Открываем видео","Проверяем подтверждённую команду…",false,false);
        pendingCommand=command;launchIfReady();
    }
    @Override protected void onStart(){super.onStart();visible=true;foreground=new java.lang.ref.WeakReference<>(this);launchIfReady();}
    @Override public void surfaceCreated(SurfaceHolder holder){surface=holder.getSurface();launchIfReady();}
    @Override public void surfaceChanged(SurfaceHolder holder,int format,int width,int height){}
    @Override public void surfaceDestroyed(SurfaceHolder holder){
        surface=null;launchGeneration++;if(player!=null)player.post(()->retireActive("player"));
    }
    private void launchIfReady(){
        Surface target=surface;
        if(closed||!visible||target==null||!target.isValid()||pendingCommand.isEmpty())return;
        String command=pendingCommand;pendingCommand="";lastCommand=command;
        int generation=++launchGeneration;
        try{wire.execute(()->{
            Link.PlaybackStart start;
            try{start=link.beginPlayback(command,()->alive(generation,target));}
            catch(Exception denied){ui.post(()->{if(alive(generation,target)&&active==null)paint("Не удалось открыть","Команда устарела или связь потеряна. Повторите на телефоне.",false,false);});return;}
            if(!alive(generation,target)){safeReport(new Report(start,"failed","player",0,0,0,false,true));return;}
            player.post(()->{
                if(!alive(generation,target)){enqueueReport(new Report(start,"failed","player",0,0,0,false,true));return;}
                // The old session is retired only after the exact new begin was acknowledged.
                retireActive("replaced");open(start,target);
            });
        });}catch(RejectedExecutionException busy){paint("Команда занята","Повторите после завершения текущей операции.",false,false);}
    }
    private boolean alive(int generation,Surface target){
        return !closed&&visible&&launchGeneration==generation&&surface==target&&target.isValid();
    }
    private void open(Link.PlaybackStart start,Surface target){
        Session s=new Session(start);active=s;render(s,"Загрузка видео…");
        try{
            s.data=new TvPlaybackDataSource(link,start.binding,start.revision,start.session,start.bytes);
            MediaPlayer m=new MediaPlayer();s.media=m;
            m.setSurface(target);
            m.setAudioAttributes(new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE).build());
            m.setOnPreparedListener(p->{if(active!=s||s.retired)return;s.prepared=true;
                try{
                    if(s.start.startPosition>0){
                        if(p.getDuration()<=0||s.start.startPosition>=p.getDuration()){fail(s,"unsupported");return;}
                        s.initialSeek=true;render(s,"Переходим к сохранённой позиции…");
                        p.seekTo(s.start.startPosition,MediaPlayer.SEEK_CLOSEST);
                    }else startRendering(s);
                }catch(RuntimeException e){fail(s,"player");}});
            m.setOnInfoListener((p,what,extra)->{
                if(active==s&&!s.retired&&what==MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START){
                    if(!s.frame){
                        s.frame=true;s.timing.firstFrame(SystemClock.elapsedRealtime());if(s.firstFrameDeadline!=null)player.removeCallbacks(s.firstFrameDeadline);render(s,"Воспроизведение");
                        enqueueReport(sample(s,"playing","",false));player.removeCallbacks(beat);player.postDelayed(beat,HEARTBEAT);
                    }
                    return true;
                }
                if(active==s&&!s.retired&&what==MediaPlayer.MEDIA_INFO_BUFFERING_START){s.timing.bufferingStart(SystemClock.elapsedRealtime());render(s,"Буферизация…");}
                if(active==s&&!s.retired&&what==MediaPlayer.MEDIA_INFO_BUFFERING_END){s.timing.bufferingEnd(SystemClock.elapsedRealtime());render(s,s.playing?"Воспроизведение":"Пауза");}
                return false;
            });
            m.setOnSeekCompleteListener(p->{
                if(active!=s||s.retired)return;
                if(s.initialSeek){
                    s.initialSeek=false;
                    try{if(Math.abs((long)p.getCurrentPosition()-s.start.startPosition)>5000){fail(s,"unsupported");return;}}
                    catch(RuntimeException failed){fail(s,"player");return;}
                    startRendering(s);return;
                }
                if(s.pendingSeek==null)return;
                Link.PlaybackControl command=s.pendingSeek;s.pendingSeek=null;
                if(s.playing)s.timing.resume(SystemClock.elapsedRealtime());
                if(s.seekDeadline!=null)player.removeCallbacks(s.seekDeadline);
                Report evidence=sample(s,s.playing?"playing":"paused","",false);
                finishControl(s,command,Math.abs(evidence.position-command.position)<=5000,evidence);
            });
            m.setOnCompletionListener(p->{if(active==s&&!s.retired){
                Report finished=sample(s,s.frame?"ended":"failed",s.frame?"":"decode",true);release(s);enqueueReport(finished);
                ui.post(()->{if(!closed&&visible)paint(start.title,"Просмотр завершён",false,false);});
            }});
            m.setOnErrorListener((p,what,extra)->{if(active==s&&!s.retired)fail(s,extra==MediaPlayer.MEDIA_ERROR_IO?"network":"decode");return true;});
            s.firstFrameDeadline=()->{if(active==s&&!s.retired&&!s.frame)fail(s,"timeout");};
            player.postDelayed(s.firstFrameDeadline,35000);
            m.setDataSource(s.data);m.prepareAsync();
        }catch(Exception failure){fail(s,"player");}
    }
    private void startRendering(Session s){
        try{s.media.start();s.playing=true;render(s,"Ожидаем первый кадр…");}
        catch(RuntimeException failed){fail(s,"player");}
    }
    private final Runnable beat=new Runnable(){public void run(){
        Session s=active;if(s==null||s.retired||!s.frame)return;
        enqueueReport(sample(s,s.playing?"playing":"paused","",false));
        if(visible&&!closed)player.postDelayed(this,HEARTBEAT);
    }};
    private Report sample(Session s,String state,String reason,boolean terminal){
        long position=0,duration=0;int height=0;
        if(s.media!=null&&s.prepared)try{
            duration=Math.max(0,Math.min(86400000L,s.media.getDuration()));
            position=Math.max(0,Math.min(86400000L,s.media.getCurrentPosition()));
            if(duration>0)position=Math.min(position,duration);
            int h=s.media.getVideoHeight();height=h>=64&&h<=4320?h:0;
        }catch(RuntimeException ignored){}
        if(terminal)s.timing.pause(SystemClock.elapsedRealtime());
        return new Report(s.start,state,reason,position,duration,height,s.frame,terminal,s.data==null?"":s.data.rateSnapshot(),s.timing.snapshot(SystemClock.elapsedRealtime()).wire());
    }
    /** Receives only an opaque ID via a DUMP-protected receiver. Claiming via
     * the existing authenticated gateway is mandatory; no local toggle or
     * arbitrary seek can be triggered by a broadcast alone. */
    private boolean queueControl(String id){
        Session s=active;
        if(closed||!visible||s==null||id==null||!id.matches("[0-9a-f]{32}"))return false;
        try{wire.execute(()->{
            try{
                Link.PlaybackControl command=Link.claimPlaybackControl(s.start,id);
                if(command!=null)player.post(()->applyControl(s,command));
            }catch(Exception ignored){}
        });return true;}catch(RejectedExecutionException busy){return false;}
    }
    private void applyControl(Session s,Link.PlaybackControl command){
        if(closed||!visible||active!=s||s.retired||!s.frame||s.pendingSeek!=null){
            finishControl(s,command,false,null);return;
        }
        try{
            if("seek".equals(command.operation)){
                if(s.media.getDuration()<=0||command.position>s.media.getDuration()){
                    finishControl(s,command,false,null);return;
                }
                s.pendingSeek=command;s.timing.seek(SystemClock.elapsedRealtime());
                s.seekDeadline=()->{
                    if(active==s&&s.pendingSeek==command){s.pendingSeek=null;if(s.playing)s.timing.resume(SystemClock.elapsedRealtime());finishControl(s,command,false,null);}
                };
                player.postDelayed(s.seekDeadline,6500);
                s.media.seekTo(command.position,MediaPlayer.SEEK_CLOSEST);
                return;
            }
            boolean want="play".equals(command.operation);
            if(s.media.isPlaying()!=want){if(want)s.media.start();else s.media.pause();}
            s.playing=s.media.isPlaying();
            if(s.playing)s.timing.resume(SystemClock.elapsedRealtime());else s.timing.pause(SystemClock.elapsedRealtime());
            render(s,s.playing?"Воспроизведение":"Пауза");
            finishControl(s,command,s.playing==want,sample(s,s.playing?"playing":"paused","",false));
        }catch(RuntimeException failed){
            if(s.pendingSeek==command){s.pendingSeek=null;if(s.playing)s.timing.resume(SystemClock.elapsedRealtime());}
            if(s.seekDeadline!=null)player.removeCallbacks(s.seekDeadline);
            finishControl(s,command,false,null);
        }
    }
    private void finishControl(Session s,Link.PlaybackControl command,boolean applied,Report evidence){
        try{wire.execute(()->{
            try{
                boolean verified=applied&&evidence!=null;
                if(verified){
                    try{Link.reportPlayback(evidence.start,evidence.state,evidence.position,evidence.duration,evidence.height,evidence.frame,evidence.reason,evidence.rates,evidence.timing,evidence.sequence);}
                    catch(Exception lost){verified=false;}
                }
                Link.finishPlaybackControl(s.start,command.id,verified);
            }catch(Exception ignored){}
        });}catch(RejectedExecutionException closed){}
    }
    private void toggle(){
        Session s=active;if(s==null||s.retired||!s.frame||s.pendingSeek!=null)return;
        try{
            if(s.playing){s.media.pause();s.playing=false;s.timing.pause(SystemClock.elapsedRealtime());render(s,"Пауза");enqueueReport(sample(s,"paused","",false));}
            else{s.media.start();s.playing=true;s.timing.resume(SystemClock.elapsedRealtime());render(s,"Воспроизведение");enqueueReport(sample(s,"playing","",false));}
        }catch(RuntimeException failure){fail(s,"player");}
    }
    private void fail(Session s,String reason){
        Report report=sample(s,"failed",reason,true);release(s);enqueueReport(report);
        String phase=report.frame?"Воспроизведение прервалось.":"Видео не запустилось.";
        String action="network".equals(reason)?" Проверьте связь с телефоном и откройте видео снова.":" Откройте видео ещё раз с телефона.";
        ui.post(()->{if(!closed&&visible&&active==null)paint(s.start.title,phase+action,false,false);});
    }
    private void retireActive(String reason){
        Session s=active;if(s==null)return;
        Report report=sample(s,s.frame?"ended":"failed",s.frame?"":"player",true);
        release(s);if(!"replaced".equals(reason))enqueueReport(report);
    }
    private void release(Session s){
        if(s.retired)return;s.retired=true;if(active==s)active=null;player.removeCallbacks(beat);if(s.firstFrameDeadline!=null)player.removeCallbacks(s.firstFrameDeadline);
        if(s.seekDeadline!=null)player.removeCallbacks(s.seekDeadline);
        if(s.pendingSeek!=null){Link.PlaybackControl pending=s.pendingSeek;s.pendingSeek=null;finishControl(s,pending,false,null);}
        // Abort a blocked range before releasing the native decoder.
        if(s.data!=null)try{s.data.close();}catch(Exception ignored){}
        if(s.media!=null)try{s.media.release();}catch(RuntimeException ignored){}
        s.data=null;s.media=null;
    }
    /** Coalesce ordinary telemetry: no queue growing with playback time. An
     * explicit terminal event is not overwritten by an older heartbeat. */
    private void enqueueReport(Report report){
        lastReport.updateAndGet(old->old!=null&&old.terminal&&!report.terminal&&old.start==report.start?old:report);
        drain();
    }
    private void drain(){
        if(!draining.compareAndSet(false,true))return;
        try{wire.execute(()->{
            try{Report r;while((r=lastReport.getAndSet(null))!=null)safeReport(r);}
            finally{draining.set(false);if(lastReport.get()!=null)drain();}
        });}catch(RejectedExecutionException stopped){draining.set(false);}
    }
    private static void safeReport(Report r){
        try{Link.reportPlayback(r.start,r.state,r.position,r.duration,r.height,r.frame,r.reason,r.rates,r.timing,r.sequence);}catch(Exception ignored){}
    }
    @Override protected void onStop(){
        visible=false;launchGeneration++;pendingCommand="";ui.removeCallbacks(hideControls);if(foreground.get()==this)foreground.clear();
        if(player!=null)player.post(()->retireActive("player"));
        super.onStop();
    }
    @Override protected void onDestroy(){
        closed=true;visible=false;launchGeneration++;
        if(player!=null)player.post(()->{retireActive("player");wire.shutdown();playerThread.quitSafely();});
        super.onDestroy();
    }
}
