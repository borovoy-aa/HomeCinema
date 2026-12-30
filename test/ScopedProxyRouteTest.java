package dev.hck.homecinema;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import com.sun.net.httpserver.HttpServer;
import org.json.*;

public final class ScopedProxyRouteTest {
    static final String KEY="a".repeat(32),V="/api/v1/";
    static final class Memory implements ScopedProxyRoute.Store {
        String value="";public String read(){return value;}public void write(String value){this.value=value;}
    }
    static JSONObject index(int id,int tag)throws Exception{
        return new JSONObject().put("id",id).put("name","Authorized "+id).put("enable",true).put("supportsSearch",true)
            .put("protocol","torrent").put("privacy","public").put("implementation","Cardigann").put("definitionName","local-fixture")
            .put("added","2026-01-01T00:00:00Z").put("tags",new JSONArray().put(tag)).put("priority",25)
            .put("indexerUrls",new JSONArray().put("https://authorized.example.org/"))
            .put("fields",new JSONArray().put(new JSONObject().put("name","apiKey").put("value","private-fixture-secret"))
                .put(new JSONObject().put("name","baseUrl").put("value","https://authorized.example.org/")));
    }
    static Set<Integer> ids(JSONArray a)throws Exception{Set<Integer> out=new HashSet<>();for(int i=0;i<a.length();i++)out.add(a.getInt(i));return out;}
    static boolean has(JSONObject row,int tag)throws Exception{return ids(row.getJSONArray("tags")).contains(tag);}
    static final class Fake implements ScopedProxyRoute.Api {
        final Memory journal;
        final Map<Integer,JSONObject> indexers=new LinkedHashMap<>(),tags=new LinkedHashMap<>(),proxies=new LinkedHashMap<>();
        final List<String> mutations=new ArrayList<>();
        String version=ScopedProxyRoute.VERSION,failAfter="",failBefore="";
        int foreignNotification=0;
        FakeEngine embedded;
        boolean stopBeforeRollback,searchBlocked,searchEmpty,searchWrongSource,blockDuringSearch,preAdd,foreignOnSave;
        int searchCalls,logReads,searchHttpStatus; boolean pauseUnavailable,pauseLostDuringSearch; String expiryOverride; boolean omittedPause,blockWithEmptyResponse;
        String failureAt,logPage="{\"records\":[]}";
        Runnable logHook=()->{};
        boolean duplicateStatus;int pauseControlCode, pauseControlWait;
        final String fixedPauseUntil=java.time.Instant.now().plusSeconds(120).toString();
        Runnable mutationHook=()->{};
        Fake(Memory j)throws Exception{
            journal=j;indexers.put(1,index(1,5));indexers.put(2,index(2,6));
            tags.put(5,new JSONObject().put("id",5).put("label","existing-one"));tags.put(6,new JSONObject().put("id",6).put("label","existing-two"));
            proxies.put(20,new JSONObject().put("id",20).put("name","Unrelated").put("implementation","Http").put("tags",new JSONArray().put(6)));
        }
        JSONObject detail(JSONObject tag)throws Exception{
            int id=tag.getInt("id");JSONArray i=new JSONArray(),p=new JSONArray();
            for(JSONObject row:indexers.values())if(has(row,id))i.put(row.getInt("id"));
            for(JSONObject row:proxies.values())if(has(row,id))p.put(row.getInt("id"));
            return new JSONObject().put("id",id).put("label",tag.getString("label")).put("indexerIds",i).put("indexerProxyIds",p)
                .put("applicationIds",new JSONArray()).put("notificationIds",foreignNotification==id?new JSONArray().put(90):new JSONArray());
        }
        void durable(String step)throws Exception{
            assert !journal.value.isEmpty():"Remote mutation without durable journal";
            JSONObject record=new JSONObject(journal.value);
            assert record.getString("marker").startsWith("node01-socks5-");
            int source=record.getInt("source");
            assert (preAdd?(source==0||source==3):source==1)&&record.getInt("port")== (embedded==null?1080:embedded.port);
            if(embedded!=null){
                assert record.getInt("version")== (source==0?3:2)&&record.getString("kind").equals("embedded");
                assert record.getString("username").equals(embedded.username);
                assert record.getString("marker").equals(embedded.marker):"Engine marker differs from durable ownership";
                assert !journal.value.contains(embedded.password)&&!journal.value.contains("authorized.example.org");
            }
            if(step.equals("proxy"))assert record.getInt("tag")==100;
            if(step.equals("add")||step.equals("remove"))assert record.getInt("tag")==100&&record.getInt("proxy")==200;
            if(step.startsWith("delete")||step.equals("remove")){
                assert record.getString("phase").equals("revert");
                if(stopBeforeRollback)assert embedded!=null&&embedded.current()==null:"Listener must close before rollback I/O";
            }
            if(failBefore.equals(step)){failBefore="";throw new IOException("simulated pre-mutation timeout");}
        }
        void mutated(String step)throws Exception{
            mutations.add(step);mutationHook.run();if(failAfter.equals(step)){failAfter="";throw new IOException("simulated lost response");}
        }
        @Override public String request(String method,String path,JSONObject body)throws Exception{
            if(method.equals("GET")){
                assert body==null;
                if(path.equals(V+"search?query=NODE01+synthetic&type=search&indexerIds=1")){
                    searchCalls++;
                    if(pauseLostDuringSearch)pauseUnavailable=true;
                    if(searchHttpStatus>0)throw new ScopedProxyRoute.LocalHttpStatus(searchHttpStatus,searchHttpStatus==429?37:0);
                    if(blockDuringSearch){searchBlocked=true;if(blockWithEmptyResponse)return "[]";throw new IOException("HTTP 400");}
                    return searchEmpty?"[]":new JSONArray().put(new JSONObject().put("indexerId",searchWrongSource?2:1)
                        .put("protocol","torrent").put("title","private-results-fixture").put("downloadUrl","https://never-fetch.example.org/")).toString();
                }
                switch(path){
                    case V+"system/status":return new JSONObject().put("appName","Prowlarr").put("version",version).toString();
                    case V+"indexer":return new JSONArray(indexers.values()).toString();
                    case ProwlarrFailureEvidence.PATH:logReads++;logHook.run();return logPage;
                    case V+"indexerstatus":{
                        if(pauseControlCode!=0)throw new ScopedProxyRoute.LocalHttpStatus(pauseControlCode,pauseControlWait);
                        if(pauseUnavailable)throw new IOException("Status unavailable");
                        if(omittedPause)return "[{\"indexerId\":1}]";
                        if(!searchBlocked&&expiryOverride==null)return "[]";
                        JSONArray statuses=new JSONArray().put(new JSONObject().put("indexerId",1)
                            .put("mostRecentFailure",failureAt).put("disabledTill",expiryOverride!=null?expiryOverride:fixedPauseUntil));
                        if(duplicateStatus)statuses.put(new JSONObject().put("indexerId",1));
                        return statuses.toString();
                    }
                    case V+"tag":return new JSONArray(tags.values()).toString();
                    case V+"indexerproxy":return new JSONArray(proxies.values()).toString();
                    case V+"tag/detail":
                        JSONArray details=new JSONArray();for(JSONObject t:tags.values())details.put(detail(t));return details.toString();
                    default:throw new AssertionError(path);
                }
            }
            if(method.equals("POST")&&path.equals(V+"tag")){
                durable("tag");assert body.keySet().equals(Collections.singleton("label"));assert !tags.containsKey(100);
                tags.put(100,new JSONObject(body.toString()).put("id",100));mutated("tag");return "";
            }
            if(method.equals("POST")&&path.equals(V+"indexerproxy")){
                durable("proxy");assert body.keySet().equals(new HashSet<>(Arrays.asList("name","implementation","configContract","fields","tags")));
                assert body.getString("implementation").equals("Socks5")&&body.getString("configContract").equals("Socks5Settings");
                assert ids(body.getJSONArray("tags")).equals(Collections.singleton(100));
                assert body.getString("name").equals(tags.get(100).getString("label"));
                assert !proxies.containsKey(200);
                Map<String,Object> fields=new HashMap<>();for(int i=0;i<body.getJSONArray("fields").length();i++){
                    JSONObject f=body.getJSONArray("fields").getJSONObject(i);fields.put(f.getString("name"),f.get("value"));}
                assert fields.size()==4&&fields.get("host").equals("127.0.0.1");
                if(embedded==null){
                    assert fields.get("port").equals(1080)&&fields.get("username").equals("")&&fields.get("password").equals("");
                }else{
                    // Simulate Prowlarr's standard authentication test via a real loopback
                    // SOCKS5 handshake, never connect to a remote target or media endpoint.
                    assert fields.get("port").equals(embedded.port)&&fields.get("username").equals(embedded.username)&&fields.get("password").equals(embedded.password);
                    validateAuth(embedded.port,(String)fields.get("username"),(String)fields.get("password"));
                }
                JSONObject masked=new JSONObject(body.toString()).put("id",200);
                if(embedded!=null){JSONArray fs=masked.getJSONArray("fields");for(int i=0;i<fs.length();i++){
                    JSONObject field=fs.getJSONObject(i);if(field.getString("name").equals("password"))field.put("value","********");
                }}
                proxies.put(200,masked);mutated("proxy");return "";
            }
            if(preAdd&&method.equals("POST")&&(path.equals(V+"indexer/test")||path.equals(V+"indexer"))){
                String step=path.endsWith("/test")?"test-source":"save-source";
                durable(step);
                assert new JSONObject(journal.value).getInt("source")==0&&new JSONObject(journal.value).getInt("version")==3;
                assert body!=null&&!body.has("id")&&ids(body.getJSONArray("tags")).equals(Collections.singleton(100));
                assert body.getString("definitionName").equals("new-fixture");
                assert !indexers.containsKey(3);
                if(step.equals("save-source")){
                    JSONObject added=new JSONObject(body.toString()).put("id",3).put("added","2026-12-26T10:00:00Z");
                    if(foreignOnSave)added.put("tags",new JSONArray().put(100).put(5));
                    indexers.put(3,added);
                }
                mutated(step);return "";
            }
            if(method.equals("PUT")&&path.equals(V+"indexer/bulk")){
                assert body.keySet().equals(new HashSet<>(Arrays.asList("ids","tags","applyTags")));
                assert ids(body.getJSONArray("ids")).equals(Collections.singleton(preAdd?3:1));
                assert ids(body.getJSONArray("tags")).equals(Collections.singleton(100));
                String step=body.getString("applyTags");assert step.equals("add")||step.equals("remove");durable(step);
                JSONObject target=indexers.get(preAdd?3:1);Set<Integer> current=ids(target.getJSONArray("tags"));
                if(step.equals("add"))current.add(100);else current.remove(100);
                target.put("tags",new JSONArray(current));mutated(step);return "";
            }
            if(method.equals("DELETE")&&path.equals(V+"indexerproxy/200")){
                durable("delete-proxy");assert body==null&&!has(indexers.get(1),100)&&(!indexers.containsKey(3)||!has(indexers.get(3),100));proxies.remove(200);mutated("delete-proxy");return "";
            }
            if(method.equals("DELETE")&&path.equals(V+"tag/100")){
                durable("delete-tag");assert body==null&&!proxies.containsKey(200)&&!has(indexers.get(1),100);tags.remove(100);mutated("delete-tag");return "";
            }
            throw new AssertionError("Unexpected mutation "+method+" "+path);
        }
    }
    static ScopedProxyRoute engine(Fake f)throws Exception{return new ScopedProxyRoute(f,f.journal,KEY);}
    static ScopedProxyRoute embeddedRoute(Fake f)throws Exception{return new ScopedProxyRoute(f,f.journal,KEY,f.embedded);}
    static String embeddedSelection(ScopedProxyRoute route,int chosen){
        Object raw=route.status().get("sources");
        if(raw instanceof List<?>)for(Object item:(List<?>)raw)if(item instanceof Map<?,?>){
            Map<?,?> row=(Map<?,?>)item;if(Objects.equals(row.get("id"),chosen)&&Boolean.TRUE.equals(row.get("embeddedEligible")))
                return String.valueOf(row.get("embeddedSelection"));
        }
        return "";
    }
    static byte[] bytes(String value){return value.getBytes(StandardCharsets.US_ASCII);}
    static void validateAuth(int port,String username,String password)throws Exception{
        try(Socket s=new Socket(InetAddress.getLoopbackAddress(),port)){
            s.setSoTimeout(2000);DataInputStream in=new DataInputStream(s.getInputStream());OutputStream out=s.getOutputStream();
            out.write(new byte[]{5,1,2});out.flush();assert in.readUnsignedByte()==5&&in.readUnsignedByte()==2;
            byte[] un=bytes(username),pw=bytes(password);
            out.write(new byte[]{1,(byte)un.length});out.write(un);out.write(pw.length);out.write(pw);out.flush();
            assert in.readUnsignedByte()==1&&in.readUnsignedByte()==0;
            byte[] host=bytes("prowlarr.servarr.com");
            out.write(new byte[]{5,1,0,3,(byte)host.length});out.write(host);out.write(new byte[]{1,(byte)187});out.flush();
            assert Arrays.equals(in.readNBytes(10),new byte[]{5,0,0,1,127,0,0,1,0,0});
        }
    }
    static final class FakeEngine implements ScopedProxyRoute.EmbeddedEngine,AutoCloseable{
        final String username="node01-"+"e".repeat(32),password="f".repeat(64);
        volatile ScopedProxyRoute.Lease current;ServerSocket listener;Thread thread;int port,starts,stops;volatile int auth;boolean nearExpiry;
        volatile Throwable error;String marker;int markerStarts,markerStops;
        public ScopedProxyRoute.Lease start(String marker,int profile,String host)throws Exception{
            assert marker.matches("node01-socks5-[a-f0-9]{32}");this.marker=marker;markerStarts++;return start(profile,host);
        }
        public ScopedProxyRoute.Lease current(String marker){assert Objects.equals(this.marker,marker);return current();}
        public ScopedProxyRoute.Lease usableForSearch(String marker){assert Objects.equals(this.marker,marker);return usableForSearch();}
        public void stop(String marker)throws Exception{assert Objects.equals(this.marker,marker);markerStops++;stop();}
        public ScopedProxyRoute.Lease start(int profile,String host)throws Exception{
            if(current!=null)throw new IOException("Already running");
            assert host.equals("authorized.example.org");
            listener=new ServerSocket(0,1,InetAddress.getLoopbackAddress());port=listener.getLocalPort();
            current=new ScopedProxyRoute.Lease(port,profile,username,password,host);starts++;
            thread=new Thread(()->{
                try(Socket con=listener.accept()){
                    con.setSoTimeout(2000);
                    DataInputStream in=new DataInputStream(con.getInputStream());OutputStream out=con.getOutputStream();
                    assert Arrays.equals(in.readNBytes(3),new byte[]{5,1,2});out.write(new byte[]{5,2});out.flush();
                    assert in.readUnsignedByte()==1;
                    assert Arrays.equals(in.readNBytes(in.readUnsignedByte()),bytes(username));
                    assert Arrays.equals(in.readNBytes(in.readUnsignedByte()),bytes(password));out.write(new byte[]{1,0});out.flush();
                    assert Arrays.equals(in.readNBytes(4),new byte[]{5,1,0,3});
                    assert Arrays.equals(in.readNBytes(in.readUnsignedByte()),bytes("prowlarr.servarr.com"));
                    assert in.readUnsignedShort()==443;
                    auth++;out.write(new byte[]{5,0,0,1,127,0,0,1,0,0});out.flush();
                }catch(SocketException e){if(current!=null)error=e;}
                catch(Throwable e){error=e;}
            });
            thread.setDaemon(true);thread.start();return current;
        }
        public ScopedProxyRoute.Lease current(){return current;}
        public ScopedProxyRoute.Lease usableForSearch(){return nearExpiry?null:current;}
        public void stop()throws Exception{
            if(current==null)return;
            current=null;stops++;listener.close();thread.join(2500);
            assert !thread.isAlive();if(error!=null)throw new IOException("mock listener error",error);
        }
        public void close()throws Exception{stop();}
    }
    static String selection(ScopedProxyRoute route,int chosen){
        Object raw=route.status().get("sources");
        if(raw instanceof List<?>)for(Object item:(List<?>)raw)if(item instanceof Map<?,?>){
            Map<?,?> row=(Map<?,?>)item;if(Objects.equals(row.get("id"),chosen))return String.valueOf(row.get("selection"));
        }
        return "a".repeat(64);
    }
    static Map<String,Object> apply(ScopedProxyRoute route,int source,int port,boolean confirm){
        return route.apply(source,port,selection(route,source),confirm);
    }
    static void assertState(Map<String,Object> row,String status){
        assert status.equals(row.get("status")):row;
        assert !row.toString().contains("private-fixture-secret")&&!row.toString().contains(KEY):"Leaked source data";
    }
    static void unchanged(Fake f)throws Exception{
        assert ids(f.indexers.get(1).getJSONArray("tags")).equals(Collections.singleton(5));
        assert ids(f.indexers.get(2).getJSONArray("tags")).equals(Collections.singleton(6));
        assert f.indexers.get(1).getJSONArray("fields").getJSONObject(0).getString("value").equals("private-fixture-secret");
        assert f.indexers.get(1).getInt("priority")==25;
        assert f.proxies.size()==1&&f.proxies.containsKey(20)&&f.tags.size()==2;
    }
    static void clean(Fake f,ScopedProxyRoute route)throws Exception{
        assertState(route.revert(true),"off");assert f.journal.value.isEmpty();unchanged(f);
    }
    static void roundTrip()throws Exception{
        Memory m=new Memory();Fake f=new Fake(m);ScopedProxyRoute route=engine(f);
        Map<String,Object> status=route.status();assertState(status,"off");
        List<?> choices=(List<?>)status.get("sources");assert choices.size()==2;
        assert ((Map<?,?>)choices.get(0)).get("eligible").equals(true)&&((Map<?,?>)choices.get(1)).get("eligible").equals(false);
        apply(route,1,1080,false);apply(route,1,0,true);apply(route,2,1080,true);assert f.mutations.isEmpty();
        String oldSelection=selection(route,1);
        f.indexers.get(1).put("name","Changed after selection");
        assertState(route.apply(1,1080,oldSelection,true),"off");assert f.mutations.isEmpty();
        f.indexers.get(1).put("name","Authorized 1");
        assertState(apply(route,1,1080,true),"active");
        assert has(f.indexers.get(1),100)&&!has(f.indexers.get(2),100);
        assert f.mutations.equals(Arrays.asList("tag","proxy","add"));
        assert !m.value.contains("private-fixture-secret")&&!m.value.contains(KEY);
        route.revert(false);assert f.mutations.size()==3;
        // App restart uses the durable journal; other fields changed by the user are preserved by bulk Remove.
        f.indexers.get(1).put("priority",35).put("tags",new JSONArray().put(5).put(100).put(8));
        f.tags.put(8,new JSONObject().put("label","new unrelated").put("id",8));
        assertState(engine(f).status(),"active");
        assertState(engine(f).revert(true),"off");
        assert f.indexers.get(1).getInt("priority")==35;
        assert ids(f.indexers.get(1).getJSONArray("tags")).equals(new HashSet<>(Arrays.asList(5,8)));
        assert f.tags.containsKey(8)&&f.proxies.containsKey(20)&&m.value.isEmpty();
    }
    static void interrupted()throws Exception{
        for(String step:Arrays.asList("tag","proxy","add")){
            Fake f=new Fake(new Memory());f.failAfter=step;
            Map<String,Object> result=apply(engine(f),1,1080,true);
            assertState(result,step.equals("add")?"active":"pending");
            assert !f.journal.value.isEmpty();clean(f,engine(f));
        }
        Fake before=new Fake(new Memory());before.failBefore="tag";
        assertState(apply(engine(before),1,1080,true),"pending");
        assert before.mutations.isEmpty();clean(before,engine(before));
        for(String step:Arrays.asList("remove","delete-proxy","delete-tag")){
            Fake f=new Fake(new Memory());ScopedProxyRoute route=engine(f);assertState(apply(route,1,1080,true),"active");
            f.failAfter=step;assertState(route.revert(true),step.equals("delete-tag")?"off":"pending");
            clean(f,engine(f));
        }
    }
    static void conflicts()throws Exception{
        Fake f=new Fake(new Memory());ScopedProxyRoute route=engine(f);assertState(apply(route,1,1080,true),"active");
        int writes=f.mutations.size();
        f.indexers.get(2).put("tags",new JSONArray().put(6).put(100));
        assertState(route.status(),"conflict");assertState(route.revert(true),"conflict");assert f.mutations.size()==writes;
        f.indexers.get(2).put("tags",new JSONArray().put(6));f.foreignNotification=100;
        assertState(route.revert(true),"conflict");assert f.mutations.size()==writes;
        f.foreignNotification=0;
        JSONObject port=f.proxies.get(200).getJSONArray("fields").getJSONObject(1);port.put("value",9999);
        assertState(route.revert(true),"conflict");assert f.mutations.size()==writes;
        port.put("value",1080);assertState(new ScopedProxyRoute(f,f.journal,"b".repeat(32)).revert(true),"conflict");
        assert f.mutations.size()==writes;clean(f,route);
        Fake orphan=new Fake(new Memory());orphan.tags.put(100,new JSONObject().put("id",100).put("label","node01-socks5-"+"a".repeat(32)));
        assertState(engine(orphan).status(),"conflict");assertState(apply(engine(orphan),1,1080,true),"conflict");assert orphan.mutations.isEmpty();
        Fake wrong=new Fake(new Memory());wrong.version="other";assertState(apply(engine(wrong),1,1080,true),"conflict");assert wrong.mutations.isEmpty();
        Fake bad=new Fake(new Memory());bad.journal.value="{}";assertState(engine(bad).revert(true),"conflict");assert bad.mutations.isEmpty();
    }
    static void localHttp()throws Exception{
        Memory m=new Memory();Fake mock=new Fake(m);HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            try{
                assert KEY.equals(exchange.getRequestHeaders().getFirst("X-Api-Key"));
                String method=exchange.getRequestMethod(),path=exchange.getRequestURI().toString();
                assert exchange.getRequestURI().getRawQuery()==null||path.equals(ProwlarrFailureEvidence.PATH);
                byte[] bytes=exchange.getRequestBody().readAllBytes();
                String out=mock.request(method,path,bytes.length==0?null:new JSONObject(new String(bytes,StandardCharsets.UTF_8)));
                byte[] response=out.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(response.length==0?204:200,response.length==0?-1:response.length);
                if(response.length>0)exchange.getResponseBody().write(response);
            }catch(Throwable error){exchange.sendResponseHeaders(400,-1);}
            finally{exchange.close();}
        });
        server.start();
        try{
            ScopedProxyRoute route=new ScopedProxyRoute(new ScopedProxyRoute.HttpApi("http://127.0.0.1:"+server.getAddress().getPort(),KEY),m,KEY);
            assertState(route.status(),"off");assertState(apply(route,1,1080,true),"active");clean(mock,route);
            boolean denied=false;try{new ScopedProxyRoute.HttpApi("http://example.test:1080",KEY);}catch(IOException rejected){denied=true;}
            assert denied;
            int writes=mock.mutations.size();
            String local="http://127.0.0.1:"+server.getAddress().getPort();
            ScopedProxyRoute.HttpApi explicit=new ScopedProxyRoute.HttpApi(local,KEY);
            assert explicit.request("GET",ProwlarrFailureEvidence.PATH,null).equals(mock.logPage)&&mock.logReads==1;
            try{explicit.request("GET",ProwlarrFailureEvidence.PATH.replace("pageSize=32","pageSize=1000"),null);throw new AssertionError("Unbounded log URL");}catch(IOException expected){}
            try{explicit.request("POST",ProwlarrFailureEvidence.PATH,new JSONObject());throw new AssertionError("Log mutation");}catch(IOException expected){}
            ScopedProxyRoute.HttpApi observer=new ScopedProxyRoute.HttpApi(local,KEY,dev.hck.diag.ReadBudget.deadline(1500));
            JSONArray observed=new JSONArray(observer.request("GET","/api/v1/indexerproxy",null));
            assert observed.length()==1&&observed.getJSONObject(0).getInt("id")==20; // foreign proxy stays untouched
            try{observer.request("GET",ProwlarrFailureEvidence.PATH,null);throw new AssertionError("Passive log read");}catch(IOException expected){}
            assert mock.logReads==1;
            try{observer.request("POST","/api/v1/tag",new JSONObject().put("label","must-not-write"));throw new AssertionError("Observation mutation");}catch(IOException expected){}
            try{observer.request("GET","/api/v1/search?query=fixture&type=search&indexerIds=1",null);throw new AssertionError("Observation search");}catch(IOException expected){}
            try{new ScopedProxyRoute.HttpApi(local,KEY,System.nanoTime()-1).request("GET","/api/v1/indexerproxy",null);throw new AssertionError("Observation deadline");}catch(java.net.SocketTimeoutException expected){}
            assert mock.mutations.size()==writes;
        }finally{server.stop(0);}
    }
    static void embedded()throws Exception{
        try(FakeEngine e=new FakeEngine()){
            Fake f=new Fake(new Memory());f.embedded=e;ScopedProxyRoute route=embeddedRoute(f);
            String consent=embeddedSelection(route,1);assert consent.matches("[0-9a-f]{64}");
            assert embeddedSelection(route,2).isEmpty();
            // A completed ordinary preflight maps to the exact direct token
            // without allocating a profile, starting an engine or mutating the catalog.
            assert route.existingDirectSelection(1,consent,"authorized.example.org").equals(selection(route,1));
            assert e.starts==0&&f.mutations.isEmpty();
            boolean rejected=false;
            try{route.existingDirectSelection(1,consent,"different.example.org");}
            catch(ScopedProxyRoute.Refused denied){rejected=true;}
            assert rejected&&e.starts==0&&f.mutations.isEmpty();

            assertState(route.applyEmbedded(1,1,consent,false),"off");assert e.starts==0&&f.mutations.isEmpty();
            // A changed configured origin invalidates consent; never start an arbitrary destination.
            JSONObject idx=f.indexers.get(1);JSONObject base=idx.getJSONArray("fields").getJSONObject(1);
            base.put("value","https://127.0.0.1/");assert embeddedSelection(route,1).isEmpty();
            assertState(route.applyEmbedded(1,1,consent,true),"off");assert e.starts==0;
            base.put("value","https://someone.example.net/");assert embeddedSelection(route,1).isEmpty();
            // Equivalent effective origin is not consent to a changed saved configuration.
            base.put("value",JSONObject.NULL);
            assert !embeddedSelection(route,1).equals(consent);
            base.remove("value"); // Pinned serializer WhenWritingNull.
            assert !embeddedSelection(route,1).equals(consent);
            base.put("value","https://authorized.example.org/");
            assertState(route.applyEmbedded(1,1,consent,true),"active");
            assert e.auth==1&&e.starts==1&&e.current()!=null;
            assert !route.status().toString().contains(e.password)&&!route.status().toString().contains(e.username);
            assert !f.journal.value.contains(e.password)&&!f.journal.value.contains("authorized.example.org");
            assert f.mutations.equals(Arrays.asList("tag","proxy","add"))&&has(idx,100)&&!has(f.indexers.get(2),100);
            assertState(engine(f).status(),"pending"); // process/application restart has no live lease, no auto-start
            // Changing a source or credentials shape is not proof of a working route.
            base.put("value","https://someone.example.net/");assertState(route.status(),"pending");base.put("value","https://authorized.example.org/");
            JSONObject proxy=f.proxies.get(200);JSONObject user=proxy.getJSONArray("fields").getJSONObject(2);
            int n=f.mutations.size();user.put("value","foreign");
            assertState(route.status(),"conflict");
            assertState(route.revert(true),"conflict");assert f.mutations.size()==n&&e.current()!=null;
            // Explicit Stop must close even if ownership conflict prevents rollback.
            Map<String,Object> stopped=route.stopEmbedded(true);assertState(stopped,"conflict");
            assert Boolean.TRUE.equals(stopped.get("engineStopped"))&&e.current()==null&&f.mutations.size()==n&&!f.journal.value.isEmpty();
            user.put("value",e.username);assertState(route.status(),"pending");
            clean(f,route);assert e.starts==1&&e.stops==1&&e.markerStarts==1&&e.markerStops==1;
        }
        // Revert removes only exact owned profile and closes the matching live listener.
        try(FakeEngine e=new FakeEngine()){
            Fake f=new Fake(new Memory());f.embedded=e;ScopedProxyRoute route=embeddedRoute(f);
            assertState(route.applyEmbedded(1,0,embeddedSelection(route,1),true),"active");
            clean(f,route);assert e.current()==null&&e.stops==1;
        }
        // Explicit stop closes the process before any API rollback mutation.
        try(FakeEngine e=new FakeEngine()){
            Fake f=new Fake(new Memory());f.embedded=e;ScopedProxyRoute route=embeddedRoute(f);
            assertState(route.applyEmbedded(1,1,embeddedSelection(route,1),true),"active");
            f.stopBeforeRollback=true;
            Map<String,Object> result=route.stopEmbedded(true);
            assertState(result,"off");assert Boolean.TRUE.equals(result.get("engineStopped"))&&e.current()==null;
            clean(f,route);
        }
        // Ambiguous mutation after tag creation leaves journal for recovery, stops listener.
        try(FakeEngine e=new FakeEngine()){
            Fake f=new Fake(new Memory());f.embedded=e;ScopedProxyRoute route=embeddedRoute(f);
            f.failAfter="tag";
            assertState(route.applyEmbedded(1,1,embeddedSelection(route,1),true),"pending");
            assert e.current()==null&&!f.journal.value.isEmpty();clean(f,route);
        }
        // Response lost after authenticated proxy creation: masked readback detects ownership, never retries.
        try(FakeEngine e=new FakeEngine()){
            Fake f=new Fake(new Memory());f.embedded=e;ScopedProxyRoute route=embeddedRoute(f);
            f.failAfter="proxy";assertState(route.applyEmbedded(1,1,embeddedSelection(route,1),true),"pending");
            assert e.current()==null&&e.auth==1;clean(f,route);
        }
        // A stop for a neutral engine with legacy external profile must not remove the external profile.
        Fake legacy=new Fake(new Memory());ScopedProxyRoute direct=engine(legacy);
        assertState(apply(direct,1,1080,true),"active");
        int n=legacy.mutations.size();assertState(direct.stopEmbedded(true),"active");assert legacy.mutations.size()==n;clean(legacy,direct);
    }
    static JSONObject freshCandidate()throws Exception{
        JSONObject candidate=index(3,5).put("definitionName","new-fixture").put("tags",new JSONArray());
        candidate.remove("id");candidate.remove("added");return candidate;
    }
    static void preAddChecks()throws Exception{
        for(String failure:new String[]{"","test-source","save-source","lost-save","foreign-save","proxy"}){
            try(FakeEngine e=new FakeEngine()){
                Fake f=new Fake(new Memory());f.embedded=e;f.preAdd=true;
                ScopedProxyRoute route=embeddedRoute(f);
                JSONObject candidate=freshCandidate();
                String token=ScopedProxyRoute.candidateToken(candidate);
                assert token!=null&&token.matches("[0-9a-f]{64}");
                assertState(route.addEmbedded(candidate,1,token,false),"off");assert f.mutations.isEmpty();
                assertState(route.addEmbedded(candidate,1,"a".repeat(64),true),"off");assert f.mutations.isEmpty();
                if(failure.equals("test-source")||failure.equals("save-source"))f.failBefore=failure;
                if(failure.equals("lost-save")||failure.equals("foreign-save"))f.failAfter="save-source";
                if(failure.equals("foreign-save"))f.foreignOnSave=true;
                if(failure.equals("proxy"))f.failAfter="proxy";
                Map<String,Object> state=route.addEmbedded(candidate,1,token,true);
                if(failure.isEmpty()||failure.equals("lost-save")){
                    assertState(state,"active");assert state.get("sourceId").equals(3);
                    assert new JSONObject(f.journal.value).getInt("version")==2;
                    assert f.mutations.stream().filter(v->v.equals("save-source")).count()==1;
                    assertState(route.revert(true),"off");
                    assert f.indexers.containsKey(3)&&!has(f.indexers.get(3),100);
                }else if(failure.equals("foreign-save")){
                    assertState(state,"conflict");assert f.indexers.containsKey(3)&&has(f.indexers.get(3),100);
                    assert f.proxies.containsKey(200)&&f.tags.containsKey(100)&&!f.journal.value.isEmpty();
                    assert e.current()==null;
                }else{
                    assertState(state,"off");assert !f.indexers.containsKey(3)&&f.journal.value.isEmpty();
                    assert !f.proxies.containsKey(200)&&!f.tags.containsKey(100)&&e.current()==null;
                }
                assert has(f.indexers.get(1),5)&&has(f.indexers.get(2),6)&&f.proxies.containsKey(20);
                assert f.searchCalls==0;
            }
        }
    }
    static void searchLifecycle()throws Exception{
        Fake empty=new Fake(new Memory());
        assert engine(empty).beforeSearch()==ScopedProxyRoute.SearchGuard.READY;
        assert empty.mutations.isEmpty()&&empty.searchCalls==0;
        try(FakeEngine e=new FakeEngine()){
            Fake f=new Fake(new Memory());f.embedded=e;ScopedProxyRoute route=embeddedRoute(f);
            assertState(route.applyEmbedded(1,3,embeddedSelection(route,1),true),"active");
            assert route.beforeSearch()==ScopedProxyRoute.SearchGuard.READY;
            e.nearExpiry=true;
            String token=String.valueOf(route.status().get("searchSelection"));
            assert route.checkSearch(1,"embedded",token,"NODE01 synthetic",true).get("status").equals("stale");
            assert f.searchCalls==0;
            assert route.beforeSearch()==ScopedProxyRoute.SearchGuard.RESTORED;
            assert e.current()==null&&f.journal.value.isEmpty()&&!has(f.indexers.get(1),100)&&!has(f.indexers.get(2),100);
            assert route.beforeSearch()==ScopedProxyRoute.SearchGuard.READY&&f.searchCalls==0;
            assert e.starts==1&&e.stops==1;
        }
        try(FakeEngine e=new FakeEngine()){
            Fake f=new Fake(new Memory());f.embedded=e;ScopedProxyRoute route=embeddedRoute(f);
            assertState(route.applyEmbedded(1,1,embeddedSelection(route,1),true),"active");
            e.stop(); // app process restart or native expiration
            f.indexers.get(2).put("tags",new JSONArray().put(100));
            int mutations=f.mutations.size();
            assert route.beforeSearch()==ScopedProxyRoute.SearchGuard.PENDING;
            assert f.mutations.size()==mutations&&!f.journal.value.isEmpty()&&f.searchCalls==0;
            f.indexers.get(2).put("tags",new JSONArray());
            assert route.beforeSearch()==ScopedProxyRoute.SearchGuard.RESTORED;
            assert f.journal.value.isEmpty()&&f.searchCalls==0;
        }
        Fake legacy=new Fake(new Memory());ScopedProxyRoute external=engine(legacy);
        assertState(apply(external,1,1080,true),"active");
        int count=legacy.mutations.size();
        assert external.beforeSearch()==ScopedProxyRoute.SearchGuard.READY&&legacy.mutations.size()==count;
        clean(legacy,external);
    }
    static void additionalProfiles()throws Exception {
        for(int profile:new int[]{2,3,4,6,7}){
            try(FakeEngine e=new FakeEngine()){
                Fake f=new Fake(new Memory());f.embedded=e;ScopedProxyRoute route=embeddedRoute(f);
                String consent=embeddedSelection(route,1);
                assertState(route.applyEmbedded(1,5,consent,true),"off");
                assert e.starts==0;
                Map<String,Object> result=route.applyEmbedded(1,profile,consent,true);
                assertState(result,"active");
                assert Objects.equals(result.get("profile"),profile);
                assert new JSONObject(f.journal.value).getInt("profile")==profile;
                assert e.auth==1&&e.current().profile==profile;
                String persisted=f.journal.value;
                assertState(embeddedRoute(f).status(),"active");
                assert f.journal.value.equals(persisted):"Read of existing single journal changed it";
                assertState(route.revert(true),"off");
                unchanged(f);
            }
        }
    }
    static void directComparison()throws Exception{
        try(FakeEngine e=new FakeEngine()){
            Fake f=new Fake(new Memory());f.embedded=e;
            ScopedProxyRoute route=embeddedRoute(f);
            String consent=embeddedSelection(route,1),token=selection(route,1);
            assert route.existingOrigin(1,consent).equals("authorized.example.org");
            SourceRouteChoice.Result probe=SourceRouteChoice.select((profile,remaining)->{
                assert profile==-1;return SourceRouteChoice.State.TCP;
            },()->true,()->0L,18000);
            assert !probe.ready()&&f.searchCalls==0;
            // A new, separate consent must still use normal identity and pause checks.
            f.searchBlocked=true;
            Map<String,Object> paused=route.checkSearch(1,"direct",token,"NODE01 synthetic",true,()->true,null,false);
            assert Boolean.FALSE.equals(paused.get("searchDispatched"))&&paused.get("status").equals("backoff")&&f.searchCalls==0;
            f.searchBlocked=false;
            Map<String,Object> found=route.checkSearch(1,"direct",token,"NODE01 synthetic",true,()->true,null,false);
            assert Boolean.TRUE.equals(found.get("searchDispatched"))&&found.get("count").equals(1)&&f.searchCalls==1;
            f.indexers.get(1).put("name","changed fixture");
            assert route.checkSearch(1,"direct",token,"NODE01 synthetic",true,()->true,null,false).get("status").equals("stale");
            assert f.searchCalls==1&&e.starts==0&&f.mutations.isEmpty()&&f.journal.value.isEmpty();
        }
    }
    static void countOnlyChecks()throws Exception{
        Fake f=new Fake(new Memory());ScopedProxyRoute route=engine(f);
        String token=selection(route,1);
        Map<String,Object> denied=route.checkSearch(1,"direct",token,"NODE01 synthetic",false);
        assert denied.get("status").equals("refused")&&f.searchCalls==0;
        Map<String,Object> found=route.checkSearch(1,"direct",token,"NODE01 synthetic",true);
        assert found.get("status").equals("ok")&&found.get("count").equals(1)&&found.get("inlineCount").equals(0)&&f.searchCalls==1;
        assert !found.toString().contains("private-results-fixture")&&!found.toString().contains("NODE01 synthetic")&&!found.toString().contains("never-fetch");
        f.searchEmpty=true;
        assert route.checkSearch(1,"direct",token,"NODE01 synthetic",true).get("status").equals("empty");
        f.searchEmpty=false;f.searchWrongSource=true;
        assert route.checkSearch(1,"direct",token,"NODE01 synthetic",true).get("status").equals("error");
        f.searchWrongSource=false;f.searchBlocked=true;
        Map<String,Object> blocked=route.checkSearch(1,"direct",token,"NODE01 synthetic",true);
        assert blocked.get("status").equals("backoff")&&blocked.get("retryAfterSeconds") instanceof Number&&f.searchCalls==3;
        assert Boolean.FALSE.equals(blocked.get("searchDispatched"))&&blocked.get("failureCategory").equals("unknown")&&f.logReads==0;
        f.searchBlocked=false;f.blockDuringSearch=true;
        Map<String,Object> dispatched=route.checkSearch(1,"direct",token,"NODE01 synthetic",true);
        assert dispatched.get("status").equals("backoff")&&Boolean.TRUE.equals(dispatched.get("searchDispatched"));
        assert f.searchCalls==4&&f.mutations.isEmpty();
        f.blockDuringSearch=false;f.searchBlocked=false;
        Map<String,Object> active=apply(route,1,1080,true);
        String scoped=String.valueOf(active.get("searchSelection"));
        assert route.checkSearch(1,"direct",token,"NODE01 synthetic",true).get("status").equals("stale");
        assert route.checkSearch(1,"external",scoped,"NODE01 synthetic",true).get("status").equals("ok");
        assert f.searchCalls==5;clean(f,route);
        f.expiryOverride=java.time.Instant.now().minusSeconds(30).toString();
        assert route.checkSearch(1,"direct",selection(route,1),"NODE01 synthetic",true).get("status").equals("ok");
        assert f.searchCalls==6;
        f.expiryOverride="invalid";
        assert route.checkSearch(1,"direct",selection(route,1),"NODE01 synthetic",true).get("status").equals("backoff");
        assert f.searchCalls==6;
        f.expiryOverride=null;f.omittedPause=true;
        assert route.checkSearch(1,"direct",selection(route,1),"NODE01 synthetic",true).get("status").equals("ok");
        assert f.searchCalls==7;
    }
    static void failureDiagnosis()throws Exception{
        Fake f=new Fake(new Memory());ScopedProxyRoute route=engine(f);
        String token=selection(route,1),now=java.time.Instant.now().toString();
        f.searchBlocked=true;f.failureAt=now;
        JSONObject log=new JSONObject().put("time",now).put("level","warn")
            .put("message","Request Limit reached for Authorized 1. Disabled for 00:02:00")
            .put("exceptionType","NzbDrone.Common.Http.TooManyRequestsException")
            .put("exception","raw URL https://private-fixture.test/?key=secret-private-value");
        f.logPage=new JSONObject().put("records",new JSONArray().put(log)).toString();
        // Normal status never reads warning logs.
        route.status();assert f.logReads==0;
        assert route.checkSearch(1,"direct",token,"",false,()->true,null,true).get("status").equals("refused")&&f.logReads==0;
        Map<String,Object> r=route.checkSearch(1,"direct",token,"",true,()->true,null,true);
        assert r.get("status").equals("backoff")&&Boolean.FALSE.equals(r.get("searchDispatched"))&&r.get("failureCategory").equals("rate_limit");
        assert "unknown".equals(r.get("failureRole"))&&"unknown".equals(r.get("externalRequestEvidence"));
        assert r.get("failureEvidence").equals("local_log")&&!r.toString().contains("secret-private-value")&&!r.toString().contains("private-fixture");
        assert f.logReads==1&&f.searchCalls==0&&f.mutations.isEmpty();
        String pauseId=(String)r.get("pauseIdentity");
        assert pauseId.matches("[0-9a-f]{64}")&&!r.toString().contains(now)&&!r.toString().contains(f.fixedPauseUntil);
        assert ((Map<?,?>)((List<?>)route.status().get("sources")).get(0)).get("pauseIdentity").equals(pauseId);
        assert f.logReads==1&&f.searchCalls==0;
        // Same interval and exact source/route gives same identity despite
        // timestamp formatting and countdown changes. Different expiry,
        // failure timestamp, duplicate status and changed source must not.
        f.expiryOverride=java.time.OffsetDateTime.parse(f.fixedPauseUntil).withOffsetSameInstant(java.time.ZoneOffset.ofHours(1)).toString();
        assert ((Map<?,?>)((List<?>)route.status().get("sources")).get(0)).get("pauseIdentity").equals(pauseId);
        f.expiryOverride=java.time.Instant.parse(f.fixedPauseUntil).plusSeconds(30).toString();
        assert !((Map<?,?>)((List<?>)route.status().get("sources")).get(0)).get("pauseIdentity").equals(pauseId);
        f.expiryOverride=null;
        f.failureAt=java.time.Instant.parse(now).minusSeconds(1).toString();
        assert !((Map<?,?>)((List<?>)route.status().get("sources")).get(0)).get("pauseIdentity").equals(pauseId);
        f.failureAt=now;f.indexers.get(1).put("priority",26);
        assert !((Map<?,?>)((List<?>)route.status().get("sources")).get(0)).get("pauseIdentity").equals(pauseId);
        f.indexers.get(1).put("priority",25);
        f.duplicateStatus=true;
        Map<?,?> ambiguous=(Map<?,?>)((List<?>)route.status().get("sources")).get(0);
        assert ambiguous.containsKey("retryAfterSeconds")&&!ambiguous.containsKey("pauseIdentity");
        f.duplicateStatus=false;
        f.logHook=()->f.expiryOverride=java.time.Instant.parse(f.fixedPauseUntil).plusSeconds(20).toString();
        r=route.checkSearch(1,"direct",token,"",true,()->true,null,true);
        assert r.get("status").equals("backoff")&&!r.containsKey("pauseIdentity")&&r.get("failureCategory").equals("unknown");
        assert f.searchCalls==0&&f.logReads==2;
        f.logHook=()->{};f.expiryOverride=null;f.logReads=1;

        f.searchBlocked=false;
        r=route.checkSearch(1,"direct",token,"",true,()->true,null,true);
        assert r.get("status").equals("pause_cleared")&&Boolean.FALSE.equals(r.get("searchDispatched"))&&!r.containsKey("count")&&f.searchCalls==0;
        // Physical build31 shape: local API responds 200 [] and then selected
        // indexer appears paused. A dispatched local request isn't empty success.
        f.blockDuringSearch=true;f.blockWithEmptyResponse=true;
        r=route.checkSearch(1,"direct",token,"NODE01 synthetic",true);
        assert r.get("status").equals("backoff")&&Boolean.TRUE.equals(r.get("searchDispatched"))&&r.get("failureCategory").equals("rate_limit");
        assert !r.containsKey("count")&&f.searchCalls==1&&f.logReads==2&&f.mutations.isEmpty();
        f.logPage="{}";
        r=route.checkSearch(1,"direct",token,"",true,()->true,null,true);
        assert r.get("status").equals("backoff")&&r.get("failureCategory").equals("unknown")&&f.searchCalls==1;
        // This fixture's hosts match. Duplicate names also make attribution
        // impossible, so even the warning page must not be read.
        f.indexers.get(2).put("name","Authorized 1");
        int before=f.logReads;
        r=route.checkSearch(1,"direct",token,"",true,()->true,null,true);
        assert r.get("status").equals("backoff")&&r.get("failureCategory").equals("unknown")&&f.logReads==before;
        f.indexers.get(2).put("name","Authorized 2");
        f.blockDuringSearch=false;f.searchBlocked=false;
        Map<String,Object> active=apply(route,1,1080,true);
        String activeToken=(String)active.get("searchSelection");
        f.searchBlocked=true;
        Map<String,Object> activePause=route.status();
        assert Boolean.TRUE.equals(activePause.get("pauseChecked"))&&activePause.get("pauseIdentity") instanceof String;
        assert !pauseId.equals(activePause.get("pauseIdentity"));
        r=route.checkSearch(1,"external",activeToken,"",true,()->true,null,true);
        assert r.get("pauseIdentity").equals(activePause.get("pauseIdentity"));
        assert f.searchCalls==1;
        f.searchBlocked=false;
        clean(f,route);
    }
    static void readinessChecks()throws Exception{
        Fake f=new Fake(new Memory());ScopedProxyRoute route=engine(f);
        Map<String,Object> state=route.status();String token=selection(route,1);
        assert state.get("searchState").equals("available")&&state.get("sourcesEnabled").equals(2)&&state.get("sourcesTotal").equals(2);
        f.indexers.get(1).put("enable",false);
        assert route.checkSearch(1,"direct",token,"NODE01 synthetic",true).get("status").equals("source_disabled");
        f.indexers.get(2).put("enable",false);
        state=route.status();assert state.get("searchState").equals("no_enabled")&&state.get("sourcesEnabled").equals(0);
        f.indexers.get(2).put("enable",true);f.indexers.remove(1);
        assert route.checkSearch(1,"direct",token,"NODE01 synthetic",true).get("status").equals("source_missing");
        state=route.status();assert state.get("searchState").equals("route_unconfirmed");
        f.indexers.clear();
        state=route.status();assert state.get("searchState").equals("no_sources")&&state.get("sourcesTotal").equals(0);
        assert route.checkSearch(1,"direct",token,"NODE01 synthetic",true).get("status").equals("no_sources");
        assert f.searchCalls==0&&f.mutations.isEmpty();
    }

    static void batchEpochChecks()throws Exception{
        Fake f=new Fake(new Memory());ScopedProxyRoute route=engine(f);
        String token=selection(route,1);
        // Entry gate beats even local snapshot reads; no external dispatch.
        assert route.checkSearch(1,"direct",token,"NODE01 synthetic",true,()->false).get("status").equals("network_changed");
        int[] checks={0};
        // Change after snapshot/backoff, before the search request itself.
        assert route.checkSearch(1,"direct",token,"NODE01 synthetic",true,()->++checks[0]==1).get("status").equals("network_changed");
        assert f.searchCalls==0&&f.mutations.isEmpty();
        checks[0]=0;
        // Change during one allowed search: discard its count, never retry.
        Map<String,Object> stale=route.checkSearch(1,"direct",token,"NODE01 synthetic",true,()->++checks[0]<=2);
        assert stale.get("status").equals("network_changed")&&!stale.containsKey("count")&&f.searchCalls==1;
        assert route.checkSearch(1,"direct",token,"NODE01 synthetic",true,()->true).get("status").equals("ok");
        assert f.searchCalls==2&&f.mutations.isEmpty();
    }
    static void exactConfigAndMutationEpoch()throws Exception{
        Fake f=new Fake(new Memory());ScopedProxyRoute route=engine(f);
        String token=selection(route,1);
        f.indexers.get(1).put("priority",30);
        assertState(route.apply(1,1080,token,true,()->true),"off");
        assert f.mutations.isEmpty();
        assert route.checkSearch(1,"direct",token,"NODE01 synthetic",true).get("status").equals("stale");
        assert f.searchCalls==0;
        token=selection(route,1);
        assertState(route.apply(1,1080,token,true,()->false),"off");
        assert f.mutations.isEmpty();
        boolean[] current={true};
        f.mutationHook=()->current[0]=false;
        assertState(route.apply(1,1080,token,true,()->current[0]),"pending");
        assert f.mutations.equals(Collections.singletonList("tag"));
        f.mutationHook=()->{};assertState(route.revert(true),"off");assert f.journal.value.isEmpty();
        // Change only a non-origin business setting during proxy creation.
        f=new Fake(new Memory());route=engine(f);Fake changed=f;
        f.mutationHook=()->{if(changed.mutations.contains("proxy"))try{
            changed.indexers.get(1).put("priority",35);
        }catch(Exception e){throw new RuntimeException(e);}};
        assertState(route.apply(1,1080,selection(route,1),true,()->true),"pending");
        assert f.mutations.equals(Arrays.asList("tag","proxy"));
        f.mutationHook=()->{};assertState(route.revert(true),"off");assert f.journal.value.isEmpty();
        assert f.indexers.get(1).getInt("priority")==35;
    }
    static void memoryObservationExactIdentity()throws Exception{
        Fake f=new Fake(new Memory());ScopedProxyRoute route=engine(f);
        String token=selection(route,1);
        ScopedProxyRoute.MemoryIdentity starting=route.memoryIdentity(1,"direct",token);
        assert starting!=null;
        int[] calls={0};
        assert route.checkSearch(1,"direct",token,"NODE01 synthetic",true,()->true,(identity,source,profile,report)->{
            assert starting.same(identity)&&source==1&&profile==-1;
            assert report.get("inlineCount").equals(0);
            calls[0]++;
        }).get("status").equals("ok");
        assert calls[0]==1&&f.searchCalls==1;
        f.indexers.get(1).put("priority",29);
        assert route.checkSearch(1,"direct",token,"NODE01 synthetic",true,()->true,(identity,source,profile,report)->calls[0]++)
            .get("status").equals("stale")&&calls[0]==1&&f.searchCalls==1;
        assert !starting.same(route.memoryIdentity(1,"direct",selection(route,1)));
        try(FakeEngine e=new FakeEngine()){
            Fake fixture=new Fake(new Memory());fixture.embedded=e;ScopedProxyRoute embedded=embeddedRoute(fixture);
            ScopedProxyRoute.MemoryIdentity before=embedded.memoryIdentity(1,"direct",selection(embedded,1));
            Map<String,Object> applied=embedded.applyEmbedded(1,1,embeddedSelection(embedded,1),true);
            assertState(applied,"active");
            assert before.same(embedded.memoryIdentity(1,"embedded",(String)applied.get("searchSelection")));
            assertState(embedded.revert(true),"off");
            assert before.same(embedded.memoryIdentity(1,"direct",selection(embedded,1)));
        }
    }
    static void localSearchFailureProof()throws Exception{
        Fake f=new Fake(new Memory());ScopedProxyRoute route=engine(f);String token=selection(route,1);
        for(int code:new int[]{429,503})for(int wait:new int[]{0,120}){
            f.pauseControlCode=code;f.pauseControlWait=wait;
            Map<String,Object> stop=route.checkSearch(1,"direct",token,"NODE01 synthetic",true);
            assert (code==429?"local_rate_limit":"local_service_unavailable").equals(stop.get("status"));
            assert Boolean.FALSE.equals(stop.get("searchDispatched"))&&f.searchCalls==0;
            assert wait>0?Integer.valueOf(wait).equals(stop.get("retryAfterSeconds")):!stop.containsKey("retryAfterSeconds");
        }
        f.pauseControlCode=0;f.pauseUnavailable=true;
        Map<String,Object> r=route.checkSearch(1,"direct",token,"NODE01 synthetic",true);
        assert "pause_unknown".equals(r.get("status"))&&Boolean.FALSE.equals(r.get("searchDispatched"))&&f.searchCalls==0;
        f.pauseUnavailable=false;f.pauseLostDuringSearch=true;
        r=route.checkSearch(1,"direct",token,"NODE01 synthetic",true);
        assert "pause_unknown".equals(r.get("status"))&&Boolean.TRUE.equals(r.get("searchDispatched"))&&!r.containsKey("count")&&f.searchCalls==1;
        f.pauseLostDuringSearch=false;f.pauseUnavailable=false;
        int n=f.searchCalls;
        for(int code:new int[]{401,403,429,503,400}){
            f.searchHttpStatus=code;f.pauseLostDuringSearch=code==429||code==503;
            r=route.checkSearch(1,"direct",token,"NODE01 synthetic",true);
            String expected=code==401?"local_auth":code==403?"local_access_denied":code==429?"local_rate_limit":code==503?"local_service_unavailable":"local_http_rejected";
            f.pauseUnavailable=false;f.pauseLostDuringSearch=false;
            assert code!=429||Integer.valueOf(37).equals(r.get("retryAfterSeconds"));
            assert expected.equals(r.get("status"))&&Integer.valueOf(code).equals(r.get("localHttpStatus"))&&"local_api".equals(r.get("failureEvidence"));
            assert Boolean.TRUE.equals(r.get("searchDispatched"))&&"unknown".equals(r.get("externalRequestEvidence"))&&f.searchCalls==++n;
        }
        f.searchHttpStatus=0;
        assert "ok".equals(route.checkSearch(1,"direct",token,"NODE01 synthetic",true).get("status"));
        assert f.searchCalls==n+1&&f.mutations.isEmpty()&&f.journal.value.isEmpty();
        System.out.println("P1 local API classification: unknown pause before/after dispatch, 401/403/429/503/400, no retries or mutation PASS");
    }
    public static void main(String[] args)throws Exception{
        localSearchFailureProof();
        roundTrip();interrupted();conflicts();localHttp();embedded();preAddChecks();searchLifecycle();additionalProfiles();directComparison();countOnlyChecks();failureDiagnosis();readinessChecks();batchEpochChecks();exactConfigAndMutationEpoch();memoryObservationExactIdentity();
        System.out.println("Scoped SOCKS5: exact single-indexer bulk tags, durable lost-response recovery, readback, foreign use refusal, local HTTP contract; embedded authenticated SOCKS5 mock, masked credentials, stale lease and explicit stop");
    }
}
