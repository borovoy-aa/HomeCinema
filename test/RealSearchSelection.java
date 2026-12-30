package dev.hck.homecinema;
import java.nio.file.*;
import java.util.*;
import org.json.*;
/** Run only in isolated genuine Prowlarr + TorrServer fixture. Do not construct a fresh magnet. */
public final class RealSearchSelection {
    public static void main(String[] args)throws Exception{
        ParserSearch.Result found=ParserSearch.search("http://127.0.0.1:9696",System.getenv("NODE01_CHAIN_KEY"),"NODE01 synthetic legal test item","search",Collections.emptyList());
        if(found.partial()||found.pausedSources!=0||found.rows.length()==0)throw new AssertionError("real API readiness: "+found.status);
        List<TorrentCandidates.Raw> input=TorrentCandidates.fromSearchRows(found.rows);
        TorrentCandidates c=new TorrentCandidates(()->100L);
        var scope=new PlaybackCommandStore.Scope("a".repeat(32),"b".repeat(64),1,1,1);
        var lease=c.begin(scope);
        var rows=c.commit(lease,scope,input);
        if(rows.size()!=1)throw new AssertionError("Expected one deduplicated phone choice; rows="+found.rows.length()+", choices="+rows.size());
        var chosen=c.selected(lease.id,(String)rows.get(0).get("id"),scope);
        if(chosen==null||!args[0].equals(chosen.hash)||!"NODE01 synthetic legal test item".equals(chosen.title))throw new AssertionError("selected record identity");
        RealTorrServerFixture.checkMedia(chosen,Integer.parseInt(args[1]),Files.readAllBytes(Path.of(args[2])),Path.of(args[3]));
    }
}
