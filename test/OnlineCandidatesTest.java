package dev.hck.homecinema;
import org.json.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

public final class OnlineCandidatesTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    static JSONObject reply(JSONObject row)throws Exception{
        return new JSONObject().put("mime","application/json").put("body",new JSONObject().put("type","movie").put("data",new JSONArray().put(row)).toString());
    }
    public static void main(String[] args)throws Exception{
        String media="https://cdn.example.invalid/fixture.mp4?private=fixturetoken";
        JSONObject row=new JSONObject().put("translate","Synthetic movie").put("method","play").put("url",media)
            .put("quality",new JSONObject().put("1080p",media).put("2160p","http://insecure.example.invalid/a"))
            .put("headers",new JSONObject().put("Referer","https://example.invalid/")).put("vast",new JSONObject().put("url","https://ad.example.invalid/fixture"));
        check(OnlineCandidates.project(OnlineCandidates.Source.VK,reply(row)).isEmpty());
        row.getJSONObject("quality").remove("2160p");
        var vk=OnlineCandidates.project(OnlineCandidates.Source.VK,reply(row));check(vk.size()==1&&vk.get(0).qualities.equals(List.of("1080p")));
        check(vk.get(0).privateRow.has("vast")&&vk.get(0).privateRow.has("headers"));
        var rt=OnlineCandidates.project(OnlineCandidates.Source.RUTUBE,reply(new JSONObject().put("title","Synthetic fixture").put("method","call")
            .put("url","http://localhost/hc-online/lite/rutubemovie/play?linkid="+"a".repeat(32))));check(rt.size()==1&&rt.get(0).callId.equals("a".repeat(32)));
        check(OnlineCandidates.callId("http://localhost/hc-online/lite/rutubemovie/play?linkid="+"a".repeat(32)+"&link=https://evil.invalid")==null);
        check(OnlineCandidates.callId("https://evil.invalid/lite/rutubemovie/play?linkid="+"a".repeat(32))==null);
        check(!OnlineCandidates.remoteHttps("https://127.0.0.1/foo")&&!OnlineCandidates.remoteHttps("https://user@host.invalid/foo"));
        check(OnlineCandidates.project(OnlineCandidates.Source.VK,new JSONObject().put("mime","application/json").put("body","{}")).isEmpty());
        try{OnlineCandidates.project(OnlineCandidates.Source.VK,new JSONObject().put("mime","application/json").put("body","{\"accsdb\":true}"));throw new AssertionError();}
        catch(JSONException expected){}
        check(OnlineCandidates.query("A & B",2020).equals("title=A+%26+B&year=2020&serial=0&rjson=true"));
        AtomicLong time=new AtomicLong(100);
        var store=new OnlineCandidates(time::get);
        var a=new PlaybackCommandStore.Scope("b".repeat(32),"c".repeat(64),1,1,1);
        var b=new PlaybackCommandStore.Scope("d".repeat(32),"e".repeat(64),1,1,1);
        var old=store.begin(a,"1".repeat(32));var current=store.begin(a,"2".repeat(32));
        check(store.commit(old,a,vk)==null);
        List<Map<String,Object>> data=store.commit(current,a,List.of(vk.get(0),vk.get(0),rt.get(0)));
        check(data.size()==2&&!data.toString().contains("fixturetoken")&&!data.toString().contains("https://")&&!data.toString().contains("Referer"));
        String id=(String)data.get(0).get("id");
        check(store.get(current.id,id,b)==null&&store.get(current.id,id,a)!=null);
        check(!store.clear(a.tv,"1".repeat(32))&&store.get(current.id,id,a)!=null);
        time.addAndGet(OnlineCandidates.TTL_MS);
        check(store.get(current.id,id,a)==null);
        System.out.println("Online projection: exact pinned response, fixed call route, opaque results, consent metadata preserved, scope/expiry PASS");
    }
}
