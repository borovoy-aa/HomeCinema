package dev.hck.tv.test;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.VideoView;
import java.lang.reflect.Field;
import java.io.File;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** Test-only; never packaged in the release APK. */
final class TvOfflineFileProbe {
  private final Instrumentation inst;
  TvOfflineFileProbe(Instrumentation i){inst=i;}
  static void must(boolean ok,String message){if(!ok)throw new AssertionError(message);}
  void waitFor(BooleanSupplier condition,String label,long ms){long end=SystemClock.elapsedRealtime()+ms;while(SystemClock.elapsedRealtime()<end){if(condition.getAsBoolean())return;SystemClock.sleep(120);}throw new AssertionError(label);}
  void key(int code){inst.sendKeyDownUpSync(code);inst.waitForIdleSync();}
  String focused(Activity a){AtomicReference<String> result=new AtomicReference<>("");inst.runOnMainSync(()->{View v=a.getCurrentFocus();if(v instanceof TextView)result.set(((TextView)v).getText().toString());else if(v!=null&&v.getContentDescription()!=null)result.set(v.getContentDescription().toString());});return result.get();}
  boolean text(View v,String value){if(v instanceof TextView&&((TextView)v).getText().toString().contains(value))return true;if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++)if(text(g.getChildAt(i),value))return true;}return false;}
  boolean present(Activity a,String value){AtomicReference<Boolean> found=new AtomicReference<>(false);inst.runOnMainSync(()->found.set(text(a.getWindow().getDecorView(),value)));return found.get();}
  VideoView video(Activity a){AtomicReference<VideoView> found=new AtomicReference<>();inst.runOnMainSync(()->{try{Field f=a.getClass().getDeclaredField("video");f.setAccessible(true);found.set((VideoView)f.get(a));}catch(Exception e){throw new AssertionError(e);}});return found.get();}
  int position(Activity a){AtomicReference<Integer> found=new AtomicReference<>(-1);inst.runOnMainSync(()->{try{Field f=a.getClass().getDeclaredField("video");f.setAccessible(true);VideoView v=(VideoView)f.get(a);if(v!=null)found.set(v.getCurrentPosition());}catch(Exception e){throw new AssertionError(e);}});return found.get();}
  boolean color(int r,int g,int b){Bitmap bm=inst.getUiAutomation().takeScreenshot();if(bm==null)return false;try{int count=0,total=0;for(int y=bm.getHeight()/3;y<2*bm.getHeight()/3;y+=8)for(int x=bm.getWidth()/3;x<2*bm.getWidth()/3;x+=8){int p=bm.getPixel(x,y);if(Math.abs(((p>>16)&255)-r)<45&&Math.abs(((p>>8)&255)-g)<45&&Math.abs((p&255)-b)<45)count++;total++;}return total>0&&count*10>total*8;}finally{bm.recycle();}}
  String run(String mode)throws Exception{
    must(mode.equals("receive")||mode.equals("receive_base")||mode.equals("play"),"invalid mode");
    Intent launch=new Intent(Intent.ACTION_MAIN).setClassName(inst.getTargetContext().getPackageName(),"dev.hck.tv.TvHome").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);Activity hub=inst.startActivitySync(launch);inst.waitForIdleSync();
    waitFor(()->focused(hub).startsWith("Кинотеатр"),"hub initial focus",12000);
    for(int i=0;i<6&&!focused(hub).startsWith("Файлы");i++)key(KeyEvent.KEYCODE_DPAD_DOWN);
    must(focused(hub).startsWith("Файлы"),"Files focus");Instrumentation.ActivityMonitor monitor=inst.addMonitor("dev.hck.tv.TvFiles",null,false);key(KeyEvent.KEYCODE_DPAD_CENTER);
    Activity files=inst.waitForMonitorWithTimeout(monitor,12000);inst.removeMonitor(monitor);must(files!=null,"Files real Activity");
    File saved=new File(inst.getTargetContext().getFilesDir(),"tv-receipt/fixture.mp4");
    if(!mode.equals("play")){
      must(!saved.exists(),"never overwrite a receipt");waitFor(()->focused(files).equals("Принять файл"),"offer did not reach actual Files UI",30000);must(present(files,"fixture.mp4"),"wrong offered file");inst.runOnMainSync(()->{try{Field f=files.getClass().getDeclaredField("description");f.setAccessible(true);TextView msg=(TextView)f.get(files);must(msg.getText().toString().contains("Доступно для копии:")==mode.equals("receive"),"wrong capacity text for pinned build");must(msg.isShown()&&msg.getLayout()!=null,"capacity view not rendered");android.text.Layout layout=msg.getLayout();for(int line=0;line<layout.getLineCount();line++)must(layout.getEllipsisCount(line)==0,"compact/large text clipped in offer fixture");}catch(ReflectiveOperationException e){throw new AssertionError(e);}});key(KeyEvent.KEYCODE_DPAD_CENTER);
      waitFor(()->present(files,"Сохранён на телевизоре")&&saved.isFile(),"TV receipt not committed",60000);key(KeyEvent.KEYCODE_BACK);return "TV_FILE_UI_RECEIVED bytes="+saved.length();
    }
    waitFor(()->present(files,"Сохранён на телевизоре")&&focused(files).equals("Открыть"),"persisted receipt not visible",15000);long start=SystemClock.elapsedRealtime();key(KeyEvent.KEYCODE_DPAD_CENTER);
    waitFor(()->position(files)>400&&color(255,0,0),"decoded red frame from saved video",25000);long observedMs=SystemClock.elapsedRealtime()-start;long sampledPssKiB=android.os.Debug.getPss();int initial=position(files);waitFor(()->position(files)>initial+500,"local timeline not advancing",8000);
    VideoView player=video(files);must(player!=null,"no local VideoView");inst.runOnMainSync(player::pause);SystemClock.sleep(350);int paused=position(files);SystemClock.sleep(800);must(Math.abs(position(files)-paused)<200,"pause not stable");
    // Test-only direct calls to the very VideoView used by the production controls; not a claim about D-pad seek UX.
    inst.runOnMainSync(()->{player.seekTo(22000);player.start();});waitFor(()->position(files)>=21000&&position(files)<29000&&color(0,0,255),"seek to offline blue frame",15000);int blue=position(files);
    inst.runOnMainSync(()->player.seekTo(36000));waitFor(()->position(files)>=35000&&color(255,255,0),"seek to offline yellow frame",12000);int yellow=position(files);
    waitFor(()->present(files,"Воспроизведение завершено."),"offline video did not complete",15000);must(saved.isFile(),"receipt removed after playback");key(KeyEvent.KEYCODE_BACK);
    return "TV_FILE_OFFLINE_PLAY_PASS red="+initial+" pause="+paused+" blue="+blue+" yellow="+yellow+" completion=true firstRedUpperMs="+observedMs+" pssAtRedKiB="+sampledPssKiB;
  }
}
