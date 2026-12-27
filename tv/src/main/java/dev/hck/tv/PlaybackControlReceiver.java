package dev.hck.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Shell-only one-shot signal to the already visible native player. It never
 * opens an activity or accepts media addresses/operation arguments. */
public final class PlaybackControlReceiver extends BroadcastReceiver {
    static final String ACTION="dev.hck.tv.PLAYBACK_CONTROL";
    @Override public void onReceive(Context context,Intent intent){
        String id=intent==null?null:intent.getStringExtra("controlId");
        if(intent==null||!ACTION.equals(intent.getAction())||id==null||!id.matches("[0-9a-f]{32}")){
            setResultCode(0);return;
        }
        setResultCode(Cinema.deliverOnlineControl(id)||TvPlayback.deliverControl(id)?1:0);
    }
}
