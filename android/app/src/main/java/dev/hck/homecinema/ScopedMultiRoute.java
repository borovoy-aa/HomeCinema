package dev.hck.homecinema;

import java.io.IOException;
import java.util.*;

/**
 * A single durable registry, independent source views and exact marker ownership.
 * All operations share the existing SourceSetup.MUTATION lock. The legacy app
 * entry remains a single-slot facade until the real multi-source proof and UI.
 */
final class ScopedMultiRoute {
    private final ScopedProxyRoute.Api api;
    private final ScopedProxyRoute.EmbeddedEngine engine;
    private final String key;
    private final ScopedRouteSlots slots;

    ScopedMultiRoute(ScopedProxyRoute.Api api,ScopedRouteSlots.Store store,String parserKey,
                     ScopedProxyRoute.EmbeddedEngine engine)throws Exception{
        this.api=api;this.key=parserKey;this.engine=engine;
        slots=new ScopedRouteSlots(store,ScopedProxyRoute::slotIdentity,ScopedProxyRoute.parserBinding(parserKey));
    }
    private List<String> readAll()throws Exception{
        List<String> records=new ArrayList<>();
        for(ScopedRouteSlots.Entry e:slots.read())records.add(e.journal);
        return records;
    }
    private final class SlotStore implements ScopedProxyRoute.Store{
        private String marker;
        private final int requested;private final boolean legacy;
        SlotStore(String marker,int requested,boolean legacy){this.marker=marker;this.requested=requested;this.legacy=legacy;}
        public String read()throws Exception{
            List<ScopedRouteSlots.Entry> entries=slots.read();
            // A compatibility view opened just before a different assignment
            // must not create a second profile on a stale screen.
            if(legacy&&(entries.size()>1||marker==null&&!entries.isEmpty()))throw new ScopedProxyRoute.Conflict();
            if(marker==null)return "";
            for(ScopedRouteSlots.Entry e:entries)if(marker.equals(e.identity.marker))return e.journal;
            return "";
        }
        public void write(String value)throws Exception{
            String prior=read();
            if(value.isEmpty()){
                if(!prior.isEmpty())slots.remove(prior);
                return;
            }
            ScopedRouteSlots.Identity next=ScopedProxyRoute.slotIdentity(value);
            if(marker==null){
                // -1 exists only for the compatibility UI, where source
                // selection is validated by the ordinary route contract.
                if(requested>=0&&next.source!=requested)throw new IOException("Wrong source slot");
                slots.reserve(value);marker=next.marker;
            }else{
                if(prior.isEmpty()||!marker.equals(next.marker))throw new IOException("Slot changed");
                slots.update(prior,value);
            }
        }
    }
    private ScopedProxyRoute view(String marker,int source)throws Exception{return view(marker,source,false);}
    private ScopedProxyRoute view(String marker,int source,boolean legacy)throws Exception{
        return new ScopedProxyRoute(api,new SlotStore(marker,source,legacy),key,engine,this::readAll);
    }

    String continuationProof()throws Exception{
        // Read-only snapshot, deliberately not beforeSearch (which may restore).
        return view(null,0).continuationProof();
    }
    boolean continuationListenersLive()throws Exception{return view(null,0).continuationListenersLive();}

    /** Existing UI must never silently pick one of multiple assignments. */
    ScopedProxyRoute legacyRoute()throws Exception{
        synchronized(SourceSetup.MUTATION){
            List<ScopedRouteSlots.Entry> active=slots.read();
            if(active.size()>1)throw new IOException("Select exact source");
            if(active.isEmpty())return view(null,-1,true);
            ScopedRouteSlots.Identity id=active.get(0).identity;
            return view(id.marker,id.source,true);
        }
    }
    ScopedProxyRoute source(int source)throws Exception{
        synchronized(SourceSetup.MUTATION){
            if(source<=0)throw new IOException("Select source");
            for(ScopedRouteSlots.Entry e:slots.read())if(e.identity.source==source)return view(e.identity.marker,source);
            return view(null,source);
        }
    }
    /** One explicitly selected fresh definition; a second unresolved add is refused. */
    ScopedProxyRoute candidate()throws Exception{
        synchronized(SourceSetup.MUTATION){
            for(ScopedRouteSlots.Entry e:slots.read())if(e.identity.source==0)throw new IOException("Pending source");
            return view(null,0);
        }
    }
    List<Map<String,Object>> assigned()throws Exception{
        synchronized(SourceSetup.MUTATION){
            List<Map<String,Object>> status=new ArrayList<>();
            for(ScopedRouteSlots.Entry e:slots.read())status.add(view(e.identity.marker,e.identity.source).status());
            return status;
        }
    }
    /** Local inventory for an explicit source picker. Never sends a search.
     * Off-view lists only ordinary eligible sources, while assigned slots
     * retain their independently verified status and rollback token. */
    Map<String,Object> sourceInventory()throws Exception{
        synchronized(SourceSetup.MUTATION){
            List<Map<String,Object>> routes=assigned();
            Map<String,Object> available=view(null,0).status();
            Map<String,Object> result=new LinkedHashMap<>();
            result.put("status","off".equals(available.get("status"))?"ready":"unavailable");
            result.put("routes",routes);
            result.put("globalProxyState",ScopedProxyRoute.globalProxyState(api));
            result.put("sources",available.getOrDefault("sources",Collections.emptyList()));
            result.put("capacityAvailable",routes.size()<ScopedRouteSlots.MAX&&routes.stream().allMatch(r->"active".equals(r.get("status")))&&
                "off".equals(available.get("status")));
            return result;
        }
    }
    Map<String,Object> sourceStatus(int source)throws Exception{
        synchronized(SourceSetup.MUTATION){
            Map<String,Object> result=source(source).explicitStatus();
            List<Map<String,Object>> routes=assigned();
            boolean allReady=routes.stream().allMatch(r->"active".equals(r.get("status")));
            result.put("allRoutesReady",allReady);
            result.put("capacityAvailable",routes.size()<ScopedRouteSlots.MAX&&allReady);
            return result;
        }
    }
    /** User-facing rollback requires the exact current durable selection token,
     * not only a source integer that Prowlarr might reuse. Pending/provisional
     * slots can be recovered through the same exact selection. */
    Map<String,Object> revert(int source,String selection,boolean confirmed)throws Exception{
        synchronized(SourceSetup.MUTATION){
            ScopedRouteSlots.Identity id=null;
            for(ScopedRouteSlots.Entry e:slots.read())if(e.identity.source==source)id=e.identity;
            if(id==null)return ScopedProxyRoute.unavailable(false);
            ScopedProxyRoute route=view(id.marker,id.source);
            Map<String,Object> state=route.status();
            if(!confirmed||selection==null||!selection.equals(state.get("revertSelection"))||
                !Boolean.TRUE.equals(state.get("canRevert"))){
                state.put("notice","Подтвердите точный выбранный профиль.");
                return state;
            }
            return route.revert(true);
        }
    }
    /** Global parser traffic is gated on every known journal. If cleanup
     * restores one route, do not retry the same external request on any other. */
    ScopedProxyRoute.SearchGuard beforeSearch(){
        synchronized(SourceSetup.MUTATION){
            try{
                boolean restored=false;
                for(ScopedRouteSlots.Entry e:slots.read()){
                    ScopedProxyRoute.SearchGuard guard=view(e.identity.marker,e.identity.source).beforeSearch();
                    if(guard==ScopedProxyRoute.SearchGuard.PENDING)return guard;
                    restored|=guard==ScopedProxyRoute.SearchGuard.RESTORED;
                }
                return restored?ScopedProxyRoute.SearchGuard.RESTORED:ScopedProxyRoute.SearchGuard.READY;
            }catch(Exception e){return ScopedProxyRoute.SearchGuard.PENDING;}
        }
    }
    /** Global user stop / shutdown. One slot retains the historical response.
     * Multiple slots are attempted independently; external profiles stay intact. */
    Map<String,Object> stopManaged()throws Exception{
        synchronized(SourceSetup.MUTATION){
            List<ScopedRouteSlots.Entry> entries=slots.read();
            if(entries.size()<=1)return legacyRoute().stopEmbedded(true);
            boolean stopped=true;
            // Stop every managed listener first, even if local API is down.
            for(ScopedRouteSlots.Entry e:entries)if(!e.identity.username.isEmpty()){
                try{
                    if(engine!=null){engine.stop(e.identity.marker);if(engine.current(e.identity.marker)!=null)stopped=false;}
                    else stopped=false;
                }catch(Exception failure){stopped=false;}
            }
            for(ScopedRouteSlots.Entry e:entries)if(!e.identity.username.isEmpty()){
                try{view(e.identity.marker,e.identity.source).revert(true);}catch(Exception ignored){}
            }
            List<ScopedRouteSlots.Entry> remaining=slots.read();
            Map<String,Object> report=new LinkedHashMap<>();
            report.put("status",remaining.isEmpty()?"off":"pending");
            report.put("engineStopped",stopped);report.put("hasProfile",!remaining.isEmpty());
            report.put("canRevert",false); // source-specific confirmation required
            report.put("remaining",remaining.size());report.put("message",remaining.isEmpty()?
                "Встроенные профили сняты.":"Некоторые профили остались; проверьте каждый источник.");
            return report;
        }
    }
}
