package dev.hck.homecinema;
import java.nio.file.*;
import java.util.*;
/** Same JVM for all 100 production ParserSearch -> selection operations. */
public final class SearchSoak {
    public static void main(String[] args)throws Exception{
        if(args.length!=3||!Set.of("smoke","full","paired").contains(args[1]))throw new IllegalArgumentException("Expected fixture magnet, mode and barrier directory");
        boolean smoke=args[1].equals("smoke"), paired=args[1].equals("paired"), full=args[1].equals("full");
        // Per block: 5 explicit warm-ups + 50 measured unique searches.
        int count=smoke?2:paired?55:100;
        String key=System.getenv("NODE01_CHAIN_KEY");
        var expected=PhoneCandidateFormat.parseMagnet(Files.readString(Path.of(args[0])));
        if(expected==null||!expected.value.contains("&tr="))throw new AssertionError("missing fixture tracker");
        String title="NODE01 synthetic legal test item";
        var candidates=new TorrentCandidates(()->System.nanoTime()/1000000);
        var scope=new PlaybackCommandStore.Scope("a".repeat(32),"b".repeat(64),1,1,1);
        long zero=System.nanoTime(),spacing=paired?0L:smoke?2_000_000_000L:45_000_000_000L;
        Path barriers=Path.of(args[2]);
        int extras=0;
        for(int i=1;i<=count+(full?20:0);i++){
            boolean extra=i>count;
            if(extra&&Files.exists(barriers.resolve("tv-full-complete.ok")))break;
            if(full&&Files.exists(barriers.resolve("tv-full.failed")))throw new AssertionError("TV full failed");
            String phase=extra?"EXTRA":"SEARCH";
            int seq=extra?++extras:i;
            long start=System.nanoTime();
            System.out.printf(Locale.ROOT,"%s_BEGIN %d %d%n",phase,seq,(start-zero)/1000000);System.out.flush();
            try{
                var result=ParserSearch.search("http://127.0.0.1:9696",key,title+(extra?" extra":smoke?" smoke":" soak")+seq,"search",Collections.emptyList());
                if(result.partial()||result.pausedSources!=0)throw new AssertionError("partial/paused");
                var lease=candidates.begin(scope);
                var rows=candidates.commit(lease,scope,TorrentCandidates.fromSearchRows(result.rows));
                boolean original=false,alternate=false;
                for(var row:rows){
                    var choice=candidates.selected(lease.id,(String)row.get("id"),scope);
                    if(choice==null)throw new AssertionError("invalid candidate");
                    if(expected.hash.equals(choice.hash)&&expected.value.equals(choice.magnet)&&title.equals(choice.title))original=true;
                    if(choice.hash.equals("9".repeat(40)))alternate=true;
                }
                if(!original||!alternate)throw new AssertionError("candidate identity/tracker missing");
                System.out.printf(Locale.ROOT,"%s %d %d %d %d PASS%n",phase,seq,(System.nanoTime()-zero)/1000000,(System.nanoTime()-start)/1000000,rows.size());System.out.flush();
            } catch(Throwable failure){
                System.out.printf(Locale.ROOT,"%s %d %d %d 0 FAIL %s%n",phase,seq,(System.nanoTime()-zero)/1000000,(System.nanoTime()-start)/1000000,failure.getClass().getName());System.out.flush();
                throw failure;
            }
            if(extra&&Files.exists(barriers.resolve("tv-full-complete.ok")))break;
            long wait=zero+i*spacing-System.nanoTime();
            if(wait>0)Thread.sleep(wait/1000000);
        }
        if(full&&!Files.exists(barriers.resolve("tv-full-complete.ok")))throw new AssertionError("TV did not complete during capped local supplemental workload");
    }
}
