package dev.hck.tv.test;

import android.app.Activity;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Debug test APK only. Does not send input; observes the unmodified TvHome.
 * DOWN -> focus -> swap-chain submission. Neither a key ACK nor a commit
 * callback proves the time of a physical display refresh. */
final class RemoteFrameProbe {
    final String run;
    final CountDownLatch finished;
    final int target;
    int serial;
    Record active;
    Window.Callback original;
    android.view.ViewTreeObserver.OnGlobalFocusChangeListener listener;
    static final class Record { int seq,key,repeat; long down,dispatch,focus; }
    RemoteFrameProbe(String run,int target){
        if(!run.matches("[a-f0-9]{16}")||target<1||target>2000)throw new IllegalArgumentException();
        this.run=run;this.target=target;this.finished=new CountDownLatch(target);
    }
    void log(String text){Log.i("Node01RemoteTrial",run+" "+text);}
    static int route(View v){
        String s=v==null?"":String.valueOf(v.getContentDescription());
        return s.startsWith("Кинотеатр")?1:s.startsWith("Файлы")?2:s.startsWith("На главный экран ТВ")?3:0;
    }
    void attach(Activity a){
        final Window w=a.getWindow();final View root=w.getDecorView();
        if(!root.isHardwareAccelerated()||!a.hasWindowFocus()||route(a.getCurrentFocus())!=1)
            throw new AssertionError("Hub must be focused on Cinema in an accelerated window");
        original=w.getCallback();
        listener=(old,next)->{
            Record rec=active;if(rec==null||rec.focus!=0)return;
            rec.focus=System.nanoTime();
            final int from=route(old),to=route(next);
            android.graphics.Rect rect=new android.graphics.Rect();next.getGlobalVisibleRect(rect);
            final int x=rect.left+rect.width()*8/10,y=rect.centerY();
            root.getViewTreeObserver().registerFrameCommitCallback(()->{
                long committed=System.nanoTime();
                log("FRAME "+rec.seq+" "+rec.key+" "+rec.repeat+" "+rec.down+" "+rec.dispatch+" "+rec.focus+" "+committed+" "+from+" "+to+" "+x+" "+y);
                finished.countDown();
            });
        };
        root.getViewTreeObserver().addOnGlobalFocusChangeListener(listener);
        Window.Callback delegate=original;
        Window.Callback observer=(Window.Callback)Proxy.newProxyInstance(Window.Callback.class.getClassLoader(),
                new Class<?>[]{Window.Callback.class},(proxy,method,args)->{
            Record old=active;
            if("dispatchKeyEvent".equals(method.getName())&&args!=null&&args.length==1&&args[0] instanceof KeyEvent){
                KeyEvent key=(KeyEvent)args[0];
                if(key.getAction()==KeyEvent.ACTION_DOWN&&(key.getKeyCode()==19||key.getKeyCode()==20)){
                    Record r=new Record();r.seq=++serial;r.key=key.getKeyCode();r.repeat=key.getRepeatCount();
                    r.down=Math.max(0,SystemClock.uptimeMillis()-key.getEventTime());r.dispatch=System.nanoTime();active=r;
                }
            }
            try{return method.invoke(delegate,args);}catch(InvocationTargetException e){throw e.getCause();}
            finally{active=old;}
        });
        w.setCallback(observer);
        log("READY");
    }
    void await()throws InterruptedException{
        if(!finished.await(Math.max(60,target*4L),TimeUnit.SECONDS))throw new AssertionError("missing committed focus changes: "+finished.getCount());
    }
    void detach(Activity a){
        a.getWindow().setCallback(original);
        a.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalFocusChangeListener(listener);
        log("DONE "+serial);
    }
}
