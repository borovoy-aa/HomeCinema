package dev.hck.homecinema;

import java.util.LinkedHashMap;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import org.json.JSONArray;
import org.json.JSONObject;

// Only collapse identical playback targets with the same displayed title and
// size. Do not merge different trackers/options or infer content from a title.
final class SearchResults {
    private final LinkedHashMap<List<String>,JSONObject> rows=new LinkedHashMap<>();
    private int duplicates;
    boolean add(JSONObject row){
        List<String> key=Arrays.asList(row.optString("downloadUrl"),row.optString("title",null),
            row.optString("size",null));
        JSONObject previous=rows.get(key);
        if(previous!=null){
            duplicates++;
            // Preserve one complete row (including its own source label).
            // Replacement does not alter the original insertion order.
            if(row.optLong("seeders",-1)<=previous.optLong("seeders",-1))return false;
        }
        rows.put(key,row);
        return previous==null;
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
        return target!=null&&target.startsWith("magnet:?")&&!target.toLowerCase(Locale.ROOT).contains("apikey=");
    }
    static int inlineCount(JSONArray items)throws Exception{
        SearchResults distinct=new SearchResults();
        for(int i=0;i<items.length();i++){
            JSONObject item=items.optJSONObject(i);
            if(item==null||!"torrent".equalsIgnoreCase(item.optString("protocol")))continue;
            String target=inlineTarget(item);
            if(!validTarget(target))continue;
            JSONObject projected=new JSONObject().put("downloadUrl",target);
            for(String field:new String[]{"title","size","seeders"})if(item.has(field))projected.put(field,item.get(field));
            distinct.add(projected);
        }
        return distinct.rows().length();
    }
    /** Count every input once, and keep only the existing safe projection.
     * An inline candidate needs no network. An ineligible URL never consumes
     * the bounded resolver budget. The resolver remains owned by ParserSearch. */
    interface Resolver { String resolve(String link,long deadline); }
    static final class Projection {
        final SearchResults distinct=new SearchResults();
        final int input;
        int torrents,inline,converted,invalid,failed,skipped,attempted;
        Projection(int input){this.input=input;}
        int unique(){return inline+converted;}
        int duplicates(){return distinct.duplicates();}
        JSONArray rows(){return distinct.rows();}
        boolean completeAccounting(){return input==unique()+duplicates()+invalid+failed+skipped;}
    }
    static Projection project(JSONArray items,String sensitiveKey,Predicate<String> eligible,
        Resolver resolver,int limit,long deadline,LongSupplier clock)throws Exception{
        Projection output=new Projection(items.length());
        String key=sensitiveKey.toLowerCase(Locale.ROOT);
        for(int i=0;i<items.length();i++){
            JSONObject row=items.optJSONObject(i);
            if(row==null||!"torrent".equalsIgnoreCase(row.optString("protocol"))){output.invalid++;continue;}
            output.torrents++;
            String target=inlineTarget(row);
            boolean converted=false;
            if(!target.startsWith("magnet:?")){
                String link=row.optString("downloadUrl");
                if(!eligible.test(link)){output.invalid++;continue;}
                if(output.attempted>=limit||clock.getAsLong()>=deadline){output.skipped++;continue;}
                output.attempted++;
                target=resolver.resolve(link,deadline);
                converted=true;
            }
            if(!validTarget(target)){
                if(converted)output.failed++;else output.invalid++;
                continue;
            }
            JSONObject result=new JSONObject().put("downloadUrl",target).put("protocol","torrent");
            for(String field:new String[]{"title","indexer","size","publishDate","seeders","leechers"})
                if(row.has(field))result.put(field,row.get(field));
            if(!key.isEmpty()&&result.toString().toLowerCase(Locale.ROOT).contains(key)){
                if(converted)output.failed++;else output.invalid++;
                continue;
            }
            if(output.distinct.add(result)){
                if(converted)output.converted++;else output.inline++;
            }
        }
        return output;
    }
    JSONArray rows(){return new JSONArray(rows.values());}
    int duplicates(){return duplicates;}
}
