package dev.hck.homecinema;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Only resumes an explicitly enabled, previously running home server after unlock/update. */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx,Intent intent){
        if(!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction()) &&
           !Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction()))return;
        if(Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())){
            java.io.File dir=new java.io.File(ctx.getCacheDir(),"updates");
            new java.io.File(dir,"NODE01.apk").delete();
            new java.io.File(dir,"node01.partial").delete();
        }
        if(!Hub.prefs(ctx).getBoolean("autoBoot",false)||!Hub.prefs(ctx).getBoolean("wanted",false))return;
        try{ctx.startForegroundService(new Intent(ctx,Hub.class));}
        catch(RuntimeException ignored){Hub.event("Автозапуск отклонён Android");}
    }
}
