package dev.hck.homecinema;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Build;
import java.util.LinkedHashMap;
import java.util.Map;

/** Explicit, local-only reading of existing service/TV evidence. No external
 * source request, no install/start/repair, no address or credentials in the
 * response. A changed context never receives a successful snapshot. */
final class ViewingCheckSnapshot {
    private ViewingCheckSnapshot(){}
    static Map<String,Object> read(Context context,String target,boolean refreshSources){
        try{
            SharedPreferences p=Hub.prefs(context);
            String raw=p.getString("config","{}"),key=target==null?"":p.getString("key."+target,"");
            ProfileReadCache.Header profile=Hub.profileReads.header(raw);
            Hub.Snapshot before=Hub.snapshot();
            int epoch=NetworkDoctor.stamp(context);
            // Exactly the ordinary local Prowlarr list + status reads; no Test,
            // search, source setup or change to the user's settings.
            if(refreshSources&&profile.managedParser&&Hub.parserReady())Hub.refreshIndexers();
            ParserSearch.Sources sources=Hub.indexers();
            PackageInfo app=context.getPackageManager().getPackageInfo(context.getPackageName(),0);
            long code=Build.VERSION.SDK_INT>=28?app.getLongVersionCode():app.versionCode;
            Map<String,Object> snapshot=new LinkedHashMap<>();
            snapshot.put("schemaVersion",1);snapshot.put("status","ok");
            snapshot.put("networkEpoch",epoch);snapshot.put("profileRevision",profile.revision);
            snapshot.put("gatewayGeneration",before.gatewayGeneration);snapshot.put("phoneCode",code);
            snapshot.put("phoneVersion",app.versionName==null?"":app.versionName);
            snapshot.put("serverReady",before.ready);snapshot.put("serverActive",before.active);
            snapshot.put("parserEnabled",profile.managedParser);snapshot.put("parserReady",Hub.parserReady());
            snapshot.put("torrentReady",Hub.torrReady());snapshot.put("onlineReady",Hub.onlineReady());
            snapshot.put("sourcesTotal",sources.total);snapshot.put("sourcesEnabled",sources.enabled);snapshot.put("sourcesPaused",sources.paused);
            boolean linked=target!=null&&key.matches("[a-f0-9]{64}");
            snapshot.put("linked",linked);snapshot.put("tvRecent",false);snapshot.put("profileState","unknown");
            if(linked){
                Presence.TvEvidence tv=Hub.viewingTvEvidence(target,key,profile.revision);
                if(tv!=null){
                    snapshot.put("tvRecent",tv.recent());snapshot.put("profileState",tv.profileState());
                    if(tv.recent()&&tv.clientCode>0)snapshot.put("tvCode",tv.clientCode);
                    if(tv.recent()&&tv.profileState().equals("confirmed")){
                        Map<String,Object> local=Hub.playbackResult(target,key);
                        if(local!=null)snapshot.put("localPlayback",local);
                        Map<String,Object> content=Hub.contentResult(target,key);
                        if(content!=null)snapshot.put("contentPlayback",content);
                    }
                }
            }
            Hub.Snapshot after=Hub.snapshot();
            if(before.ready!=after.ready||before.active!=after.active||before.gatewayGeneration!=after.gatewayGeneration||
                epoch!=NetworkDoctor.stamp(context)||!raw.equals(p.getString("config","{}"))||
                target!=null&&!key.equals(p.getString("key."+target,"")))return status("changed");
            snapshot.put("checkedAt",System.currentTimeMillis());
            return snapshot;
        }catch(Exception ignored){return status("unavailable");}
    }
    private static Map<String,Object> status(String value){
        Map<String,Object> result=new LinkedHashMap<>();result.put("schemaVersion",1);result.put("status",value);return result;
    }
}
