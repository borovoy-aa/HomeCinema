package dev.hck.homecinema;

import java.util.LinkedHashMap;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

// Only collapse identical playback targets with the same displayed title and
// size. Do not merge different trackers/options or infer content from a title.
final class SearchResults {
    private final LinkedHashMap<List<String>,JSONObject> rows=new LinkedHashMap<>();
    private int duplicates;
    void add(JSONObject row){
        List<String> key=Arrays.asList(row.optString("downloadUrl"),row.optString("title",null),
            row.optString("size",null));
        JSONObject previous=rows.get(key);
        if(previous!=null){
            duplicates++;
            // Preserve one complete row (including its own source label).
            // Replacement does not alter the original insertion order.
            if(row.optLong("seeders",-1)<=previous.optLong("seeders",-1))return;
        }
        rows.put(key,row);
    }
    /** Same initial projection used by the real TV search, without resolving
     * a download URL. Presence of a candidate does not prove peer/video access. */
    static String inlineTarget(JSONObject item){
        String target=item.optString("magnetUrl");
        if(!target.startsWith("magnet:?"))target=item.optString("downloadUrl");
        if(!target.startsWith("magnet:?")&&item.optString("infoHash").matches("(?i)[a-f0-9]{40}")&&!item.optBoolean("private"))
            target="magnet:?xt=urn:btih:"+item.optString("infoHash");
        return target;
    }
    static boolean validTarget(String target){
        return target.startsWith("magnet:?")&&!target.toLowerCase(Locale.ROOT).contains("apikey=");
    }
    static int inlineCount(JSONArray items)throws Exception{
        SearchResults distinct=new SearchResults();
        for(int i=0;i<items.length();i++){
            JSONObject item=items.getJSONObject(i);
            if(!"torrent".equalsIgnoreCase(item.optString("protocol")))continue;
            String target=inlineTarget(item);
            if(!validTarget(target))continue;
            JSONObject projected=new JSONObject().put("downloadUrl",target);
            for(String field:new String[]{"title","size","seeders"})if(item.has(field))projected.put(field,item.get(field));
            distinct.add(projected);
        }
        return distinct.rows().length();
    }
    JSONArray rows(){return new JSONArray(rows.values());}
    int duplicates(){return duplicates;}
}
