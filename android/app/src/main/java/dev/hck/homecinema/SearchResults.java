package dev.hck.homecinema;

import java.util.LinkedHashMap;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.Map;
import java.util.HashMap;
import java.util.Collection;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import org.json.JSONArray;
import org.json.JSONObject;

// Only collapse identical playback targets with the same displayed title and
// size. Do not merge different trackers/options or infer content from a title.
final class SearchResults {
    private final LinkedHashMap<List<String>,JSONObject> rows=new LinkedHashMap<>();
    private int duplicates;
    boolean add(JSONObject row){
        List<String> key=Arrays.asList(row.optString("downloadUrl"),row.optString("title",null),
            row.optString("size",null));
        JSONObject previous=rows.get(key);
        if(previous!=null){
            duplicates++;
            // Preserve one complete row (including its own source label).
            // Replacement does not alter the original insertion order.
            if(row.optLong("seeders",-1)<=previous.optLong("seeders",-1))return false;
        }
        rows.put(key,row);
        return previous==null;
    }
    /** Same initial projection used by the real TV search, without resolving
     * a download URL. Presence of a candidate does not prove peer/video access. */
    static String inlineTarget(JSONObject item){
        String target=item.optString("magnetUrl");
        if(!target.startsWith("magnet:?"))target=item.optString("downloadUrl");
        if(!target.startsWith("magnet:?")&&!isManagedLink(downloadLink(item))&&item.optString("infoHash").matches("(?i)[a-f0-9]{40}")&&!item.optBoolean("private"))
            target="magnet:?xt=urn:btih:"+item.optString("infoHash");
        return target;
    }
    // Prowlarr 3.1 proxies BOTH magnetUrl and downloadUrl. A bare infoHash
    // synthesised before unpacking its own /id/download loses the real trackers.
    // Recognising URL shape is not authorization: the subsequent scope + port
    // checks gate every local GET, and unknown pause never enters the resolver.
    static String downloadLink(JSONObject row){
        String magnet=row.optString("magnetUrl");
        return isManagedLink(magnet)?magnet:row.optString("downloadUrl");
    }
    private static boolean isManagedLink(String value){
        try{
            java.net.URI u=new java.net.URI(value);
            return "http".equals(u.getScheme())&&u.getUserInfo()==null&&u.getFragment()==null&&
                Arrays.asList("localhost","127.0.0.1").contains(u.getHost())&&
                u.getRawPath()!=null&&u.getRawPath().matches("/[1-9][0-9]*/download");
        }catch(Exception invalid){return false;}
    }
    static int retrySeconds(String raw){return retrySeconds(raw,java.time.Instant.now());}
    static int retrySeconds(String raw,java.time.Instant now){
        if(raw==null||raw.length()>96)return 0;
        try{
            String value=raw.trim();long seconds;
            if(value.matches("[0-9]{1,9}"))seconds=Long.parseLong(value);
            else{
                java.time.Duration d=java.time.Duration.between(now,java.time.ZonedDateTime.parse(value,java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
                if(d.isNegative()||d.isZero())return 0;
                seconds=d.getSeconds()+(d.getNano()==0?0:1);
            }
            return seconds>0&&seconds<=604800?(int)seconds:0;
        }catch(Exception invalid){return 0;}
    }
    static boolean validTarget(String target){
        return target!=null&&target.startsWith("magnet:?")&&!target.toLowerCase(Locale.ROOT).contains("apikey=");
    }
    /** Rows retained for existing TV clients are not proof that the phone can select them.
     * Derive a bounded distinct count with the same normalized fields as the phone.
     * Never follow a download URL from this diagnostic. */
    static final class LinkSummary {
        int withLink,pending,ready;
    }
    static int inlineCount(JSONArray items)throws Exception{return links(items).ready;}
    static LinkSummary links(JSONArray items)throws Exception{return links(items,"",null);}
    static LinkSummary links(JSONArray items,String sensitiveKey,String base)throws Exception{
        LinkSummary summary=new LinkSummary();
        SearchResults tv=new SearchResults();
        for(int i=0;i<items.length();i++){
            JSONObject row=items.optJSONObject(i);
            if(row==null||!"torrent".equalsIgnoreCase(row.optString("protocol")))continue;
            String target=inlineTarget(row);
            if(validTarget(target)){
                if(identityConflict(row,target))continue;
                summary.withLink++;
                JSONObject projected=new JSONObject().put("downloadUrl",target);
                for(String f:new String[]{"title","indexer","size","publishDate","seeders","leechers"})if(row.has(f))projected.put(f,row.get(f));
                if(sensitiveKey.isEmpty()||!projected.toString().toLowerCase(Locale.ROOT).contains(sensitiveKey.toLowerCase(Locale.ROOT)))tv.add(projected);
            }else if(!target.startsWith("magnet:?")&&sameSourceDownload(base,row)){
                summary.withLink++;summary.pending++;
            }
        }
        summary.ready=readyRows(tv.rows());
        return summary;
    }
    private static boolean sameSourceDownload(String base,JSONObject row){
        try{
            java.net.URI u=new java.net.URI(downloadLink(row)),origin=new java.net.URI(base);
            Object id=row.opt("indexerId");if(!(id instanceof Integer||id instanceof Long)||((Number)id).longValue()<1)return false;
            return "http".equals(u.getScheme())&&u.getUserInfo()==null&&u.getFragment()==null&&
                Arrays.asList("localhost","127.0.0.1").contains(u.getHost())&&u.getPort()==origin.getPort()&&
                ("/"+id+"/download").equals(u.getRawPath());
        }catch(Exception invalid){return false;}
    }
    static int readyRows(JSONArray projected){
        Set<List<String>> distinct=new LinkedHashSet<>();
        for(int i=0;i<Math.min(projected.length(),512)&&distinct.size()<64;i++){
            JSONObject row=projected.optJSONObject(i);
            if(row==null||!(row.opt("title") instanceof String))continue;
            String title=PhoneCandidateFormat.safeLabel(row.optString("title"),256);
            PhoneCandidateFormat.Magnet m=PhoneCandidateFormat.parseMagnet(row.optString("downloadUrl"));
            if(title!=null&&m!=null)distinct.add(Arrays.asList(m.value,title,Long.toString(row.optLong("size",-1))));
        }
        return distinct.size();
    }
    /** Count every input once, and keep only the existing safe projection.
     * An inline candidate needs no network. An ineligible URL never consumes
     * the bounded resolver budget. The resolver remains owned by ParserSearch. */
    interface Resolver { String resolve(String link,long deadline); }
    // Retry-After belongs to the managed LOCAL service, not an indexer or Wi-Fi.
    // Keep only local port, status & monotonic expiry; never credentials or torrent URLs.
    static final class ServiceWaits {
        private static final class Slot { final int code;final long until;final boolean link;Slot(int code,long until,boolean link){this.code=code;this.until=until;this.link=link;} }
        // Key 0 is service-wide. Positive IDs are only suppressed when that source's group refused.
        // Entries expire monotonically and contain no query, URL or credentials.
        private final Map<Long,Slot> slots=new HashMap<>();
        private final java.util.function.LongSupplier millis;
        ServiceWaits(java.util.function.LongSupplier millis){this.millis=millis;}
        private long slot(String base,int source){
            try{java.net.URI u=java.net.URI.create(base);int p=u.getPort()<0?80:u.getPort();
                if(!"http".equals(u.getScheme())||!("localhost".equals(u.getHost())||"127.0.0.1".equals(u.getHost()))||
                    p<1||p>65535||source<0)return -1;
                return ((long)p<<32)|source;
            }catch(IllegalArgumentException e){return -1;}
        }
        synchronized void remember(String base,int code,int seconds){remember(base,0,code,seconds,true);}
        private synchronized void remember(String base,int source,int code,int seconds,boolean link){
            long k=slot(base,source);if(k<0||seconds<=0||seconds>604800||!(code==429||code==503))return;
            long now=millis.getAsLong(),until=now+seconds*1000L;
            slots.values().removeIf(x->x.until<=now);
            Slot old=slots.get(k);
            if(old==null||old.until<=until)slots.put(k,new Slot(code,until,link));
        }
        int observe(String base,Collection<Integer> group,int code,String header){
            return observe(base,group,code,header,false);
        }
        int observe(String base,Collection<Integer> group,int code,String header,boolean link){
            int seconds=(code==429||code==503)?retrySeconds(header):0;
            if(seconds>0){
                if(group==null)remember(base,0,code,seconds,link);
                else for(int id:group)remember(base,id,code,seconds,false);
            }
            return seconds;
        }
        synchronized SearchResults.ResolverPause pending(String base){return pending(base,0);}
        synchronized SearchResults.ResolverPause pending(String base,int id){
            long k=slot(base,id);Slot old=slots.get(k);if(old==null)return null;
            long left=old.until-millis.getAsLong();
            if(left<=0){slots.remove(k);return null;}
            return new SearchResults.ResolverPause(old.code,(int)((left+999)/1000),false,old.link);
        }
        synchronized void clearForTest(String base){
            long first=slot(base,0);slots.keySet().removeIf(k->(k>>>32)==(first>>>32));
        }
    }
    static final ServiceWaits ROUTE_WAITS=new ServiceWaits(()->java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
    static final ServiceWaits WAITS=new ServiceWaits(()->java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));

    /** Status returned by the local /download API, not an external provider diagnosis. */
    static final class ResolverPause extends RuntimeException {
        final int code,retry;final boolean dispatched,link;
        ResolverPause(int code,int retry,boolean dispatched){this(code,retry,dispatched,true);}
        ResolverPause(int code,int retry,boolean dispatched,boolean link){super(null,null,false,false);this.code=code;this.retry=retry;this.dispatched=dispatched;this.link=link;}
    }
    static final class LinkFailure extends RuntimeException {
        final String reason;
        LinkFailure(String reason){super(null,null,false,false);this.reason=reason;}
    }
    static final class Projection {
        // Opt-in, short-lived continuation: retain only a bounded subset of
        // the skipped rows, never keep the original API batches. Oversized
        // rows remain counted as skipped but are explicitly not resumable.
        private static final int MAX_PENDING=64,MAX_PENDING_BYTES=256*1024;
        private final ArrayDeque<Pending> pending=new ArrayDeque<>();
        private int pendingBytes;
        final SearchResults distinct=new SearchResults();
        final int input;
        int torrents,inline,converted,invalid,failed,skipped,attempted,identityConflicts;
        int deferred;boolean linkAuth;
        final Map<String,Integer> linkErrors=new LinkedHashMap<>();
        String healthReason="";
        String failureStage(){return deferred>0?"status_check":!linkErrors.isEmpty()?"link":"";}
        String failureReason(){return deferred>0?healthReason:linkErrors.size()==1?linkErrors.keySet().iterator().next():linkErrors.isEmpty()?"":"multiple";}
        void noteLink(String reason){linkErrors.merge(reason,1,Integer::sum);if("auth".equals(reason))linkAuth=true;}
        boolean hasFailure(){return deferred>0||!linkErrors.isEmpty();}
        int resolverCode,resolverRetry;
        boolean resolverLimited(){return resolverCode!=0;}
        void stop(ResolverPause pause){resolverCode=pause.code;resolverRetry=pause.retry;}
        void clearStop(){resolverCode=0;resolverRetry=0;}
        Projection(int input){this.input=input;}
        int unique(){return inline+converted;}
        int duplicates(){return distinct.duplicates();}
        JSONArray rows(){return distinct.rows();}
        int remaining(){return pending.size();}
        int notRetained(){return skipped-pending.size();}
        Set<Integer> pendingSources(){
            Set<Integer> ids=new LinkedHashSet<>();
            for(Pending entry:pending)ids.add(entry.row.optInt("indexerId",-1));
            return ids;
        }
        boolean completeAccounting(){return input==unique()+duplicates()+invalid+failed+skipped;}
        void discardPending(){pending.clear();pendingBytes=0;}
        private void retain(JSONObject row)throws Exception{
            if(pending.size()>=MAX_PENDING)return;
            // Copy only the data used by the existing projection and the
            // exact source ID needed for subsequent local scope validation.
            JSONObject copy=new JSONObject();
            for(String field:new String[]{"indexerId","infoHash","title","indexer","size","publishDate","seeders","leechers"})
                if(row.has(field))copy.put(field,row.get(field));
            copy.put("downloadUrl",downloadLink(row));
            int bytes=copy.toString().getBytes(StandardCharsets.UTF_8).length;
            if(bytes>MAX_PENDING_BYTES-pendingBytes)return;
            pending.addLast(new Pending(copy,bytes));pendingBytes+=bytes;
        }
        private Pending take(){
            Pending p=pending.removeFirst();pendingBytes-=p.bytes;skipped--;return p;
        }
    }
    private static final class Pending {
        final JSONObject row;final int bytes;
        Pending(JSONObject row,int bytes){this.row=row;this.bytes=bytes;}
    }
    static Projection project(JSONArray items,String sensitiveKey,Predicate<String> eligible,
        Resolver resolver,int limit,long deadline,LongSupplier clock)throws Exception{
        return project(items,sensitiveKey,eligible,resolver,limit,deadline,clock,row->false);
    }
    static Projection project(JSONArray items,String sensitiveKey,Predicate<String> eligible,
        Resolver resolver,int limit,long deadline,LongSupplier clock,Predicate<JSONObject> retain)throws Exception{
        return project(items,sensitiveKey,eligible,resolver,limit,deadline,clock,retain,row->false);
    }
    static Projection project(JSONArray items,String sensitiveKey,Predicate<String> eligible,
        Resolver resolver,int limit,long deadline,LongSupplier clock,Predicate<JSONObject> retain,Predicate<JSONObject> notAuthorized)throws Exception{
        Projection output=new Projection(items.length());
        String key=sensitiveKey.toLowerCase(Locale.ROOT);
        for(int i=0;i<items.length();i++){
            JSONObject row=items.optJSONObject(i);
            if(row==null||!"torrent".equalsIgnoreCase(row.optString("protocol"))){output.invalid++;continue;}
            output.torrents++;
            String target=inlineTarget(row);
            boolean converted=false;
            if(!target.startsWith("magnet:?")){
                String link=downloadLink(row);
                if(!eligible.test(link)){output.invalid++;continue;}
                if(notAuthorized.test(row)){output.skipped++;output.deferred++;continue;}
                if(output.linkAuth){output.skipped++;continue;}
                if(output.resolverLimited()){output.skipped++;if(retain.test(row))output.retain(row);continue;}
                if(output.attempted>=limit||clock.getAsLong()>=deadline){
                    output.skipped++;
                    if(retain.test(row))output.retain(row);
                    continue;
                }
                output.attempted++;
                try{target=resolver.resolve(link,deadline);}catch(LinkFailure failure){
                    output.failed++;output.noteLink(failure.reason);continue;
                }catch(ResolverPause pause){
                    if(pause.dispatched)output.failed++;else{
                        output.attempted--;output.skipped++;if(retain.test(row))output.retain(row);
                    }
                    output.stop(pause);continue;
                }
                converted=true;
            }
            account(output,row,target,key,converted);
        }
        return output;
    }
    /** Consume only the previously unattempted queue. A failed resolution is
     * terminal, and duplicate detection includes the already returned rows.
     * The caller must revalidate scope and serialise access to this projection. */
    static int resume(Projection output,String sensitiveKey,Predicate<String> eligible,
        Resolver resolver,int limit,long deadline,LongSupplier clock,BooleanSupplier authorized)throws Exception{
        int consumed=0;
        String key=sensitiveKey.toLowerCase(Locale.ROOT);
        while(output.remaining()>0&&consumed<limit&&clock.getAsLong()<deadline&&authorized.getAsBoolean()){
            JSONObject row=output.pending.peekFirst().row;
            String link=downloadLink(row);
            if(!eligible.test(link)){
                output.take();output.invalid++;consumed++;continue;
            }
            // Re-check immediately before the only possible I/O. If the
            // context changed, leave that candidate unattempted.
            if(!authorized.getAsBoolean()||clock.getAsLong()>=deadline)break;
            try{
                String target=resolver.resolve(link,deadline);
                output.take();consumed++;output.attempted++;account(output,row,target,key,true);
            }catch(LinkFailure failure){
                output.take();consumed++;output.attempted++;output.failed++;output.noteLink(failure.reason);
                if(output.linkAuth){output.discardPending();break;}
            }catch(ResolverPause pause){
                if(pause.dispatched){output.take();consumed++;output.attempted++;output.failed++;}
                // On an already-known pause the head has not been consumed.
                output.stop(pause);break;
            }
        }
        return consumed;
    }
    /** Identity is a narrower question than phone playability. Legacy TV-only
     * magnet fields do not change a unique v1 XT and remain on the TV projection. */
    private static boolean sameV1Hash(String target,String expected){
        if(!validTarget(target)||target.length()>8192||!expected.matches("(?i)[a-f0-9]{40}"))return false;
        try{
            int matches=0;
            for(String part:target.substring(8).split("&",-1)){
                int pos=part.indexOf('=');if(pos<=0||!java.net.URLDecoder.decode(part.substring(0,pos),"UTF-8").equalsIgnoreCase("xt"))continue;
                if(++matches>1||!("urn:btih:"+expected).equalsIgnoreCase(
                    java.net.URLDecoder.decode(part.substring(pos+1),"UTF-8")))return false;
            }
            return matches==1;
        }catch(IllegalArgumentException|java.io.UnsupportedEncodingException invalid){return false;}
    }
    private static boolean identityConflict(JSONObject row,String target){
        String declared=row.optString("infoHash");
        if(declared.isEmpty())return false;
        // An alternative direct field cannot contradict the selected one either.
        for(String field:new String[]{"magnetUrl","downloadUrl"}){
            String other=row.optString(field);
            if(other.startsWith("magnet:?")&&!other.equals(target)&&!sameV1Hash(other,declared))return true;
        }
        return !sameV1Hash(target,declared);
    }
    private static void account(Projection output,JSONObject row,String target,String key,boolean converted)throws Exception{
        if(validTarget(target)&&identityConflict(row,target)){
            output.identityConflicts++;if(converted)output.failed++;else output.invalid++;
            return;
        }
        if(!validTarget(target)){
            if(converted)output.failed++;else output.invalid++;
            return;
        }
        JSONObject result=new JSONObject().put("downloadUrl",target).put("protocol","torrent");
        if(row.optInt("indexerId",-1)>0)result.put("indexerId",row.getInt("indexerId"));
        for(String field:new String[]{"title","indexer","size","publishDate","seeders","leechers"})
            if(row.has(field))result.put(field,row.get(field));
        if(!key.isEmpty()&&result.toString().toLowerCase(Locale.ROOT).contains(key)){
            if(converted)output.failed++;else output.invalid++;
            return;
        }
        if(output.distinct.add(result)){
            if(converted)output.converted++;else output.inline++;
        }
    }
    JSONArray rows(){return new JSONArray(rows.values());}
    int duplicates(){return duplicates;}
}
