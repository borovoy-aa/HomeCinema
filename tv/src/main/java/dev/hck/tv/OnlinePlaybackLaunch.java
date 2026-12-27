package dev.hck.tv;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.os.SystemClock;

/** DUMP-protected ADB entry. No arbitrary source URL, credentials or title.
 * A short, process-local one-shot handoff avoids trusting Cinema's exported
 * intent extras. The authenticated exact command still has to be claimed. */
public final class OnlinePlaybackLaunch extends Activity {
    private static String pending;
    private static long expires;
    static synchronized String consume(){
        String result=SystemClock.elapsedRealtime()<=expires?pending:null;
        pending=null;expires=0;return result;
    }
    private static synchronized void arm(String command){pending=command;expires=SystemClock.elapsedRealtime()+5000;}
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        Intent intent=getIntent();
        String command=intent==null?null:intent.getStringExtra("commandId");
        if(state==null&&intent!=null&&"dev.hck.tv.PLAY_ONLINE".equals(intent.getAction())&&command!=null&&command.matches("[0-9a-f]{32}")){
            arm(command);
            try{startActivity(new Intent(this,Cinema.class).setAction("dev.hck.tv.INTERNAL_ONLINE").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP));}
            catch(RuntimeException failed){consume();}
        }
        finish();
    }
}
