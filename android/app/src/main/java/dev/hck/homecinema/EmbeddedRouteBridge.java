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
    static void installEngine(ScopedProxyRoute.EmbeddedEngine value){engine=value;}
    static SharedPreferences journal(Context context){
        return context.getApplicationContext().getSharedPreferences("node01_scoped_proxy",Context.MODE_PRIVATE);
    }
    static ScopedProxyRoute route(Context context,SharedPreferences config)throws Exception{
        if(!Hub.parserReady())throw new IOException("Local parser unavailable");
        final SharedPreferences state=journal(context);
        String apiKey=config.getString("managedParserKey","");
        return new ScopedProxyRoute(new ScopedProxyRoute.HttpApi(ManagedRuntime.BASE,apiKey),new ScopedProxyRoute.Store(){
            public String read(){return state.getString("journal","");}
            public void write(String value)throws IOException{
                SharedPreferences.Editor editor=state.edit();
                if(value.isEmpty())editor.remove("journal");else editor.putString("journal",value);
                if(!editor.commit())throw new IOException("Journal not saved");
            }
        },apiKey,engine);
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
            try{return route(context,config).stopEmbedded(true);}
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
