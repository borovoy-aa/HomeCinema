package dev.hck.homecinema;

import org.json.JSONObject;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Fixed source search. Never follows row URLs, retries, arbitrary provider
 * selection or background tasks. The owner caller supplies the exact live
 * scope, local access token and generation guard. */
final class OnlineOwnerSearch {
    interface Fetcher {JSONObject fetch(String path,String query)throws Exception;}
    static Map<String,Object> run(OnlineCandidates store,PlaybackCommandStore.Scope scope,
                                  String client,String title,int year,BooleanSupplier live,Fetcher fetch){
        try{
            if(store==null||scope==null||live==null||fetch==null||!live.getAsBoolean())return status("stale");
            String query=OnlineCandidates.query(title,year);
            OnlineCandidates.Lease lease=store.begin(scope,client);
            if(lease==null)return status("invalid_query");
            List<OnlineCandidates.Candidate> all=new ArrayList<>();
            List<Map<String,Object>> sources=new ArrayList<>();
            int responses=0;
            for(OnlineCandidates.Source source:OnlineCandidates.Source.values()){
                if(!live.getAsBoolean()){store.abandon(lease);return status("stale");}
                Map<String,Object> row=new LinkedHashMap<>();row.put("source",source.label);
                try{
                    int[] counts=new int[3];List<OnlineCandidates.Candidate> found=OnlineCandidates.project(source,fetch.fetch(source.path,query),counts);
                    if(!live.getAsBoolean()){store.abandon(lease);return status("stale");}
                    responses++;row.put("count",found.size());row.put("status",found.isEmpty()?(counts[1]>0?"unsupported":"empty"):"results");
                    row.put("shown",Math.min(found.size(),OnlineCandidates.MAX_ROWS/2));row.put("rejected",counts[1]);
                    row.put("uninspected",counts[2]);
                    // Reserve half of the result capacity for the other source.
                    all.addAll(found.subList(0,Math.min(found.size(),OnlineCandidates.MAX_ROWS/2)));
                }catch(OnlineRelay.Busy busy){row.put("status","busy");}
                catch(java.net.SocketTimeoutException timeout){row.put("status","timeout");}
                catch(Exception unavailable){row.put("status","unavailable");}
                sources.add(row);
            }
            if(!live.getAsBoolean()){store.abandon(lease);return status("stale");}
            List<Map<String,Object>> entries=store.commit(lease,scope,all);
            if(entries==null||!live.getAsBoolean()){store.abandon(lease);return status("stale");}
            Map<String,Object> reply=status(responses==0?"unavailable":responses==sources.size()?"ready":"partial");
            reply.put("leaseRemainingMs",store.remaining(lease,scope));reply.put("searchId",lease.id);reply.put("items",entries);reply.put("sources",sources);return reply;
        }catch(IllegalArgumentException invalid){return status("invalid_query");}
        catch(Exception unavailable){return status("unavailable");}
    }
    static Map<String,Object> status(String code){return new LinkedHashMap<>(Collections.singletonMap("status",code));}
}
