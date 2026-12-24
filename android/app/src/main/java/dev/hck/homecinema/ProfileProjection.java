package dev.hck.homecinema;

import org.json.*;

/** Only the authenticated device's effective enabled extension list leaves the phone. */
final class ProfileProjection {
    static void apply(JSONObject profile,String id,boolean online)throws JSONException {
        JSONObject all=profile.optJSONObject("tvOverrides");
        JSONObject overrides=all==null?null:all.optJSONObject(id);
        profile.remove("tvOverrides");
        JSONArray enabled=new JSONArray(),plugins=profile.optJSONArray("plugins");
        if(plugins!=null)for(int i=0;i<plugins.length();i++){
            JSONObject plugin=plugins.optJSONObject(i);
            if(plugin==null)continue;
            String url=plugin.optString("url");
            Object override=overrides==null?null:overrides.opt(url);
            boolean wanted=override instanceof Boolean?(Boolean)override:plugin.optBoolean("enabled",true);
            if(wanted&&!(online&&url.matches("(?i).*/online\\.js(?:[?#].*)?")))
                enabled.put(new JSONObject().put("name",plugin.optString("name")).put("source",plugin.optString("source")).put("url",url));
        }
        profile.put("plugins",enabled);
    }
}
