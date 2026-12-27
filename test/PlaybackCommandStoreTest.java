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
        expect(store.report(a,session,PLAYING,2,1000,1080,2,"",110,"150:0:0:0:0:0",1),"playing");
        assert ((Map<?,?>)store.active(a,110).get("playbackTiming")).get("firstFrameMs").equals(150L);
        assert store.source(a,session,60110)==media&&store.source(b,session,60110)==null;
        expect(store.report(a,session,PLAYING,2,1000,1080,2,"",60110,null,2),"playing");
        expect(store.control(a,id(100),session,PLAY,0,true,60110),"applied");
        expect(store.control(a,id(101),session,PAUSE,0,false,60110),"refused");
        assert store.control(a,id(101),session,PAUSE,0,true,60110).get("firstOffer").equals(true);
        assert !store.control(a,id(101),session,PAUSE,0,true,60110).containsKey("firstOffer");
        expect(store.control(a,id(102),session,SEEK,500,true,60110),"pending_other");
        expect(store.claimControl(b,id(101),60110),"unknown");
        assert store.claimControl(a,id(101),60110).containsKey("firstClaim");
        assert !store.claimControl(a,id(101),60110).containsKey("firstClaim");
        expect(store.controlResult(a,id(101),true,60110),"awaiting_player");
        expect(store.report(a,session,PAUSED,2,1000,1080,0,"",60111,null,3),"paused");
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
        // Independent review reproduction: monotonic sequence (not media position),
        // actual player freshness separate from transport lease, and long pauses.
        var review=new PlaybackCommandStore();var tv=scope(9,1);
        var online=PlaybackCommandStore.Media.online("Synthetic",Set.of(720),"{}");
        String r=review.register(tv,online,10), cmd=id(909);
        review.offer(tv,cmd,r,0,"",true,20);
        String sid=(String)review.claim(tv,cmd,30).get("sessionId");
        review.begin(tv,cmd,sid,40);
        expect(review.report(tv,sid,PLAYING,12000,30000,720,1,"",50,null,1),"playing");
        expect(review.report(tv,sid,PAUSED,12000,30000,720,1,"",60,null,2),"paused");
        expect(review.report(tv,sid,PLAYING,8000,30000,720,1,"",70,null,1),"stale_event");
        expect(review.report(tv,sid,PLAYING,8000,30000,720,1,"",75),"stale_event");
        assert review.active(tv,75).get("positionMs").equals(12000L);
        expect(review.report(tv,sid,PAUSED,5000,30000,720,1,"",80,null,3),"paused"); // backwards seek valid
        assert review.active(tv,80).get("positionMs").equals(5000L);
        var stale=review.active(tv,90080);
        assert stale.get("playerFresh").equals(false)&&stale.get("playerAgeMs").equals(90000L);
        expect(review.control(tv,id(910),sid,PAUSE,0,true,90081),"pending"); // stale, no synthetic applied
        long event=4, time=90090;
        for(int minute=1;minute<=20;minute++){
            time+=60000;expect(review.report(tv,sid,PAUSED,5000,30000,720,1,"",time,null,event++),"paused");
            if(minute==9||minute==11||minute==20)assert review.active(tv,time).get("playerFresh").equals(true);
        }
        expect(review.report(tv,sid,PLAYING,5001,30000,720,1,"",time+1,null,event++),"playing");
        assert review.active(tv,time+1).get("sessionId").equals(sid);
        // No heartbeat means normal expiry, not an indefinite extension.
        expect(review.status(tv,cmd,time+600001),"expired");
        expect(review.report(tv,sid,PLAYING,6000,30000,720,1,"",time+600002,null,event),"unknown");
        // Declared 4 Mbit/s average / 10 peak, observed 8 Mbit/s minimum,
        // calculated safe estimate 5.6. Switch and seek revoke sample windows.
        var qs=new PlaybackCommandStore();
        var qm=PlaybackCommandStore.Media.online("HLS",Set.of(720,1080),"{}");
        var qid=qs.register(tv,qm,10);
        String qcmd="f".repeat(32);qs.offer(tv,qcmd,qid,0,"",true,20);
        String qsession=(String)qs.claim(tv,qcmd,30).get("sessionId");qs.begin(tv,qcmd,qsession,40);
        qs.report(tv,qsession,PLAYING,10000,30000,1080,1,"",20000,null,1);
        String qwire="v1:1:4000000:10000000;1500000:1500:10000:8500,2100000:1500:8000:6500,1800000:1500:6000:4500";
        qs.usefulRanges(tv,qsession,qwire,20000);
        Map<?,?> q=(Map<?,?>)qs.active(tv,20000).get("streamQuality");
        assert q.get("status").equals("within_estimate")&&Boolean.TRUE.equals(q.get("peakRisk"));
        assert Math.abs(((Number)q.get("recommendedMbps")).doubleValue()-5.6)<0.0001;
        assert ((Number)q.get("bitrateMbps")).doubleValue()==4&&((Number)q.get("declaredPeakMbps")).doubleValue()==10;
        assert ((Number)q.get("bufferEstimateBytes")).longValue()==10000000&&!Boolean.TRUE.equals(q.get("bufferApplied"));
        qs.report(tv,qsession,PLAYING,11000,30000,720,1,"",21000,null,2);
        qs.usefulRanges(tv,qsession,"v1:2:2000000:3000000;",21000);
        q=(Map<?,?>)qs.active(tv,21000).get("streamQuality");
        assert ((Number)q.get("samples")).intValue()==0&&!q.containsKey("recommendedMbps");
        qs.usefulRanges(tv,qsession,qwire,22000);
        q=(Map<?,?>)qs.active(tv,22000).get("streamQuality");
        assert ((Number)q.get("samples")).intValue()==0&&!q.containsKey("recommendedMbps");
        qs.report(tv,qsession,PAUSED,5000,30000,720,1,"",23000,null,3);
        qs.usefulRanges(tv,qsession,"v1:3:2000000:3000000;",23000);
        q=(Map<?,?>)qs.active(tv,23000).get("streamQuality");
        assert ((Number)q.get("samples")).intValue()==0&&q.get("status").equals("unknown");
        qs.report(tv,qsession,PAUSED,5000,30000,720,1,"",24000,null,4,"v2:3:2000000:3000000:12500;");
        q=(Map<?,?>)qs.active(tv,24000).get("streamQuality");
        assert ((Number)q.get("observedForwardBufferMs")).longValue()==12500;
        assert ((Number)q.get("observedForwardBufferAgeMs")).longValue()==0;
        qs.report(tv,qsession,PAUSED,5000,30000,720,1,"",25000,null,5,"v2:3:2000000:3000000:0;");
        q=(Map<?,?>)qs.active(tv,25000).get("streamQuality");assert ((Number)q.get("observedForwardBufferMs")).longValue()==0;
        qs.report(tv,qsession,PAUSED,5000,30000,720,1,"",26000,null,6,"v2:3:2000000:3000000:26000;");
        q=(Map<?,?>)qs.active(tv,26000).get("streamQuality");assert !q.containsKey("observedForwardBufferMs");
        qs.report(tv,qsession,PAUSED,5000,30000,720,1,"",27000,null,7,"v2:3:2000000:3000000:12500;");
        q=(Map<?,?>)qs.active(tv,72000).get("streamQuality");assert !q.containsKey("observedForwardBufferMs");
        qs.report(tv,qsession,PAUSED,5000,30000,720,1,"",73000,null,8,"v2:4:2000000:3000000:-1;");
        q=(Map<?,?>)qs.active(tv,73000).get("streamQuality");assert !q.containsKey("observedForwardBufferMs");
        var why=new PlaybackCommandStore();String issueResult=why.register(tv,online,10),issueCmd=id(998);
        assert why.offer(tv,issueCmd,issueResult,0,"",true,20).get("lastStage").equals("offered");
        var claimed=why.claim(tv,issueCmd,30);assert claimed.get("lastStage").equals("accepted");
        String issueSid=(String)claimed.get("sessionId");
        assert why.begin(tv,issueCmd,issueSid,40).get("lastStage").equals("loading");
        var failed=why.report(tv,issueSid,FAILED,0,0,0,0,"decode",50,null,1);
        assert failed.get("lastStage").equals("loading")&&failed.get("reason").equals("decode");
        assert why.status(tv,issueCmd,60).get("lastStage").equals("loading");
        System.out.println("Failure card: terminal status preserves last reached milestone and allowlisted reason PASS");
        System.out.println("Read-only forward buffer: zero vs unknown, exact session, stale and beyond duration rejected PASS");
        System.out.println("Review 31 HLS: declared average 4, peak 10 vs measured 8 / limit 5.6; switch and seek reset; buffer calculated not allocated PASS");
        System.out.println("Review 31: 9/11/20min pause heartbeat, delayed report, backwards seek, stale control, expiry PASS");
        System.out.println("Playback commands: exact TV and configuration, one-shot claim, duplicate/lost ACK, expiry, replacement, revoke, no private refs PASS");
    }
}
