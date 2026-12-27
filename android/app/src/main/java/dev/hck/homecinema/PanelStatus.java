package dev.hck.homecinema;

import org.json.JSONObject;
import org.json.JSONArray;
import java.util.*;

/** Only explicitly enumerated operational data reaches a browser. */
final class PanelStatus {
    final boolean gateway,torrent,parser,online,onlineBusy,onlineWanted,parserWanted;
    final int freshTvs,linkedTvs;
    final long sampleAgeSec;
    final long freeMb,ramFreeMb,ramTotalMb,rssMb,batteryPercent;
    final double cpu,batteryTemp;
    /** Remote and read-only panel agree: one TV is implicit, multiple require a saved explicit choice. */
    static String selectedId(Collection<String> ids,String preferred){
        if(preferred!=null&&ids.contains(preferred))return preferred;
        return ids.size()==1?ids.iterator().next():"";
    }
    static final class Tv {
        final String name;final boolean linked,selected;final double lanMbps;
        private final Map<String,Object> toolbox;private final Presence.TvEvidence evidence;
        Tv(String name,boolean linked,boolean recent,double lanMbps){
            this(name,linked,false,lanMbps,Collections.emptyMap(),new Presence.TvEvidence(recent,recent?0:-1,-1,-1,-1,null,-1));
        }
        Tv(String name,boolean linked,boolean selected,double lanMbps,Map<String,Object> toolbox,Presence.TvEvidence evidence){
            this.name=name;this.linked=linked;this.selected=selected;this.lanMbps=lanMbps;this.toolbox=new LinkedHashMap<>(toolbox);this.evidence=evidence;
        }
        JSONObject json()throws Exception{
            JSONObject safeToolbox=new JSONObject();
            for(String key:new String[]{"brand","model","android","backend"}){
                Object v=toolbox.get(key);if(v instanceof String){String clean=clean((String)v);if(!clean.isEmpty())safeToolbox.put(key,clean);}
            }
            for(String key:new String[]{"sdk","ramTotalKb","ramAvailableKb","diskTotalKb","diskAvailableKb","userCount","systemCount","ageSec"}){
                Object v=toolbox.get(key);if(v instanceof Number&&((Number)v).longValue()>=0)safeToolbox.put(key,((Number)v).longValue());
            }
            if(toolbox.get("truncated") instanceof Boolean)safeToolbox.put("truncated",toolbox.get("truncated"));
            boolean recent=linked&&evidence.recent();
            return new JSONObject().put("name",clean(name)).put("selected",selected).put("linked",linked).put("recent",recent)
                .put("connection",!linked?"unlinked":!evidence.gateway?"unavailable":recent?"recent":evidence.ageMs>=0?"stale":"unknown")
                .put("seenAgeSec",linked?age(evidence.ageMs):JSONObject.NULL)
                .put("clientCode",linked?metric(evidence.clientCode):JSONObject.NULL)
                .put("expectedRevision",metric(evidence.expected))
                .put("lastAckRevision",linked?metric(evidence.ackRevision):JSONObject.NULL)
                .put("lastAckAgeSec",linked?age(evidence.ackAgeMs):JSONObject.NULL)
                .put("profileState",linked?evidence.profileState():"unknown")
                .put("lanMbps",linked?metricDouble(lanMbps):JSONObject.NULL).put("toolbox",linked?safeToolbox:new JSONObject());
        }
        private static Object age(long ms){return ms<0?JSONObject.NULL:ms/1000;}
        private static String clean(String text){
            if(text==null)return "";
            String s=text.replaceAll("[\\p{Cc}\\p{Cf}]"," ").trim();
            return s.length()>80?s.substring(0,80):s;
        }
    }
    private final List<Tv> tvs;
    private final JSONArray history;
    private final Map<String,Object> health;
    final String torrentDetail,parserDetail,onlineDetail;
    final boolean autoBoot,nativeMetrics,nativeTorrent,torrentWanted;
    PanelStatus(boolean gateway,boolean torrent,boolean parser,boolean online,boolean onlineBusy,boolean onlineWanted,boolean parserWanted,
                int freshTvs,int linkedTvs,long sampleAgeSec,long freeMb,long ramFreeMb,long ramTotalMb,long rssMb,long batteryPercent,double cpu,double batteryTemp,List<Tv> tvs,JSONArray history,
                String torrentDetail,String parserDetail,String onlineDetail,boolean autoBoot,boolean nativeMetrics,boolean nativeTorrent,Map<String,Object> health){
        this(gateway,torrent,parser,online,onlineBusy,onlineWanted,parserWanted,freshTvs,linkedTvs,sampleAgeSec,freeMb,ramFreeMb,ramTotalMb,rssMb,batteryPercent,cpu,batteryTemp,tvs,history,
            torrentDetail,parserDetail,onlineDetail,autoBoot,nativeMetrics,nativeTorrent,health,true);
    }
    PanelStatus(boolean gateway,boolean torrent,boolean parser,boolean online,boolean onlineBusy,boolean onlineWanted,boolean parserWanted,
                int freshTvs,int linkedTvs,long sampleAgeSec,long freeMb,long ramFreeMb,long ramTotalMb,long rssMb,long batteryPercent,double cpu,double batteryTemp,List<Tv> tvs,JSONArray history,
                String torrentDetail,String parserDetail,String onlineDetail,boolean autoBoot,boolean nativeMetrics,boolean nativeTorrent,Map<String,Object> health,boolean torrentWanted){
        this.torrentWanted=torrentWanted;
        this.gateway=gateway;this.torrent=torrent;this.parser=parser;this.online=online;this.onlineBusy=onlineBusy;this.onlineWanted=onlineWanted;this.parserWanted=parserWanted;
        this.freshTvs=freshTvs;this.linkedTvs=linkedTvs;this.sampleAgeSec=sampleAgeSec;this.freeMb=freeMb;this.ramFreeMb=ramFreeMb;this.ramTotalMb=ramTotalMb;this.rssMb=rssMb;
        this.batteryPercent=batteryPercent;this.cpu=cpu;this.batteryTemp=batteryTemp;this.tvs=new ArrayList<>(tvs);this.history=history;
        this.torrentDetail=torrentDetail;this.parserDetail=parserDetail;this.onlineDetail=onlineDetail;
        this.autoBoot=autoBoot;this.nativeMetrics=nativeMetrics;this.nativeTorrent=nativeTorrent;this.health=new LinkedHashMap<>(health);
    }
    JSONObject json()throws Exception{
        JSONArray list=new JSONArray();for(Tv tv:tvs)list.put(tv.json());
        return new JSONObject().put("tvs",list).put("health",new JSONObject(health)).put("history",history).put("torrentDetail",torrentDetail).put("parserDetail",parserDetail).put("onlineDetail",onlineDetail)
            .put("autoBoot",autoBoot).put("nativeMetrics",nativeMetrics).put("nativeTorrent",nativeTorrent).put("torrentWanted",torrentWanted).put("gateway",gateway).put("torrent",torrent).put("parser",parser)
            .put("online",online).put("onlineBusy",onlineBusy).put("onlineWanted",onlineWanted).put("parserWanted",parserWanted)
            .put("sampleAgeSec",metric(sampleAgeSec)).put("freshTvs",freshTvs).put("linkedTvs",linkedTvs).put("freeMb",metric(freeMb))
            .put("ramFreeMb",metric(ramFreeMb)).put("ramTotalMb",metric(ramTotalMb)).put("rssMb",metric(rssMb))
            .put("batteryPercent",metric(batteryPercent)).put("cpu",metricDouble(cpu)).put("batteryTemp",metricDouble(batteryTemp));
    }
    private static Object metric(long n){return n>=0?n:JSONObject.NULL;}
    private static Object metricDouble(double n){return Double.isFinite(n)&&n>=0?n:JSONObject.NULL;}
}
