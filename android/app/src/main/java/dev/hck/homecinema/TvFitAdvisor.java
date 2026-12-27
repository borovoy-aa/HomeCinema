package dev.hck.homecinema;

import java.util.LinkedHashMap;
import java.util.Map;

/** A bounded snapshot for the explicit file-choice UI; not a decoder prediction.
 * Only the declared silent diagnostic clip and real native-media transport
 * intervals are evidence. No inference from product model, extension, size,
 * requested resolution, synthetic LAN speed or external source. */
final class TvFitAdvisor {
    private static double number(Object value,double max){
        if(!(value instanceof Number))return -1;
        double v=((Number)value).doubleValue();return Double.isFinite(v)&&v>0&&v<=max?v:-1;
    }
    private static long age(Object value,long max){
        if(!(value instanceof Number))return -1;
        Number n=(Number)value;long v=n.longValue();return v>=0&&v<=max&&n.doubleValue()==v?v:-1;
    }
    static Map<String,Object> assess(Map<String,Object> media,Map<String,Object> clip,Map<String,Object> active,boolean relay){
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("compatibility","unknown"); // a different clip/player never proves this file
        out.put("networkStatus","unknown");out.put("sourceLegUnknown",relay);
        double average=media!=null&&"ok".equals(media.get("status"))?number(media.get("averageMbps"),100000):-1;
        if(average>0)out.put("averageMbps",average);
        // HLS fixture is H.264, 10 fps, yuv420p, no audio, six seconds.
        // Do not turn its width/height into an assertion about native playback.
        if(clip!=null&&("presented".equals(clip.get("status"))||"decoded".equals(clip.get("status")))&&
            Boolean.TRUE.equals(clip.get("manifestPrepared"))&&Boolean.TRUE.equals(clip.get("segmentPrepared"))&&
            number(clip.get("frames"),10000)>=2&&age(clip.get("ageMs"),150000)>=0){
            double height=number(clip.get("height"),2160);
            if(height==360||height==1080||height==2160){
                out.put("testedHeight",(int)height);out.put("testAgeMs",clip.get("ageMs"));
                out.put("testKind","h264_hls_silent_10fps");
            }
        }
        // Current native stream on this authenticated TV and scope only. The
        // caller must not provide a past session, different TV or stale key.
        if(active!=null&&"playing".equals(active.get("status"))&&Boolean.TRUE.equals(active.get("playerFresh"))&&
            ("personal".equals(active.get("kind"))||"torrent".equals(active.get("kind")))&&
            active.get("streamQuality") instanceof Map){
            Map<?,?> q=(Map<?,?>)active.get("streamQuality");
            double measured=number(q.get("measuredMbps"),100000);
            long measuredAge=age(q.get("ageMs"),60000);
            if("native_media_range".equals(q.get("method"))&&"phone_to_tv".equals(q.get("direction"))&&
                number(q.get("samples"),12)>=3&&measured>0&&measuredAge>=0){
                double limit=.7*measured;
                out.put("measuredPhoneTvMbps",measured);out.put("measurementAgeMs",measuredAge);out.put("recommendedMbps",limit);
                if(average>0)out.put("networkStatus",average>limit?"risk":relay?"partial":"within_estimate");
            }
        }
        return out;
    }
}
