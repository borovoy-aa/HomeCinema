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
    private final int catalogEpoch;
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
    SourceSetup(String base,String key){this(base,key,0);}
    SourceSetup(String base,String key,int catalogEpoch){this.base=base;this.key=key;this.catalogEpoch=catalogEpoch;}
    private String call(String path,String method,JSONObject data)throws Exception{return call(path,method,data,-1);}
    private String call(String path,String method,JSONObject data,int waitScope)throws Exception{
        if(waitScope>=0&&(SearchResults.WAITS.pending(base)!=null||
           (waitScope>0&&held(waitScope))))throw new IOException("Local service or source temporarily limited");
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
            if(code<200||code>=300){
                if(waitScope>=0)SearchResults.WAITS.observe(base,waitScope==0?null:Collections.singleton(waitScope),code,c.getHeaderField("Retry-After"));
                throw new IOException("HTTP "+code);
            }
            return ReadBudget.text(c.getInputStream(),16*1024*1024,deadline);
        }finally{c.disconnect();}
    }
    // Test is a pinned Prowlarr API operation, not a direct HTTP observation of
    // the selected origin. Keep local status and the server's reported reason
    // distinct; response content is bounded and never included in the report.
    private static final int DRAFT_BODY_LIMIT=16*1024;
    private static final String DRAFT_SUFFIX=" Источник не сохранён; повторных запросов нет. Поиск не проверен.";
    private static final class DraftOutcome {
        final String category,evidence,message;
        final int localStatus,reportedStatus;
        DraftOutcome(String category,String evidence,String message,int localStatus,int reportedStatus){
            this.category=category;this.evidence=evidence;this.message=message;
            this.localStatus=localStatus;this.reportedStatus=reportedStatus;
        }
        void put(Map<String,Object> report){
            report.put("draftFailureCategory",category);
            report.put("draftFailureEvidence",evidence);
            if(localStatus>0)report.put("draftLocalHttpStatus",localStatus);
            if(reportedStatus>0)report.put("draftReportedUpstreamHttpStatus",reportedStatus);
            report.put("message",message+(reportedStatus>0?" Роль внешнего узла не подтверждена.":"")+DRAFT_SUFFIX);
        }
        boolean ok(){return "none".equals(category);}
    }
    private static DraftOutcome localFailure(String category,String message,int code){
        return new DraftOutcome(category,"local_api",message,code,0);
    }
    private static DraftOutcome validation(String category,String message,int reportedCode){
        return new DraftOutcome(category,"validation_message",message,400,reportedCode);
    }
    // Prowlarr v3.1.0.5799 returns ValidationFailure[] for local HTTP 400.
    // These are exact or anchored templates from HttpIndexerBase.TestConnection.
    // In particular, its generic DNS/SSL advice is not proof of either error.
    private static final String NO_QUERY="No rss feed query available. This may be an issue with the indexer or your indexer category settings.";
    private static final String NO_RESULTS="Query successful, but no results were returned from your indexer. This may be an issue with the indexer, your indexer category settings, or other indexer settings such as search freeleech only etc. See the FAQ for details.";
    private static final String UNSUPPORTED_QUERY="Indexer does not support the current query. Check if the categories and or searching for movies are supported. Check the log for more details.";
    private static final String HTTP_REQUEST_FAILURE_PREFIX=
        "Unable to connect to indexer. This is typically caused by DNS/SSL issues. Check DNS settings, ensure IPv6 is working or disabled, consider using different DNS servers, or try a VPN/proxy if needed. See: 'https://wiki.servarr.com/prowlarr/troubleshooting#dns-ssl-connection-issues' ";
    private static boolean reportedDns(String message,JSONObject row){
        // A broad troubleshooting hint is not evidence; require the pinned
        // HttpRequestException wrapper plus a matching precise inner DNS
        // reason. EAGAIN alone, generic SSL advice, and unknown text fail shut.
        if(!message.startsWith(HTTP_REQUEST_FAILURE_PREFIX)||!(row.opt("detailedDescription") instanceof String))return false;
        String reason=(String)row.opt("detailedDescription");
        if(!Arrays.asList("name or service not known","no such host is known","temporary failure in name resolution",
            "no address associated with hostname","nodename nor servname provided").contains(reason.toLowerCase(Locale.ROOT)))return false;
        String outer=message.substring(HTTP_REQUEST_FAILURE_PREFIX.length());
        return outer.equalsIgnoreCase(reason)||outer.length()<=2048&&outer.regionMatches(true,0,reason+" (",0,reason.length()+2)
            &&outer.endsWith(")")&&!outer.contains("\r")&&!outer.contains("\n");
    }
    private static final java.util.regex.Pattern REPORTED_HTTP=java.util.regex.Pattern.compile(
        "^Unable to connect to indexer, (?:indexer's server is unavailable\\. Try again later\\. |check the log above the ValidationFailure for more details\\. )"+
        "HTTP request failed: \\[([1-5][0-9]{2}):[A-Za-z][A-Za-z0-9]*\\] \\[(?:GET|POST|HEAD)\\] at \\[[^\\r\\n]{1,2048}\\]$");
    private static DraftOutcome classifyDraftRejection(String body){
        DraftOutcome unknown=localFailure("test_rejected","Prowlarr отклонил проверку (локальный HTTP 400). Причина отказа и внешний узел не подтверждены.",400);
        try{
            if(body==null)return unknown;
            JSONTokener tokener=new JSONTokener(body);
            Object value=tokener.nextValue();
            if(!(value instanceof JSONArray)||tokener.nextClean()!=0)return unknown;
            JSONArray rows=(JSONArray)value;
            // Do not guess which failure belongs to the provider Test if
            // multiple validation problems occur, or if it is a field error.
            if(rows.length()!=1)return unknown;
            JSONObject row=rows.getJSONObject(0);
            if(!"".equals(row.opt("propertyName"))||!(row.opt("errorMessage") instanceof String))return unknown;
            String message=(String)row.opt("errorMessage");
            if(reportedDns(message,row))
                return validation("source_dns_reported","Prowlarr сообщает об ошибке разрешения имени. Роль внешнего узла не подтверждена.",0);
            if(NO_QUERY.equals(message))
                return validation("no_test_query","Prowlarr сообщает, что не нашёл запрос для теста. Проверьте категории источника.",0);
            if(NO_RESULTS.equals(message))
                return validation("no_results","Prowlarr сообщает, что тестовый запрос не вернул записей. Это не доказательство сетевого сбоя.",0);
            if(UNSUPPORTED_QUERY.equals(message))
                return validation("unsupported_query","Prowlarr сообщает, что источник не поддерживает тестовый запрос. Проверьте категории.",0);
            if(message.startsWith("Indexer feed is not supported: "))
                return validation("parser_rejected","Prowlarr сообщает, что формат выдачи не поддерживается.",0);
            if(message.startsWith("Indexer returned result for RSS URL, Credentials appears to be invalid. Response: "))
                return validation("source_auth","Prowlarr сообщает об ошибке авторизации источника.",0);
            if(message.startsWith("Unable to connect to indexer, possibly due to a timeout. Try again or check your network settings. "))
                return validation("source_timeout_reported","Prowlarr сообщает о возможном тайм-ауте. Конкретный сетевой этап не подтверждён.",0);
            java.util.regex.Matcher m=REPORTED_HTTP.matcher(message);
            if(m.matches()){
                int code=Integer.parseInt(m.group(1));
                // Reported by Prowlarr, not independently witnessed. The
                // exact external host (source, redirect, intermediary) is
                // unknown; never copy the URI or response content.
                if(code==401)return validation("source_auth","Prowlarr сообщает об отказе авторизации (401).",code);
                if(code==403||code==451)return validation("source_access_denied","Prowlarr сообщает об отказе доступа.",code);
                if(code==429)return validation("source_rate_limit","Prowlarr сообщает об ограничении частоты запросов (429). Повторите позже.",code);
                if(code>=500)return validation("source_http_error","Prowlarr сообщает об ошибке удалённого HTTP-сервиса.",code);
                return validation("source_http_error","Prowlarr сообщает об отказе удалённого HTTP-запроса.",code);
            }
            return unknown;
        }catch(Exception malformed){return unknown;}
    }
    private static String draftBody(HttpURLConnection c,InputStream in,long deadline)throws IOException{
        int length=c.getContentLength();
        if(length>DRAFT_BODY_LIMIT){if(in!=null)in.close();throw new IOException("Response too large");}
        byte[] bytes=ReadBudget.read(in,DRAFT_BODY_LIMIT,deadline);
        if(length>=0&&bytes.length!=length)throw new IOException("Incomplete response");
        return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
    }
    private DraftOutcome draftTestCall(JSONObject data){
        HttpURLConnection c=null;
        int code=0;
        try{
            c=(HttpURLConnection)new URL(base+"/api/v1/indexer/test").openConnection(Proxy.NO_PROXY);
            long deadline=ReadBudget.deadline(25000);
            c.setRequestMethod("POST");c.setConnectTimeout(3000);c.setReadTimeout(25000);
            c.setInstanceFollowRedirects(false);c.setRequestProperty("X-Api-Key",key);
            c.setRequestProperty("Accept-Encoding","identity");
            byte[] bytes=data.toString().getBytes(StandardCharsets.UTF_8);
            if(bytes.length>65536)return localFailure("local_transport","Локальный запрос проверки не подготовлен.",0);
            c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");
            c.setFixedLengthStreamingMode(bytes.length);
            try(OutputStream o=c.getOutputStream()){o.write(bytes);}
            code=c.getResponseCode();
            if(code==400){
                // If truncated, malformed, missing or oversize, reject the
                // entire body instead of classifying a partial message.
                String body=null;
                try{body=draftBody(c,c.getErrorStream(),deadline);}
                catch(IOException ignored){}
                return classifyDraftRejection(body);
            }
            if(code==401)return localFailure("local_auth","Локальный API Prowlarr отклонил авторизацию (401).",code);
            if(code==403)return localFailure("local_access_denied","Локальный API Prowlarr отклонил доступ (403).",code);
            if(code==429)return localFailure("local_rate_limit","Локальный API Prowlarr ограничил число запросов (429). Повторите позже.",code);
            if(code>=500&&code<=599)return localFailure("local_service_unavailable","Локальный API Prowlarr сообщил об ошибке (5xx).",code);
            if(code<200||code>=300)return localFailure("local_http_rejected","Локальный API Prowlarr не подтвердил проверку.",code);
            // The pinned ProviderControllerBase.Test returns the string
            // "{}". Depending on response formatting it may be raw or
            // serialized as a JSON string; do not accept arbitrary 2xx.
            String body=draftBody(c,c.getInputStream(),deadline).trim();
            if(code!=200||!("{}".equals(body)||"\"{}\"".equals(body)))
                return localFailure("local_response_invalid","Неподтверждённый ответ локального API Prowlarr.",code);
            return new DraftOutcome("none","none","Prowlarr подтвердил тест обычного подключения.",code,0);
        }catch(SocketTimeoutException timeout){
            return localFailure("local_timeout","Истекло ожидание локального API Prowlarr; причина ответа источника неизвестна.",code);
        }catch(Exception unavailable){
            return localFailure(code>0?"local_response_invalid":"local_transport",
                code>0?"Не удалось прочитать полный ответ локального API Prowlarr.":"Не удалось получить ответ локального API Prowlarr.",code);
        }finally{if(c!=null)c.disconnect();}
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
        JSONArray installed=new JSONArray(call("/api/v1/indexer","GET",null,0));
        Map<String,Boolean> present=existing(installed);JSONArray rows=new JSONArray(call("/api/v1/indexer/schema","GET",null,0));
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
            if(present.containsKey(id(row))){
                JSONObject saved=duplicates.contains(id(row))?null:unique.get(id(row));
                int source=saved==null?0:ScopedProxyRoute.positive(saved.opt("id"),Integer.MAX_VALUE);
                SavedSourceAlternate candidate=saved==null?null:SavedSourceAlternate.forCatalog(saved,row);
                String reason=SavedSourceAlternate.reason(saved,row,candidate);
                if(source>0){
                    item.put("savedSourceId",source);
                    if(saved.optBoolean("enable"))item.put("savedSourceFingerprint",SavedSourceAlternate.resourceFingerprint(saved));
                }
                if(source>0&&held(source))reason="source_limited";
                item.put("alternateSearchSupported",false).put("alternateSearchReason",reason)
                    .put("catalogHttpsHosts",SavedSourceAlternate.catalogHttpsHosts(row));
                if(candidate!=null&&!"source_limited".equals(reason)){
                    if(candidate.tlsOnly&&catalogEpoch>0)item.put("alternateTlsSelection",candidate.selectionForEpoch(catalogEpoch))
                        .put("alternateTlsHost",candidate.alternateHost).put("alternatePrimaryHost",candidate.primaryHost);
                    else if(!candidate.tlsOnly)item.put("reserveSourceId",candidate.source).put("reserveSelection",candidate.token);
                }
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
    JSONObject draftCandidate(String requested,String token)throws Exception{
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
            report.put("draftFailureCategory","not_dispatched");report.put("draftFailureEvidence","none");
            report.put("message","Источник, обычный маршрут или сеть не подтверждены. Обновите каталог; проверка не отправлена.");
            try{
                if(!confirmed||token==null||!token.matches("[0-9a-f]{64}")||!current.getAsBoolean())return report;
                JSONObject candidate=draftCandidate(requested,token);
                gate.verify(candidate,token);
                if(!current.getAsBoolean())return report;
                report.put("testDispatched",true);
                report.put("draftFailureCategory","stale");
                report.put("message","Не удалось повторно подтвердить источник, маршрут или сеть. Результат не подтверждён.");
                DraftOutcome outcome=draftTestCall(candidate);
                // Recheck even rejected tests. A changed definition, source
                // added externally, route or network invalidates the outcome,
                // not only a claimed success. All post-Test operations are reads.
                if(!current.getAsBoolean()||Thread.currentThread().isInterrupted())return report;
                JSONObject fresh=draftCandidate(requested,token);
                if(!fresh.toString().equals(candidate.toString()))return report;
                gate.verify(fresh,token);
                if(!current.getAsBoolean()||Thread.currentThread().isInterrupted())return report;
                outcome.put(report);
                report.put("tested",outcome.ok());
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
    private boolean held(int source){
        return SearchResults.WAITS.pending(base)!=null||SearchResults.WAITS.pending(base,source)!=null||
            SearchResults.ROUTE_WAITS.pending(base)!=null||SearchResults.ROUTE_WAITS.pending(base,source)!=null;
    }
    private SavedSourceAlternate savedAlternate(int source,String selection,SaveGate routeGate,Map<String,Object> outcome)throws Exception{
        if(held(source))return null;
        JSONObject about=new JSONObject(call("/api/v1/system/status","GET",null,0));
        if(!"Prowlarr".equalsIgnoreCase(about.optString("appName"))||!ScopedProxyRoute.VERSION.equals(about.optString("version")))return null;
        JSONArray rows=new JSONArray(call("/api/v1/indexer","GET",null,0));JSONObject selected=null;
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
            if(new JSONArray(call("/api/v1/indexerproxy","GET",null,0)).length()!=0)return null;
        }else routeGate.verify();
        JSONArray status=new JSONArray(call("/api/v1/indexerstatus","GET",null,0));
        if(status.length()>1024)return null;
        for(int i=0;i<status.length();i++){
            JSONObject st=status.getJSONObject(i);
            if(ScopedProxyRoute.positive(st.opt("indexerId"),Integer.MAX_VALUE)==0)return null;
            if(ScopedProxyRoute.positive(st.opt("indexerId"),Integer.MAX_VALUE)==source&&!st.isNull("disabledTill")){
                java.time.Instant until;
                try{until=java.time.Instant.parse(st.getString("disabledTill"));}
                catch(Exception unknown){
                    outcome.put("alternateSearchReason","pause_unknown");
                    outcome.put("message","Prowlarr сообщил о паузе, но срок неизвестен. Проверка не отправлена.");return null;
                }
                if(until.isAfter(java.time.Instant.now())){
                    outcome.put("alternateSearchReason","source_limited");
                    outcome.put("message","Источник временно приостановлен. Проверка запасного адреса не отправлена.");return null;
                }
            }
        }
        JSONArray all=new JSONArray(call("/api/v1/indexer/schema","GET",null,0));JSONObject schema=null;
        for(int i=0;i<all.length();i++){
            JSONObject row=all.getJSONObject(i);
            if(id(row).equals(id(selected))){if(schema!=null)return null;schema=row;}
        }
        SavedSourceAlternate candidate=SavedSourceAlternate.forCatalog(selected,schema);
        return candidate!=null&&selection.equals(candidate.selectionForEpoch(catalogEpoch))?candidate:null;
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
            result.put("addressResponded",false);result.put("searchVerified",false);result.put("alternateSearchSupported",false);
            result.put("message","Источник, его настройки или сеть не подтверждены. Обновите каталог.");
            if(!confirmed||source<=0||token==null||!token.matches("[0-9a-f]{64}")||!current.getAsBoolean())return result;
            if(held(source)){result.put("alternateSearchReason","source_limited");result.put("message","Действует пауза. Проверка не отправлена.");return result;}
            SavedSourceAlternate candidate=savedAlternate(source,token,routeGate,result);
            if(candidate==null||!current.getAsBoolean()){
                if(!result.containsKey("alternateSearchReason"))result.put("message","Источник или сеть изменились. Обновите каталог.");
                return result;
            }
            SourceRouteChoice.Result primary=connection.check(candidate.primaryHost);
            if(!current.getAsBoolean())return result;
            result.put("message",primary.ready()?"Основной адрес отвечает по TLS. Резерв не нужен для этой проверки; поиск не подтверждён.":primary.message());
            if(!primary.canCheckDeclaredAlternate())return result;
            candidate=savedAlternate(source,token,routeGate,result);
            if(candidate==null||!current.getAsBoolean()){
                if(!result.containsKey("alternateSearchReason"))result.put("message","Источник или сеть изменились. Обновите каталог.");
                return result;
            }
            String primaryReason=primary.message();
            SourceRouteChoice.Result alternate=connection.check(candidate.alternateHost);
            result.put("message",alternate.message());
            if(!current.getAsBoolean()){result.put("message","Сеть изменилась. Результат не подтверждён.");return result;}
            if(!alternate.ready())return result;
            candidate=savedAlternate(source,token,routeGate,result);
            if(candidate==null||!current.getAsBoolean()){
                if(!result.containsKey("alternateSearchReason"))result.put("message","Источник или сеть изменились. Обновите каталог.");
                return result;
            }
            if(candidate.tlsOnly){
                // Fresh route, pause, network epoch, saved identity and catalog token
                // have all been rechecked after the handshake. No Prowlarr Test,
                // HTTP redirect, search title, cookie or settings payload leaves here.
                if(held(source)||!current.getAsBoolean())return result;
                result.put("addressResponded",true);result.put("alternateSearchReason","pinned_api_saved_id_only");
                result.put("message","Запасной адрес отвечает по TLS. Поиск через него недоступен. Выберите другой подключённый источник.");return result;
            }
            // Default unsaved definition: choose a local app profile, never
            // reuse the saved resource or its settings.
            JSONArray profiles=new JSONArray(call("/api/v1/appprofile","GET",null));
            int profile=profiles.length()>0?ScopedProxyRoute.positive(profiles.getJSONObject(0).opt("id"),Integer.MAX_VALUE):0;
            if(profile==0||!current.getAsBoolean()){result.put("message","Локальный профиль или сеть не подтверждены. Тест не запущен.");return result;}
            JSONObject payload=candidate.testPayload(profile);
            if(routeGate!=null)routeGate.verify();
            if(!current.getAsBoolean())return result;
            try{call("/api/v1/indexer/test","POST",payload,source);}
            catch(Exception failed){
                result.put("message","Prowlarr не подтвердил резервный адрес. Повторных запросов или изменений нет.");return result;
            }
            if(!current.getAsBoolean()||savedAlternate(source,token,routeGate,result)==null||!current.getAsBoolean()){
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
