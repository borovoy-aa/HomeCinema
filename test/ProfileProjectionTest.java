package dev.hck.homecinema;
import org.json.*;
import dev.hck.tv.ProfileContent;

public class ProfileProjectionTest {
    public static void main(String[] args)throws Exception{
        String a="a".repeat(32),b="b".repeat(32),url="https://example.test/a.js",url2="https://example.test/b.js";
        JSONObject src=new JSONObject().put("rev",3).put("plugins",new JSONArray()
            .put(new JSONObject().put("url",url).put("name","A").put("source","one"))
            .put(new JSONObject().put("url",url2).put("name","B").put("source","two").put("enabled",false)))
            .put("tvOverrides",new JSONObject().put(a,new JSONObject().put(url,false).put(url2,true)));
        JSONObject pa=new JSONObject(src.toString()),pb=new JSONObject(src.toString());
        ProfileProjection.apply(pa,a,false);ProfileProjection.apply(pb,b,false);
        assert !pa.has("tvOverrides")&&!pb.has("tvOverrides");
        assert pa.getJSONArray("plugins").length()==1&&pa.getJSONArray("plugins").getJSONObject(0).getString("url").equals(url2);
        assert pb.getJSONArray("plugins").length()==1&&pb.getJSONArray("plugins").getJSONObject(0).getString("url").equals(url);
        JSONObject revision=new JSONObject(pb.toString()).put("rev",4);
        assert ProfileContent.same(pb,revision);
        assert !ProfileContent.same(pa,pb);
        assert !ProfileContent.same(pb,new JSONObject(revision.toString()).put("online",true));
        revision.getJSONArray("plugins").getJSONObject(0).put("source","different");
        assert !ProfileContent.same(pb,revision);
        JSONObject online=new JSONObject().put("plugins",new JSONArray().put(
            new JSONObject().put("url","https://example.test/online.js").put("enabled",false)))
            .put("tvOverrides",new JSONObject().put(a,new JSONObject().put("https://example.test/online.js",true)));
        ProfileProjection.apply(online,a,true);
        assert online.getJSONArray("plugins").length()==0;
        System.out.println("TV overrides: isolation, inherited flags, no leak, no-op revision and changed content detection");
    }
}
