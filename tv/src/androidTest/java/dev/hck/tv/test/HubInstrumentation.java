package dev.hck.tv.test;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.Instrumentation.ActivityMonitor;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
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
    private void checkRoutes(){
        String systemHome=androidHomePackage();
        stage="launcher initial focus";Activity hub=openHub();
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
            result.putString("stream","\nNODE01 TV hub real Activity/D-pad/exit tests PASSED\n");
            finish(Activity.RESULT_OK,result);
        }catch(Throwable failure){
            result.putString("stream","\nNODE01 TV hub test FAILED at "+stage+": "+failure+"\n");
            finish(Activity.RESULT_CANCELED,result);
        }
    }
}
