package dev.hck.homecinema;

import org.json.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import dev.hck.diag.ReadBudget;

final class ParserSearch {
    private static final Semaphore SEARCHES=new Semaphore(2);
    // Prowlarr's interactive /search awaits every selected indexer. Split it
    // into a fixed number of independent groups so slow sources don't discard
    // completed responses. Never add, enable, retry or bypass an indexer.
    private static final int MAX_GROUPS=4, QUERY_MS=17000, MAX_SOURCES=128, MAX_REPLY_BYTES=4*1024*1024;
    private static final ThreadPoolExecutor WORKERS=new ThreadPoolExecutor(MAX_GROUPS*2,MAX_GROUPS*2,
        15,TimeUnit.SECONDS,new SynchronousQueue<>(),r->{Thread t=new Thread(r,"hc-search-source");t.setDaemon(true);return t;});
    static {WORKERS.allowCoreThreadTimeOut(true);}

    static final class Sources {
        final int total, enabled;
        final List<Integer> ids;
        Sources(int t,int e){this(t,e,Collections.emptyList());}
        Sources(int t,int e,List<Integer> ids){total=t;enabled=e;this.ids=Collections.unmodifiableList(new ArrayList<>(ids));}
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
            List<Integer> ids=new ArrayList<>();
            for(int i=0;i<rows.length();i++){
                JSONObject r=rows.optJSONObject(i);
                if(r==null||!"torrent".equalsIgnoreCase(r.optString("protocol")))continue;
                total++;
                if(r.optBoolean("enable")){
                    enabled++;
                    int id=r.optInt("id",-1);
                    if(id>0&&!ids.contains(id))ids.add(id);
                }
            }
            return new Sources(total,enabled,ids);
        }finally{c.disconnect();}
    }
    static final class Result {
        final JSONArray rows;
        final String status;
        final int groups,responded,timedOut;
        Result(JSONArray r,String s,int g,int ok,int timedOut){rows=r;status=s;groups=g;responded=ok;this.timedOut=timedOut;}
        boolean partial(){return responded<groups;}
    }
    static final class Busy extends IOException {}
    static final class NoSources extends IOException {
        final Sources sources;
        NoSources(Sources sources){this.sources=sources;}
    }
    static final class ApiTimeout extends SocketTimeoutException {}
    static final class ApiError extends IOException {}
    static final class SourcesTimeout extends SocketTimeoutException {
        final int groups,timedOut;
        SourcesTimeout(int groups,int timedOut){this.groups=groups;this.timedOut=timedOut;}
    }
    static final class SearchError extends IOException {
        final int groups;
        SearchError(int groups){this.groups=groups;}
    }
    static Result search(String base,String key,String query,String type,List<String> cats)throws Exception{
        return search(base,key,query,type,cats,QUERY_MS);
    }
    // A shorter budget is injected only by the synthetic loopback tests.
    static Result search(String base,String key,String query,String type,List<String> cats,int queryMs)throws Exception{
        if(!SEARCHES.tryAcquire())throw new Busy();
        try{
            Sources sources;
            try{sources=sources(base,key);}
            catch(SocketTimeoutException e){throw new ApiTimeout();}
            catch(Exception e){throw new ApiError();}
            if(sources.enabled==0)throw new NoSources(sources);
            if(sources.ids.size()!=sources.enabled||sources.enabled>MAX_SOURCES)throw new ApiError();
            return perform(base,key,query,type,cats,sources.ids,queryMs);
        }finally{SEARCHES.release();}
    }
    static List<List<Integer>> groups(List<Integer> ids){
        List<List<Integer>> groups=new ArrayList<>();
        int n=Math.min(MAX_GROUPS,ids.size());
        for(int i=0;i<n;i++)groups.add(new ArrayList<>());
        for(int i=0;i<ids.size();i++)groups.get(i%n).add(ids.get(i));
        return groups;
    }
    private static final class Batch {
        final int index;
        final JSONArray rows;
        Batch(int index,JSONArray rows){this.index=index;this.rows=rows;}
    }
    private static JSONArray request(String url,String key,long deadline,int size)throws Exception{
        int remaining=(int)TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());
        if(remaining<=0)throw new SocketTimeoutException();
        HttpURLConnection c=open(url,key,remaining);
        try{
            if(c.getResponseCode()!=200)throw new IOException("Search API rejected request");
            return new JSONArray(ReadBudget.text(c.getInputStream(),size,deadline));
        }finally{c.disconnect();}
    }
    private static Result perform(String base,String key,String query,String type,List<String> cats,List<Integer> ids,int queryMs)throws Exception{
        String url=base+"/api/v1/search?query="+URLEncoder.encode(query,"UTF-8");
        if("tvsearch".equals(type)||"search".equals(type))url+="&type="+type;
        for(String group:cats)for(String cat:group.split(","))if(cat.matches("[0-9]{1,6}"))url+="&categories="+cat;
        List<List<Integer>> groups=groups(ids);
        int n=groups.size(),completed=0,responded=0,timedOut=0;
        long requestDeadline=ReadBudget.deadline(queryMs);
        int size=MAX_REPLY_BYTES/n;
        CompletionService<Batch> results=new ExecutorCompletionService<>(WORKERS);
        List<Future<Batch>> futures=new ArrayList<>();
        JSONArray[] batches=new JSONArray[n];
        try{
            for(int i=0;i<n;i++){
                StringBuilder address=new StringBuilder(url);
                for(int id:groups.get(i))address.append("&indexerIds=").append(id);
                final int index=i;final String endpoint=address.toString();
                try{futures.add(results.submit(()->new Batch(index,request(endpoint,key,requestDeadline,size))));}
                catch(RejectedExecutionException e){/* no queue: report a partial response, or Busy if none started */}
            }
            if(futures.isEmpty())throw new Busy();
            while(completed<futures.size()){
                long remaining=requestDeadline-System.nanoTime();
                Future<Batch> future=remaining<=0?results.poll():results.poll(remaining,TimeUnit.NANOSECONDS);
                if(future==null)break;
                completed++;
                try{Batch batch=future.get();batches[batch.index]=batch.rows;responded++;}
                catch(ExecutionException e){if(e.getCause() instanceof SocketTimeoutException)timedOut++;}
            }
            // The common deadline is authoritative even if an HTTP peer never
            // finishes headers. Lingering socket reads hold a bounded worker;
            // cancellation does not start new work or automatically retry.
            timedOut+=futures.size()-completed;
        }finally{
            for(Future<Batch> future:futures)if(!future.isDone())future.cancel(true);
        }
        if(responded==0){
            if(timedOut>0)throw new SourcesTimeout(n,timedOut);
            throw new SearchError(n);
        }
        JSONArray src=new JSONArray();
        for(JSONArray batch:batches)if(batch!=null)for(int i=0;i<batch.length();i++)src.put(batch.get(i));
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
        String status=torrents==0?"Ответ API: результатов нет":
            "Найдено "+torrents+" · передано "+safe.length()+(distinct.duplicates()>0?" · дублей "+distinct.duplicates():"")+(unresolved>0?" · без доступной magnet-ссылки "+unresolved:"");
        if(n>1)status+=" · ответ API от "+responded+" из "+n+" групп";
        if(responded<n)status+=" · тайм-ауты "+timedOut+" · ошибки/занято "+(n-responded-timedOut);
        return new Result(safe,status,n,responded,timedOut);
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
