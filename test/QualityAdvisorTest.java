package dev.hck.homecinema;

import java.util.*;
import static dev.hck.homecinema.QualityAdvisor.Leg.*;
import static dev.hck.homecinema.QualityAdvisor.Method.*;
import static dev.hck.homecinema.QualityAdvisor.Route.*;

public final class QualityAdvisorTest{
    static QualityAdvisor.Sample window(String id,QualityAdvisor.Leg leg,QualityAdvisor.Method method,long start,int mbps){
        return new QualityAdvisor.Sample(id,leg,method,start,start+2000,mbps*250000L);
    }
    static void eq(double a,double b){assert Math.abs(a-b)<.0001:a+" vs "+b;}
    public static void main(String[] args){
        String wireId="a".repeat(32);
        var player=QualityAdvisor.parsePlayerPayload(wireId,"1500000:1500:10000:8500,2100000:1500:8000:6500,1800000:1500:6000:4500",20000);
        assert player.size()==3&&player.get(0).leg==SOURCE_TO_TV;
        eq(QualityAdvisor.estimate(DIRECT_TV,wireId,4,player,20000).limit,5.6);
        assert QualityAdvisor.parseNativeRanges(wireId,"1500000:1500:10000:8500",20000).isEmpty();
        assert QualityAdvisor.parsePlayerPayload(wireId,"1500000:1500:10000:8500,2100000:1500:9000:7500",20000).isEmpty();

        List<QualityAdvisor.Sample> samples=new ArrayList<>();
        samples.add(window("s",PHONE_TO_TV,NATIVE_MEDIA_RANGE,1000,40));
        samples.add(window("s",PHONE_TO_TV,NATIVE_MEDIA_RANGE,3000,35));
        samples.add(window("s",PHONE_TO_TV,NATIVE_MEDIA_RANGE,5000,42));
        eq(QualityAdvisor.bitrate(50000000,20000),20);
        var a=QualityAdvisor.estimate(LOCAL_FILE,"s",65,samples,8000);
        eq(a.limit,24.5);assert a.status.equals("risk");
        assert QualityAdvisor.estimate(LOCAL_FILE,"s",20,samples,8000).status.equals("within_estimate");
        var relay=QualityAdvisor.estimate(RELAY,"s",20,samples,8000);
        assert relay.status.equals("partial")&&relay.missing.contains(SOURCE_TO_PHONE);
        assert QualityAdvisor.estimate(RELAY,"s",65,samples,8000).status.equals("partial_risk");
        assert QualityAdvisor.estimate(DIRECT_TV,"s",20,samples,8000).status.equals("unknown");
        assert QualityAdvisor.estimate(LOCAL_FILE,"other",20,samples,8000).status.equals("unknown");
        assert QualityAdvisor.estimate(LOCAL_FILE,"s",20,samples,90000).status.equals("unknown");
        samples.add(window("s",SOURCE_TO_PHONE,SOURCE_PAYLOAD,1000,50));
        samples.add(window("s",SOURCE_TO_PHONE,SOURCE_PAYLOAD,3000,20));
        samples.add(window("s",SOURCE_TO_PHONE,SOURCE_PAYLOAD,5000,50));
        eq(QualityAdvisor.estimate(RELAY,"s",20,samples,8000).limit,14);
        var overlap=List.of(window("s",PHONE_TO_TV,NATIVE_MEDIA_RANGE,1000,30),window("s",PHONE_TO_TV,NATIVE_MEDIA_RANGE,1001,40),window("s",PHONE_TO_TV,NATIVE_MEDIA_RANGE,1002,50));
        assert QualityAdvisor.estimate(LOCAL_FILE,"s",20,overlap,8000).status.equals("unknown");
        var wrong=List.of(window("s",PHONE_TO_TV,PLAYER_PAYLOAD,1000,30),window("s",PHONE_TO_TV,PLAYER_PAYLOAD,3000,40),window("s",PHONE_TO_TV,PLAYER_PAYLOAD,5000,50));
        assert QualityAdvisor.estimate(LOCAL_FILE,"s",20,wrong,8000).status.equals("unknown");
        String token="a".repeat(32);
        var parsed=QualityAdvisor.parseNativeRanges(token,"4194304:1200:6000:4000,4194304:1200:4000:2000,4194304:1200:2000:0",10000);
        assert parsed.size()==3;eq(QualityAdvisor.estimate(LOCAL_FILE,token,20,parsed,10000).limit,4194304*8d/1200000d*.7);
        assert QualityAdvisor.parseNativeRanges(token,"100:1000:1000:0",10000).isEmpty();
        assert QualityAdvisor.parseNativeRanges(token,"524288:1000:1000:0,524288:1000:1000:0",10000).isEmpty();
        var buffer=QualityAdvisor.buffer(20,20,10000000,100000000,1000000,50000000,1000000,true);
        assert buffer.targetBytes==50000000&&buffer.additionalBytes==40000000&&!buffer.limited;
        var limited=QualityAdvisor.buffer(20,20,10000000,2000000,1000000,50000000,1000000,true);
        assert limited.additionalBytes==2000000&&limited.limited;
        assert QualityAdvisor.buffer(20,20,0,100000000,0,50000000,1000000,true).additionalBytes==0;
        assert QualityAdvisor.buffer(Double.NaN,20,0,100,100,100,100,false).limited;
        var rendition=QualityAdvisor.parseRendition(wireId,"v1:2:4000000:10000000;1500000:1500:10000:8500,2100000:1500:8000:6500,1800000:1500:6000:4500",20000);
        assert rendition!=null&&rendition.epoch==2&&rendition.averageBps==4000000&&rendition.peakBps==10000000;
        eq(QualityAdvisor.estimate(DIRECT_TV,wireId,rendition.averageBps/1000000d,rendition.samples,20000).limit,5.6);
        assert QualityAdvisor.parseRendition(wireId,"v1:2:10000000:4000000;",20000)==null;
        assert QualityAdvisor.parseRendition(wireId,"v1:2:4000000:10000000;garbage",20000)==null;
        assert QualityAdvisor.parseRendition(wireId,"v1:3:0:0;",20000).samples.isEmpty();
        assert QualityAdvisor.parseRendition(wireId,"v1:3:0:0;",20000).bufferedMs==-1;
        assert QualityAdvisor.parseRendition(wireId,"v2:3:0:0:0;",20000).bufferedMs==0;
        assert QualityAdvisor.parseRendition(wireId,"v2:3:4000000:10000000:12500;",20000).bufferedMs==12500;
        assert QualityAdvisor.parseRendition(wireId,"v2:3:0:0:-2;",20000)==null;
        assert QualityAdvisor.parseRendition(wireId,"v2:3:0:0:86400001;",20000)==null;
        System.out.println("Quality advisor: 70% of slowest 3 comparable useful windows, route/partial/stale, explicit bounded buffer PASS");
    }
}
