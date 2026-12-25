package dev.hck.homecinema;

import dev.hck.diag.ReadBudget;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

/** One explicitly selected local SOCKS5 profile, owned by NODE01 via an
 * unpredictable tag and provider name. No global proxy or full indexer PUT.
 * All remote mutations are preceded by a durable intent and checked afterwards.
 * Prowlarr has no cross-request compare-and-swap: refuse unexpected ownership
 * or membership on readback, and never retry/overwrite another user's changes. */
final class ScopedProxyRoute {
    static final String VERSION="3.1.0.5799";
    private static final String PREFIX="node01-socks5-";
    private static final String V="/api/v1/";
    private static final String TAG=V+"tag",DETAIL=TAG+"/detail",INDEX=V+"indexer",PROXY=V+"indexerproxy";
    private static final String MARKER=PREFIX+"[0-9a-f]{32}";
    interface Api {String request(String method,String path,JSONObject body)throws Exception;}
    interface Store {String read()throws Exception;void write(String value)throws Exception;}
    private final Api api;
    private final Store store;
    private final String binding;
    ScopedProxyRoute(Api api,Store store,String parserKey)throws Exception{
        if(parserKey==null||!parserKey.matches("[0-9a-fA-F]{32}"))throw new IOException("Local API key");
        this.api=api;this.store=store;binding=hash(parserKey);
    }
    static int positive(Object raw,int max){
        if(!(raw instanceof Number))return 0;
        Number value=(Number)raw;long n=value.longValue();
        return n>0&&n<=max&&value.doubleValue()==n?(int)n:0;
    }
    private static int id(JSONObject row)throws Exception{
        int id=positive(row.opt("id"),Integer.MAX_VALUE);
        if(id==0)throw new IOException("Invalid id");return id;
    }
    private static int boundInt(JSONObject row,String key,int max,boolean zeroAllowed)throws Exception{
        Object raw=row.opt(key);
        if(zeroAllowed&&raw instanceof Number&&((Number)raw).doubleValue()==0)return 0;
        int i=positive(raw,max);if(i==0)throw new IOException("Invalid "+key);return i;
    }
    private static String str(JSONObject o,String name,int max)throws Exception{
        Object value=o.opt(name);
        if(!(value instanceof String)||((String)value).length()>max)throw new IOException("Invalid string");
        return (String)value;
    }
    private static String hash(String value)throws Exception{
        byte[] data=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder out=new StringBuilder(64);for(byte b:data)out.append(String.format(Locale.ROOT,"%02x",b&255));
        return out.toString();
    }
    static final class Conflict extends IOException {Conflict(){super("Ownership conflict");}}
    static final class Refused extends IOException {Refused(){super("Scope refused");}}

    /** Never accepts a caller-supplied proxy host or API destination. */
    static final class HttpApi implements Api {
        private final String base,key;
        HttpApi(String base,String key)throws Exception{
            if(base==null||!base.matches("http://127\\.0\\.0\\.1:[1-9][0-9]{0,4}")||
                positive(new URI(base).getPort(),65535)==0||key==null||!key.matches("[0-9a-fA-F]{32}"))throw new IOException("Local API required");
            this.base=base;this.key=key;
        }
        @Override public String request(String method,String path,JSONObject body)throws Exception{
            boolean valid="GET".equals(method)&&(path.equals(V+"system/status")||path.equals(TAG)||path.equals(DETAIL)||path.equals(INDEX)||path.equals(PROXY))
                ||"POST".equals(method)&&(path.equals(TAG)||path.equals(PROXY))
                ||"PUT".equals(method)&&path.equals(INDEX+"/bulk")
                ||"DELETE".equals(method)&&(path.matches(PROXY+"/[1-9][0-9]{0,9}")||path.matches(TAG+"/[1-9][0-9]{0,9}"));
            if(!valid||(("POST".equals(method)||"PUT".equals(method))!=(body!=null)))throw new IOException("Invalid local request");
            HttpURLConnection c=(HttpURLConnection)new URL(base+path).openConnection(java.net.Proxy.NO_PROXY);
            boolean mutate=!"GET".equals(method);int timeout=mutate?25000:5000;
            c.setConnectTimeout(2000);c.setReadTimeout(timeout);c.setRequestMethod(method);
            c.setInstanceFollowRedirects(false);c.setRequestProperty("X-Api-Key",key);
            try{
                if(body!=null){
                    byte[] bytes=body.toString().getBytes(StandardCharsets.UTF_8);
                    if(bytes.length>8192)throw new IOException("Request too large");
                    c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");c.setFixedLengthStreamingMode(bytes.length);
                    try(OutputStream out=c.getOutputStream()){out.write(bytes);}
                }
                int code=c.getResponseCode();
                if(code<200||code>=300)throw new IOException("Local API refused");
                if(mutate){try(InputStream ignored=c.getInputStream()){}return "";} // authoritative readback only
                return ReadBudget.text(c.getInputStream(),8*1024*1024,ReadBudget.deadline(timeout));
            }finally{c.disconnect();}
        }
    }
    private static final class Journal {
        final String marker,sourceKey,binding;
        final int source,port;
        int tag,proxy;
        String phase;
        Journal(String marker,String sourceKey,String binding,int source,int port,int tag,int proxy,String phase){
            this.marker=marker;this.sourceKey=sourceKey;this.binding=binding;this.source=source;this.port=port;
            this.tag=tag;this.proxy=proxy;this.phase=phase;
        }
        static Journal parse(String raw)throws Exception{
            if(raw==null||raw.length()>2048)throw new Conflict();
            JSONObject o=new JSONObject(raw);String marker=str(o,"marker",80),sourceKey=str(o,"sourceKey",64),
                binding=str(o,"binding",64),phase=str(o,"phase",12);
            if(!marker.matches(MARKER)||!sourceKey.matches("[0-9a-f]{64}")||!binding.matches("[0-9a-f]{64}")||
                !Arrays.asList("apply","active","revert").contains(phase)||boundInt(o,"version",1,false)!=1)throw new Conflict();
            return new Journal(marker,sourceKey,binding,boundInt(o,"source",Integer.MAX_VALUE,false),boundInt(o,"port",65535,false),
                boundInt(o,"tag",Integer.MAX_VALUE,true),boundInt(o,"proxy",Integer.MAX_VALUE,true),phase);
        }
        String encode()throws Exception{
            return new JSONObject().put("version",1).put("marker",marker).put("sourceKey",sourceKey).put("binding",binding)
                .put("source",source).put("port",port).put("tag",tag).put("proxy",proxy).put("phase",phase).toString();
        }
    }
    private Journal journal()throws Exception{
        String value=store.read();if(value==null||value.isEmpty())return null;
        try{return Journal.parse(value);}catch(Exception malformed){throw new Conflict();}
    }
    private void persist(Journal j)throws Exception{store.write(j.encode());}
    private static Set<Integer> ids(JSONArray values)throws Exception{
        if(values==null||values.length()>512)throw new IOException("Missing or excessive membership");
        Set<Integer> result=new HashSet<>();
        for(int i=0;i<values.length();i++){int n=positive(values.get(i),Integer.MAX_VALUE);if(n==0||!result.add(n))throw new IOException("Invalid membership");}
        return result;
    }
    private static Set<Integer> tags(JSONObject o)throws Exception{return ids(o.optJSONArray("tags"));}
    private static Map<Integer,JSONObject> rows(JSONArray data)throws Exception{
        if(data.length()>512)throw new IOException("Too many rows");
        Map<Integer,JSONObject> result=new LinkedHashMap<>();
        for(int i=0;i<data.length();i++){JSONObject o=data.getJSONObject(i);if(result.put(id(o),o)!=null)throw new IOException("Duplicate id");}
        return result;
    }
    private static JSONObject find(Map<Integer,JSONObject> rows,String field,String name)throws Exception{
        JSONObject found=null;
        for(JSONObject row:rows.values())if(name.equalsIgnoreCase(str(row,field,256))){
            if(found!=null||!name.equals(row.optString(field)))throw new Conflict();found=row;
        }
        return found;
    }
    private static Set<Integer> uses(Map<Integer,JSONObject> data,int tag)throws Exception{
        Set<Integer> out=new HashSet<>();if(tag>0)for(JSONObject r:data.values())if(tags(r).contains(tag))out.add(id(r));return out;
    }
    private static String sourceKey(JSONObject row)throws Exception{
        String impl=str(row,"implementation",128),definition=str(row,"definitionName",256),added=str(row,"added",64);
        if(impl.isEmpty()||definition.isEmpty()||added.isEmpty())throw new Refused();
        return hash(id(row)+"\n"+impl+"\n"+definition+"\n"+added);
    }
    private static String selection(JSONObject row)throws Exception{
        // Bind consent to the exact source identity and displayed name; not
        // merely an integer that might be reused after a delete/recreate.
        return hash(sourceKey(row)+"\n"+str(row,"name",256));
    }
    private static boolean eligible(JSONObject row){
        if(row==null||!row.optBoolean("enable")||!row.optBoolean("supportsSearch")||
            !"public".equalsIgnoreCase(row.optString("privacy"))||!"torrent".equalsIgnoreCase(row.optString("protocol")))return false;
        try{sourceKey(row);return !str(row,"name",256).isEmpty();}catch(Exception unsupported){return false;}
    }
    private static String name(JSONObject row){
        if(row==null)return "Сохранённый источник";
        String input=row.optString("name","Источник");StringBuilder out=new StringBuilder();
        for(int i=0,n=0;i<input.length()&&n<90;n++){int cp=input.codePointAt(i);i+=Character.charCount(cp);
            int type=Character.getType(cp);
            out.appendCodePoint(Character.isISOControl(cp)||type==Character.FORMAT||type==Character.SURROGATE?0xfffd:cp);}
        return out.length()==0?"Источник":out.toString();
    }
    private final class Snapshot {
        final Map<Integer,JSONObject> indexers,proxies,tags,details;
        Snapshot()throws Exception{
            JSONObject about=new JSONObject(api.request("GET",V+"system/status",null));
            if(!"Prowlarr".equalsIgnoreCase(about.optString("appName"))||!VERSION.equals(about.optString("version")))throw new Refused();
            indexers=rows(new JSONArray(api.request("GET",INDEX,null)));proxies=rows(new JSONArray(api.request("GET",PROXY,null)));
            tags=rows(new JSONArray(api.request("GET",TAG,null)));details=rows(new JSONArray(api.request("GET",DETAIL,null)));
            for(JSONObject r:indexers.values())tags(r);for(JSONObject r:proxies.values())tags(r);
        }
        boolean hasMarker()throws Exception{
            for(JSONObject r:tags.values())if(str(r,"label",256).toLowerCase(Locale.ROOT).matches(MARKER))return true;
            for(JSONObject r:proxies.values())if(str(r,"name",256).toLowerCase(Locale.ROOT).matches(MARKER))return true;
            return false;
        }
        boolean conflictingProxy(JSONObject source,int own)throws Exception{
            Set<Integer> sourceTags=tags(source);
            for(JSONObject proxy:proxies.values())if(id(proxy)!=own&&!Collections.disjoint(sourceTags,tags(proxy)))return true;
            return false;
        }
    }
    /** Identify solely journal-owned objects, never by a user-editable name or
     * tag alone: verify the unique marker, persisted IDs, settings, and all use. */
    private static final class Owned {
        final JSONObject source,tag,proxy;
        final int tagId,proxyId;
        final boolean attached;
        Owned(Snapshot s,Journal j)throws Exception{
            source=s.indexers.get(j.source);
            tag=find(s.tags,"label",j.marker);proxy=find(s.proxies,"name",j.marker);
            tagId=tag==null?0:id(tag);proxyId=proxy==null?0:id(proxy);
            if((j.tag>0&&tagId>0&&j.tag!=tagId)||(j.proxy>0&&proxyId>0&&j.proxy!=proxyId)||
                (tag==null&&j.tag>0&&s.tags.containsKey(j.tag))||(proxy==null&&j.proxy>0&&s.proxies.containsKey(j.proxy)))throw new Conflict();
            if(proxy!=null&&(tagId==0||!exactProxy(proxy,j.port,tagId)))throw new Conflict();
            int knownTag=tagId>0?tagId:j.tag;
            Set<Integer> indexUses=uses(s.indexers,knownTag),proxyUses=uses(s.proxies,knownTag);
            Set<Integer> expectedProxy=proxyId>0?Collections.singleton(proxyId):Collections.emptySet();
            if(!proxyUses.equals(expectedProxy)||!indexUses.isEmpty()&&!indexUses.equals(Collections.singleton(j.source)))throw new Conflict();
            attached=!indexUses.isEmpty();
            if(attached&&(source==null||!j.sourceKey.equals(sourceKey(source))))throw new Conflict();
            if(tagId==0){
                if(!indexUses.isEmpty()||!proxyUses.isEmpty()||knownTag>0&&s.details.containsKey(knownTag))throw new Conflict();
            }else{
                JSONObject d=s.details.get(tagId);
                if(d==null||!j.marker.equals(d.optString("label"))||
                    !ids(d.optJSONArray("indexerIds")).equals(indexUses)||
                    !ids(d.optJSONArray("indexerProxyIds")).equals(proxyUses)||
                    !ids(d.optJSONArray("notificationIds")).isEmpty()||
                    !ids(d.optJSONArray("applicationIds")).isEmpty())throw new Conflict();
            }
        }
        boolean complete(){return tagId>0&&proxyId>0&&attached;}
    }
    private static boolean exactProxy(JSONObject proxy,int port,int tag)throws Exception{
        if(!"Socks5".equals(proxy.optString("implementation"))||!"Socks5Settings".equals(proxy.optString("configContract"))||
            !tags(proxy).equals(Collections.singleton(tag)))return false;
        JSONArray fields=proxy.optJSONArray("fields");if(fields==null||fields.length()!=4)return false;
        Map<String,Object> values=new HashMap<>();
        for(int i=0;i<fields.length();i++){JSONObject field=fields.getJSONObject(i);String n=str(field,"name",32);
            if(!field.has("value")||values.containsKey(n))return false;values.put(n,field.get("value"));}
        return "127.0.0.1".equals(values.get("host"))&&positive(values.get("port"),65535)==port&&
            "".equals(values.get("username"))&&"".equals(values.get("password"));
    }
    private static JSONObject field(String name,Object value)throws Exception{return new JSONObject().put("name",name).put("value",value);}
    private static JSONObject proxyBody(Journal j)throws Exception{
        return new JSONObject().put("name",j.marker).put("implementation","Socks5").put("configContract","Socks5Settings")
            .put("tags",new JSONArray().put(j.tag)).put("fields",new JSONArray().put(field("host","127.0.0.1"))
                .put(field("port",j.port)).put(field("username","")).put(field("password","")));
    }
    private static JSONObject change(Journal j,boolean add)throws Exception{
        // Pinned ApplyTags enum Add/Remove. No other indexer fields.
        return new JSONObject().put("ids",new JSONArray().put(j.source)).put("tags",new JSONArray().put(j.tag))
            .put("applyTags",add?"add":"remove");
    }
    private static Map<String,Object> report(String status,String message,Journal j,boolean revert){
        Map<String,Object> out=new LinkedHashMap<>();out.put("status",status);out.put("message",message);out.put("canRevert",revert);
        out.put("hasProfile",j!=null);if(j!=null){out.put("sourceId",j.source);out.put("port",j.port);}
        return out;
    }
    static Map<String,Object> unavailable(boolean pending){
        Map<String,Object> out=report("unavailable","Prowlarr недоступен. Запустите службу и обновите состояние.",null,false);
        out.put("hasProfile",pending);return out;
    }
    private void verifyBinding(Journal j)throws Exception{if(!binding.equals(j.binding))throw new Conflict();}
    private Journal known(Journal j,Owned o)throws Exception{
        // Persist newly observed identifiers without ever switching ownership
        // when an identifier was already journaled.
        if(o.tagId>0)j.tag=o.tagId;if(o.proxyId>0)j.proxy=o.proxyId;persist(j);return j;
    }
    private Map<String,Object> off(Snapshot s)throws Exception{
        if(s.hasMarker())throw new Conflict(); // orphan metadata is never adopted or removed
        List<Map<String,Object>> choices=new ArrayList<>();
        for(JSONObject row:s.indexers.values())if(eligible(row)){
            Map<String,Object> choice=new LinkedHashMap<>();choice.put("id",id(row));choice.put("name",name(row));
            choice.put("eligible",!s.conflictingProxy(row,0));choice.put("selection",selection(row));choices.add(choice);}
        Map<String,Object> out=report("off","Профиль NODE01 не назначен. Другие настройки сети не изменяются.",null,false);
        out.put("sources",choices);return out;
    }
    private boolean locallyPresent(){
        try{String value=store.read();return value!=null&&!value.isEmpty();}catch(Exception unavailable){return true;}
    }
    private Map<String,Object> statusLocked(){
        Journal j=null;
        try{
            j=journal();if(j!=null)verifyBinding(j);
            Snapshot s=new Snapshot();
            if(j==null)return off(s);
            Owned o=new Owned(s,j);
            if("revert".equals(j.phase)&&o.tag==null&&o.proxy==null&&!o.attached){
                store.write("");return off(s);
            }
            boolean complete=o.complete()&&eligible(o.source)&&!s.conflictingProxy(o.source,o.proxyId);
            if(complete&&!"revert".equals(j.phase)){
                if(!"active".equals(j.phase)||j.tag!=o.tagId||j.proxy!=o.proxyId){j.phase="active";known(j,o);}
                Map<String,Object> out=report("active","Профиль назначен этому источнику. Доступность самого источника и P2P отдельно не проверена.",j,true);
                out.put("sourceName",name(o.source));return out;
            }
            Map<String,Object> out=report("pending","Профиль неполон, источник отключён или маршрут неоднозначен. Можно безопасно убрать только изменения NODE01.",j,true);
            out.put("sourceName",name(o.source));return out;
        }catch(Conflict|Refused e){
            Map<String,Object> out=report("conflict","Версия Prowlarr или владение профилем не подтверждены. Изменения заблокированы; проверьте настройки вручную.",j,false);
            out.put("hasProfile",j!=null||locallyPresent());return out;
        }catch(Exception e){
            Map<String,Object> out=report("unavailable","Не удалось проверить локальный API или журнал. Изменения не подтверждены.",j,false);
            out.put("hasProfile",j!=null||locallyPresent());return out;
        }
    }
    Map<String,Object> status(){synchronized(SourceSetup.MUTATION){return statusLocked();}}
    private Map<String,Object> failed(boolean rollback){
        Map<String,Object> out=statusLocked();
        String status=String.valueOf(out.get("status"));
        String notice=rollback&&"off".equals(status)?"Откат подтверждён повторным чтением."
            :!rollback&&"active".equals(status)?"Назначение подтверждено повторным чтением."
            :rollback?"Откат не подтверждён. Повторите проверку; не удаляйте чужие теги."
            :"off".equals(status)?"Профиль не применён. Проверьте выбранный источник и локальный прокси."
            :"Применение не подтверждено. Если профиль остался незавершённым, отмените его в NODE01.";
        out.put("notice",notice);return out;
    }
    Map<String,Object> apply(int source,int port,String expected,boolean confirmed){
        synchronized(SourceSetup.MUTATION){
            if(!confirmed||source<=0||port<1||port>65535||expected==null||!expected.matches("[0-9a-f]{64}"))return failed(false);
            try{
                if(journal()!=null){
                    Map<String,Object> out=statusLocked();
                    out.put("notice","Сначала уберите существующий профиль NODE01.");return out;
                }
                Snapshot s=new Snapshot();JSONObject target=s.indexers.get(source);
                if(s.hasMarker()||!eligible(target)||!expected.equals(selection(target))||s.conflictingProxy(target,0))throw new Refused();
                String marker=PREFIX+UUID.randomUUID().toString().replace("-","");
                if(find(s.tags,"label",marker)!=null||find(s.proxies,"name",marker)!=null)throw new Conflict();
                Journal j=new Journal(marker,sourceKey(target),binding,source,port,0,0,"apply");persist(j);
                api.request("POST",TAG,new JSONObject().put("label",marker));
                s=new Snapshot();Owned o=new Owned(s,j);
                if(o.tagId<=0||o.proxy!=null||o.attached)throw new Conflict();
                known(j,o); // durable before creation of the enabled tagged proxy
                api.request("POST",PROXY,proxyBody(j)); // Prowlarr's own validation, no forceSave
                s=new Snapshot();o=new Owned(s,j);
                if(o.proxyId<=0||o.attached||!eligible(o.source)||!j.sourceKey.equals(sourceKey(o.source))||
                    s.conflictingProxy(o.source,o.proxyId))throw new Conflict();
                known(j,o); // durable before the single-source bulk Add
                api.request("PUT",INDEX+"/bulk",change(j,true));
                s=new Snapshot();o=new Owned(s,j);
                if(!o.complete()||!eligible(o.source)||s.conflictingProxy(o.source,o.proxyId))throw new Conflict();
                j.phase="active";known(j,o);
                return statusLocked();
            }catch(Exception e){return failed(false);}
        }
    }
    Map<String,Object> revert(boolean confirmed){
        synchronized(SourceSetup.MUTATION){
            if(!confirmed)return failed(true);
            try{
                Journal j=journal();if(j==null)return statusLocked();verifyBinding(j);
                Snapshot s=new Snapshot();Owned o=new Owned(s,j);
                j.phase="revert";known(j,o); // persist intent before every deletion/removal
                if(o.attached){
                    api.request("PUT",INDEX+"/bulk",change(j,false));
                    s=new Snapshot();o=new Owned(s,j);if(o.attached)throw new Conflict();known(j,o);
                }
                if(o.proxyId>0){
                    api.request("DELETE",PROXY+"/"+o.proxyId,null);
                    s=new Snapshot();o=new Owned(s,j);if(o.proxy!=null||o.attached)throw new Conflict();known(j,o);
                }
                if(o.tagId>0){
                    if(o.attached||o.proxy!=null)throw new Conflict();
                    api.request("DELETE",TAG+"/"+o.tagId,null);
                    s=new Snapshot();o=new Owned(s,j);if(o.tag!=null||o.proxy!=null||o.attached)throw new Conflict();
                }
                store.write("");return statusLocked();
            }catch(Exception e){return failed(true);}
        }
    }
}
