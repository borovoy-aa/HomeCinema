package dev.hck.homecinema;

import java.util.*;

/** Session-only, bounded, summary-only cache. App inventory is never published to web readers. */
final class TvToolboxCache {
    private static final String[] SUMMARY={"brand","model","android","sdk","ramTotalKb","ramAvailableKb","diskTotalKb","diskAvailableKb","userCount","systemCount","truncated","backend"};
    private static final long TTL=600_000;
    private static final class Entry{
        final String key;final long at;final Map<String,Object> summary;
        Entry(String key,long at,Map<String,Object> summary){this.key=key;this.at=at;this.summary=summary;}
    }
    private final LinkedHashMap<String,Entry> rows=new LinkedHashMap<>();
    synchronized void put(String id,String key,Map<String,Object> data,long now){
        Map<String,Object> summary=new LinkedHashMap<>();
        for(String field:SUMMARY){Object value=data.get(field);if(value instanceof Number||value instanceof Boolean||value instanceof String)summary.put(field,value);}
        rows.remove(id);if(rows.size()>=16)rows.remove(rows.keySet().iterator().next());
        rows.put(id,new Entry(key,now,summary));
    }
    synchronized Map<String,Object> get(String id,String key,long now){
        Entry entry=rows.get(id);
        if(entry==null||!entry.key.equals(key)||now<entry.at||now-entry.at>=TTL)return Collections.emptyMap();
        Map<String,Object> result=new LinkedHashMap<>(entry.summary);result.put("ageSec",(now-entry.at)/1000);return result;
    }
    synchronized void remove(String id){rows.remove(id);}
}
