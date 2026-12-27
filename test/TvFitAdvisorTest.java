package dev.hck.homecinema;
import java.util.*;
public final class TvFitAdvisorTest {
    static Map<String,Object> map(Object... args){Map<String,Object> m=new HashMap<>();for(int i=0;i<args.length;i+=2)m.put((String)args[i],args[i+1]);return m;}
    public static void main(String[] args){
        Map<String,Object> media=map("status","ok","averageMbps",12.0,"title","private");
        Map<String,Object> clip=map("status","decoded","manifestPrepared",true,"segmentPrepared",true,"frames",5,"height",2160,"ageMs",1234,"attemptId","secret");
        Map<String,Object> q=map("method","native_media_range","direction","phone_to_tv","samples",3,"measuredMbps",10.0,"ageMs",3210);
        Map<String,Object> active=map("status","playing","kind","personal","playerFresh",true,"streamQuality",q,"sessionId","private");
        Map<String,Object> fit=TvFitAdvisor.assess(media,clip,active,false);
        assert fit.get("compatibility").equals("unknown")&&fit.get("testedHeight").equals(2160)&&fit.get("networkStatus").equals("risk");
        assert fit.get("recommendedMbps").equals(7.0)&&!fit.containsKey("title")&&!fit.containsKey("sessionId")&&!fit.containsKey("attemptId");
        media.put("averageMbps",4.0);fit=TvFitAdvisor.assess(media,clip,active,false);assert fit.get("networkStatus").equals("within_estimate");
        fit=TvFitAdvisor.assess(media,clip,active,true);assert fit.get("networkStatus").equals("partial")&&fit.get("sourceLegUnknown").equals(true);
        fit=TvFitAdvisor.assess(null,clip,active,true);assert fit.get("networkStatus").equals("unknown")&&!fit.containsKey("averageMbps")&&fit.containsKey("measuredPhoneTvMbps");
        q.put("ageMs",60001);fit=TvFitAdvisor.assess(media,clip,active,false);assert !fit.containsKey("measuredPhoneTvMbps");q.put("ageMs",0);
        q.put("samples",2);fit=TvFitAdvisor.assess(media,clip,active,false);assert !fit.containsKey("measuredPhoneTvMbps");q.put("samples",3);
        q.put("method","player_payload");fit=TvFitAdvisor.assess(media,clip,active,false);assert !fit.containsKey("measuredPhoneTvMbps");q.put("method","native_media_range");
        active.put("playerFresh",false);fit=TvFitAdvisor.assess(media,clip,active,false);assert !fit.containsKey("measuredPhoneTvMbps");active.put("playerFresh",true);
        clip.put("ageMs",150001);fit=TvFitAdvisor.assess(media,clip,active,false);assert !fit.containsKey("testedHeight");clip.put("ageMs",0);
        clip.put("manifestPrepared",false);fit=TvFitAdvisor.assess(media,clip,active,false);assert !fit.containsKey("testedHeight");
        media.put("status","partial");fit=TvFitAdvisor.assess(media,null,null,false);assert !fit.containsKey("averageMbps");
        assert TvFitAdvisor.assess(null,null,null,true).get("compatibility").equals("unknown");
        System.out.println("TV fit advisory: unknown file, scoped fixture, native route, risk, partial, missing evidence, privacy PASS");
    }
}
