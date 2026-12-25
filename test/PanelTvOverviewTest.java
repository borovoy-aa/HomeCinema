package dev.hck.homecinema;
import java.util.*;
import org.json.*;
public final class PanelTvOverviewTest {
    public static void main(String[] args)throws Exception{
        Presence p=new Presence();
        String id="fixture-id",key="fixture-secret",peer="192.168.1.22";
        p.record(id,key,peer,"15");p.profile(id,key,peer);p.ack(id,key,8,"ok");
        long now=Presence.now();
        Presence.TvEvidence current=p.panelEvidence(id,key,8,true,now);
        Map<String,Object> tool=new LinkedHashMap<>();
        tool.put("brand","TCL");tool.put("ageSec",12);tool.put("ramAvailableKb",1024000);
        tool.put("host",peer);tool.put("key",key);tool.put("apps",List.of("secret.app"));
        JSONObject live=new PanelStatus.Tv("TCL",true,true,42.5,tool,current).json();
        assert live.getBoolean("selected")&&live.getBoolean("recent");
        assert live.getString("connection").equals("recent")&&live.getString("profileState").equals("confirmed");
        assert live.getInt("clientCode")==15&&live.getInt("lastAckRevision")==8&&live.getInt("expectedRevision")==8;
        assert !live.toString().contains(key)&&!live.toString().contains(peer)&&!live.toString().contains("secret.app");
        assert live.getJSONObject("toolbox").getString("brand").equals("TCL");
        JSONObject stale=new PanelStatus.Tv("TV",true,false,-1,Map.of(),p.panelEvidence(id,key,8,true,now+Presence.TTL_MS+1)).json();
        assert stale.getString("connection").equals("stale")&&!stale.getBoolean("recent");
        assert stale.getString("profileState").equals("stale")&&stale.getInt("lastAckRevision")==8;
        JSONObject wrongRev=new PanelStatus.Tv("TV",true,false,-1,Map.of(),p.panelEvidence(id,key,9,true,now)).json();
        assert wrongRev.getString("profileState").equals("stale")&&wrongRev.getInt("expectedRevision")==9;
        JSONObject changedKey=new PanelStatus.Tv("TV",true,false,-1,Map.of(),p.panelEvidence(id,"changed",8,true,now)).json();
        assert changedKey.isNull("lastAckRevision")&&changedKey.isNull("clientCode")&&changedKey.getString("connection").equals("unknown");
        JSONObject noLink=new PanelStatus.Tv("TV",false,false,4,tool,current).json();
        assert noLink.getString("connection").equals("unlinked")&&noLink.isNull("clientCode")&&noLink.isNull("lanMbps")&&noLink.getJSONObject("toolbox").isEmpty();
        JSONObject unavailable=new PanelStatus.Tv("TV",true,false,-1,Map.of(),new Presence.TvEvidence(false,-1,-1,8,-1,null,-1)).json();
        assert unavailable.getString("connection").equals("unavailable")&&unavailable.getString("profileState").equals("unknown");
        p.record(id,key,peer,"bad-version");p.ack(id,key,8,"error");
        JSONObject older=new PanelStatus.Tv("TV",true,false,-1,Map.of(),p.panelEvidence(id,key,8,true,Presence.now())).json();
        assert older.isNull("clientCode")&&older.getString("profileState").equals("error");
        p.ack(id,key,8,"pending");
        assert p.panelEvidence(id,key,8,true,Presence.now()).profileState().equals("pending");
        System.out.println("TV panel: current vs stale profile/key, unlinked/unavailable, optional client code, narrow redacted schema");
    }
}
