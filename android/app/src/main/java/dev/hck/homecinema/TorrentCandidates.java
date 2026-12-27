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
        final long created;boolean committed;
        Lease(PlaybackCommandStore.Scope scope,long created,String client){this.scope=scope;this.created=created;this.client=client;id=token();}
    }
    static final class Raw{
        final String magnet,title,source;final long size,seeders;
        Raw(String magnet,String title,String source,long size,long seeders){this.magnet=magnet;this.title=title;this.source=source;this.size=size;this.seeders=seeders;}
    }
    static final class Magnet{
        final String value,hash;
        Magnet(String value,String hash){this.value=value;this.hash=hash;}
    }
    static final class Candidate{
        final String id,hash,magnet,title,source;final long size,seeders;
        Candidate(Magnet m,String title,String source,long size,long seeders){
            id=token();hash=m.hash;magnet=m.value;this.title=title;this.source=source;this.size=size;this.seeders=seeders;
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
    synchronized boolean clear(String tv,String client){if(current!=null&&current.scope.tv.equals(tv)&&current.client.equals(client)){clear();return true;}return false;}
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
    synchronized boolean current(Lease lease,PlaybackCommandStore.Scope scope){return live(lease,scope,now());}
    synchronized List<Map<String,Object>> commit(Lease lease,PlaybackCommandStore.Scope scope,List<Raw> input){
        Projection projection=project(lease,scope,input,false);return projection==null?null:projection.items;
    }
    synchronized Projection project(Lease lease,PlaybackCommandStore.Scope scope,List<Raw> input,boolean resume){
        long n=now();if(!live(lease,scope,n)||input==null||lease.committed!=resume)return null;
        lease.committed=true;rows.clear();Set<List<String>> seen=new HashSet<>();
        int scanned=0,rejected=0,duplicates=0,truncated=0;
        for(Raw r:input){
            if(++scanned>512||rows.size()>=MAX_ROWS){truncated=input.size()-scanned+1;break;}
            if(r==null){rejected++;continue;}Magnet m=parseMagnet(r.magnet);
            String title=safeLabel(r.title,256),source=safeLabel(r.source,96);
            if(m==null||title==null){rejected++;continue;}
            if(!seen.add(Arrays.asList(m.value,title,Long.toString(r.size)))){duplicates++;continue;}
            Candidate c=new Candidate(m,title,source==null?"Источник":source,r.size,r.seeders);
            rows.put(c.id,c);
        }
        List<Map<String,Object>> result=new ArrayList<>();for(Candidate c:rows.values())result.add(c.view());
        return new Projection(result,rejected,duplicates,truncated);
    }
    synchronized Candidate selected(String search,String id,PlaybackCommandStore.Scope scope){
        long n=now();if(current==null||!current.id.equals(search)||!live(current,scope,n))return null;return rows.get(id);
    }
    static String safeLabel(String s,int max){
        if(s==null)return null;s=s.trim();
        if(s.isEmpty()||s.length()>max||s.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT))return null;
        String lower=s.toLowerCase(Locale.ROOT);
        if(lower.contains("://")||lower.contains("magnet:")||lower.contains("apikey=")||lower.contains("passkey="))return null;
        return s;
    }
    /** Accept canonical v1 infohash only and ordinary tracker parameters.
     * Do not pass web seeds, file/HTTP download URLs, credentials or arbitrary
     * magnet extensions into the local daemon. Never silently replace a rejected
     * source with an unrelated hash or tracker. */
    static Magnet parseMagnet(String value){
        if(value==null||!value.startsWith("magnet:?")||value.length()>8192)return null;
        try{
            String hash=null;LinkedHashSet<String> trackers=new LinkedHashSet<>();
            for(String field:value.substring(8).split("&",-1)){
                int split=field.indexOf('=');if(split<=0)return null;
                String key=field.substring(0,split),v=URLDecoder.decode(field.substring(split+1),"UTF-8");
                if(key.equals("xt")){
                    if(hash!=null||!v.matches("(?i)urn:btih:[0-9a-f]{40}"))return null;
                    hash=v.substring(9).toLowerCase(Locale.ROOT);
                }else if(key.equals("dn")){if(v.length()>512||v.codePoints().anyMatch(Character::isISOControl))return null;}
                else if(key.equals("tr")){
                    if(trackers.size()>=12||v.length()>1024)return null;
                    URI u=new URI(v);String h=u.getHost(),scheme=u.getScheme();
                    if(!Arrays.asList("http","https","udp").contains(scheme)||h==null||u.getUserInfo()!=null||u.getQuery()!=null||u.getFragment()!=null||
                        h.indexOf('.')<0||h.matches("[0-9.]+")||h.contains(":")||h.toLowerCase(Locale.ROOT).endsWith(".local")||
                        h.toLowerCase(Locale.ROOT).endsWith(".localhost")||h.toLowerCase(Locale.ROOT).endsWith(".internal"))return null;
                    trackers.add(v);
                }else return null;
            }
            if(hash==null)return null;StringBuilder out=new StringBuilder("magnet:?xt=urn:btih:").append(hash);
            for(String t:trackers)out.append("&tr=").append(URLEncoder.encode(t,"UTF-8"));
            return new Magnet(out.toString(),hash);
        }catch(Exception invalid){return null;}
    }
}
