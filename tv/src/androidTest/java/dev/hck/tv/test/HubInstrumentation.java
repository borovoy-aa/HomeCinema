package dev.hck.tv.test;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.Instrumentation.ActivityMonitor;
import android.content.Context;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.webkit.WebView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** Test APK only. Calls the same native exit path used by the confirmed Lampa
 * exit bridge, without exposing test intents, bridges or permissions in release. */
public final class HubInstrumentation extends Instrumentation {
    private boolean tvImage=true;
    private String stage="setup";
    private boolean filesChecked;
    private final StringBuilder memoryProof=new StringBuilder();
    private boolean memoryChecked;
    private long rateSize;
    private RemoteFrameProbe remoteProbe;
    @Override public void onCreate(Bundle args){
        super.onCreate(args);tvImage=args==null||!"aosp".equals(args.getString("node01Kind"));
        if(args!=null&&args.containsKey("node01RemoteToken"))remoteProbe=new RemoteFrameProbe(args.getString("node01RemoteToken"),Integer.parseInt(args.getString("node01RemoteRows")));
        if(args!=null&&args.getString("node01RateSize")!=null)rateSize=Long.parseLong(args.getString("node01RateSize"));start();
    }
    private String launcherCategory(){return tvImage?Intent.CATEGORY_LEANBACK_LAUNCHER:Intent.CATEGORY_LAUNCHER;}
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    private void await(BooleanSupplier condition,String message) {
        long deadline=SystemClock.elapsedRealtime()+12000;
        while(SystemClock.elapsedRealtime()<deadline){
            if(condition.getAsBoolean())return;
            SystemClock.sleep(150);
        }
        throw new AssertionError(message);
    }
    private String shell(String command) {
        try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(getUiAutomation().executeShellCommand(command));
            ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
            byte[] buffer=new byte[4096];
            for(int n;(n=in.read(buffer))!=-1;)bytes.write(buffer,0,n);
            return bytes.toString(StandardCharsets.UTF_8.name());
        }catch(Exception e){throw new AssertionError("shell read",e);}
    }
    private String topActivity(){
        String raw=shell("dumpsys activity activities");
        for(String row:raw.split("\n")){
            if((row.contains("topResumedActivity")||row.contains("mResumedActivity"))&&row.contains("ActivityRecord{"))return row;
        }
        return "";
    }
    private boolean windowFocused(Activity target) {
        AtomicReference<Boolean> value=new AtomicReference<>(false);
        runOnMainSync(()->value.set(!target.isFinishing()&&target.hasWindowFocus()));
        return value.get();
    }
    private String focus(Activity target) {
        AtomicReference<String> value=new AtomicReference<>("");
        runOnMainSync(()->{
            View current=target.getCurrentFocus();
            if(current!=null){
                CharSequence description=current.getContentDescription();
                if(description!=null)value.set(description.toString());
                else if(current instanceof TextView)value.set(String.valueOf(((TextView)current).getText()));
            }
        });
        return value.get();
    }
    private void key(int code){sendKeyDownUpSync(code);waitForIdleSync();}
    private Activity openHub() {
        Context context=getTargetContext();
        Intent launch=new Intent(Intent.ACTION_MAIN).addCategory(launcherCategory()).setPackage(context.getPackageName());
        ResolveInfo resolved=context.getPackageManager().resolveActivity(launch,0);
        require(resolved!=null&&"dev.hck.tv.TvHome".equals(resolved.activityInfo.name),"launcher target must be TvHome");
        launch.setClassName(resolved.activityInfo.packageName,resolved.activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Activity hub=startActivitySync(launch);waitForIdleSync();
        await(()->windowFocused(hub),"hub window did not gain focus");
        require(focus(hub).startsWith("Кинотеатр"),"initial focus must be Cinema");
        return hub;
    }
    private Activity enterCinema(Activity hub){
        require(focus(hub).startsWith("Кинотеатр"),"cinema focus before activation");
        ActivityMonitor monitor=addMonitor("dev.hck.tv.Cinema",null,false);
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        Activity cinema=waitForMonitorWithTimeout(monitor,12000);
        removeMonitor(monitor);
        require(cinema!=null,"D-pad center did not launch actual Cinema");
        await(()->windowFocused(cinema),"Cinema did not gain window focus");
        return cinema;
    }
    private String exitTarget(Activity cinema){
        AtomicReference<String> target=new AtomicReference<>("");
        AtomicReference<Throwable> failure=new AtomicReference<>();
        runOnMainSync(()->{
            try{
                Field nav=cinema.getClass().getDeclaredField("hubNavigation");nav.setAccessible(true);
                Object value=nav.get(cinema);
                Method exit=value.getClass().getMethod("exitTarget");
                target.set(String.valueOf(exit.invoke(value)));
            }catch(Throwable e){failure.set(e);}
        });
        if(failure.get()!=null)throw new AssertionError("read navigation hint",failure.get());
        return target.get();
    }
    private void confirmedExit(Activity cinema){
        AtomicReference<Throwable> failure=new AtomicReference<>();
        runOnMainSync(()->{
            try{
                Method exit=cinema.getClass().getDeclaredMethod("exitToHome");
                exit.setAccessible(true);exit.invoke(cinema);
            }catch(Throwable e){failure.set(e);}
        });
        if(failure.get()!=null)throw new AssertionError("native exit path",failure.get());
        waitForIdleSync();
    }
    private void directReopen(){
        String result=shell("am start -W --user current -n dev.hck.tv/.Cinema");
        require(!result.contains("Error:")&&!result.contains("Exception"),"explicit ADB Cinema launch failed: "+result);
        waitForIdleSync();
    }
    private String androidHomePackage(){
        String resolved=shell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME");
        for(String line:resolved.split("\\n")){
            String value=line.trim();
            if(value.matches("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+"))return value.substring(0,value.indexOf('/'));
        }
        throw new AssertionError("Android Home activity missing");
    }
    private boolean filesRegistered(){
        Context ctx=getTargetContext();
        try{
            android.content.pm.ActivityInfo info=ctx.getPackageManager().getActivityInfo(
                new ComponentName(ctx.getPackageName(),"dev.hck.tv.TvFiles"),0);
            require(!info.exported,"Files destination must remain internal");
            return true;
        }catch(PackageManager.NameNotFoundException absent){return false;}
    }
    private boolean containsText(View view,String text){
        if(view.getVisibility()!=View.VISIBLE)return false;
        if(view instanceof TextView&&String.valueOf(((TextView)view).getText()).contains(text))return true;
        if(view instanceof ViewGroup){
            ViewGroup group=(ViewGroup)view;
            for(int j=0;j<group.getChildCount();j++)if(containsText(group.getChildAt(j),text))return true;
        }
        return false;
    }
    private boolean onScreen(Activity a,String label){
        AtomicReference<Boolean> seen=new AtomicReference<>(false);
        runOnMainSync(()->seen.set(containsText(a.getWindow().getDecorView(),label)));
        return seen.get();
    }
    private Activity enterFiles(Activity hub){
        for(int j=0;j<6&&!focus(hub).startsWith("Файлы");j++)key(KeyEvent.KEYCODE_DPAD_DOWN);
        require(focus(hub).startsWith("Файлы"),"registered Files module has no actual D-pad entry");
        ActivityMonitor monitor=addMonitor("dev.hck.tv.TvFiles",null,false);
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        Activity files=waitForMonitorWithTimeout(monitor,12000);removeMonitor(monitor);
        require(files!=null,"Files route did not launch real Activity");
        await(()->windowFocused(files),"Files did not gain window focus");
        return files;
    }
    private boolean photoOpened(Activity files){
        AtomicReference<Boolean> result=new AtomicReference<>(false);
        AtomicReference<Throwable> failure=new AtomicReference<>();
        runOnMainSync(()->{
            try{
                Field viewing=files.getClass().getDeclaredField("viewing");viewing.setAccessible(true);
                Field photo=files.getClass().getDeclaredField("photo");photo.setAccessible(true);
                Object image=photo.get(files);
                result.set(viewing.getBoolean(files)&&image instanceof Bitmap&&
                    ((Bitmap)image).getWidth()==16&&((Bitmap)image).getHeight()==16);
            }catch(Throwable e){failure.set(e);}
        });
        if(failure.get()!=null)throw new AssertionError("Files actual decoded image",failure.get());
        return result.get();
    }
    private void optionalFiles(Activity hub){
        if(!filesRegistered())return;
        stage="Files offline entry";
        File folder=new File(getTargetContext().getFilesDir(),"tv-receipt");
        File fixture=new File(folder,"fixture.png");
        require(!folder.exists()||folder.isDirectory()&&folder.list()!=null&&folder.list().length==0,
            "emulator fixture requires an empty inbox; never overwrite user files");
        Activity empty=enterFiles(hub);
        await(()->onScreen(empty,"Телевизор ещё не привязан")||onScreen(empty,"Нет связи с телефоном"),
            "Files offline state was not explained");
        require(focus(empty).startsWith("Проверить предложение"),"offline offer check is not focused");
        key(KeyEvent.KEYCODE_BACK);await(()->windowFocused(hub),"offline Files Back did not restore hub");
        stage="Files local receipt and actual image decode";
        boolean created=false;
        try{
            require(folder.isDirectory()||folder.mkdirs(),"fixture folder");
            require(!fixture.exists()&&fixture.createNewFile(),"fixture collision");created=true;
            Bitmap image=Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888);
            try(FileOutputStream out=new FileOutputStream(fixture)){image.eraseColor(0xffb7a9ff);require(image.compress(Bitmap.CompressFormat.PNG,100,out),"fixture encode");}
            finally{image.recycle();}
            Activity saved=enterFiles(hub);
            await(()->onScreen(saved,"Сохранён на телевизоре"),"local receipt not presented");
            require(focus(saved).startsWith("Открыть"),"receipt Open not focused");
            key(KeyEvent.KEYCODE_DPAD_CENTER);await(()->photoOpened(saved),"test PNG was not decoded by real viewer");
            key(KeyEvent.KEYCODE_BACK);await(()->onScreen(saved,"Сохранён на телевизоре"),"first Back did not restore local receipt");
            key(KeyEvent.KEYCODE_BACK);await(()->windowFocused(hub),"second Back did not restore hub");
        }catch(Exception error){throw new AssertionError("Files local fixture",error);}
        finally{if(created&&fixture.exists())require(fixture.delete(),"fixture cleanup failed");}
        try{memoryPhoto(hub,folder,fixture);}catch(Exception e){throw new AssertionError("adaptive photo",e);}
        for(int j=0;j<6&&!focus(hub).startsWith("Кинотеатр");j++)key(KeyEvent.KEYCODE_DPAD_UP);
        require(focus(hub).startsWith("Кинотеатр"),"Files exit did not restore route navigation");filesChecked=true;
    }
    private Object field(Activity activity,String name){
        AtomicReference<Object> value=new AtomicReference<>();AtomicReference<Throwable> failure=new AtomicReference<>();
        runOnMainSync(()->{try{Field f=activity.getClass().getDeclaredField(name);f.setAccessible(true);value.set(f.get(activity));}catch(Throwable e){failure.set(e);}});
        if(failure.get()!=null)throw new AssertionError("read test field "+name,failure.get());
        return value.get();
    }
    private Object bridge(Activity cinema,WebView owner){
        try{
            Class<?> type=Class.forName("dev.hck.tv.Cinema$TraceBridge");
            java.lang.reflect.Constructor<?> c=type.getDeclaredConstructor(cinema.getClass(),WebView.class);
            c.setAccessible(true);return c.newInstance(cinema,owner);
        }catch(Exception e){throw new AssertionError("trace bridge fixture",e);}
    }
    private void playerEvent(Object bridge,int type,int a){
        try{bridge.getClass().getMethod("event",int.class,int.class,int.class,int.class).invoke(bridge,type,a,0,0);}
        catch(Exception e){throw new AssertionError("player control state",e);}
    }
    private void memoryLifecycle(Activity cinema){
        stage="memory: wait real WebView";
        await(()->field(cinema,"web") instanceof WebView,"Cinema did not create real WebView");
        WebView original=(WebView)field(cinema,"web");
        Object traceBridge=bridge(cinema,original);
        // Saturate the diagnostic rate window, then use the actual bridge's
        // synthetic player transition: busy must survive log suppression.
        for(int i=0;i<25;i++)playerEvent(traceBridge,2,1);
        playerEvent(traceBridge,8,1);
        require(Boolean.TRUE.equals(field(cinema,"playbackBusy")),"rate limiting suppressed playback guard");
        stage="memory: background and active guard";
        shell("input keyevent 3");
        await(()->Boolean.TRUE.equals(field(cinema,"stopped"))&&!windowFocused(cinema),"Cinema did not stop on Android Home");
        runOnMainSync(()->cinema.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN));
        require(field(cinema,"web")==original,"active playback guard lost WebView under trim");
        playerEvent(traceBridge,8,4);
        require(Boolean.FALSE.equals(field(cinema,"playbackBusy")),"player destroy transition suppressed");
        stage="memory: hidden idle release";
        runOnMainSync(()->cinema.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN));
        require(field(cinema,"web")==null&&field(cinema,"active")==null,"hidden idle WebView/profile still retained");
        // A delayed initial-open callback must not create a hidden renderer.
        SystemClock.sleep(1200);require(field(cinema,"web")==null,"background renderer recreated");
        stage="memory: foreground re-open";
        directReopen();await(()->windowFocused(cinema)&&field(cinema,"web") instanceof WebView,"Cinema did not restore after trim");
        require(field(cinema,"web")!=original,"stale WebView reused");
        // Actual renderer termination on multiprocess API29+ when available,
        // followed by explicit native retry. No test-only production intents.
        if(android.os.Build.VERSION.SDK_INT>=29){
            AtomicReference<Boolean> terminated=new AtomicReference<>(false);
            runOnMainSync(()->{
                WebView view=(WebView)fieldOnMain(cinema,"web");
                android.webkit.WebViewRenderProcess renderer=view.getWebViewRenderProcess();
                if(renderer!=null)terminated.set(renderer.terminate());
            });
            if(terminated.get()){
                stage="memory: Chromium renderer death";
                await(()->field(cinema,"web")==null&&onScreen(cinema,"Кинотеатр остановлен системой."),"renderer death was not handled");
                await(()->focus(cinema).startsWith("Открыть кинотеатр"),"retry action not focused");
                key(KeyEvent.KEYCODE_DPAD_CENTER);
                await(()->field(cinema,"web") instanceof WebView,"explicit retry did not reopen WebView");
                memoryProof.append("NODE01 TV memory: real renderer termination recovered via explicit native retry\n");
            }else memoryProof.append("NODE01 TV memory: renderer termination handle unavailable; idle lifecycle still checked\n");
        }
        memoryChecked=true;
        memoryProof.append("NODE01 TV memory: active guard preserved WebView, hidden idle trim released it, foreground rebuilt; no hidden reopen\n");
    }
    private Object fieldOnMain(Activity activity,String name){
        try{Field f=activity.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(activity);}
        catch(Exception e){throw new AssertionError("test field "+name,e);}
    }
    private void memoryPhoto(Activity hub,File folder,File fixture)throws Exception{
        require(!fixture.exists()&&fixture.createNewFile(),"large fixture collision");
        try{
            Bitmap source=Bitmap.createBitmap(3840,2160,Bitmap.Config.ARGB_8888);
            try(FileOutputStream out=new FileOutputStream(fixture)){source.eraseColor(0xff45357f);require(source.compress(Bitmap.CompressFormat.PNG,100,out),"large fixture encode");}
            finally{source.recycle();}
            Activity saved=enterFiles(hub);
            await(()->onScreen(saved,"Сохранён на телевизоре"),"large local receipt unavailable");
            AtomicReference<int[]> viewport=new AtomicReference<>();
            runOnMainSync(()->viewport.set(new int[]{saved.getWindow().getDecorView().getWidth(),saved.getWindow().getDecorView().getHeight()}));
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            await(()->field(saved,"photo") instanceof Bitmap,"large fixture did not decode");
            Bitmap image=(Bitmap)field(saved,"photo");
            int w=image.getWidth(),h=image.getHeight();long allocation=image.getAllocationByteCount();
            int[] ui=viewport.get();
            double scale=Math.min(Math.min(ui[0]/3840d,ui[1]/2160d),Math.sqrt(2304000d/(3840d*2160d)));
            int targetW=Math.max(1,(int)Math.floor(3840*scale)),targetH=Math.max(1,(int)Math.floor(2160*scale));
            if(android.os.Build.VERSION.SDK_INT>=28)require(w==targetW&&h==targetH,"decoder did not target measured UI: "+w+"x"+h+" vs "+targetW+"x"+targetH);
            require((long)w*h<=2304000L,"photo pixel bound");
            memoryProof.append("NODE01 TV memory photo: synthetic PNG 3840x2160, UI "+ui[0]+"x"+ui[1]+", decoded "+w+"x"+h+", actual allocation "+allocation+" bytes; legacy ARGB8888 reference 1920x1080 = 8294400 bytes\n");
            key(KeyEvent.KEYCODE_BACK);await(()->onScreen(saved,"Сохранён на телевизоре"),"large photo Back failed");
            require(field(saved,"photo")==null&&field(saved,"photoView")==null,"viewer retains image after Back");
            key(KeyEvent.KEYCODE_BACK);await(()->windowFocused(hub),"large photo route did not restore hub");
        }finally{if(fixture.exists())require(fixture.delete(),"large fixture cleanup failed");}
    }
    private void checkRoutes(){
        String systemHome=androidHomePackage();
        stage="launcher initial focus";Activity hub=openHub();
        optionalFiles(hub);
        stage="D-pad down/up";
        // Explicit D-pad edges: reach the real exit, then return to Cinema.
        for(int i=0;i<6&&!focus(hub).startsWith("На главный экран ТВ");i++)key(KeyEvent.KEYCODE_DPAD_DOWN);
        require(focus(hub).startsWith("На главный экран ТВ"),"exit is unreachable by D-pad");
        for(int i=0;i<6&&!focus(hub).startsWith("Кинотеатр");i++)key(KeyEvent.KEYCODE_DPAD_UP);
        require(focus(hub).startsWith("Кинотеатр"),"Cinema focus did not restore");
        stage="hub Cinema entry";
        android.content.SharedPreferences cache=getTargetContext().getSharedPreferences("hc",0);
        String oldProfile=cache.getString("profile",null);
        require(cache.edit().putString("last","obsolete synthetic cache").commit(),"seed legacy cache");
        Activity cinema=enterCinema(hub);
        await(()->!cache.contains("last"),"unused duplicate profile cache was not removed");
        require(java.util.Objects.equals(oldProfile,cache.getString("profile",null)),"current profile must survive cache cleanup");
        require("HUB".equals(exitTarget(cinema)),"hub-origin navigation not retained");
        stage="hub-origin native exit";confirmedExit(cinema);
        await(()->windowFocused(hub),"confirmed Lampa native exit did not return to hub");
        require(focus(hub).startsWith("Кинотеатр"),"return focus is incorrect");
        // Phone/ADB direct reopen while in hub-origin Cinema must reset only the exit hint.
        stage="second Cinema entry";Activity reopened=enterCinema(hub);
        require("HUB".equals(exitTarget(reopened)),"second hub launch lost origin");
        stage="direct ADB reopen";memoryLifecycle(reopened);
        await(()->"ANDROID_HOME".equals(exitTarget(reopened)),"explicit direct reopen did not reset origin");
        stage="direct-origin native exit";confirmedExit(reopened);
        await(()->topActivity().contains(systemHome+"/"),"direct Cinema exit did not restore Android Home");
        // Return via launcher and check remote Back itself, not a replacement launcher.
        stage="launcher explicit relaunch";
        // Android app launchers first resolve MAIN+LAUNCHER, then start an
        // explicit Activity. There is intentionally no CATEGORY_DEFAULT in
        // the manifest's launcher filter, so don't call an implicit MAIN.
        String again=shell("am start -W --user current -n dev.hck.tv/.TvHome");
        require(!again.contains("Error:")&&!again.contains("Exception"),"launcher relaunch failed: "+again);
        await(()->windowFocused(hub),"hub did not return through its launcher component");
        stage="hub remote Back";key(KeyEvent.KEYCODE_BACK);
        await(()->topActivity().contains(systemHome+"/"),"hub Back did not restore Android Home");
        require(!windowFocused(hub),"hub still focused after Back");
        SystemClock.sleep(2300); // test only: let the existing bounded journal flush.
    }
    /** Separate test-only mode. Exercise the real pinned HTTPS range reader
     * against the generated fixture's controlled fast/slow/fast byte stream.
     * It measures transport, not the decoder or a provider. */
    private String checkRate()throws Exception{
        stage="pinned useful transfer";require(rateSize>=27L*512*1024,"fixture size");
        Context ctx=getTargetContext();
        android.content.SharedPreferences prefs=ctx.getSharedPreferences("hc",0);
        org.json.JSONObject bind=new org.json.JSONObject(prefs.getString("home","{}"));
        int revision=new org.json.JSONObject(prefs.getString("profile","{}")).getInt("rev");
        Class<?> linkType=Class.forName("dev.hck.tv.Link");
        java.lang.reflect.Constructor<?> linkCtor=linkType.getDeclaredConstructor(Context.class);linkCtor.setAccessible(true);
        Object link=linkCtor.newInstance(ctx);
        Class<?> readerType=Class.forName("dev.hck.tv.Link$PlaybackLink");
        java.lang.reflect.Constructor<?> ctor=readerType.getDeclaredConstructor(linkType,org.json.JSONObject.class,int.class,String.class,long.class);ctor.setAccessible(true);
        Object reader=ctor.newInstance(link,bind,revision,"dddddddddddddddddddddddddddddddd",rateSize);
        Method range=readerType.getDeclaredMethod("range",long.class,int.class),snapshot=readerType.getDeclaredMethod("rateSnapshot"),cancel=readerType.getDeclaredMethod("cancel");
        range.setAccessible(true);snapshot.setAccessible(true);cancel.setAccessible(true);
        String[] snapshots=new String[3];
        try{
            for(int i=0;i<27;i++){
                byte[] bytes=(byte[])range.invoke(reader,i*512L*1024,512*1024);
                require(bytes.length==512*1024,"short media range");
                if(i==11||i==14||i==26)snapshots[i==11?0:i==14?1:2]=(String)snapshot.invoke(reader);
            }
        }finally{cancel.invoke(reader);}
        double fast=rate(snapshots[0]),slow=rate(snapshots[1]),recovered=rate(snapshots[2]);
        require(fast>slow*1.5&&recovered>slow*1.5,"controlled rate did not drop/recover: "+fast+"/"+slow+"/"+recovered);
        return "NODE01 TV pinned HTTPS rates PASS "+fast+" "+slow+" "+recovered+"\n";
    }
    private static double rate(String snapshot){
        String[] rows=snapshot.split(",");require(rows.length==3,"three completed comparable windows: "+snapshot);
        double min=Double.MAX_VALUE;long before=Long.MAX_VALUE;
        for(String row:rows){
            String[] p=row.split(":");require(p.length==4,"numeric window");
            long bytes=Long.parseLong(p[0]),active=Long.parseLong(p[1]),old=Long.parseLong(p[2]),recent=Long.parseLong(p[3]);
            require(bytes>=512*1024&&active>=1000&&old>=recent&&old<=before&&old-recent>=active,"window freshness/order");
            before=recent;min=Math.min(min,bytes*8d/(active*1000d));
        }
        return min;
    }
    @Override public void onStart(){
        if(remoteProbe!=null){
            Bundle result=new Bundle();
            try {
                Activity hub=openHub();
                runOnMainSync(()->remoteProbe.attach(hub));
                try{remoteProbe.await();}finally{runOnMainSync(()->remoteProbe.detach(hub));}
                result.putString("remoteFocusProof","PASS");finish(Activity.RESULT_OK,result);
            }catch(Throwable e){result.putString("remoteFocusFailure",String.valueOf(e));finish(Activity.RESULT_CANCELED,result);}
            return;
        }
        Bundle result=new Bundle();
        try {
            if(rateSize>0){result.putString("stream","\n"+checkRate());finish(Activity.RESULT_OK,result);return;}
            checkRoutes();
            result.putString("stream","\nNODE01 TV hub real Activity/D-pad/exit tests PASSED\n"+
                (filesChecked?"NODE01 TV Files offline + PNG + D-pad Back tests PASSED\n":"")+
                (memoryChecked?"NODE01 TV memory lifecycle PASSED\n":"")+memoryProof);
            finish(Activity.RESULT_OK,result);
        }catch(Throwable failure){
            result.putString("stream","\nNODE01 TV hub test FAILED at "+stage+": "+failure+"\n");
            finish(Activity.RESULT_CANCELED,result);
        }
    }
}
