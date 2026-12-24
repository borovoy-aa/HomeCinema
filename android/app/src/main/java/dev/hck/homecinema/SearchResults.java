package dev.hck.homecinema;

import java.util.LinkedHashMap;
import java.util.Arrays;
import java.util.List;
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
    JSONArray rows(){return new JSONArray(rows.values());}
    int duplicates(){return duplicates;}
}
