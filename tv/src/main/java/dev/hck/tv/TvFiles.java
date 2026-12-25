package dev.hck.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.text.TextUtils;
import dev.hck.diag.Journal;
import dev.hck.diag.TvFileFormat;
import java.io.File;
import java.util.Locale;
import java.util.concurrent.*;

/** Explicit personal-file receipt and offline playback; no broad storage permission. */
public final class TvFiles extends Activity {
    private static final int BG=0xff101523, TEXT=0xffeff2fa, DIM=0xffa3afca, ACCENT=0xffb0b9ff;
    private static TvFileInbox shared;
    private static synchronized TvFileInbox inbox(Activity a){
        if(shared==null)shared=new TvFileInbox(new File(a.getFilesDir(),"tv-receipt"));return shared;
    }
    private final ExecutorService work=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"node01-tv-files");t.setDaemon(true);return t;
    });
    private Link link;
    private TvFileInbox files;
    private Journal journal;
    private Link.TvFileTransfer task;
    private Link.TvFileOffer offered;
    private volatile long lastPaint;
    private TextView status,description;
    private LinearLayout actions;
    private ProgressBar progress;
    private VideoView video;
    private MediaController videoControls;
    private ImageView photoView;
    private Bitmap photo;
    private boolean viewing,paused;

    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);link=new Link(this);files=inbox(this);journal=Journal.open(getFilesDir());
        Journal.installCrashHandler("tv.crash");log(1,0,0);
        render("Ваши файлы",null);
        if(files.available()&&files.receipt()==null&&files.capacity()>0)check();
    }
    private void log(long action,long result,long metric){if(journal!=null)journal.log("tv.file",action,result,metric);}
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView label(String text,int sp,int color,boolean bold){
        TextView t=new TextView(this);t.setText(text);t.setTextSize(sp);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;
    }
    private GradientDrawable shape(int fill,int stroke){
        GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(12));d.setStroke(dp(2),stroke);return d;
    }
    private Button add(String title,Runnable press){
        Button b=new Button(this);b.setText(title);b.setAllCaps(false);b.setTextSize(17);
        b.setTextColor(TEXT);b.setPadding(dp(22),0,dp(22),0);
        StateListDrawable states=new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},shape(0xff394777,ACCENT));
        states.addState(new int[]{},shape(0xff253049,0xff414d68));
        b.setBackground(states);b.setFocusable(true);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,dp(54));lp.setMargins(0,0,dp(12),0);
        actions.addView(b,lp);b.setOnClickListener(v->press.run());return b;
    }
    private static String size(long bytes){return bytes>=1073741824L?
        String.format(Locale.ROOT,"%.2f ГиБ",bytes/1073741824d):String.format(Locale.ROOT,"%.1f МиБ",bytes/1048576d);}
    private void render(String title,String note){
        viewing=false;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(44),dp(32),dp(44),dp(30));root.setBackgroundColor(BG);
        root.addView(label("NODE01   /   ФАЙЛЫ",15,ACCENT,true));space(root,18);
        status=label(title,30,TEXT,true);root.addView(status);space(root,12);
        description=label("",19,DIM,false);description.setMaxLines(4);description.setEllipsize(TextUtils.TruncateAt.END);root.addView(description);
        space(root,18);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(1000);progress.setVisibility(View.GONE);
        root.addView(progress,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(10)));space(root,20);
        actions=new LinearLayout(this);actions.setOrientation(LinearLayout.HORIZONTAL);root.addView(actions);
        root.addView(new View(this),new LinearLayout.LayoutParams(1,0,1));
        TextView hint=label("Назад — вернуться в NODE01",15,DIM,false);root.addView(hint);setContentView(root);
        File saved=files.receipt();
        Button first;
        if(!files.available()){
            description.setText("Хранилище недоступно. Перезапустите приложение; ваши файлы не будут удалены.");first=add("Назад",this::finish);
        }else if(task!=null){
            description.setText(note==null?"Подождите…":note);progress.setVisibility(View.VISIBLE);
            first=add("Отменить",this::cancel);
        }else if(saved!=null){
            status.setText(saved.getName());description.setText(size(saved.length())+" · Сохранён на телевизоре\n"+(note==null?"Откройте вручную. Для нового файла сначала удалите эту копию.":note));
            first=add("Открыть",()->open(saved));add("Удалить",()->confirmDelete(saved));add("Назад",this::finish);
        }else if(offered!=null&&task==null){
            status.setText("Файл с телефона");description.setText(offered.name+" · "+size(offered.size)+"\n"+(offered.size>files.capacity()?"Недостаточно свободного места на ТВ.":"Сохранить копию только на этом телевизоре?"));
            if(offered.size<=files.capacity())first=add("Принять файл",this::receive);
            else first=add("Обновить",this::check);
            add("Назад",this::finish);
        }else{
            description.setText(note==null?(files.capacity()<16?"Для новой копии недостаточно места на ТВ. Освободите место, затем проверьте предложение.":"На телефоне откройте «Файлы», выберите сохранённый файл и «Отправить на телевизор»."):note);
            first=add("Проверить предложение",this::check);add("Назад",this::finish);
        }
        first.requestFocus();
    }
    private void space(LinearLayout view,int pixels){view.addView(new View(this),new LinearLayout.LayoutParams(1,dp(pixels)));}
    private boolean current(Link.TvFileTransfer request){return !paused&&!isFinishing()&&!isDestroyed()&&task==request;}
    private void check(){
        if(task!=null||files.receipt()!=null)return;
        offered=null;Link.TvFileTransfer request=new Link.TvFileTransfer();task=request;
        render("Проверяем телефон","Проверка только этого телевизора. Скачивание не запускается.");
        progress.setIndeterminate(true);log(2,0,0);
        work.execute(()->{
            Link.TvFileOffer next=null;String error=null;
            try{next=link.fileOffer(request);}
            catch(Link.RepairRequired e){error="Телевизор ещё не привязан. Подключите его в NODE01 на телефоне.";}
            catch(Link.Forbidden e){error="Проверьте версию NODE01 на телефоне и привязку ТВ. Телефон не разрешил запрос.";}
            catch(Exception e){error="Нет связи с телефоном. Убедитесь, что оба устройства в домашней сети и NODE01 запущен.";}
            final Link.TvFileOffer result=next;final String reason=error;
            runOnUiThread(()->{if(!current(request))return;task=null;offered=result;
                log(2,reason==null?(result==null?2:1):3,0);
                render("Ваши файлы",reason!=null?reason:result==null?"Нет предложения. Отправьте фото или видео с телефона и нажмите «Проверить предложение».":null);
            });
        });
    }
    private void receive(){
        if(task!=null||offered==null)return;
        final Link.TvFileOffer offer=offered;
        if(offer.size>files.capacity()){render("Ваши файлы","Недостаточно места");return;}
        offered=null;Link.TvFileTransfer request=new Link.TvFileTransfer();task=request;lastPaint=0;
        render("Принимаем файл",offer.name+" · "+size(offer.size));log(3,0,0);
        work.execute(()->{
            String error=null;
            try{
                link.receiveFile(offer,files,request,bytes->{
                    long now=android.os.SystemClock.elapsedRealtime();
                    if(bytes<offer.size&&now-lastPaint<250)return;
                    lastPaint=now;
                    runOnUiThread(()->{if(current(request)){
                        progress.setProgress((int)(1000d*bytes/offer.size));
                        description.setText(size(bytes)+" / "+size(offer.size)+(bytes==offer.size?" · проверено":" · записано"));
                    }});
                });
            }catch(TvFileInbox.NoSpace e){error="Недостаточно места на телевизоре. Копия не сохранена.";}
            catch(TvFileInbox.Busy e){error="Хранилище занято. Удалите ранее принятый файл или дождитесь закрытия передачи.";}
            catch(Exception e){error="Передача не завершилась или предложение отозвано. Проверьте связь и отправьте файл заново.";}
            final String reason=error;
            runOnUiThread(()->{if(!current(request)){if(!paused&&!isFinishing()&&!isDestroyed()&&task==null&&files.receipt()!=null)render("Файл сохранён","Копия уже была сохранена до отмены.");return;}task=null;log(3,reason==null?1:3,0);
                render(reason==null?"Файл сохранён":"Передача прервана",reason==null?"Целостность проверена.":reason);});
        });
    }
    private void cancel(){
        Link.TvFileTransfer active=task;task=null;offered=null;
        if(active!=null){active.cancel();log(4,0,0);}
        if(!paused&&!isFinishing())render("Ваши файлы","Проверка или передача отменена. При необходимости отправьте файл заново.");
    }
    private void confirmDelete(File f){
        if(!f.equals(files.receipt()))return;
        new AlertDialog.Builder(this).setTitle("Удалить копию с телевизора?")
            .setMessage("Исходный файл на телефоне не изменится.")
            .setNegativeButton("Отмена",null).setPositiveButton("Удалить",(d,w)->{
                boolean ok=files.delete();log(5,ok?1:3,0);render("Ваши файлы",ok?"Копия удалена.":"Не удалось удалить копию.");
            }).show();
    }
    private void open(File f){
        if(!f.equals(files.receipt()))return;
        offered=null;String mime=TvFileFormat.mime(f.getName());log(6,0,0);
        if(mime==null)return;
        if(mime.startsWith("image/")){
            // Decode only on the existing screen worker. Canceled or stale
            // decodes cannot display content after the screen is closed.
            Link.TvFileTransfer request=new Link.TvFileTransfer();task=request;
            render("Открываем фото","Подготавливаем изображение для экрана.");progress.setIndeterminate(true);
            work.execute(()->{
                Bitmap decoded=null;
                try{
                    BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;
                    if(f.length()>64L*1024*1024||!request.alive())throw new IllegalArgumentException();
                    BitmapFactory.decodeFile(f.getAbsolutePath(),options);
                    if(options.outWidth<=0||options.outHeight<=0||options.outWidth>32768||options.outHeight>32768)throw new IllegalArgumentException();
                    int sample=1;while(((long)options.outWidth/sample)*((long)options.outHeight/sample)>2304000L&&sample<65536)sample*=2;
                    if(!request.alive())throw new IllegalArgumentException();
                    options.inJustDecodeBounds=false;options.inSampleSize=sample;
                    decoded=BitmapFactory.decodeFile(f.getAbsolutePath(),options);
                }catch(RuntimeException|OutOfMemoryError unsupported){}
                final Bitmap image=decoded;
                runOnUiThread(()->{
                    if(!current(request)){if(image!=null)image.recycle();return;}
                    task=null;
                    if(image==null){render("Ваши файлы","Фото не удалось открыть: формат или размер не поддерживается.");log(6,3,1);return;}
                    photo=image;photoView=new ImageView(this);photoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    photoView.setBackgroundColor(Color.BLACK);photoView.setImageBitmap(photo);
                    viewing=true;setContentView(photoView);log(6,1,1);
                });
            });
            return;
        }
        FrameLayout root=new FrameLayout(this);root.setBackgroundColor(Color.BLACK);
        video=new VideoView(this);FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER);root.addView(video,lp);
        videoControls=new MediaController(this);videoControls.setAnchorView(video);video.setMediaController(videoControls);
        viewing=true;getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);setContentView(root);
        video.setOnPreparedListener(mp->{if(viewing&&video!=null){log(6,1,2);video.start();}});
        video.setOnCompletionListener(mp->{stopViewer();render("Ваши файлы","Воспроизведение завершено.");});
        video.setOnErrorListener((mp,what,extra)->{
            stopViewer();log(6,3,2);render("Ваши файлы","Видеоформат не поддерживается этим телевизором. Локальная копия сохранена.");return true;
        });
        try{video.setVideoURI(Uri.fromFile(f));video.requestFocus();}
        catch(RuntimeException unavailable){stopViewer();render("Ваши файлы","Файл не удалось открыть на этом телевизоре.");log(6,3,2);}
    }
    private void stopViewer(){
        viewing=false;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(videoControls!=null){videoControls.hide();videoControls=null;}
        if(video!=null){video.stopPlayback();video=null;}
        if(photoView!=null){photoView.setImageDrawable(null);photoView=null;}
        if(photo!=null){photo.recycle();photo=null;}
    }
    @Override public void onBackPressed(){
        if(viewing){stopViewer();render("Ваши файлы",null);return;}
        if(task!=null)cancel();super.onBackPressed();
    }
    @Override protected void onResume(){super.onResume();paused=false;}
    @Override protected void onPause(){
        paused=true;if(task!=null){cancel();render("Ваши файлы","Операция остановлена при выходе с экрана.");}
        if(viewing){stopViewer();render("Ваши файлы","Просмотр остановлен.");}
        super.onPause();
    }
    @Override protected void onDestroy(){paused=true;cancel();stopViewer();work.shutdownNow();super.onDestroy();}
}
