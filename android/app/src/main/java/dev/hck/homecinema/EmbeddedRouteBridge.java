package dev.hck.homecinema;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import java.util.Map;

/** Android adapter boundary. The native engine installs a narrow interface
 * at process creation; no reflection, shell, Activity reference or UI secret. */
final class EmbeddedRouteBridge {
    private static volatile ScopedProxyRoute.EmbeddedEngine engine;
    private EmbeddedRouteBridge(){}
    static void installEngine(Context context){
        final Context app=context.getApplicationContext();
        engine=new ScopedProxyRoute.EmbeddedEngine(){
            public ScopedProxyRoute.Lease start(int profile,String host)throws Exception{
                return convert(EmbeddedByeDpi.start(app,profile,host));
            }
            public ScopedProxyRoute.Lease current(){return convert(EmbeddedByeDpi.lease());}
            public ScopedProxyRoute.Lease usableForSearch(){return convert(EmbeddedByeDpi.usableForSearch());}
            public void stop(){EmbeddedByeDpi.stop();}
            public ScopedProxyRoute.Lease start(String marker,int profile,String host)throws Exception{
                return convert(EmbeddedByeDpi.startManaged(app,marker,profile,host));
            }
            public ScopedProxyRoute.Lease current(String marker)throws Exception{
                return convert(EmbeddedByeDpi.managedLease(marker));
            }
            public ScopedProxyRoute.Lease peek(String marker)throws Exception{
                return convert(EmbeddedByeDpi.managedPeek(marker));
            }
            public ScopedProxyRoute.Lease usableForSearch(String marker)throws Exception{
                return current(marker); // stable managed listener; pool enforces live child/epoch on connect
            }
            public void stop(String marker)throws Exception{EmbeddedByeDpi.stopManaged(marker);}
            private ScopedProxyRoute.Lease convert(EmbeddedByeDpi.Lease l){
                return l==null?null:new ScopedProxyRoute.Lease(l.port,l.profile,l.username,l.password,l.host);
            }
        };
    }
    static SharedPreferences journal(Context context){
        return context.getApplicationContext().getSharedPreferences("node01_scoped_proxy",Context.MODE_PRIVATE);
    }
    static ScopedProxyRoute route(Context context,SharedPreferences config)throws Exception{
        if(!Hub.parserReady())throw new IOException("Local parser unavailable");
        return localCoordinator(context,config).legacyRoute();
    }
    static ScopedProxyRoute selectedRoute(Context context,SharedPreferences config,int source,boolean exact)throws Exception{
        if(!Hub.parserReady())throw new IOException("Local parser unavailable");
        return exact?localCoordinator(context,config).source(source):route(context,config);
    }
    static ScopedProxyRoute candidateRoute(Context context,SharedPreferences config)throws Exception{
        if(!Hub.parserReady())throw new IOException("Local parser unavailable");
        return localCoordinator(context,config).candidate();
    }
    static Map<String,Object> sourceInventory(Context context,SharedPreferences config)throws Exception{
        if(!Hub.parserReady())throw new IOException("Local parser unavailable");
        return localCoordinator(context,config).sourceInventory();
    }
    static Map<String,Object> sourceStatus(Context context,SharedPreferences config,int source)throws Exception{
        if(!Hub.parserReady())throw new IOException("Local parser unavailable");
        return localCoordinator(context,config).sourceStatus(source);
    }
    static Map<String,Object> revertSelected(Context context,SharedPreferences config,int source,String token,boolean confirmed)throws Exception{
        if(!Hub.parserReady())throw new IOException("Local parser unavailable");
        return localCoordinator(context,config).revert(source,token,confirmed);
    }
    private static ScopedMultiRoute localCoordinator(Context context,SharedPreferences config)throws Exception{
        final SharedPreferences state=journal(context);
        String apiKey=config.getString("managedParserKey","");
        return new ScopedMultiRoute(new ScopedProxyRoute.HttpApi(ManagedRuntime.BASE,apiKey),new ScopedRouteSlots.Store(){
            public String read(){return state.getString("journal","");}
            public void write(String value)throws IOException{
                SharedPreferences.Editor editor=state.edit();
                if(value.isEmpty())editor.remove("journal");else editor.putString("journal",value);
                if(!editor.commit())throw new IOException("Journal not saved");
            }
        },apiKey,engine);
    }
    static boolean continuationDirect(Context context){
        try{return journal(context).getString("journal","").isEmpty();}
        catch(Exception ignored){return false;}
    }
    static ParserSearch.RoutePolicy continuationManaged(Context context,SharedPreferences config){
        try{
            SharedPreferences state=journal(context);
            final String original=state.getString("journal",""),key=config.getString("managedParserKey","");
            if(original.isEmpty())return null;
            ScopedRouteSlots.Store store=new ScopedRouteSlots.Store(){
                public String read()throws IOException{
                    String value=state.getString("journal","");
                    if(!original.equals(value))throw new IOException("Route changed");
                    return value;
                }
                public void write(String value)throws IOException{throw new IOException("Read only");}
            };
            ScopedProxyRoute.EmbeddedEngine currentEngine=engine;
            if(currentEngine==null)return null;
            ScopedMultiRoute observer=new ScopedMultiRoute(new ScopedProxyRoute.HttpApi(ManagedRuntime.BASE,key),store,key,currentEngine);
            ParserSearch.RoutePolicy policy=new ParserSearch.RoutePolicy(){
                public boolean live(){
                    try{return engine==currentEngine&&Hub.parserReady()&&original.equals(state.getString("journal",""))&&
                        key.equals(config.getString("managedParserKey",""))&&observer.continuationListenersLive();}
                    catch(Exception stopped){return false;}
                }
                public String snapshot(String base,String currentKey){
                    if(!ManagedRuntime.BASE.equals(base)||!key.equals(currentKey)||!live())return null;
                    try{
                        ScopedMultiRoute snapshot=new ScopedMultiRoute(new ScopedProxyRoute.HttpApi(base,currentKey,
                            dev.hck.diag.ReadBudget.deadline(1500)),store,currentKey,currentEngine);
                        String proof=snapshot.continuationProof();
                        return live()?proof:null;
                    }catch(Exception uncertain){return null;}
                }
            };
            return policy.live()?policy:null;
        }catch(Exception uncertain){return null;}
    }
    static ScopedProxyRoute.SearchGuard beforeSearch(Context context,SharedPreferences config){
        synchronized(SourceSetup.MUTATION){
            try{
                if(journal(context).getString("journal","").isEmpty())return ScopedProxyRoute.SearchGuard.READY;
                if(!Hub.parserReady())return ScopedProxyRoute.SearchGuard.PENDING;
                return localCoordinator(context,config).beforeSearch();
            }catch(Exception e){return ScopedProxyRoute.SearchGuard.PENDING;}
        }
    }
    /** Hub owns the lifetime, not an Activity. Stop before shutting down the
     * local parser; if it is absent, keep the journal for the next start. */
    static void stopForShutdown(Context context,SharedPreferences config,boolean parserReady){
        synchronized(SourceSetup.MUTATION){
            try{
                if(parserReady&&!journal(context).getString("journal","").isEmpty()){
                    Map<String,Object> out=localCoordinator(context,config).stopManaged();
                    if(Boolean.TRUE.equals(out.get("engineStopped")))return;
                }
            }catch(Exception ignored){}
            try{EmbeddedByeDpi.stop();}catch(RuntimeException ignored){}
        }
    }
    static Map<String,Object> unavailable(Context context){
        boolean pending=true;
        try{pending=!journal(context).getString("journal","").isEmpty();}catch(Exception ignored){}
        return ScopedProxyRoute.unavailable(pending);
    }
    /** Invoke from explicit user Stop, on a worker thread. If Prowlarr or the
     * journal is unavailable, stop the process anyway; never silently rewrite
     * unknown routes. The durable profile may then require explicit recovery. */
    static Map<String,Object> stop(Context context,SharedPreferences config){
        synchronized(SourceSetup.MUTATION){
            try{
                if(!Hub.parserReady())throw new IOException("Local parser unavailable");
                return localCoordinator(context,config).stopManaged();
            }
            catch(Exception unavailable){
                boolean stopped=true;
                try{ScopedProxyRoute.EmbeddedEngine e=engine;if(e!=null){e.stop();if(e.current()!=null)stopped=false;}}
                catch(Exception e){stopped=false;}
                Map<String,Object> out=unavailable(context);
                out.put("engineStopped",stopped);
                out.put("notice",stopped?"Процесс остановлен. Состояние профиля Prowlarr не подтверждено; проверьте и откатите его после восстановления API.":
                    "Не удалось подтвердить остановку встроенного процесса и состояние профиля.");
                return out;
            }
        }
    }
}
