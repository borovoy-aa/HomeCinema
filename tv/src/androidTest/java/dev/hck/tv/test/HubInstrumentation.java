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
    @Override public void onCreate(Bundle args){
        super.onCreate(args);tvImage=args==null||!"aosp".equals(args.getString("node01Kind"));start();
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
        for(int j=0;j<6&&!focus(hub).startsWith("Кинотеатр");j++)key(KeyEvent.KEYCODE_DPAD_UP);
        require(focus(hub).startsWith("Кинотеатр"),"Files exit did not restore route navigation");filesChecked=true;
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
        stage="hub Cinema entry";Activity cinema=enterCinema(hub);
        require("HUB".equals(exitTarget(cinema)),"hub-origin navigation not retained");
        stage="hub-origin native exit";confirmedExit(cinema);
        await(()->windowFocused(hub),"confirmed Lampa native exit did not return to hub");
        require(focus(hub).startsWith("Кинотеатр"),"return focus is incorrect");
        // Phone/ADB direct reopen while in hub-origin Cinema must reset only the exit hint.
        stage="second Cinema entry";Activity reopened=enterCinema(hub);
        require("HUB".equals(exitTarget(reopened)),"second hub launch lost origin");
        stage="direct ADB reopen";directReopen();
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
    @Override public void onStart(){
        Bundle result=new Bundle();
        try {
            checkRoutes();
            result.putString("stream","\nNODE01 TV hub real Activity/D-pad/exit tests PASSED\n"+
                (filesChecked?"NODE01 TV Files offline + PNG + D-pad Back tests PASSED\n":""));
            finish(Activity.RESULT_OK,result);
        }catch(Throwable failure){
            result.putString("stream","\nNODE01 TV hub test FAILED at "+stage+": "+failure+"\n");
            finish(Activity.RESULT_CANCELED,result);
        }
    }
}
