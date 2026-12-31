package dev.hck.homecinema;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.function.LongSupplier;

/** Owner-phone search capabilities. Search query, source URL and magnet are
 * never serialized to UI or TV. One current query generation, max 64 rows. */
final class TorrentCandidates {
    static final long TTL_MS=120_000;
    static final int MAX_ROWS=64;
    private static final SecureRandom RNG=new SecureRandom();
    private final LongSupplier clock;
    private Lease current;
    private final Map<String,Candidate> rows=new LinkedHashMap<>();
    private long last=-1;
    TorrentCandidates(LongSupplier clock){this.clock=clock;}
    static final class Lease{
        final PlaybackCommandStore.Scope scope;
        final String id,client;
        final long created;boolean committed;String context="";
        Lease(PlaybackCommandStore.Scope scope,long created,String client){this.scope=scope;this.created=created;this.client=client;id=token();}
    }
    static List<Raw> fromSearchRows(org.json.JSONArray rows){
        List<Raw> input=new ArrayList<>();
        for(int i=0;i<Math.min(rows.length(),512);i++){
            org.json.JSONObject row=rows.optJSONObject(i);
            input.add(row==null?null:new Raw(row.optString("downloadUrl"),row.opt("title") instanceof String?row.optString("title"):null,
                row.optString("indexer"),row.optLong("size",-1),row.optLong("seeders",-1)));
        }
        return input;
    }
    static final class Raw{
        final String magnet,title,source;final long size,seeders;
        Raw(String magnet,String title,String source,long size,long seeders){this.magnet=magnet;this.title=title;this.source=source;this.size=size;this.seeders=seeders;}
    }
    static final class Candidate{
        final String id,hash,magnet,title,source;final long size,seeders;
        Candidate(String retainedId,PhoneCandidateFormat.Magnet m,String title,String source,long size,long seeders){
            id=retainedId==null?token():retainedId;hash=m.hash;magnet=m.value;this.title=title;this.source=source;this.size=size;this.seeders=seeders;
        }
        Map<String,Object> view(){
            Map<String,Object> m=new LinkedHashMap<>();m.put("id",id);m.put("title",title);m.put("source",source);
            if(size>0)m.put("bytes",size);if(seeders>=0)m.put("seeders",seeders);return m;
        }
    }
    private static String token(){byte[] b=new byte[16];RNG.nextBytes(b);StringBuilder s=new StringBuilder(32);for(byte v:b)s.append(Character.forDigit((v&255)>>>4,16)).append(Character.forDigit(v&15,16));return s.toString();}
    private long now(){long n=clock.getAsLong();if(n<0||n<last||current!=null&&n-current.created>=TTL_MS){current=null;rows.clear();}last=n;return n;}
    private boolean live(Lease lease,PlaybackCommandStore.Scope scope,long now){return current!=null&&current==lease&&scope!=null&&lease.scope.same(scope)&&now>=lease.created&&now-lease.created<TTL_MS;}
    synchronized Lease begin(PlaybackCommandStore.Scope scope){return begin(scope,token());}
    synchronized Lease begin(PlaybackCommandStore.Scope scope,String client){
        long n=now();rows.clear();current=null;
        if(scope==null||n<0||client==null||!client.matches("[0-9a-f]{32}"))return null;return current=new Lease(scope,n,client);
    }
    /** Ephemeral rollback point for this one explicit same-query refresh. It never renews the lease. */
    static final class Previous {
        final Lease lease;final Map<String,Candidate> rows;
        Previous(Lease lease,Map<String,Candidate> rows){this.lease=lease;this.rows=rows;}
    }
    synchronized Previous previous(PlaybackCommandStore.Scope scope,String client,String context){
        long n=now();
        if(current==null||!live(current,scope,n)||!current.committed||rows.isEmpty()||context.isEmpty()||
            !current.client.equals(client)||!current.context.equals(context))return null;
        return new Previous(current,new LinkedHashMap<>(rows));
    }
    synchronized boolean restore(Previous old,Lease replacing,PlaybackCommandStore.Scope scope,String context){
        long n=now();
        if(old==null||!live(replacing,scope,n)||replacing.committed||n<old.lease.created||n-old.lease.created>=TTL_MS||
            !old.lease.scope.same(scope)||!old.lease.context.equals(context)||!old.lease.client.equals(replacing.client))return false;
        rows.clear();rows.putAll(old.rows);current=old.lease;return true;
    }
    synchronized boolean clear(String tv,String client){if(current!=null&&current.scope.tv.equals(tv)&&current.client.equals(client)){clear();return true;}return false;}
    synchronized boolean revoke(Lease observed,PlaybackCommandStore.Scope scope){
        if(!live(observed,scope,now()))return false;
        clear();return true;
    }
    synchronized void clear(){current=null;rows.clear();}
    static final class Projection {
        final List<Map<String,Object>> items;
        final int rejected,duplicates,truncated;
        Projection(List<Map<String,Object>> items,int rejected,int duplicates,int truncated){
            this.items=items;this.rejected=rejected;this.duplicates=duplicates;this.truncated=truncated;
        }
    }
    synchronized Lease current(String search,String client,PlaybackCommandStore.Scope scope){
        long n=now();
        return current!=null&&current.committed&&current.id.equals(search)&&current.client.equals(client)&&live(current,scope,n)?current:null;
    }
    synchronized long remaining(Lease lease,PlaybackCommandStore.Scope scope){
        long n=now();return live(lease,scope,n)?TTL_MS-(n-lease.created):0;
    }
    synchronized boolean current(Lease lease,PlaybackCommandStore.Scope scope){return live(lease,scope,now());}
    synchronized List<Map<String,Object>> commit(Lease lease,PlaybackCommandStore.Scope scope,List<Raw> input){
        Projection projection=project(lease,scope,input,false);return projection==null?null:projection.items;
    }
    synchronized Projection project(Lease lease,PlaybackCommandStore.Scope scope,List<Raw> input,boolean resume){
        long n=now();if(!live(lease,scope,n)||input==null||lease.committed!=resume)return null;
        Map<List<String>,String> previousIds=new HashMap<>();
        if(resume)for(Candidate old:rows.values())previousIds.put(Arrays.asList(old.magnet,old.title,Long.toString(old.size)),old.id);
        lease.committed=true;rows.clear();Set<List<String>> seen=new HashSet<>();
        int scanned=0,rejected=0,duplicates=0,truncated=0;
        for(Raw r:input){
            if(++scanned>512||rows.size()>=MAX_ROWS){truncated=input.size()-scanned+1;break;}
            if(r==null){rejected++;continue;}PhoneCandidateFormat.Magnet m=parseMagnet(r.magnet);
            String title=safeLabel(r.title,256),source=safeLabel(r.source,96);
            if(m==null||title==null){rejected++;continue;}
            List<String> identity=Arrays.asList(m.value,title,Long.toString(r.size));
            if(!seen.add(identity)){duplicates++;continue;}
            Candidate c=new Candidate(previousIds.get(identity),m,title,source==null?"Источник":source,r.size,r.seeders);
            rows.put(c.id,c);
        }
        List<Map<String,Object>> result=new ArrayList<>();for(Candidate c:rows.values())result.add(c.view());
        return new Projection(result,rejected,duplicates,truncated);
    }
    synchronized Candidate selected(String search,String id,PlaybackCommandStore.Scope scope){
        long n=now();if(current==null||!current.id.equals(search)||!live(current,scope,n))return null;return rows.get(id);
    }
    static String safeLabel(String s,int max){return PhoneCandidateFormat.safeLabel(s,max);}
    static PhoneCandidateFormat.Magnet parseMagnet(String s){return PhoneCandidateFormat.parseMagnet(s);}
}
