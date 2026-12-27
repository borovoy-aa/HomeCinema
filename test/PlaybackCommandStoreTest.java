package dev.hck.homecinema;
import java.util.*;
import static dev.hck.homecinema.PlaybackCommandStore.State.*;
import static dev.hck.homecinema.PlaybackCommandStore.Operation.*;
public final class PlaybackCommandStoreTest {
    static String id(int n){return String.format("%032x",n);}
    static PlaybackCommandStore.Scope scope(int n,int network){return new PlaybackCommandStore.Scope(id(n),String.format("%064x",n),1,network,1);}
    static void expect(Map<String,Object> r,String state){assert r.get("status").equals(state):r;}
    public static void main(String[] args){
        PlaybackCommandStore store=new PlaybackCommandStore();
        var a=scope(1,1);var b=scope(2,1);var changed=scope(1,2);
        var media=new PlaybackCommandStore.Media(PlaybackCommandStore.Kind.PERSONAL,"private synthetic fixture ref","Local fixture",Set.of(1080));
        String one=store.register(a,media,100),two=store.register(b,media,100);
        expect(store.offer(a,id(11),one,2160,"",true,101),"unsupported_quality");
        expect(store.offer(a,id(11),two,1080,"",true,101),"stale_result");
        expect(store.offer(a,id(11),one,1080,"",false,101),"refused");
        assert store.offer(a,id(11),one,1080,"",true,102).get("firstOffer").equals(true);
        assert !store.offer(a,id(11),one,1080,"",true,103).containsKey("firstOffer");
        expect(store.offer(a,id(11),one,0,"",true,103),"conflict");
        expect(store.claim(b,id(11),104),"unknown");
        expect(store.claim(changed,id(11),104),"unknown");
        var claim=store.claim(a,id(11),105);String session=(String)claim.get("sessionId");
        assert claim.get("firstClaim").equals(true)&&!claim.toString().contains(media.privateReference);
        assert !store.claim(a,id(11),106).containsKey("firstClaim");
        assert store.source(a,session,106)==null;
        expect(store.begin(a,id(11),session,107),"loading");
        expect(store.begin(a,id(11),session,108),"loading");
        expect(store.report(a,session,PAUSED,1,1000,1080,0,"",109),"invalid");
        expect(store.report(a,session,PLAYING,1,1000,1080,0,"",109),"unconfirmed_frame");
        expect(store.report(a,session,PLAYING,2,1000,1080,2,"",110,"150:0:0:0:0:0"),"playing");
        assert ((Map<?,?>)store.active(a,110).get("playbackTiming")).get("firstFrameMs").equals(150L);
        assert store.source(a,session,60110)==media&&store.source(b,session,60110)==null;
        expect(store.control(a,id(100),session,PLAY,0,true,60110),"applied");
        expect(store.control(a,id(101),session,PAUSE,0,false,60110),"refused");
        assert store.control(a,id(101),session,PAUSE,0,true,60110).get("firstOffer").equals(true);
        assert !store.control(a,id(101),session,PAUSE,0,true,60110).containsKey("firstOffer");
        expect(store.control(a,id(102),session,SEEK,500,true,60110),"pending_other");
        expect(store.claimControl(b,id(101),60110),"unknown");
        assert store.claimControl(a,id(101),60110).containsKey("firstClaim");
        assert !store.claimControl(a,id(101),60110).containsKey("firstClaim");
        expect(store.controlResult(a,id(101),true,60110),"awaiting_player");
        expect(store.report(a,session,PAUSED,2,1000,1080,0,"",60111),"paused");
        expect(store.controlResult(a,id(101),true,60111),"applied");
        expect(store.controlStatus(a,id(101),60111),"applied");
        expect(store.control(a,id(101),session,PAUSE,0,true,60111),"applied");
        expect(store.control(a,id(103),session,SEEK,1001,true,60111),"invalid");
        expect(store.control(a,id(103),session,SEEK,500,true,60111),"pending");
        String again=store.register(a,media,60111);
        expect(store.offer(a,id(12),again,0,"",true,60112),"replacement_required");
        expect(store.offer(a,id(12),again,0,session,true,60113),"offered");
        store.cancelUnconfirmed(a.tv,60114);
        expect(store.claim(a,id(12),60115),"cancelled");
        assert store.source(a,session,60115)==media;
        expect(store.offer(a,id(13),again,0,session,true,60116),"offered");
        var second=store.claim(a,id(13),60117);String next=(String)second.get("sessionId");
        assert store.source(a,session,60118)==media&&store.source(a,next,60118)==null;
        expect(store.begin(a,id(13),next,60119),"loading");
        assert store.source(a,session,60120)==null&&store.source(a,next,60120)==media;
        expect(store.claimControl(a,id(103),60120),"cancelled");
        expect(store.status(a,id(11),60120),"replaced");
        expect(store.offer(b,id(21),two,0,"",true,60121),"offered");
        expect(store.claim(b,id(21),120121),"expired");
        String third=store.register(b,media,120121);
        expect(store.offer(b,id(22),third,0,"",true,120121),"offered");
        String pending=(String)store.claim(b,id(22),120121).get("sessionId");
        store.cancelUnconfirmed(b.tv,120121);
        expect(store.begin(b,id(22),pending,120121),"cancelled");
        assert store.source(b,pending,120121)==null;
        var resumeMedia=new PlaybackCommandStore.Media(PlaybackCommandStore.Kind.PERSONAL,"private","Resume",Set.of(),null,15000);
        String resumeResult=store.register(b,resumeMedia,120121);
        expect(store.offer(b,id(23),resumeResult,0,"",15001,true,120121),"stale_resume");
        expect(store.offer(b,id(23),resumeResult,0,"",15000,true,120121),"offered");
        expect(store.offer(b,id(23),resumeResult,0,"",0,true,120121),"conflict");
        assert store.claim(b,id(23),120121).get("startPositionMs").equals(15000L);
        store.invalidate(a.tv,120122);assert store.source(a,next,120122)==null&&store.source(changed,next,120122)==null;
        expect(store.status(a,id(13),120123),"cancelled");
        assert store.register(a,media,5)==null; // monotonic reset fails closed
        expect(store.status(a,id(11),6),"unknown");
        System.out.println("Playback commands: exact TV and configuration, one-shot claim, duplicate/lost ACK, expiry, replacement, revoke, no private refs PASS");
    }
}
