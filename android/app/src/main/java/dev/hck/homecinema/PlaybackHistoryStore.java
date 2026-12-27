package dev.hck.homecinema;

import android.content.Context;
import android.content.SharedPreferences;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Private adapter; default disabled, no source address/title is persisted. */
final class PlaybackHistoryStore {
    private static PlaybackHistoryStore shared;
    static synchronized PlaybackHistoryStore get(Context context){
        if(shared==null)shared=new PlaybackHistoryStore(context.getApplicationContext());
        return shared;
    }
    private final SharedPreferences prefs;
    private PlaybackHistory rows;
    private long generation;
    private PlaybackHistoryStore(Context c){
        prefs=c.getSharedPreferences("personal_playback_history",Context.MODE_PRIVATE);
        rows=PlaybackHistory.decode(prefs.getString("rows",""),System.currentTimeMillis());
        if(!enabled())rows.clear();
    }
    synchronized boolean enabled(){return prefs.getBoolean("enabled",false)&&prefs.getString("salt","").matches("[0-9a-f]{64}");}
    synchronized boolean setEnabled(boolean enabled){
        if(enabled){
            if(enabled())return true;
            generation++;rows.clear();
            return prefs.edit().putBoolean("enabled",true).putString("salt",Identity.token()).remove("rows").commit();
        }
        generation++;rows.clear();
        return prefs.edit().remove("salt").remove("rows").putBoolean("enabled",false).commit();
    }
    synchronized int count(){return enabled()?rows.count(System.currentTimeMillis()):0;}
    synchronized String keyFor(String privateDocument,long size,long modified,String mime){
        if(!enabled()||privateDocument==null||privateDocument.isEmpty()||privateDocument.length()>8192||
            size<=0||modified<=0||mime==null||mime.length()>80||!mime.startsWith("video/"))return "";
        try{
            Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(prefs.getString("salt","").getBytes(StandardCharsets.US_ASCII),"HmacSHA256"));
            return Identity.hex(mac.doFinal(("NODE01-personal-history-v1\u0000"+privateDocument+"\u0000"+size+"\u0000"+modified+"\u0000"+mime).getBytes(StandardCharsets.UTF_8)));
        }catch(Exception invalid){return "";}
    }
    synchronized PlaybackHistory.Position find(String key){
        return enabled()?rows.find(key,System.currentTimeMillis()):null;
    }
    void record(PlaybackContent content,Map<String,Object> report){
        if(content==null)return;
        final long before;
        synchronized(this){if(!enabled())return;before=generation;}
        // Content resolves its local key under the current grant, never a
        // client-supplied path. Don't hold the store lock during Android IO.
        String key=content.historyKey();
        Object pos=report.get("positionMs"),dur=report.get("durationMs"),state=report.get("status");
        if(!(pos instanceof Number)||!(dur instanceof Number)||!(state instanceof String))return;
        synchronized(this){
            if(!enabled()||generation!=before||key==null||key.isEmpty())return;
            long now=System.currentTimeMillis();
            if(rows.record(key,((Number)pos).longValue(),((Number)dur).longValue(),(String)state,now))
                prefs.edit().putString("rows",rows.encode(now)).apply();
        }
    }
    synchronized boolean remove(String key){
        if(rows.remove(key))return prefs.edit().putString("rows",rows.encode(System.currentTimeMillis())).commit();
        return true;
    }
    synchronized boolean clear(){
        generation++;rows.clear();return prefs.edit().remove("rows").commit();
    }
}
