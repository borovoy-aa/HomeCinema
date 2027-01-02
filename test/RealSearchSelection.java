package dev.hck.homecinema;
import java.nio.file.*;
import java.util.*;
import org.json.*;
/** Run only in isolated genuine Prowlarr + TorrServer fixture. Do not construct a fresh magnet. */
public final class RealSearchSelection {
    public static void main(String[] args)throws Exception{
        String selected=System.getenv("NODE01_CHAIN_SELECTED_ID");
        ParserSearch.Result found=selected!=null?RealSelectedRecovery.recover(Integer.parseInt(selected),
            Files.readString(Path.of(System.getenv("NODE01_CHAIN_LINK")))):ParserSearch.search("http://127.0.0.1:9696",System.getenv("NODE01_CHAIN_KEY"),"NODE01 synthetic legal test item","search",Collections.emptyList());
        if(found.partial()||found.pausedSources!=0||found.rows.length()==0)throw new AssertionError("real API readiness: "+found.status);
        // The later bare duplicate crosses the actual shipped TV JS merge, rather than a JVM
        // reimplementation. Its output, not the expected URL file, supplies the receiving API.
        Process merge=new ProcessBuilder("node","test/broad40/chain_merge.js").redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try(var os=merge.getOutputStream()){os.write(found.rows.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));}
        String merged=new String(merge.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        if(merge.waitFor()!=0)throw new AssertionError("TV continuation failed");
        List<TorrentCandidates.Raw> input=TorrentCandidates.fromSearchRows(new JSONArray(merged));
        TorrentCandidates c=new TorrentCandidates(()->100L);
        var scope=new PlaybackCommandStore.Scope("a".repeat(32),"b".repeat(64),1,1,1);
        var lease=c.begin(scope);
        var rows=c.commit(lease,scope,input);
        if(rows.size()<2)throw new AssertionError("Expected original and distinct alternate hash; rows="+found.rows.length()+", choices="+rows.size());
        String selectedId=null;boolean alternate=false;
        for(var item:rows){var choice=c.selected(lease.id,(String)item.get("id"),scope);
            if(choice.hash.equals(args[0])&&choice.seeders==25)selectedId=choice.id;
            else if(choice.hash.equals("9".repeat(40)))alternate=true;}
        if(!alternate||selectedId==null)throw new AssertionError("missing alternate or merged selection");
        var chosen=c.selected(lease.id,selectedId,scope);
        if(chosen==null||!args[0].equals(chosen.hash)||!"NODE01 synthetic legal test item".equals(chosen.title))throw new AssertionError("selected record identity");
        String provided=Files.readString(Path.of(System.getenv("NODE01_CHAIN_LINK")));
        var original=PhoneCandidateFormat.parseMagnet(provided);
        if(original==null||!original.value.contains("&tr=")||!original.value.equals(chosen.magnet))
            throw new AssertionError("real Prowlarr selection lost or substituted tracker");
        System.out.println("Real Prowlarr -> two distinct hashes -> shipped TV merge with bare 25-seeder duplicate -> selected ID: original hash, title and tracker verified");
        RealTorrServerFixture.checkMedia(chosen,Integer.parseInt(args[1]),Files.readAllBytes(Path.of(args[2])),Path.of(args[3]));
    }
}
