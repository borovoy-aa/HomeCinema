package dev.hck.homecinema;

import org.json.*;
import java.net.URI;
import java.net.URLDecoder;
import java.security.SecureRandom;
import java.util.*;
import java.util.function.LongSupplier;

/** Phone-side projection of the pinned Lampac MovieResponseDto. A result is
 * scoped to one currently bound TV, generation and expiry. Provider data is
 * private; the UI receives no URL/header/cookie/subtitle/VAST token. */
final class OnlineCandidates {
    static final int MAX_ROWS=24, MAX_PRIVATE_CHARS=32768;
    static final long TTL_MS=120000;
    enum Source {
        VK("ВКонтакте","/lite/vkmovie"), RUTUBE("Rutube","/lite/rutubemovie");
        final String label,path;
        Source(String label,String path){this.label=label;this.path=path;}
    }
    static final class Lease {
        final PlaybackCommandStore.Scope scope;final String id,client;final long created;
        boolean committed;
        Lease(PlaybackCommandStore.Scope scope,String client,long created){this.scope=scope;this.client=client;this.created=created;id=token();}
    }
    static final class Candidate {
        final String id,title,callId;final Source source;final JSONObject privateRow;final List<String> qualities;
        Candidate(String title,Source source,String callId,JSONObject row,List<String> qualities){
            this.id=token();this.title=title;this.source=source;this.callId=callId;privateRow=row;this.qualities=Collections.unmodifiableList(new ArrayList<>(qualities));
        }
        Map<String,Object> view(){
            Map<String,Object> map=new LinkedHashMap<>();map.put("id",id);map.put("title",title);map.put("source",source.label);
            map.put("qualities",qualities);map.put("advertising",privateRow.optJSONObject("vast")!=null);
            map.put("subtitles",privateRow.optJSONArray("subtitles")!=null||privateRow.has("subtitles_call"));
            return map;
        }
    }
    private static final SecureRandom RANDOM=new SecureRandom();
    private final LongSupplier clock;
    private long last=-1;
    private Lease current;
    private final Map<String,Candidate> rows=new LinkedHashMap<>();
    OnlineCandidates(LongSupplier clock){this.clock=clock;}
    private static String token(){byte[] b=new byte[16];RANDOM.nextBytes(b);StringBuilder s=new StringBuilder(32);for(byte v:b)s.append(Character.forDigit((v&255)>>>4,16)).append(Character.forDigit(v&15,16));return s.toString();}
    private long now(){long n=clock.getAsLong();if(n<0||n<last||current!=null&&n-current.created>=TTL_MS){current=null;rows.clear();}last=n;return n;}
    synchronized Lease begin(PlaybackCommandStore.Scope s,String client){
        long n=now();current=null;rows.clear();
        if(s==null||n<0||client==null||!client.matches("[0-9a-f]{32}"))return null;
        return current=new Lease(s,client,n);
    }
    synchronized void abandon(Lease lease){if(current==lease){current=null;rows.clear();}}
    synchronized boolean clear(String tv,String client){if(current==null||!current.scope.tv.equals(tv)||!current.client.equals(client))return false;current=null;rows.clear();return true;}
    private boolean live(Lease lease,PlaybackCommandStore.Scope scope,long n){
        return current!=null&&current==lease&&scope!=null&&lease.scope.same(scope)&&n>=lease.created&&n-lease.created<TTL_MS;
    }
    synchronized long remaining(Lease lease,PlaybackCommandStore.Scope scope){
        long n=now();return live(lease,scope,n)?TTL_MS-(n-lease.created):0;
    }
    synchronized List<Map<String,Object>> commit(Lease lease,PlaybackCommandStore.Scope s,List<Candidate> input){
        if(!live(lease,s,now())||lease.committed||input==null)return null;
        lease.committed=true;Set<String> seen=new HashSet<>();
        for(Candidate row:input){if(rows.size()>=MAX_ROWS)break;if(row==null)continue;
            String exact=row.source.name()+":"+row.privateRow.toString();
            if(seen.add(exact))rows.put(row.id,row);
        }
        List<Map<String,Object>> result=new ArrayList<>();for(Candidate c:rows.values())result.add(c.view());return result;
    }
    synchronized Candidate get(String search,String id,PlaybackCommandStore.Scope scope){
        long n=now();return current!=null&&current.id.equals(search)&&live(current,scope,n)?rows.get(id):null;
    }
    static String query(String raw,int year)throws Exception{
        if(raw==null||raw.trim().isEmpty()||raw.length()>120||raw.codePoints().anyMatch(Character::isISOControl)||year<1888||year>2100)throw new IllegalArgumentException("query");
        return "title="+java.net.URLEncoder.encode(raw.trim(),"UTF-8")+"&year="+year+"&serial=0&rjson=true";
    }
    /** Parse only explicit pinned schema. Empty successful JSON is different
     * from an authorization or error-shaped payload. */
    static List<Candidate> project(Source source,JSONObject result)throws Exception{
        return project(source,result,new int[3]);
    }
    // Counts describe the bounded input envelope only: inspected, rejected, uninspected.
    static List<Candidate> project(Source source,JSONObject result,int[] counts)throws Exception{
        if(source==null||!"application/json".equals(result.optString("mime")))throw new JSONException("not JSON");
        JSONObject root=new JSONObject(result.getString("body"));
        if(root.length()==0)return Collections.emptyList();
        if(!"movie".equals(root.optString("type"))||root.optJSONArray("data")==null)throw new JSONException("not movie response");
        JSONArray array=root.getJSONArray("data");List<Candidate> out=new ArrayList<>();
        Set<String> seen=new HashSet<>();int i=0;
        for(;i<Math.min(array.length(),128)&&out.size()<MAX_ROWS;i++){
            counts[0]++;counts[1]++;
            JSONObject row=array.optJSONObject(i);if(row==null||row.toString().length()>MAX_PRIVATE_CHARS)continue;
            String title=TorrentCandidates.safeLabel(row.optString("translate"),256);
            if(title==null)title=TorrentCandidates.safeLabel(row.optString("title"),256);if(title==null)continue;
            String method=row.optString("method"),url=row.optString("url"),callId="";
            if(source==Source.RUTUBE&&"call".equals(method)){callId=callId(url);if(callId==null)continue;}
            else if(source!=Source.VK||!"play".equals(method)||!remoteHttps(url))continue;
            List<String> qualities=new ArrayList<>();
            try{for(int height:OnlineDescriptor.qualityOptions(row))qualities.add(height+"p");}
            catch(JSONException invalid){continue;}
            if(qualities.isEmpty())qualities.add("auto");
            counts[1]--;
            // Identity includes private descriptor and options, never just display title.
            if(!seen.add(row.toString()))continue;
            out.add(new Candidate(title,source,callId,new JSONObject(row.toString()),qualities));
        }
        counts[2]=array.length()-i;return out;
    }
    static String callId(String raw){
        try{
            URI u=new URI(raw);
            if(!"http".equals(u.getScheme())||!"localhost".equals(u.getHost())||u.getPort()!=-1||u.getUserInfo()!=null||u.getFragment()!=null||
                !"/hc-online/lite/rutubemovie/play".equals(u.getRawPath())||u.getRawQuery()==null||!u.getRawQuery().startsWith("linkid="))return null;
            String id=URLDecoder.decode(u.getRawQuery().substring(7),"UTF-8");
            return id.matches("[a-fA-F0-9]{32}")?id:null;
        }catch(Exception invalid){return null;}
    }
    static boolean remoteHttps(String raw){
        if(raw==null||raw.length()>8192)return false;
        try{
            URI u=new URI(raw);String host=u.getHost();if(host==null)return false;
            String lower=host.toLowerCase(Locale.ROOT);
            return "https".equals(u.getScheme())&&u.getUserInfo()==null&&u.getFragment()==null&&(u.getPort()==-1||u.getPort()==443)&&
                lower.contains(".")&&!lower.matches("[0-9.]+")&&!lower.contains(":")&&!lower.endsWith(".local")&&!lower.endsWith(".internal")&&!lower.endsWith(".localhost");
        }catch(Exception invalid){return false;}
    }
}
