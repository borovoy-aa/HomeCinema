package dev.hck.homecinema;
import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;
import dev.hck.diag.ReadBudget;

// A paired TV may request fixed metadata/UI routes only. Never proxy
// arbitrary destinations, media streams, authentication or remote control.
final class OnlineRelay {
    static final Set<String> ROUTES=new HashSet<>(Arrays.asList(
        "/online.js","/externalids","/lite/withsearch","/lifeevents","/lite/events",
        "/lite/vkmovie","/lite/rutubemovie","/lite/rutubemovie/play"));
    static final Set<String> TYPES=new HashSet<>(Arrays.asList("application/javascript","text/javascript",
        "application/json","text/html","text/plain"));
    private static final java.util.concurrent.Semaphore IN_FLIGHT=new java.util.concurrent.Semaphore(4);
    private static final String LOCAL="http://localhost/hc-online";
    static final class Busy extends IOException {}
    // Lampac's documented local-request authentication. Only our owned
    // loopback connection gets this header, after the gateway authenticates TV.
    // Never accept it from a client or place it in a URL/response.
    static boolean validLocalAccess(String access){return access!=null&&access.matches("[0-9a-f]{64}");}
    static void verifySession(String base,String access)throws Exception{
        // No actual film/IDs: this protected metadata endpoint returns a local
        // empty result. Anonymous online.js alone does not prove authorization.
        JSONObject response=fetch(base,"/externalids","serial=0",access,3000);
        JSONObject metadata=new JSONObject(response.getString("body"));
        if(metadata.optBoolean("accsdb")||!metadata.has("kinopoisk_id")
            ||!"0".equals(metadata.optString("kinopoisk_id")))throw new IOException("Online local session unavailable");
    }
    static JSONObject fetch(String base,String path,String query,String access)throws Exception{
        return fetch(base,path,query,access,23000);
    }
    private static JSONObject fetch(String base,String path,String query,String access,int timeout)throws Exception{
        // Credentials may only be sent to the fixed local service. The port
        // is parameterized solely for isolated protocol fixtures.
        if(base==null||!base.matches("http://127\\.0\\.0\\.1:[0-9]{1,5}")||!validLocalAccess(access))
            throw new IOException("Online local session unavailable");
        if(!ROUTES.contains(path)||query!=null&&(query.length()>4096||query.indexOf('#')>=0||query.indexOf('\r')>=0||query.indexOf('\n')>=0))throw new IOException("Route denied");
        if(query!=null)for(String part:query.split("&")){
            String name=URLDecoder.decode(part.split("=",2)[0],"UTF-8").toLowerCase(Locale.ROOT);
            if(Arrays.asList("url","uri","host","proxy","link","callback").contains(name))throw new IOException("Destination denied");
        }
        if(!IN_FLIGHT.tryAcquire())throw new Busy();
        long deadline=ReadBudget.deadline(timeout);
        HttpURLConnection c=null;
        try{
            c=(HttpURLConnection)new URL(base+path+(query==null||query.isEmpty()?"":"?"+query)).openConnection(Proxy.NO_PROXY);
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(2000);c.setReadTimeout(timeout);
            c.setRequestProperty("lcrqpasswd",access);
            if(c.getResponseCode()!=200)throw new IOException("Online unavailable");
            String type=Objects.toString(c.getContentType(),"text/plain").split(";",2)[0].trim().toLowerCase(Locale.ROOT);
            if(!TYPES.contains(type))throw new IOException("Unsupported MIME");
            String body=ReadBudget.text(c.getInputStream(),2*1024*1024,deadline);
            // A mismatched local password is an HTTP 200 upstream; never
            // relay it as a successful request or disclose local credentials.
            if(body.contains(access)||"error passwd".equals(body.trim())||"listen.localhost".equals(body.trim()))
                throw new IOException("Online local session unavailable");
            if("application/json".equals(type)&&body.contains("\"accsdb\"")&&body.trim().startsWith("{")){
                // Lampac also uses accsdb=true for legitimate no-results
                // messages, so reject only actual access-denied shapes.
                JSONObject response=new JSONObject(body);
                String msg=response.optString("msg");
                if(response.optBoolean("accsdb")&&(msg.contains("Добавьте ")&&msg.contains(" в init.conf")
                    ||msg.equals("Войдите в аккаунт - настройки, синхронизация")))
                    throw new IOException("Online local session unavailable");
            }
            // Pinned Rutube /play returns video_balancer.m3u8. Preserve that
            // known format for extensionless links; never infer provider access,
            // rewrite their URL or relay binary media.
            if ("/lite/rutubemovie/play".equals(path)&&body.trim().startsWith("{")){
                JSONObject response=new JSONObject(body);
                Object url=response.opt("url");
                if(url instanceof String&&!((String)url).isEmpty()){
                    response.put("node01_media_format","hls");
                    body=response.toString();
                }
            }
            // Redirect only the server's own explicit origin; external source links
            // remain external and are subject to the TV player's ordinary policy.
            for(String origin:new String[]{base,"http://127.0.0.1:19118","http://localhost:19118"}){
                body=body.replace(origin+"/",LOCAL+"/").replace(origin.replace("/","\\/")+"\\/",LOCAL.replace("/","\\/")+"\\/");
            }
            return new JSONObject().put("mime",type).put("body",body);
        }finally{if(c!=null)c.disconnect();IN_FLIGHT.release();}
    }
}
