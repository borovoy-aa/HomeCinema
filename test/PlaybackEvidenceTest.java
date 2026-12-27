package dev.hck.homecinema;

public class PlaybackEvidenceTest {
  public static void main(String[] args){
    String key="test",other="other";
    PlaybackEvidence p=new PlaybackEvidence(key,360,100);
    assert p.token.matches("[0-9a-f]{32}");
    assert p.snapshot(key,100).get("status").equals("checking");
    assert p.snapshot(other,100)==null;
    assert !p.permits(other,p.token,"360.m3u8",101);
    assert !p.permits(key,"abc","360.m3u8",101);
    assert !p.permits(key,p.token,"1080.m3u8",101);
    assert !p.permits(key,p.token,"360_0.ts?file=bad",101);
    assert !p.finish(key,p.token,1,3,102);
    p.delivered(key,p.token,"360.m3u8",101);
    assert !p.finish(key,p.token,1,3,102);
    p.delivered(key,p.token,"360_0.ts",102);
    assert !p.finish(key,p.token,1,1,103);
    assert p.finish(key,p.token,1,2,103);
    assert "presented".equals(p.snapshot(key,104).get("status"));
    assert !p.finish(key,p.token,3,0,104);
    assert p.snapshot(key,104+PlaybackEvidence.FRESH_MS)==null;
    PlaybackEvidence decoder=new PlaybackEvidence(key,1080,10);
    decoder.delivered(key,decoder.token,"1080.m3u8",11);
    decoder.delivered(key,decoder.token,"1080_0.ts",12);
    assert decoder.finish(key,decoder.token,2,2,13);
    assert "decoded".equals(decoder.snapshot(key,14).get("status"));
    PlaybackEvidence timeout=new PlaybackEvidence(key,2160,1);
    assert !timeout.permits(key,timeout.token,"2160.m3u8",2+PlaybackEvidence.RUN_MS);
    assert timeout.snapshot(key,2+PlaybackEvidence.RUN_MS)==null;
    Presence context=new Presence();
    String tv="tv";
    String old=context.startPlayback(tv,key,360);
    String fresh=context.startPlayback(tv,key,1080);
    assert !old.equals(fresh);
    PlaybackEvidence current=context.playbackAttempt(tv);
    assert !current.finish(key,old,3,0,Presence.now());
    assert current.finish(key,fresh,4,0,Presence.now());
    assert "unverified".equals(context.playbackResult(tv,key).get("status"));
    assert new Presence().playbackResult(tv,key)==null;
    String scoped=context.startPlayback(tv,key,2160,4,8);
    PlaybackEvidence sample=context.playbackAttempt(tv);
    assert sample.context(4,8)&&!sample.context(3,8)&&!sample.context(4,9);
    assert context.playbackResult(tv,key,4,9)==null;
    assert context.playbackResult(tv,key,3,8)==null;
    java.util.Map<String,Object> pending=context.playbackResult(tv,key,4,8);
    assert pending.get("attemptId") instanceof Integer&&!pending.toString().contains(scoped);
    assert Boolean.FALSE.equals(pending.get("manifestPrepared"));
    assert !sample.finish(key,fresh,3,0,Presence.now());
    sample.delivered(key,scoped,"2160.m3u8",Presence.now());
    assert Boolean.TRUE.equals(context.playbackResult(tv,key,4,8).get("manifestPrepared"));
    assert Boolean.FALSE.equals(context.playbackResult(tv,key,4,8).get("segmentPrepared"));
    assert sample.finish(key,scoped,3,0,Presence.now());
    assert context.playbackResult(tv,key,4,8).get("elapsedMs") instanceof Long;
    context.forget(tv);
    assert context.playbackResult(tv,key)==null;
    // Full benchmark is opt-in. Quick checks and decoded-only reports cannot
    // become a complete observation. Require all six fixed segments and elapsed time.
    PlaybackEvidence benchmark=new PlaybackEvidence(key,360,100,4,8,true);
    benchmark.delivered(key,benchmark.token,"360.m3u8",101);
    for(int i=0;i<5;i++)benchmark.delivered(key,benchmark.token,"360_"+i+".ts",102+i);
    assert !benchmark.finish(key,benchmark.token,1,2,200);
    assert !benchmark.finishBenchmark(key,benchmark.token,3,200,1,400,40960,7000);
    benchmark.delivered(key,benchmark.token,"360_5.ts",110);
    assert !benchmark.finishBenchmark(other,benchmark.token,3,200,1,400,40960,7000);
    assert !benchmark.finishBenchmark(key,benchmark.token,3,200,1,400,40960,3000);
    assert !benchmark.finishBenchmark(key,benchmark.token,3,200,0,400,40960,7000);
    assert benchmark.finishBenchmark(key,benchmark.token,3,200,1,400,40960,7000);
    assert benchmark.snapshot(key,7001).get("benchmarkVersion").equals(1);
    assert benchmark.snapshot(key,7001).get("firstFrameMs").equals(200);
    assert benchmark.snapshot(key,7001).get("stallCount").equals(1);
    assert benchmark.snapshot(key,7001).get("stallMs").equals(400);
    assert benchmark.snapshot(key,7001).get("tvPssKb").equals(40960);
    assert !benchmark.finishBenchmark(key,benchmark.token,3,200,1,400,40960,7100);
    assert !p.finishBenchmark(key,p.token,3,200,1,400,40960,7000);
    System.out.println("Local playback evidence: exact scope, manifest/segments, actual-frame count threshold, failure/expiry and new gateway passed");
  }
}
