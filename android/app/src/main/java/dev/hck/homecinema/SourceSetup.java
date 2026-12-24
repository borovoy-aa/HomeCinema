package dev.hck.homecinema;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;
import dev.hck.diag.ReadBudget;

// User-selected public torrent definitions. Prowlarr owns credentials,
// validation and storage; never expose its API key or schema fields to Flutter.
final class SourceSetup {
    private final String base,key;
    private static final Object MUTATION=new Object();
    static final String STARTER="Cardigann|internetarchive";
    SourceSetup(String base,String key){this.base=base;this.key=key;}
    private String call(String path,String method,JSONObject data)throws Exception{
        HttpURLConnection c=(HttpURLConnection)new URL(base+path).openConnection(Proxy.NO_PROXY);
        int timeout=data==null?10000:25000;
        long deadline=ReadBudget.deadline(timeout);
        c.setRequestMethod(method);c.setConnectTimeout(3000);c.setReadTimeout(timeout);
        c.setInstanceFollowRedirects(false);c.setRequestProperty("X-Api-Key",key);
        try{
            if(data!=null){
                c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");
                try(OutputStream o=c.getOutputStream()){o.write(data.toString().getBytes(StandardCharsets.UTF_8));}
            }
            int code=c.getResponseCode();
            if(code<200||code>=300)throw new IOException("HTTP "+code);
            return ReadBudget.text(c.getInputStream(),16*1024*1024,deadline);
        }finally{c.disconnect();}
    }
    static String id(JSONObject item){
        return item.optString("implementation")+"|"+item.optString("definitionName");
    }
    static boolean supported(JSONObject item){
        return item!=null&&"torrent".equalsIgnoreCase(item.optString("protocol"))
            &&"public".equalsIgnoreCase(item.optString("privacy"))&&item.optBoolean("supportsSearch")
            &&!item.optString("name").isEmpty()&&!item.optString("implementation").isEmpty()
            &&!item.optString("definitionName").isEmpty();
    }
    private JSONArray schemas()throws Exception{return new JSONArray(call("/api/v1/indexer/schema","GET",null));}
    private Map<String,Boolean> existing()throws Exception{
        Map<String,Boolean> result=new HashMap<>();
        JSONArray rows=new JSONArray(call("/api/v1/indexer","GET",null));
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row!=null)result.merge(id(row),row.optBoolean("enable"),(a,b)->a||b);
        }
        return result;
    }
    JSONArray catalog()throws Exception{
        Map<String,Boolean> present=existing();JSONArray rows=schemas();
        List<JSONObject> out=new ArrayList<>();Set<String> seen=new HashSet<>();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(!supported(row)||!seen.add(id(row)))continue;
            out.add(new JSONObject().put("id",id(row)).put("name",row.getString("name"))
                .put("installed",present.containsKey(id(row))).put("enabled",Boolean.TRUE.equals(present.get(id(row)))));
        }
        out.sort(Comparator.comparing(r->r.optString("name").toLowerCase(Locale.ROOT)));
        return new JSONArray(out);
    }
    // Only the public, explicitly identified archive definition is a starter.
    // Never replace user settings, enable private sources or retry indefinitely.
    boolean starter()throws Exception{
        synchronized(MUTATION){
            if(!existing().isEmpty())return false;
            addLocked(STARTER);
            return true;
        }
    }
    void add(String requested)throws Exception{
        synchronized(MUTATION){addLocked(requested);}
    }
    private void addLocked(String requested)throws Exception{
        if(requested==null||requested.length()>256)throw new IOException("Invalid source");
        if(existing().containsKey(requested))throw new IOException("Already added");
        JSONArray rows=schemas();JSONObject selected=null;
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(supported(row)&&id(row).equals(requested)){selected=new JSONObject(row.toString());break;}
        }
        if(selected==null)throw new IOException("Unknown source");
        selected.remove("id");selected.put("enable",true);
        int priority=selected.optInt("priority");if(priority<1||priority>50)selected.put("priority",25);
        if(selected.optInt("appProfileId")<1){
            JSONArray profiles=new JSONArray(call("/api/v1/appprofile","GET",null));
            if(profiles.length()==0||profiles.getJSONObject(0).optInt("id")<1)throw new IOException("No profile");
            selected.put("appProfileId",profiles.getJSONObject(0).getInt("id"));
        }
        // Never save an untested source. For credentials or extra configuration
        // the caller offers Prowlarr's full UI, without trying to bypass challenges.
        call("/api/v1/indexer/test","POST",selected);
        if(existing().containsKey(requested))throw new IOException("Already added");
        call("/api/v1/indexer","POST",selected);
    }
}
