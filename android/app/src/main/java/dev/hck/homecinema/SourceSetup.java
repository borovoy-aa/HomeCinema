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
    static final Object MUTATION=new Object(); // Shared by scoped proxy transactions.
    // Historical cinema-source preset. Resolve only official public Prowlarr definitions
    // and never bundle third-party URLs, credentials or media.
    static final String[] STARTER_NAMES={"RuTor","NoNaMe Club","BigFANGroup"};
    private static final String[][] STARTER_ALIASES={
        {"rutor"},{"nnmclub","nonameclub"},{"bigfangroup"}
    };
    private static String normalized(String value){
        return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");
    }
    private static int starterIndex(JSONObject row){
        if(row==null||!"Cardigann".equalsIgnoreCase(row.optString("implementation")))return -1;
        String definition=normalized(row.optString("definitionName")),name=normalized(row.optString("name"));
        for(int i=0;i<STARTER_NAMES.length;i++){
            for(String alias:STARTER_ALIASES[i])
                if(alias.equals(definition)||alias.equals(name))return i;
        }
        return -1;
    }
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
                byte[] bytes=data.toString().getBytes(StandardCharsets.UTF_8);
                if(bytes.length>65536)throw new IOException("Request too large");
                c.setFixedLengthStreamingMode(bytes.length);
                try(OutputStream o=c.getOutputStream()){o.write(bytes);}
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
    private Map<String,Boolean> existing()throws Exception{return existing(new JSONArray(call("/api/v1/indexer","GET",null)));}
    private static Map<String,Boolean> existing(JSONArray rows)throws Exception{
        Map<String,Boolean> result=new HashMap<>();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row!=null)result.merge(id(row),row.optBoolean("enable"),(a,b)->a||b);
        }
        return result;
    }
    JSONArray catalog()throws Exception{
        JSONArray installed=new JSONArray(call("/api/v1/indexer","GET",null));
        Map<String,Boolean> present=existing(installed);JSONArray rows=schemas();
        Map<String,JSONObject> unique=new HashMap<>();Set<String> duplicates=new HashSet<>();
        for(int i=0;i<installed.length();i++){
            JSONObject r=installed.optJSONObject(i);if(r!=null&&unique.put(id(r),r)!=null)duplicates.add(id(r));
        }
        List<JSONObject> out=new ArrayList<>();Set<String> seen=new HashSet<>();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(!supported(row)||!seen.add(id(row)))continue;
            JSONObject item=new JSONObject().put("id",id(row)).put("name",row.getString("name"))
                .put("installed",present.containsKey(id(row))).put("enabled",Boolean.TRUE.equals(present.get(id(row))));
            String token=present.containsKey(id(row))?null:ScopedProxyRoute.candidateToken(row);
            if(token!=null)item.put("connectionSelection",token);
            if(!duplicates.contains(id(row))&&unique.containsKey(id(row))){
                SavedSourceAlternate candidate=SavedSourceAlternate.prepare(unique.get(id(row)),row);
                if(candidate!=null)item.put("reserveSourceId",candidate.source).put("reserveSelection",candidate.token);
            }
            out.add(item);
        }
        out.sort(Comparator.comparing(r->r.optString("name").toLowerCase(Locale.ROOT)));
        return new JSONArray(out);
    }
    // One finite pass over the previous cinema setup, with independent results.
    // Existing (including disabled) sources are never overwritten or re-enabled.
    String starter()throws Exception{return starter(()->false);}
    String starter(java.util.function.BooleanSupplier cancelled)throws Exception{
        synchronized(MUTATION){
            JSONArray current=new JSONArray(call("/api/v1/indexer","GET",null));
            JSONArray all=schemas();
            boolean[] present=new boolean[STARTER_NAMES.length],enabled=new boolean[STARTER_NAMES.length];
            JSONObject[] candidates=new JSONObject[STARTER_NAMES.length];
            for(int i=0;i<current.length();i++){
                JSONObject row=current.optJSONObject(i);int n=starterIndex(row);
                if(n>=0){present[n]=true;enabled[n]|=row.optBoolean("enable");}
            }
            for(int i=0;i<all.length();i++){
                JSONObject row=all.optJSONObject(i);int n=starterIndex(row);
                if(n>=0&&supported(row)&&candidates[n]==null)candidates[n]=new JSONObject(row.toString());
            }
            List<String> connected=new ArrayList<>(),disabled=new ArrayList<>(),failed=new ArrayList<>();
            for(int i=0;i<STARTER_NAMES.length;i++){
                if(cancelled.getAsBoolean()||Thread.currentThread().isInterrupted())throw new InterruptedException();
                String name=STARTER_NAMES[i];
                if(present[i]){
                    (enabled[i]?connected:disabled).add(name);continue;
                }
                if(candidates[i]==null){failed.add(name+" (нет в каталоге)");continue;}
                try{
                    saveSelected(candidates[i],()->{
                        if(cancelled.getAsBoolean()||Thread.currentThread().isInterrupted())throw new InterruptedException();
                    });
                    connected.add(name);
                }catch(InterruptedException stopped){throw stopped;}
                catch(Exception e){failed.add(name+" (не прошёл проверку)");}
            }
            String status="Основные источники: "+connected.size()+" из "+STARTER_NAMES.length+" включено";
            if(!connected.isEmpty())status+=" · "+String.join(", ",connected);
            if(!disabled.isEmpty())status+=" · Отключены: "+String.join(", ",disabled);
            if(!failed.isEmpty())status+=" · Не подключены: "+String.join(", ",failed);
            return status;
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
        saveSelected(selected);
    }
    JSONObject prepareCandidate(String requested)throws Exception{
        synchronized(MUTATION){
            if(requested==null||requested.length()>256||existing().containsKey(requested))throw new IOException("Source not available");
            JSONArray rows=schemas();
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.optJSONObject(i);
                if(supported(row)&&id(row).equals(requested)){
                    JSONObject selected=new JSONObject(row.toString());
                    prepare(selected);selected.put("tags",new JSONArray());return selected;
                }
            }
            throw new IOException("Unknown source");
        }
    }
    // A draft is selected from the fresh catalog; never accept URLs, fields,
    // credentials or a saved ID from Flutter. Refuse duplicate definitions.
    private JSONObject draftCandidate(String requested,String token)throws Exception{
        if(requested==null||requested.length()>256||existing().containsKey(requested))throw new IOException("Source not available");
        JSONObject selected=null;JSONArray rows=schemas();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row==null||!id(row).equals(requested))continue;
            if(selected!=null||!supported(row)||ScopedProxyRoute.candidateOrigin(row,token)==null)
                throw new IOException("Source changed");
            selected=new JSONObject(row.toString());
        }
        if(selected==null)throw new IOException("Unknown source");
        prepare(selected);selected.put("tags",new JSONArray());
        return selected;
    }
    interface DraftGate {void verify(JSONObject candidate,String token)throws Exception;}
    /** Prowlarr's ordinary direct Test, not an automatic continuation of the
     * Android route probe. The only possible POST is /indexer/test. No Save,
     * routes, search, or changes to TLS validation. */
    Map<String,Object> testDraft(String requested,String token,boolean confirmed,
            java.util.function.BooleanSupplier current,DraftGate gate){
        synchronized(MUTATION){
            Map<String,Object> report=new LinkedHashMap<>();
            report.put("tested",false);report.put("saved",false);report.put("testDispatched",false);
            report.put("message","Источник, обычный маршрут или сеть не подтверждены. Обновите каталог; проверка не отправлена.");
            try{
                if(!confirmed||token==null||!token.matches("[0-9a-f]{64}")||!current.getAsBoolean())return report;
                JSONObject candidate=draftCandidate(requested,token);
                gate.verify(candidate,token);
                if(!current.getAsBoolean())return report;
                report.put("testDispatched",true);
                report.put("message","Prowlarr не подтвердил источник. Источник не сохранён; повторных запросов нет. Поиск не проверен.");
                call("/api/v1/indexer/test","POST",candidate);
                // A changed definition, source added externally, network or
                // proxy configuration must not yield a stale success.
                report.put("message","Источник, маршрут или сеть изменились во время проверки. Результат не подтверждён.");
                if(!current.getAsBoolean())return report;
                JSONObject fresh=draftCandidate(requested,token);
                if(!fresh.toString().equals(candidate.toString()))return report;
                gate.verify(fresh,token);
                if(!current.getAsBoolean())return report;
                report.put("tested",true);
                report.put("message","Prowlarr подтвердил тест обычного подключения. Источник не сохранён, поиск не проверен.");
            }catch(Exception ignored){}
            return report;
        }
    }
    /** A fallback can only be the next HTTPS origin actually declared by the
     * fresh public Cardigann definition. Never use an arbitrary URL, legacy
     * URL, redirect, same host alias or a user-provided mirror. Work on a copy
     * of an unsaved candidate only; no existing settings or secrets changed. */
    static JSONObject alternateCandidate(JSONObject selected,String primaryToken)throws Exception{
        if(selected==null||selected.has("id")||!selected.optBoolean("enable")||
            selected.optJSONArray("tags")==null||selected.optJSONArray("tags").length()!=0)return null;
        String primary=ScopedProxyRoute.candidateOrigin(selected,primaryToken);
        JSONArray urls=selected.optJSONArray("indexerUrls");
        if(primary==null||urls==null||urls.length()>64)return null;
        JSONObject candidate=new JSONObject(selected.toString());
        JSONArray fields=candidate.getJSONArray("fields");
        JSONObject base=null;
        for(int n=0;n<fields.length();n++){
            JSONObject field=fields.getJSONObject(n);
            if(!"baseUrl".equals(field.optString("name")))continue;
            if(base!=null)return null;
            base=field;
        }
        if(base==null)return null;
        for(int i=0;i<urls.length();i++){
            Object raw=urls.opt(i);if(!(raw instanceof String)||((String)raw).length()>1024)continue;
            base.put("value",raw);
            String alternativeToken=ScopedProxyRoute.candidateToken(candidate);
            String alternative=ScopedProxyRoute.candidateOrigin(candidate,alternativeToken);
            if(alternative!=null&&!primary.equals(alternative))return candidate;
        }
        return null;
    }
    static String candidateAddress(JSONObject selected)throws Exception{
        JSONArray fields=selected.getJSONArray("fields");
        for(int n=0;n<fields.length();n++){
            JSONObject field=fields.getJSONObject(n);
            if("baseUrl".equals(field.optString("name"))){Object value=field.opt("value");return value instanceof String?(String)value:null;}
        }
        return null;
    }
    interface SaveGate {void verify()throws Exception;}
    void addPrepared(JSONObject selected,String token)throws Exception{
        addPrepared(selected,token,()->{});
    }
    void addPrepared(JSONObject selected,String token,SaveGate gate)throws Exception{
        synchronized(MUTATION){
            if(ScopedProxyRoute.candidateOrigin(selected,token)==null)throw new IOException("Source changed");
            saveSelected(new JSONObject(selected.toString()),gate);
        }
    }
    private SavedSourceAlternate savedAlternate(int source,String selection,SaveGate routeGate)throws Exception{
        JSONObject about=new JSONObject(call("/api/v1/system/status","GET",null));
        if(!"Prowlarr".equalsIgnoreCase(about.optString("appName"))||!ScopedProxyRoute.VERSION.equals(about.optString("version")))return null;
        JSONArray rows=new JSONArray(call("/api/v1/indexer","GET",null));JSONObject selected=null;
        if(rows.length()>512)return null;
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.getJSONObject(i);
            if(ScopedProxyRoute.positive(row.opt("id"),Integer.MAX_VALUE)==source){
                if(selected!=null)return null;selected=row;
            }
        }
        if(selected==null)return null;
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.getJSONObject(i);
            if(row!=selected&&id(row).equals(id(selected)))return null;
        }
        // The default path permits no proxy. Production may explicitly prove
        // other owned, tagged routes are isolated from this default Test.
        if(routeGate==null){
            if(new JSONArray(call("/api/v1/indexerproxy","GET",null)).length()!=0)return null;
        }else routeGate.verify();
        JSONArray status=new JSONArray(call("/api/v1/indexerstatus","GET",null));
        if(status.length()>1024)return null;
        for(int i=0;i<status.length();i++){
            JSONObject st=status.getJSONObject(i);
            if(ScopedProxyRoute.positive(st.opt("indexerId"),Integer.MAX_VALUE)==0)return null;
            if(ScopedProxyRoute.positive(st.opt("indexerId"),Integer.MAX_VALUE)==source&&!st.isNull("disabledTill")&&
                java.time.Instant.parse(st.getString("disabledTill")).isAfter(java.time.Instant.now()))return null;
        }
        JSONArray all=schemas();JSONObject schema=null;
        for(int i=0;i<all.length();i++){
            JSONObject row=all.getJSONObject(i);
            if(id(row).equals(id(selected))){if(schema!=null)return null;schema=row;}
        }
        SavedSourceAlternate candidate=SavedSourceAlternate.prepare(selected,schema);
        return candidate!=null&&candidate.token.equals(selection)?candidate:null;
    }
    interface AlternateConnection {SourceRouteChoice.Result check(String host);}
    Map<String,Object> diagnoseSavedAlternate(int source,String token,boolean confirmed,
            java.util.function.BooleanSupplier current,AlternateConnection connection)throws Exception{
        return diagnoseSavedAlternate(source,token,confirmed,current,connection,null);
    }
    Map<String,Object> diagnoseSavedAlternate(int source,String token,boolean confirmed,
            java.util.function.BooleanSupplier current,AlternateConnection connection,SaveGate routeGate)throws Exception{
        synchronized(MUTATION){
            Map<String,Object> result=new LinkedHashMap<>();
            result.put("tested",false);result.put("saved",false);
            result.put("message","Источник, его настройки или сеть не подтверждены. Обновите каталог.");
            if(!confirmed||source<=0||token==null||!token.matches("[0-9a-f]{64}")||!current.getAsBoolean())return result;
            SavedSourceAlternate candidate=savedAlternate(source,token,routeGate);
            if(candidate==null||!current.getAsBoolean()){result.put("message","Источник или сеть изменились. Обновите каталог.");return result;}
            SourceRouteChoice.Result primary=connection.check(candidate.primaryHost);
            if(!current.getAsBoolean())return result;
            result.put("message",primary.ready()?"Основной адрес отвечает по TLS. Резерв не нужен для этой проверки; поиск не подтверждён.":primary.message());
            if(!primary.canCheckDeclaredAlternate())return result;
            candidate=savedAlternate(source,token,routeGate);
            if(candidate==null||!current.getAsBoolean()){result.put("message","Источник или сеть изменились. Обновите каталог.");return result;}
            String primaryReason=primary.message();
            SourceRouteChoice.Result alternate=connection.check(candidate.alternateHost);
            result.put("message",alternate.message());
            if(!current.getAsBoolean()){result.put("message","Сеть изменилась. Результат не подтверждён.");return result;}
            if(!alternate.ready())return result;
            candidate=savedAlternate(source,token,routeGate);
            if(candidate==null||!current.getAsBoolean()){result.put("message","Источник или сеть изменились. Обновите каталог.");return result;}
            // Default unsaved definition: choose a local app profile, never
            // reuse the saved resource or its settings.
            JSONArray profiles=new JSONArray(call("/api/v1/appprofile","GET",null));
            int profile=profiles.length()>0?ScopedProxyRoute.positive(profiles.getJSONObject(0).opt("id"),Integer.MAX_VALUE):0;
            if(profile==0||!current.getAsBoolean()){result.put("message","Локальный профиль или сеть не подтверждены. Тест не запущен.");return result;}
            JSONObject payload=candidate.testPayload(profile);
            if(routeGate!=null)routeGate.verify();
            if(!current.getAsBoolean())return result;
            try{call("/api/v1/indexer/test","POST",payload);}
            catch(Exception failed){
                result.put("message","Prowlarr не подтвердил резервный адрес. Повторных запросов или изменений нет.");return result;
            }
            if(!current.getAsBoolean()||savedAlternate(source,token,routeGate)==null||!current.getAsBoolean()){
                result.put("message","Сеть или источник изменились во время проверки. Результат не подтверждён.");return result;
            }
            result.put("tested",true);result.put("address",candidate.alternate);
            result.put("message",primaryReason+" Prowlarr проверил резервный адрес с настройками по умолчанию. Сохранённый источник не изменён, поиск не проверен.");
            return result;
        }
    }

    private void prepare(JSONObject selected)throws Exception{
        String requested=id(selected);
        if(existing().containsKey(requested))throw new IOException("Already added");
        selected.remove("id");selected.put("enable",true);
        int priority=selected.optInt("priority");if(priority<1||priority>50)selected.put("priority",25);
        if(selected.optInt("appProfileId")<1){
            JSONArray profiles=new JSONArray(call("/api/v1/appprofile","GET",null));
            if(profiles.length()==0||profiles.getJSONObject(0).optInt("id")<1)throw new IOException("No profile");
            selected.put("appProfileId",profiles.getJSONObject(0).getInt("id"));
        }
    }
    private void saveSelected(JSONObject selected)throws Exception{saveSelected(selected,()->{});}
    private void saveSelected(JSONObject selected,SaveGate gate)throws Exception{
        String requested=id(selected);prepare(selected);gate.verify();
        // Never save an untested source. For credentials or extra configuration
        // the caller offers Prowlarr's full UI, without trying to bypass challenges.
        call("/api/v1/indexer/test","POST",selected);
        if(existing().containsKey(requested))throw new IOException("Already added");
        gate.verify();
        call("/api/v1/indexer","POST",selected);
    }
}
