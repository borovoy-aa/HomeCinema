package dev.hck.homecinema;

import dev.hck.diag.ContentPlaybackReport;
import java.util.Map;

public final class ContentPlaybackEvidenceTest {
    public static void main(String[] args){
        assert ContentPlaybackReport.route(1,1)&&ContentPlaybackReport.route(2,2);
        assert !ContentPlaybackReport.route(3,2)&&!ContentPlaybackReport.route(1,2);
        ContentPlaybackEvidence hls=new ContentPlaybackEvidence("key",4,9,2,2,100);
        assert hls.snapshot("key",4,9,100).get("status").equals("checking");
        assert !hls.finish("key",hls.token,4,9,1,8,2,1920,1080,0,0,100,200); // no fragment
        assert !hls.finish("key",hls.token,4,9,1,12,1,1920,1080,0,0,100,200); // one frame
        assert !hls.finish("wrong",hls.token,4,9,1,12,2,1920,1080,0,0,100,200);
        assert !hls.finish("key",hls.token,4,10,1,12,2,1920,1080,0,0,100,200);
        assert !hls.finish("key",hls.token,5,9,1,12,2,1920,1080,0,0,100,200);
        assert hls.finish("key",hls.token,4,9,1,15,2,1920,1080,0,0,100,200);
        Map<String,Object> result=hls.snapshot("key",4,9,201);
        assert result.get("status").equals("player_frames")&&result.get("stageMask").equals(15);
        assert !result.toString().contains(hls.token)&&!result.toString().contains("key");
        assert !hls.finish("key",hls.token,4,9,3,7,0,0,0,6,503,100,201);
        assert hls.snapshot("key",4,9,200+ContentPlaybackEvidence.FRESH_MS+1)==null;
        ContentPlaybackEvidence direct=new ContentPlaybackEvidence("key",4,9,1,1,100);
        assert !direct.finish("key",direct.token,4,9,1,12,2,1280,720,0,0,100,200); // illegal HLS stage in MP4
        assert direct.finish("key",direct.token,4,9,2,8,3,1280,720,0,0,100,200);
        assert direct.snapshot("key",4,9,201).get("status").equals("decoded");
        ContentPlaybackEvidence unavailable=new ContentPlaybackEvidence("key",4,9,2,2,100);
        assert unavailable.finish("key",unavailable.token,4,9,3,3,0,0,0,6,503,100,200);
        assert unavailable.snapshot("key",4,9,201).get("failure").equals(6);
        Presence p=new Presence();String old=p.startContent("tv","key",4,9,2,2),current=p.startContent("tv","key",4,9,1,1);
        assert !old.equals(current)&&!p.contentAttempt("tv").finish("key",old,4,9,1,8,2,1280,720,0,0,1,Presence.now());
        assert p.contentResult("tv","key",4,10)==null&&new Presence().contentResult("tv","key",4,9)==null;
        assert p.contentResult("other","key",4,9)==null;p.forget("tv");assert p.contentResult("tv","key",4,9)==null;
        System.out.println("Content player evidence: exact epoch/revision/key/token, one-shot, HLS fragment, two frames, decoded-only, fatal/expiry and scope OK");
    }
}
