package dev.hck.homecinema;

import java.util.*;
import org.json.*;

/** Origin/type/TTL and lexical query scope exercised by the separate Protocol and host suites.
 * This fixture asserts the exact pinned local Prowlarr path; nothing is sent to any external site. */
public final class RealSelectedRecovery {
    static ParserSearch.Result recover(int id,String expectedMagnet)throws Exception{
        String base="http://127.0.0.1:9696",key=System.getenv("NODE01_TEST_KEY"),query="NODE01 synthetic legal test item";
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
        PhoneCandidateFormat.Magnet expected=PhoneCandidateFormat.parseMagnet(expectedMagnet);
        assert expected!=null&&expected.value.split("&tr=",-1).length==3:"Fixture must contain both original tracker URLs";
        boolean trackers=false;
        for(int i=0;i<found.rows.length();i++){
            PhoneCandidateFormat.Magnet actual=PhoneCandidateFormat.parseMagnet(found.rows.getJSONObject(i).optString("downloadUrl"));
            if(actual!=null&&actual.value.equals(expected.value))trackers=true;
        }
        assert trackers:"Original synthetic info hash or tracker parameters were not retained";
        try{ordinary.recovery.run(base,key,query,id,raw,()->true);throw new AssertionError("Replayed selected search");}
        catch(ParserSearch.ApiError alreadyUsed){}
        System.out.println("Actual saved-ID search: empty first result, one confirmed selection, real magnet with original two tracker URLs, duplicate rejected");
        return found;
    }
}
