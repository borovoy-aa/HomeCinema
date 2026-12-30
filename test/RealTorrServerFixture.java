package dev.hck.homecinema;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Invoked only in the isolated synthetic peer fixture, with the pinned daemon. */
public final class RealTorrServerFixture {
    static void check(boolean condition,String reason){if(!condition)throw new AssertionError(reason);}
    public static void main(String[] args)throws Exception{
        String magnet=args[0];int port=Integer.parseInt(args[1]);
        byte[] expected=Files.readAllBytes(Path.of(args[2]));
        TorrentCandidates registry=new TorrentCandidates(()->System.nanoTime()/1_000_000);
        var scope=new PlaybackCommandStore.Scope("b".repeat(32),"c".repeat(64),1,1,1);
        var lease=registry.begin(scope);
        var result=registry.commit(lease,scope,List.of(new TorrentCandidates.Raw(magnet,"Synthetic payload","Local test",expected.length,1)));
        check(result.size()==1,"candidate");
        var candidate=registry.selected(lease.id,(String)result.get(0).get("id"),scope);
        checkMedia(candidate,port,expected,null);
    }
    static void checkMedia(TorrentCandidates.Candidate candidate,int port,byte[] expected,Path received)throws Exception{
        AtomicBoolean allowed=new AtomicBoolean(true);
        TorrentLocalApi api=new TorrentLocalApi("127.0.0.1",port,"fixture",allowed::get);
        var snapshot=api.add(candidate);
        long end=System.nanoTime()+30_000_000_000L;
        while(!snapshot.status.equals("files_ready")&&System.nanoTime()<end){
            Thread.sleep(300);snapshot=api.read(candidate.hash);
        }
        check(snapshot.status.equals("files_ready")&&snapshot.files.size()==1,"metadata");
        var file=snapshot.files.get(0);
        check(file.title.equals("fixture.mp4")&&file.bytes==expected.length,"file identity");
        var content=api.content(snapshot,file.index);
        check(content!=null,"content");
        MediaRange range=MediaRange.parse("bytes=16364-49175",expected.length);
        byte[] actual;
        try(InputStream in=content.open(range,allowed::get)){actual=in.readAllBytes();}
        check(Arrays.equals(actual,Arrays.copyOfRange(expected,16364,49176)),"peer bytes");
        if(received!=null){
            try(InputStream full=content.open(MediaRange.parse("bytes=0-"+(expected.length-1),expected.length),allowed::get)){
                byte[] bytes=full.readNBytes(expected.length+1);
                check(Arrays.equals(expected,bytes),"complete stream identity");Files.write(received,bytes);
            }
        }
        var finalStatus=api.read(candidate.hash);
        allowed.set(false);check(!content.permitted(),"revoke");
        System.out.println("Real TorrServer MatriX.152: exact candidate, actual metadata, file index "+file.index+", "+actual.length+" verified peer bytes; peers="+finalStatus.peers+" useful="+finalStatus.useful+"; revoke PASS");
    }
}
