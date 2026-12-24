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
    static JSONObject fetch(String base,String path,String query)throws Exception{
        if(!ROUTES.contains(path)||query!=null&&(query.length()>4096||query.indexOf('#')>=0||query.indexOf('\r')>=0||query.indexOf('\n')>=0))throw new IOException("Route denied");
        if(query!=null)for(String part:query.split("&")){
            String name=URLDecoder.decode(part.split("=",2)[0],"UTF-8").toLowerCase(Locale.ROOT);
            if(Arrays.asList("url","uri","host","proxy","link","callback").contains(name))throw new IOException("Destination denied");
        }
        if(!IN_FLIGHT.tryAcquire())throw new Busy();
        long deadline=ReadBudget.deadline(23000);
        HttpURLConnection c=null;
        try{
            c=(HttpURLConnection)new URL(base+path+(query==null||query.isEmpty()?"":"?"+query)).openConnection(Proxy.NO_PROXY);
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(2000);c.setReadTimeout(23000);
            if(c.getResponseCode()!=200)throw new IOException("Online unavailable");
            String type=Objects.toString(c.getContentType(),"text/plain").split(";",2)[0].trim().toLowerCase(Locale.ROOT);
            if(!TYPES.contains(type))throw new IOException("Unsupported MIME");
            String body=ReadBudget.text(c.getInputStream(),2*1024*1024,deadline);
            // Redirect only the server's own explicit origin; external source links
            // remain external and are subject to the TV player's ordinary policy.
            for(String origin:new String[]{base,"http://127.0.0.1:19118","http://localhost:19118"}){
                body=body.replace(origin+"/",LOCAL+"/").replace(origin.replace("/","\\/")+"\\/",LOCAL.replace("/","\\/")+"\\/");
            }
            return new JSONObject().put("mime",type).put("body",body);
        }finally{if(c!=null)c.disconnect();IN_FLIGHT.release();}
    }
}
