package dev.hck.homecinema;
import java.util.*;
import org.json.*;
public final class PanelHistoryTest{
    public static void main(String[] args)throws Exception{
        PanelHistory history=new PanelHistory();
        for(int i=0;i<30;i++)history.add(i*48000L,Map.of("appCpu",i,"appRssMb",300+i));
        JSONArray rows=history.snapshot(30*48000L);assert rows.length()==24;
        assert rows.getJSONObject(23).getDouble("cpu")==29;
        history.add(29*48000L,Map.of("appCpu",100));assert history.snapshot(30*48000L).length()==24;
        history.add(30*48000L,Map.of("appCpu",Double.NaN));
        rows=history.snapshot(30*48000L);assert rows.length()==24&&rows.getJSONObject(23).isNull("cpu")&&rows.getJSONObject(23).isNull("rssMb");
        assert history.snapshot(61*48000L).length()==0;
        history.clear();assert history.snapshot(30*48000L).length()==0;
        System.out.println("Panel resource history: bounded 24 samples, stale gaps, missing values, no duplicates");
    }
}
