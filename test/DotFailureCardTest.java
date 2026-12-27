package dev.hck.homecinema;

import dev.hck.diag.Journal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.io.File;
import java.util.List;

public final class DotFailureCardTest {
    static final long NOW=1790000000000L;
    static String row(long time,String code,long a,long b,long c){
        return time+"\t"+(time*1000)+"\t"+code+"\t"+a+"\t"+b+"\t"+c+"\n";
    }
    static DotFailureCard latest(String rows,long cut){return DotFailureCard.latest(rows,NOW,cut);}
    static void noLeak(String value){
        for(String secret:new String[]{"172.16.0.1","secret.invalid","password","personal title","github_pat","192168001","987654321","1790000000000","aa:bb:cc","0000"})
            assert !value.contains(secret):secret;
        assert value.getBytes(StandardCharsets.UTF_8).length<=DotFailureCard.MAX_OUTPUT;
    }
    public static void main(String[] args)throws Exception{
        String phone="PHONE\n"+row(NOW-600000,"phone.search_result",4,-1,2500)+
            row(NOW-500000,"phone.online_request",4,1500,504)+
            row(NOW-400000,"phone.search_result",0,2,1000)+
            row(NOW-300000,"phone.content_error",987654321,12,403)+
            "https://secret.invalid?password=github_pat\n"+
            row(NOW-100,"phone.metrics",192168001,0,0)+
            row(NOW-50,"phone.crash",999,987654321,0)+
            row(NOW-20,"phone.search_result",4294967300L,1,1);
        String text=latest(phone,0).text(NOW,31);
        assert text.contains("ONLINE_CONTENT_ERROR");
        assert text.contains("Менее часа");
        noLeak(text);
        assert latest(phone,NOW-300000)==null;
        assert latest("PHONE\n"+row(NOW-DotFailureCard.HISTORY_MS-1,"phone.search_result",4,-1,100),0)==null;
        assert latest("PHONE\n"+row(NOW+1,"phone.search_result",4,-1,100),0)==null;
        assert latest("PHONE\n"+row(NOW-1,"phone.search_result",0,0,100),0)==null;
        assert latest("PHONE\n"+row(NOW-1,"phone.scoped_search",2,0,100),0)==null;
        assert latest("PHONE\n"+row(NOW-1,"phone.scoped_search",13,-1,10),0)==null;
        String[] localCodes={"SOURCE_PAUSE_UNKNOWN","SOURCE_LOCAL_AUTH","SOURCE_LOCAL_DENIED","SOURCE_LOCAL_RATE_LIMIT","SOURCE_LOCAL_SERVICE","SOURCE_LOCAL_REJECTED"};
        for(int i=0;i<localCodes.length;i++){
            String card=latest("PHONE\n"+row(NOW-1,"phone.scoped_search",14+i,-1,10),0).text(NOW,37);
            assert card.contains(localCodes[i]);noLeak(card);
        }
        assert latest("PHONE\n"+row(NOW-1,"phone.scoped_search",20,-1,10),0)==null;
        int[] owner=DotFailureCard.ownerFailure("torrentOwnerSearch","parser_auth");
        assert owner!=null&&owner[0]==1&&owner[1]==9;
        assert DotFailureCard.ownerFailure("onlineOwnerSearch","ready")==null;
        assert DotFailureCard.ownerFailure("onlineOwnerSearch","https://secret.invalid")==null;
        assert DotFailureCard.ownerFailure("onlineOwnerCancel","timeout")==null;
        assert DotFailureCard.ownerFailure("torrentOwnerMetadata","stale")==null;
        String ownerCard=latest("PHONE\n"+row(NOW-1,"phone.cinema_failure",owner[0],owner[1],0),0).text(NOW,31);
        assert ownerCard.contains("TORRENT_SEARCH_PARSER_AUTH");noLeak(ownerCard);
        String tv="TV\n"+"7\t"+(NOW-100)+"\t"+row(NOW-200,"tv.media_error",4,4,0);
        String both=latest(phone+tv,0).text(NOW,31);
        assert both.contains("TV_MEDIA_CODEC")&&both.contains("ранее полученный журнал");
        assert latest(tv,NOW-150)==null; // delayed sync cannot resurrect cleared event
        assert latest("TV\n7\t"+(NOW-1000)+"\t"+row(NOW-200,"tv.media_error",4,4,0),0)==null;
        assert latest("TV\n0\t"+NOW+"\t"+row(NOW,"tv.media_error",4,4,0),0)==null;
        assert latest("PHONE\n"+row(NOW,"tv.media_error",4,4,0),0)==null;
        assert latest("TV\n7\t"+NOW+"\t"+row(NOW,"phone.crash",1,0,0),0)==null;
        assert latest("PHONE\n"+"x".repeat(DotFailureCard.MAX_INPUT),0)==null;

        // Actual journal ingestion path, including authenticated remote record format.
        File files=Files.createTempDirectory("dot-card-test").toFile();
        File folder=new File(files,"node01-diagnostics");
        Journal journal=new Journal(folder);
        journal.log("phone.search_result",9,-1,100);
        journal.log("phone.scoped_search",2,0,15); // No results is not a failure.
        long now=System.currentTimeMillis();
        Journal.appendRemote(files,1,List.of(row(now-1,"tv.media_error",4,2,0).stripTrailing()));
        DotFailureCard card=DotFailureCard.latest(journal.pulseSnapshot(),System.currentTimeMillis(),0);
        assert card!=null;
        String result=card.text(System.currentTimeMillis(),31);
        assert result.contains("SEARCH_BACKOFF")||result.contains("TV_MEDIA_TLS");
        assert !result.contains("slot");
        noLeak(result);
        assert DotFailureCard.latest(journal.pulseSnapshot(),System.currentTimeMillis(),System.currentTimeMillis())==null;
        Thread.sleep(2);
        journal.log("phone.online_request",4,200,503);
        assert DotFailureCard.latest(journal.pulseSnapshot(),System.currentTimeMillis(),now).text(System.currentTimeMillis(),31).contains("ONLINE_UNAVAILABLE");

        DotFailureCard.Preview preview=new DotFailureCard.Preview();
        assert preview.set(text,100,10000,"one").equals("one");
        assert preview.take("wrong",101).isEmpty();
        assert preview.take("one",101).equals(text);
        assert preview.take("one",102).isEmpty();
        preview.set(text,100,10,"short");
        assert preview.take("short",111).isEmpty();
        preview.set(text,100,Long.MAX_VALUE,"old");
        assert preview.take("old",100+DotFailureCard.PREVIEW_MS+1).isEmpty();
        preview.set(text,100,100,"new");preview.discard("old");
        assert preview.take("new",101).equals(text);
        preview.set(text,100,100,"clear");preview.clear();
        assert preview.take("clear",101).isEmpty();
        preview.set(text,100,100,"clock");assert preview.take("clock",99).isEmpty();
        for(File f:folder.listFiles())Files.deleteIfExists(f.toPath());
        Files.deleteIfExists(folder.toPath());Files.deleteIfExists(files.toPath());
        System.out.println("DotFailureCard: projection, expiry, clear, real journal, privacy, one-use preview OK");
    }
}
