package dev.hck.homecinema;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.LongSupplier;

/** One ephemeral owner-authorized comparison; never causes search I/O.
 * No query text, URL, source label, row or credential is retained or returned. */
final class SearchComparison {
    static final long TTL_MS=180_000;
    private static final String[][] STAGES={
        {"sources","enabledSources","pausedSources"},
        {"response","groups","responded","timedOut"},
        {"records","input","torrentRows"},
        {"projection","invalid","duplicates","conversionFailed","skipped","returned"}
    };
    private static final Set<String> OUTCOMES=Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "ready","empty","partial","parser_unready","route_pending","no_sources","sources_disabled",
        "source_backoff","busy","parser_auth","parser_malformed","timeout","search_error",
        "source_status_unconfirmed","links_unavailable","local_rate_limit",
        "local_service_unavailable","pause_unknown","identity_conflict")));
    private final LongSupplier clock;
    private Window current;
    SearchComparison(LongSupplier clock){this.clock=clock;}
    static final class Window {
        final String tv,client,scope;
        final byte[] query;
        final long started;
        Sample phone,tvSample;
        boolean armed,claimed,paramsDiffer;
        Window(String tv,String client,String scope,byte[] query,long started){
            this.tv=tv;this.client=client;this.scope=scope;this.query=query;this.started=started;
        }
    }
    private static final class Sample {
        final String outcome;
        final Map<String,Integer> counts=new LinkedHashMap<>();
        final long at;
        Sample(Map<String,Object> raw,long at){
            Object status=raw.get("status");
            String value=status instanceof String?(String)status:"unknown";
            outcome=OUTCOMES.contains(value)?
                (value.equals("ready")||value.equals("empty")?"answered":value):"unknown";
            // Whitelist only counters with identical gateway semantics.
            for(String[] stage:STAGES)for(int i=1;i<stage.length;i++){
                Object n=raw.get(stage[i]);
                if(n instanceof Integer&&(Integer)n>=0)counts.put(stage[i],(Integer)n);
            }
            Object selectable=raw.get("selectable");
            if(selectable instanceof Integer&&(Integer)selectable>=0)counts.put("selectable",(Integer)selectable);
            this.at=at;
        }
        Map<String,Object> view(long now){
            Map<String,Object> result=new LinkedHashMap<>(counts);
            result.put("outcome",outcome);result.put("ageSeconds",(now-at)/1000);
            return result;
        }
    }
    private static byte[] fingerprint(String q){
        try{return MessageDigest.getInstance("SHA-256").digest(q.getBytes(StandardCharsets.UTF_8));}
        catch(Exception unavailable){throw new IllegalStateException(unavailable);}
    }
    private Window live(long now){
        if(current!=null&&(now<current.started||now-current.started>=TTL_MS))current=null;
        return current;
    }
    synchronized Window startPhone(String tv,String client,String scope,String query){
        long n=clock.getAsLong();current=null;
        if(n<0||scope==null||query==null||query.isEmpty()||query.length()>120||query.codePoints().anyMatch(Character::isISOControl))return null;
        return current=new Window(tv,client,scope,fingerprint(query),n);
    }
    synchronized boolean finishPhone(Window w,String scope,Map<String,Object> result){
        long n=clock.getAsLong();if(w==null||live(n)!=w||!w.scope.equals(scope)||w.phone!=null)return false;
        w.phone=new Sample(result,n);return true;
    }
    synchronized boolean armed(){Window w=live(clock.getAsLong());return w!=null&&w.armed&&!w.claimed;}
    synchronized Window beginTv(String tv,String scope,String query,String type,List<String> categories){
        Window w=live(clock.getAsLong());
        if(w==null||!w.armed||w.claimed||scope==null||!w.tv.equals(tv)||!w.scope.equals(scope)||
                query==null||!MessageDigest.isEqual(w.query,fingerprint(query)))return null;
        w.claimed=true;
        // Request-shape equivalence, not just title similarity. TV search may have
        // different parameters; never conflate that with a provider fault.
        w.paramsDiffer=!"search".equals(type)||categories==null||!categories.isEmpty();
        return w;
    }
    synchronized void finishTv(Window w,String scope,Map<String,Object> result){
        long n=clock.getAsLong();
        if(w==null||live(n)!=w||!w.claimed||w.tvSample!=null||!w.scope.equals(scope))return;
        w.tvSample=new Sample(result,n);
    }
    synchronized void cancel(String tv,String client){
        if(current!=null&&current.tv.equals(tv)&&current.client.equals(client))current=null;
    }
    synchronized void cancelTv(String tv){if(current!=null&&current.tv.equals(tv))current=null;}
    synchronized void clear(){current=null;}
    synchronized Map<String,Object> view(String tv,String client,String scope,boolean arm){
        long n=clock.getAsLong();Window w=live(n);
        if(w==null||!w.tv.equals(tv)||!w.client.equals(client))return Collections.singletonMap("status","stale");
        if(!w.scope.equals(scope)||w.phone==null){current=null;return Collections.singletonMap("status","stale");}
        if(arm)w.armed=true;
        if(!w.armed)return Collections.singletonMap("status","stale");
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("phone",w.phone.view(n));
        if(w.tvSample==null){result.put("status",w.claimed?"pending":"waiting");return result;}
        result.put("tvGateway",w.tvSample.view(n));
        result.put("status",w.paramsDiffer?"different_request":"complete");
        result.put("firstDifference",w.paramsDiffer?"request":first(w.phone,w.tvSample));
        // Always unknown: the server does not observe the rendered TV list.
        result.put("tvDisplay","unknown");
        return result;
    }
    private static String first(Sample a,Sample b){
        if(a.outcome.equals("unknown")||b.outcome.equals("unknown"))return "unknown";
        if(!a.outcome.equals(b.outcome)&&(readiness(a.outcome)||readiness(b.outcome)))return "readiness";
        // Outcomes are classified by stage. Compare all preceding known
        // stages first; a missing prior counter makes first divergence unknown.
        for(String[] stage:STAGES){
            boolean unknown=false;
            for(int i=1;i<stage.length;i++){
                Integer x=a.counts.get(stage[i]),y=b.counts.get(stage[i]);
                if(x==null||y==null)unknown=true;
                else if(!x.equals(y))return stage[0];
            }
            if(unknown)break;
            if(stage[0].equals("projection"))return a.outcome.equals(b.outcome)?"none":"unknown";
        }
        if(!a.outcome.equals(b.outcome)){
            if(sourcesError(a.outcome)&&sourcesError(b.outcome))return "sources";
        }
        return "unknown";
    }
    private static boolean readiness(String s){return s.equals("parser_unready")||s.equals("route_pending");}
    private static boolean sourcesError(String s){return s.equals("no_sources")||s.equals("sources_disabled")||s.equals("source_backoff");}
}
