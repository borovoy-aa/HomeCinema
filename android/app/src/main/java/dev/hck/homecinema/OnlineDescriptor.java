package dev.hck.homecinema;

import org.json.*;
import java.util.*;

/** Private, bounded descriptor for the existing Lampa player. No media
 * request, arbitrary proxy, URL in UI, or removal of ads/subtitles/headers.
 * Unknown shapes fail closed instead of silently weakening requirements. */
final class OnlineDescriptor {
    final String json;
    final Set<Integer> qualities;
    private OnlineDescriptor(String json,Set<Integer> qualities){this.json=json;this.qualities=Collections.unmodifiableSet(qualities);}
    interface Resolve {JSONObject fetch(String path,String query)throws Exception;}
    static Set<Integer> qualityOptions(JSONObject row)throws JSONException{
        JSONObject quality=row.optJSONObject("quality");Set<Integer> supported=new TreeSet<>();
        if(quality!=null){
            if(quality.length()>16)throw new JSONException("qualities");
            Iterator<String> keys=quality.keys();
            while(keys.hasNext()){
                String key=keys.next();
                if(!OnlineCandidates.remoteHttps(quality.optString(key)))throw new JSONException("unsupported quality");
                if(key.matches("(144|240|360|480|720|1080|1440|2160)p?")&&!supported.add(Integer.parseInt(key.replace("p",""))))
                    throw new JSONException("ambiguous quality");
            }
        }else if(row.has("quality"))throw new JSONException("quality shape");
        return supported;
    }
    static OnlineDescriptor resolve(OnlineCandidates.Candidate candidate,Resolve resolver)throws Exception{
        if(candidate==null)throw new JSONException("selection");
        JSONObject row;
        if(candidate.source==OnlineCandidates.Source.RUTUBE){
            if(candidate.callId==null||!candidate.callId.matches("[a-fA-F0-9]{32}"))throw new JSONException("call");
            JSONObject response=resolver.fetch("/lite/rutubemovie/play","linkid="+candidate.callId);
            if(!"application/json".equals(response.optString("mime")))throw new JSONException("response");
            row=new JSONObject(response.getString("body"));
            // Keep the originally advertised requirements if the play response
            // omits them; no unconfirmed ad/header/subtitle disappearance.
            for(String key:new String[]{"vast","headers","subtitles","subtitles_call","segments"})
                if(candidate.privateRow.has(key)&&!row.has(key))row.put(key,candidate.privateRow.get(key));
        }else row=new JSONObject(candidate.privateRow.toString());
        if(!"play".equals(row.optString("method"))||!OnlineCandidates.remoteHttps(row.optString("url")))throw new JSONException("unsupported source");
        Set<Integer> supported=qualityOptions(row);
        // Exact pinned DTO-shaped properties. Preserve only these, never
        // allow a provider to set JS bridge tokens, player launch overrides
        // or executable data from a foreign JSON row.
        JSONObject out=new JSONObject();
        for(String key:new String[]{"url","quality","headers","subtitles","subtitles_call","vast","segments","hls_manifest_timeout","node01_media_format"})
            if(row.has(key))out.put(key,row.get(key));
        out.put("title",candidate.title);out.put("method","play");out.put("isonline",true);
        String json=out.toString();
        if(json.length()>OnlineCandidates.MAX_PRIVATE_CHARS)throw new JSONException("descriptor too large");
        return new OnlineDescriptor(json,supported);
    }
}
