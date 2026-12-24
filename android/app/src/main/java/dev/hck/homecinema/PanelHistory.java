package dev.hck.homecinema;

import java.util.*;
import org.json.*;

/** Bounded in-memory history built only from existing 48-second service samples. */
final class PanelHistory {
    private static final int LIMIT=24;
    private static final class Point {
        final long at;final double cpu,rss;
        Point(long at,double cpu,double rss){this.at=at;this.cpu=cpu;this.rss=rss;}
    }
    private final ArrayDeque<Point> points=new ArrayDeque<>();
    synchronized void add(long elapsedMs,Map<String,Object> sample){
        if(!points.isEmpty()&&elapsedMs<=points.getLast().at)return;
        if(points.size()==LIMIT)points.removeFirst();
        points.addLast(new Point(elapsedMs,number(sample.get("appCpu")),number(sample.get("appRssMb"))));
    }
    synchronized JSONArray snapshot(long now)throws JSONException{
        JSONArray list=new JSONArray();
        for(Point p:points){
            long age=now-p.at;if(age<0||age>20*60*1000L)continue;
            list.put(new JSONObject().put("ageSec",age/1000).put("cpu",metric(p.cpu)).put("rssMb",metric(p.rss)));
        }
        return list;
    }
    synchronized void clear(){points.clear();}
    private static double number(Object raw){return raw instanceof Number?((Number)raw).doubleValue():-1;}
    private static Object metric(double n){return Double.isFinite(n)&&n>=0?n:JSONObject.NULL;}
}
