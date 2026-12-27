package dev.hck.homecinema;

import java.util.*;

/** Separate actual useful transport legs from link speed and synthetic tests.
 * Recommendation is advisory, never selects another rendition or starts IO. */
final class QualityAdvisor {
    static final int REQUIRED_WINDOWS=3,MAX_SAMPLES=12;
    static final long FRESH_MS=60000,MIN_INTERVAL_MS=1000,MAX_INTERVAL_MS=10000;
    enum Leg { SOURCE_TO_PHONE, PHONE_TO_TV, SOURCE_TO_TV }
    enum Route { LOCAL_FILE, RELAY, DIRECT_TV }
    enum Method { NATIVE_MEDIA_RANGE, SOURCE_PAYLOAD, PLAYER_PAYLOAD }
    static final class Sample {
        final String session;final Leg leg;final Method method;
        final long first,last,bytes,transfer;
        Sample(String session,Leg leg,Method method,long first,long last,long bytes){
            this(session,leg,method,first,last,bytes,last-first);
        }
        Sample(String session,Leg leg,Method method,long first,long last,long bytes,long transfer){
            this.session=session;this.leg=leg;this.method=method;this.first=first;this.last=last;this.bytes=bytes;this.transfer=transfer;
        }
        boolean valid(String expected,long now){
            return expected!=null&&expected.equals(session)&&leg!=null&&method!=null&&first>=0&&last>=first&&
                last<=now&&now-last<=FRESH_MS&&last-first>=MIN_INTERVAL_MS&&last-first<=MAX_INTERVAL_MS&&transfer>=MIN_INTERVAL_MS&&transfer<=last-first&&
                bytes>0&&bytes<=1024L*1024*1024;
        }
        double mbps(){return bytes*8d/(transfer*1000d);}
    }
    static final class Estimate {
        final String status;final double bitrate,limit;
        final Map<Leg,Double> rates;final Set<Leg> missing;
        Estimate(String status,double bitrate,double limit,Map<Leg,Double> rates,Set<Leg> missing){
            this.status=status;this.bitrate=bitrate;this.limit=limit;
            this.rates=Collections.unmodifiableMap(rates);this.missing=Collections.unmodifiableSet(missing);
        }
    }
    static double bitrate(long bytes,long durationMs){
        if(bytes<=0||durationMs<=0||durationMs>86400000)return -1;
        double result=bytes*8d/(durationMs*1000d);
        return Double.isFinite(result)&&result>0?result:-1;
    }
    private static Set<Leg> legs(Route route){
        if(route==Route.LOCAL_FILE)return EnumSet.of(Leg.PHONE_TO_TV);
        if(route==Route.RELAY)return EnumSet.of(Leg.SOURCE_TO_PHONE,Leg.PHONE_TO_TV);
        if(route==Route.DIRECT_TV)return EnumSet.of(Leg.SOURCE_TO_TV);
        return EnumSet.noneOf(Leg.class);
    }
    private static Method expectedMethod(Leg leg){
        if(leg==Leg.PHONE_TO_TV)return Method.NATIVE_MEDIA_RANGE;
        if(leg==Leg.SOURCE_TO_PHONE)return Method.SOURCE_PAYLOAD;
        return Method.PLAYER_PAYLOAD;
    }
    /** Use latest three non-overlapping, comparable full intervals in one
     * session/leg/method. Unknown critical legs remain unknown. */
    static Estimate estimate(Route route,String session,double bitrate,List<Sample> raw,long now){
        Set<Leg> required=legs(route),missing=EnumSet.noneOf(Leg.class);
        Map<Leg,Double> speeds=new EnumMap<>(Leg.class);
        for(Leg leg:required){
            List<Sample> eligible=new ArrayList<>();
            if(raw!=null&&raw.size()<=MAX_SAMPLES){
                for(Sample sample:raw)if(sample!=null&&sample.leg==leg&&sample.method==expectedMethod(leg)&&sample.valid(session,now))eligible.add(sample);
            }
            eligible.sort(Comparator.comparingLong((Sample s)->s.last).reversed());
            double slowest=Double.POSITIVE_INFINITY;long boundary=Long.MAX_VALUE;int count=0;
            for(Sample sample:eligible){
                if(sample.last>boundary)continue;
                double speed=sample.mbps();if(!Double.isFinite(speed)||speed<=0)continue;
                slowest=Math.min(slowest,speed);boundary=sample.first;
                if(++count==REQUIRED_WINDOWS)break;
            }
            if(count==REQUIRED_WINDOWS)speeds.put(leg,slowest);else missing.add(leg);
        }
        double limit=-1;
        if(!speeds.isEmpty())limit=.7*Collections.min(speeds.values());
        String status;
        if(required.isEmpty()||speeds.isEmpty()||!Double.isFinite(bitrate)||bitrate<=0)status="unknown";
        else if(bitrate>limit)status=missing.isEmpty()?"risk":"partial_risk";
        else if(!missing.isEmpty())status="partial";
        else status="within_estimate";
        return new Estimate(status,bitrate,limit,speeds,missing);
    }
    /** TV monotonic ages, never compare device wall clocks. Only the defined
     * full media-range transport may report this leg. A malformed batch is
     * discarded, not interpreted as zero bandwidth. */
    static List<Sample> parseNativeRanges(String session,String value,long now){return parsePayload(session,value,now,false);}
    static List<Sample> parsePlayerPayload(String session,String value,long now){return parsePayload(session,value,now,true);}
    private static List<Sample> parsePayload(String session,String value,long now,boolean directTv){
        if(session==null||!session.matches("[0-9a-f]{32}")||value==null||value.isEmpty()||value.length()>256||now<0)return Collections.emptyList();
        String[] windows=value.split(",",-1);if(windows.length>REQUIRED_WINDOWS)return Collections.emptyList();
        List<Sample> parsed=new ArrayList<>();long previousEnd=-1;
        for(String row:windows){
            if(!row.matches("[1-9][0-9]{0,9}:[1-9][0-9]{0,4}:[0-9]{1,5}:[0-9]{1,5}"))return Collections.emptyList();
            try{
                String[] f=row.split(":");
                long bytes=Long.parseLong(f[0]),active=Long.parseLong(f[1]),firstAge=Long.parseLong(f[2]),lastAge=Long.parseLong(f[3]);
                if(!directTv&&bytes%524288!=0||firstAge>now||lastAge>firstAge||firstAge>FRESH_MS+MAX_INTERVAL_MS||lastAge>FRESH_MS)return Collections.emptyList();
                Sample sample=new Sample(session,directTv?Leg.SOURCE_TO_TV:Leg.PHONE_TO_TV,directTv?Method.PLAYER_PAYLOAD:Method.NATIVE_MEDIA_RANGE,now-firstAge,now-lastAge,bytes,active);
                if(!sample.valid(session,now)||sample.first<previousEnd)return Collections.emptyList();
                parsed.add(sample);previousEnd=sample.last;
            }catch(NumberFormatException malformed){return Collections.emptyList();}
        }
        return Collections.unmodifiableList(parsed);
    }
    /** Declared HLS rendition metadata only, never an inferred payload rate.
     * The epoch changes whenever the playing level or seek generation changes. */
    static final class Rendition {
        final long epoch,averageBps,peakBps,bufferedMs;final List<Sample> samples;
        Rendition(long epoch,long averageBps,long peakBps,long bufferedMs,List<Sample> samples){
            this.epoch=epoch;this.averageBps=averageBps;this.peakBps=peakBps;this.bufferedMs=bufferedMs;this.samples=samples;
        }
    }
    static Rendition parseRendition(String session,String header,long now){
        if(header==null||header.length()>256)return null;
        String[] parts=header.split(";",-1);
        if(parts.length!=2||!parts[0].matches("(?:v1:[1-9][0-9]{0,8}:[0-9]{1,9}:[0-9]{1,9}|v2:[1-9][0-9]{0,8}:[0-9]{1,9}:[0-9]{1,9}:(?:-1|[0-9]{1,8}))"))return null;
        String[] f=parts[0].split(":");
        long epoch=Long.parseLong(f[1]),average=Long.parseLong(f[2]),peak=Long.parseLong(f[3]);
        long buffered=f.length==5?Long.parseLong(f[4]):-1;
        if(buffered>86400000)return null;
        if(average>500000000||peak>500000000||peak>0&&average>peak)return null;
        List<Sample> samples=parsePlayerPayload(session,parts[1],now);
        if(!parts[1].isEmpty()&&samples.isEmpty())return null;
        return new Rendition(epoch,average,peak,buffered,samples);
    }
    static final class BufferPlan {
        final long targetBytes,additionalBytes;final boolean limited;
        BufferPlan(long target,long additional,boolean limited){targetBytes=target;additionalBytes=additional;this.limited=limited;}
    }
    /** Existing cache only: never imply a second complete file or allocate
     * memory. Storage/memory budgets are explicit measured caller limits. */
    static BufferPlan buffer(double mbps,int seconds,long existing,long freeDisk,long freeRam,long diskCap,long ramCap,boolean diskBacked){
        if(!Double.isFinite(mbps)||mbps<=0||seconds<=0||seconds>120||existing<0||freeDisk<0||freeRam<0||diskCap<0||ramCap<0)return new BufferPlan(0,0,true);
        double raw=mbps*1000000d*seconds/8d;
        if(!Double.isFinite(raw)||raw>Long.MAX_VALUE)return new BufferPlan(0,0,true);
        long target=(long)Math.ceil(raw);
        long need=Math.max(0,target-existing);
        // Caller sets reserves before passing available budgets. Disk-backed
        // mode still uses bounded working RAM, not one in-memory whole cache.
        long budget=diskBacked?Math.min(freeDisk,diskCap):Math.min(freeRam,ramCap);
        if(diskBacked&&Math.min(freeRam,ramCap)<32768)budget=0;
        long additional=Math.min(need,budget);
        return new BufferPlan(target,additional,additional<need);
    }
}
