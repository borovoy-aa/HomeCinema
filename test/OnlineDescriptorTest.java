package dev.hck.homecinema;
import org.json.*;
import java.util.*;

public final class OnlineDescriptorTest {
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        JSONObject ad=new JSONObject().put("url","https://ad.example.invalid/asset");
        JSONObject row=new JSONObject().put("translate","Synthetic fixture").put("method","call").put("url","http://localhost/hc-online/lite/rutubemovie/play?linkid="+"a".repeat(32)).put("vast",ad);
        var response=new JSONObject().put("mime","application/json").put("body",new JSONObject().put("type","movie").put("data",new JSONArray().put(row)).toString());
        var candidate=OnlineCandidates.project(OnlineCandidates.Source.RUTUBE,response).get(0);
        var descriptor=OnlineDescriptor.resolve(candidate,(path,query)->{
            check(path.equals("/lite/rutubemovie/play")&&query.equals("linkid="+"a".repeat(32)));
            var play=new JSONObject().put("method","play").put("url","https://fixture.invalid/clip.m3u8")
                .put("quality",new JSONObject().put("auto","https://fixture.invalid/clip.m3u8"))
                .put("node01_media_format","hls").put("launch_player","foreign").put("node01_owner_online","foreign");
            return new JSONObject().put("mime","application/json").put("body",play.toString());
        });
        JSONObject resolved=new JSONObject(descriptor.json);
        check(resolved.optBoolean("isonline")&&resolved.getString("title").equals("Synthetic fixture")&&resolved.getJSONObject("vast").getString("url").equals(ad.getString("url")));
        check(!resolved.has("launch_player")&&!resolved.has("node01_owner_online"));
        try{OnlineDescriptor.resolve(candidate,(path,query)->new JSONObject().put("mime","application/json").put("body","{\"method\":\"play\",\"url\":\"https://127.0.0.1/a\"}"));throw new AssertionError();}
        catch(JSONException expected){}
        System.out.println("Online descriptor: exact local resolution, existing ad preserved, no foreign launch override, nonpublic URL refused PASS");
    }
}
