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
    static final class Tv {
        final String name;final boolean linked,recent;final double lanMbps;private final Map<String,Object> toolbox;
        Tv(String name,boolean linked,boolean recent,double lanMbps){this(name,linked,recent,lanMbps,Collections.emptyMap());}
        Tv(String name,boolean linked,boolean recent,double lanMbps,Map<String,Object> toolbox){this.name=name;this.linked=linked;this.recent=recent;this.lanMbps=lanMbps;this.toolbox=new LinkedHashMap<>(toolbox);}
        JSONObject json()throws Exception{return new JSONObject().put("name",name).put("linked",linked).put("recent",recent).put("lanMbps",metricDouble(lanMbps)).put("toolbox",new JSONObject(toolbox));}
    }
    private final List<Tv> tvs;
    private final JSONArray history;
    private final Map<String,Object> health;
    final String torrentDetail,parserDetail,onlineDetail;
    final boolean autoBoot,nativeMetrics,nativeTorrent;
    PanelStatus(boolean gateway,boolean torrent,boolean parser,boolean online,boolean onlineBusy,boolean onlineWanted,boolean parserWanted,
                int freshTvs,int linkedTvs,long sampleAgeSec,long freeMb,long ramFreeMb,long ramTotalMb,long rssMb,long batteryPercent,double cpu,double batteryTemp,List<Tv> tvs,JSONArray history,
                String torrentDetail,String parserDetail,String onlineDetail,boolean autoBoot,boolean nativeMetrics,boolean nativeTorrent,Map<String,Object> health){
        this.gateway=gateway;this.torrent=torrent;this.parser=parser;this.online=online;this.onlineBusy=onlineBusy;this.onlineWanted=onlineWanted;this.parserWanted=parserWanted;
        this.freshTvs=freshTvs;this.linkedTvs=linkedTvs;this.sampleAgeSec=sampleAgeSec;this.freeMb=freeMb;this.ramFreeMb=ramFreeMb;this.ramTotalMb=ramTotalMb;this.rssMb=rssMb;
        this.batteryPercent=batteryPercent;this.cpu=cpu;this.batteryTemp=batteryTemp;this.tvs=new ArrayList<>(tvs);this.history=history;
        this.torrentDetail=torrentDetail;this.parserDetail=parserDetail;this.onlineDetail=onlineDetail;
        this.autoBoot=autoBoot;this.nativeMetrics=nativeMetrics;this.nativeTorrent=nativeTorrent;this.health=new LinkedHashMap<>(health);
    }
    JSONObject json()throws Exception{
        JSONArray list=new JSONArray();for(Tv tv:tvs)list.put(tv.json());
        return new JSONObject().put("tvs",list).put("health",new JSONObject(health)).put("history",history).put("torrentDetail",torrentDetail).put("parserDetail",parserDetail).put("onlineDetail",onlineDetail)
            .put("autoBoot",autoBoot).put("nativeMetrics",nativeMetrics).put("nativeTorrent",nativeTorrent).put("gateway",gateway).put("torrent",torrent).put("parser",parser)
            .put("online",online).put("onlineBusy",onlineBusy).put("onlineWanted",onlineWanted).put("parserWanted",parserWanted)
            .put("sampleAgeSec",metric(sampleAgeSec)).put("freshTvs",freshTvs).put("linkedTvs",linkedTvs).put("freeMb",metric(freeMb))
            .put("ramFreeMb",metric(ramFreeMb)).put("ramTotalMb",metric(ramTotalMb)).put("rssMb",metric(rssMb))
            .put("batteryPercent",metric(batteryPercent)).put("cpu",metricDouble(cpu)).put("batteryTemp",metricDouble(batteryTemp));
    }
    private static Object metric(long n){return n>=0?n:JSONObject.NULL;}
    private static Object metricDouble(double n){return Double.isFinite(n)&&n>=0?n:JSONObject.NULL;}
}
