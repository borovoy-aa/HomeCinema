package dev.hck.homecinema;

import org.json.*;
import java.io.*;
import java.net.*;
import java.util.*;
import dev.hck.diag.ReadBudget;

final class ParserSearch {
    private static final java.util.concurrent.Semaphore SEARCHES=new java.util.concurrent.Semaphore(2);

    static final class Sources {
        final int total, enabled;
        Sources(int t,int e){total=t;enabled=e;}
        String label(){
            if(total<0)return "Источники: не проверены";
            if(total==0)return "Нет индексаторов · добавьте источник";
            if(enabled==0)return "Нет включённых индексаторов";
            return "Индексаторы: "+enabled+" из "+total+" включено";
        }
    }
    static Sources sources(String base,String key)throws Exception{
        long deadline=ReadBudget.deadline(2500);
        HttpURLConnection c=open(base+"/api/v1/indexer",key,2500);
        try{
            if(c.getResponseCode()!=200)throw new IOException();
            JSONArray rows=new JSONArray(ReadBudget.text(c.getInputStream(),2*1024*1024,deadline));
            int total=0,enabled=0;
            for(int i=0;i<rows.length();i++){
                JSONObject r=rows.optJSONObject(i);
                if(r==null||!"torrent".equalsIgnoreCase(r.optString("protocol")))continue;
                total++;
                if(r.optBoolean("enable"))enabled++;
            }
            return new Sources(total,enabled);
        }finally{c.disconnect();}
    }
    static final class Result {
        final JSONArray rows;
        final String status;
        Result(JSONArray r,String s){rows=r;status=s;}
    }
    static final class Busy extends IOException {}
    static final class NoSources extends IOException {
        final Sources sources;
        NoSources(Sources sources){this.sources=sources;}
    }
    static Result search(String base,String key,String query,String type,List<String> cats)throws Exception{
        // Cover the indexer preflight with the same two slots as search. A burst
        // of TV requests must not fan out to unbounded Prowlarr indexer checks.
        if(!SEARCHES.tryAcquire())throw new Busy();
        try{
            Sources sources=sources(base,key);
            if(sources.enabled==0)throw new NoSources(sources);
            return perform(base,key,query,type,cats);
        }finally{SEARCHES.release();}
    }
    private static Result perform(String base,String key,String query,String type,List<String> cats)throws Exception{
        String url=base+"/api/v1/search?query="+URLEncoder.encode(query,"UTF-8");
        if("tvsearch".equals(type)||"search".equals(type))url+="&type="+type;
        for(String group:cats)for(String cat:group.split(","))if(cat.matches("[0-9]{1,6}"))url+="&categories="+cat;
        long requestDeadline=ReadBudget.deadline(18000);
        HttpURLConnection c=open(url,key,18000);
        JSONArray src;
        try{
            int code=c.getResponseCode();
            if(code!=200)throw new IOException("HTTP "+code);
            src=new JSONArray(ReadBudget.text(c.getInputStream(),4*1024*1024,requestDeadline));
        }finally{c.disconnect();}
        SearchResults distinct=new SearchResults();
        int torrents=0,unresolved=0,attempts=0;
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(4);
        for(int i=0;i<src.length();i++){
            JSONObject item=src.optJSONObject(i);
            if(item==null||!"torrent".equalsIgnoreCase(item.optString("protocol")))continue;
            torrents++;
            String target=item.optString("magnetUrl");
            if(!target.startsWith("magnet:?"))target=item.optString("downloadUrl");
            if(!target.startsWith("magnet:?")&&item.optString("infoHash").matches("(?i)[a-f0-9]{40}")&&!item.optBoolean("private"))
                target="magnet:?xt=urn:btih:"+item.optString("infoHash");
            if(!target.startsWith("magnet:?")&&attempts<4&&System.nanoTime()<deadline){
                attempts++;
                target=resolve(base,key,item.optString("downloadUrl"),deadline);
            }
            if(!target.startsWith("magnet:?")||target.toLowerCase(Locale.ROOT).contains("apikey=")){unresolved++;continue;}
            JSONObject result=new JSONObject().put("downloadUrl",target).put("protocol","torrent");
            for(String field:new String[]{"title","indexer","size","publishDate","seeders","leechers"})
                if(item.has(field))result.put(field,item.get(field));
            if(!key.isEmpty()&&result.toString().toLowerCase(Locale.ROOT).contains(key.toLowerCase(Locale.ROOT))){unresolved++;continue;}
            distinct.add(result);
        }
        JSONArray safe=distinct.rows();
        String status=torrents==0?"Источники не вернули результатов":
            "Найдено "+torrents+" · передано "+safe.length()+(distinct.duplicates()>0?" · дублей "+distinct.duplicates():"")+(unresolved>0?" · без доступной magnet-ссылки "+unresolved:"");
        return new Result(safe,status);
    }
    private static HttpURLConnection open(String url,String key,int timeout)throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection(Proxy.NO_PROXY);
        c.setConnectTimeout(Math.min(3000,timeout));c.setReadTimeout(timeout);
        c.setInstanceFollowRedirects(false);c.setRequestProperty("X-Api-Key",key);return c;
    }
    private static String resolve(String base,String key,String link,long deadline){
        HttpURLConnection c=null;
        try{
            URI u=new URI(link),origin=new URI(base);
            // Only the owned Prowlarr download endpoint, no arbitrary URL or redirects.
            if(!"http".equals(u.getScheme())||u.getUserInfo()!=null||u.getFragment()!=null||
                !Arrays.asList("localhost","127.0.0.1").contains(u.getHost())||
                u.getPort()!=origin.getPort()||!u.getPath().matches("/[0-9]+/download"))return "";
            int ms=(int)Math.min(1200,java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime()));
            if(ms<=0)return "";
            long requestDeadline=ReadBudget.deadline(ms);
            c=open(link,key,ms);
            int code=c.getResponseCode();
            if(code>=300&&code<400){
                String to=c.getHeaderField("Location");return to!=null&&to.startsWith("magnet:?")?to:"";
            }
            if(code!=200)return "";
            return TorrentMagnet.from(ReadBudget.read(c.getInputStream(),1024*1024,requestDeadline));
        }catch(Exception e){return "";}finally{if(c!=null)c.disconnect();}
    }
}
