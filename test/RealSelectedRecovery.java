package dev.hck.homecinema;

import java.util.*;
import org.json.*;

/** Origin/type/TTL and lexical query scope exercised by the separate Protocol and host suites.
 * This fixture asserts the exact pinned local Prowlarr path; nothing is sent to any external site. */
public final class RealSelectedRecovery {
    public static void main(String[] args)throws Exception{
        String base="http://127.0.0.1:9696",key=System.getenv("NODE01_TEST_KEY"),query="NODE01 synthetic legal test item";
        int id=Integer.parseInt(args[0]);
        // Intentionally absent from the first Prowlarr search. No runtime pause is ever cleared.
        SearchResults.WAITS.observe(base,Collections.singleton(id),429,"5");
        ParserSearch.Result ordinary=ParserSearch.searchRetained(base,key,query,"search",Collections.emptyList(),1);
        assert ordinary.recovery!=null&&ordinary.rows.length()==0:"Expected empty scoped result with eligible held second source";
        assert ordinary.recovery.choices.keySet().equals(Collections.singleton(id));
        long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
        while(SearchResults.WAITS.pending(base,id)!=null&&System.nanoTime()<end)Thread.sleep(25);
        assert SearchResults.WAITS.pending(base,id)==null:"Original source-specific pause not expired";
        SourceSetup setup=new SourceSetup(base,key,41);
        JSONArray catalog=setup.catalog();String proof=null;
        for(int i=0;i<catalog.length();i++){
            JSONObject row=catalog.getJSONObject(i);
            if(row.optInt("savedSourceId")==id)proof=row.getString("savedSourceFingerprint");
        }
        String raw=ordinary.recovery.choices.get(id);
        assert proof!=null&&proof.equals(SavedSourceAlternate.scopedIdentity(raw)):"Catalog identity no longer matches the offered source";
        ParserSearch.Result found=ordinary.recovery.run(base,key,query,id,raw,()->true);
        assert SearchResults.readyRows(found.rows)>0:"Expected usable magnet, not just request acceptance or title";
        boolean trackers=false;
        for(int i=0;i<found.rows.length();i++){
            JSONObject row=found.rows.getJSONObject(i);
            String link=java.net.URLDecoder.decode(row.optString("downloadUrl"),"UTF-8");
            if(link.contains("urn:btih:"+"1".repeat(40))&&link.contains("tr=https://tracker-a.example.org/announce")&&
               link.contains("tr=udp://tracker-b.example.org:6969/announce"))trackers=true;
        }
        assert trackers:"Original synthetic info hash and both tracker parameters were not retained";
        try{ordinary.recovery.run(base,key,query,id,raw,()->true);throw new AssertionError("Replayed selected search");}
        catch(ParserSearch.ApiError expected){}
        System.out.println("actual saved-ID search, empty first result, one confirmed selection, real magnet with original two trackers, duplicate rejected");
    }
}
