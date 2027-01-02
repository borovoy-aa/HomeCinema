package dev.hck.homecinema;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.json.*;

public final class SavedSourceAlternateTest{
    static JSONObject row(boolean saved)throws Exception{
        JSONObject r=new JSONObject().put("name","Authorized synthetic").put("implementation","Cardigann")
            .put("definitionName","synthetic").put("configContract","CardigannSettings").put("protocol","torrent")
            .put("privacy","public").put("supportsSearch",true).put("enable",saved).put("downloadClientId",0)
            .put("indexerUrls",new JSONArray().put("https://primary.example.org/root/").put("https://primary.example.org/path/")
                .put("https://host.example.org/?token=secret").put("https://alternative.example.org/path/"))
            .put("tags",new JSONArray()).put("fields",new JSONArray()
                .put(new JSONObject().put("name","definitionFile").put("value","synthetic"))
                .put(new JSONObject().put("name","baseUrl").put("value",JSONObject.NULL))
                .put(new JSONObject().put("name","baseSettings.queryLimit").put("value",JSONObject.NULL)));
        if(saved)r.put("id",7).put("added","2026-12-26T00:00:00Z").put("appProfileId",99);
        return r;
    }
    public static void main(String[] args)throws Exception{
        if(args.length==1&&"child-proof".equals(args[0])){
            // Process-local fixture check; parent captures the synthetic value, never writes it to CI logs.
            System.out.print(SavedSourceAlternate.resourceFingerprint(row(true)));return;
        }
        JSONObject schema=row(false),saved=row(true);
        String fingerprint=SavedSourceAlternate.resourceFingerprint(saved);
        String unkeyed=Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(saved.toString().getBytes(StandardCharsets.UTF_8)));
        assert !fingerprint.equals(unkeyed) : "Catalog capability must not expose the unkeyed settings digest";
        assert fingerprint.equals(SavedSourceAlternate.resourceFingerprint(new JSONObject(saved.toString())));
        assert !fingerprint.equals(SavedSourceAlternate.resourceFingerprint(new JSONObject(saved.toString()).put("priority",3)));
        Process child=new ProcessBuilder(System.getProperty("java.home")+"/bin/java","-cp",System.getProperty("java.class.path"),SavedSourceAlternateTest.class.getName(),"child-proof").start();
        try{
            assert child.waitFor(15,java.util.concurrent.TimeUnit.SECONDS)&&child.exitValue()==0;
            String separate=new String(child.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
            assert separate.matches("[A-Za-z0-9+/]{43}=")&&!separate.equals(fingerprint) : "A restarted process accepted prior scope";
        }finally{child.destroyForcibly();}
        SavedSourceAlternate c=SavedSourceAlternate.prepare(saved,schema);
        assert c!=null;assert "https://alternative.example.org/path/".equals(c.alternate);
        assert "https://primary.example.org/root/".equals(c.primary);
        JSONObject payload=c.testPayload(3);
        assert !payload.has("id")&&payload.optInt("appProfileId")==3&&payload.optInt("downloadClientId")==0;
        assert c.alternate.equals(SourceSetup.candidateAddress(payload));
        JSONObject copy=new JSONObject(saved.toString());
        copy.getJSONArray("fields").put(new JSONObject().put("name","cookie").put("value","secret"));
        assert SavedSourceAlternate.prepare(copy,schema)==null;
        copy=new JSONObject(saved.toString()).put("tags",new JSONArray().put(5));
        assert SavedSourceAlternate.prepare(copy,schema)==null;
        copy=new JSONObject(saved.toString());
        copy.getJSONArray("fields").getJSONObject(2).put("value",15);
        assert SavedSourceAlternate.prepare(copy,schema)==null;
        copy=new JSONObject(saved.toString());
        copy.getJSONArray("fields").getJSONObject(1).put("value","https://primary.example.org/undeclared/");
        assert SavedSourceAlternate.prepare(copy,schema)==null;

        // Exact source catalog order is part of the identity; reject tampering.
        copy=new JSONObject(saved.toString()).put("indexerUrls",new JSONArray()
            .put("https://alternative.example.org/path/").put("https://primary.example.org/root/")
            .put("https://primary.example.org/path/").put("https://host.example.org/?token=secret"));
        assert SavedSourceAlternate.prepare(copy,schema)==null;
        copy=new JSONObject(saved.toString());
        copy.getJSONArray("indexerUrls").put("https://unrelated.example.org/");
        assert SavedSourceAlternate.prepare(copy,schema)==null;
        assert c.token.equals(SavedSourceAlternate.prepare(new JSONObject(saved.toString()),new JSONObject(schema.toString())).token);

        // Report-level visibility is not permission to copy a saved source or
        // run POST indexer/test. Each public control must match its typed default.
        JSONObject cb=new JSONObject().put("name","stripcyrillic").put("type","checkbox").put("value",false);
        JSONObject cb2=new JSONObject(cb.toString()).put("name","addrussiantotitle");
        JSONArray options=new JSONArray();
        for(String label:Arrays.asList("created","title","seeders","size"))options.put(new JSONObject().put("value",options.length()).put("name",label));
        JSONObject sort=new JSONObject().put("name","sort").put("type","select").put("value",0).put("selectOptions",options);
        for(JSONObject field:new JSONObject[]{cb,cb2,sort}){
            JSONObject sa=new JSONObject(saved.toString()),sc=new JSONObject(schema.toString());
            sa.getJSONArray("fields").put(new JSONObject(field.toString()));sc.getJSONArray("fields").put(new JSONObject(field.toString()));
            assert SavedSourceAlternate.prepare(sa,sc)==null : "Original draft Test must remain blocked";
            SavedSourceAlternate cap=SavedSourceAlternate.forCatalog(sa,sc);
            assert cap!=null&&cap.tlsOnly&&"pinned_api_saved_id_only".equals(SavedSourceAlternate.reason(sa,sc,cap));
            try{cap.testPayload(3);throw new AssertionError("TLS-only candidate built an HTTP body");}catch(IllegalArgumentException expected){}
            sa.getJSONArray("fields").getJSONObject(3).put("value",field==sort?1:true);
            assert SavedSourceAlternate.forCatalog(sa,sc)==null;
        }
        for(JSONObject dangerous:new JSONObject[]{new JSONObject(cb.toString()).put("name","cookie"),
                new JSONObject(cb.toString()).put("type","textbox"),new JSONObject(cb.toString()).put("privacy","password"),
                new JSONObject(sort.toString()).put("value","0"),new JSONObject(sort.toString()).put("value",999),
                new JSONObject(sort.toString()).put("selectOptions",new JSONArray().put(new JSONObject().put("name","custom").put("value",0)))}){
            JSONObject sa=new JSONObject(saved.toString()),sc=new JSONObject(schema.toString());
            sa.getJSONArray("fields").put(dangerous);sc.getJSONArray("fields").put(dangerous);
            assert SavedSourceAlternate.forCatalog(sa,sc)==null;
        }
        JSONObject secret=new JSONObject(saved.toString());secret.getJSONArray("fields").put(new JSONObject().put("name","cookie").put("type","textbox").put("value","not-exported"));
        assert "requires_authorization_or_custom_settings".equals(SavedSourceAlternate.reason(secret,schema,null));
        JSONObject changed=new JSONObject(saved.toString());changed.getJSONArray("indexerUrls").put("https://changed.example.org/");
        assert "catalog_addresses_changed".equals(SavedSourceAlternate.reason(changed,schema,null));
        JSONObject restricted=new JSONObject(saved.toString()).put("tags",new JSONArray().put(7));
        assert "custom_saved_settings".equals(SavedSourceAlternate.reason(restricted,schema,null));

        AtomicBoolean editDuringTest=new AtomicBoolean();
        AtomicReference<JSONObject> resource=new AtomicReference<>(saved);
        AtomicReference<String> proxies=new AtomicReference<>("[]"),pauses=new AtomicReference<>("[]");
        AtomicInteger tests=new AtomicInteger(),mutations=new AtomicInteger(),calls=new AtomicInteger(),testStatus=new AtomicInteger(200);
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/v1/system/status",x->send(x,200,"{\"appName\":\"Prowlarr\",\"version\":\"3.1.0.5799\"}"));
        server.createContext("/api/v1/indexer/schema",x->send(x,200,new JSONArray().put(schema).toString()));
        server.createContext("/api/v1/indexerproxy",x->send(x,200,proxies.get()));
        server.createContext("/api/v1/indexerstatus",x->send(x,200,pauses.get()));
        server.createContext("/api/v1/appprofile",x->send(x,200,"[{\"id\":3}]"));
        server.createContext("/api/v1/indexer/test",x->{
            tests.incrementAndGet();
            try{
                JSONObject b=new JSONObject(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                assert "POST".equals(x.getRequestMethod())&&!b.has("id")&&b.optInt("appProfileId")==3;
                assert c.alternate.equals(SourceSetup.candidateAddress(b))&&!b.toString().contains("cookie");
                if(editDuringTest.get())resource.set(new JSONObject(saved.toString()).put("name","Concurrent edit"));
                send(x,testStatus.get(),"{}");
            }catch(Exception e){send(x,500,"{}");}
        });
        server.createContext("/api/v1/indexer",x->{
            if(!"GET".equals(x.getRequestMethod())){mutations.incrementAndGet();send(x,409,"{}");}
            else send(x,200,new JSONArray().put(resource.get()).toString());
        });
        server.start();
        try{
            SourceSetup setup=new SourceSetup("http://127.0.0.1:"+server.getAddress().getPort(),"fixture");
            JSONObject catalog=setup.catalog().getJSONObject(0);String token=catalog.getString("reserveSelection");
            assert token.equals(c.token)&&catalog.getInt("reserveSourceId")==7;
            String base="http://127.0.0.1:"+server.getAddress().getPort();
            SearchResults.WAITS.observe(base,Collections.singleton(7),429,"120");
            assert !setup.catalog().getJSONObject(0).has("reserveSelection");
            Map<String,Object> hold=setup.diagnoseSavedAlternate(7,token,true,()->true,host->{throw new AssertionError("Paused source contacted");});
            assert "source_limited".equals(hold.get("alternateSearchReason"));
            SearchResults.WAITS.clearForTest(base);
            AtomicBoolean current=new AtomicBoolean(true);
            SourceSetup.AlternateConnection checked=host->{
                calls.incrementAndGet();
                return new SourceRouteChoice.Result(host.equals(c.primaryHost)?SourceRouteChoice.State.TCP:SourceRouteChoice.State.OK,-1);
            };
            Map<String,Object> result=setup.diagnoseSavedAlternate(7,token,true,current::get,checked);
            assert Boolean.TRUE.equals(result.get("tested"))&&Boolean.FALSE.equals(result.get("saved"))&&c.alternate.equals(result.get("address"));
            assert calls.get()==2&&tests.get()==1&&mutations.get()==0&&saved.similar(resource.get());
            result=setup.diagnoseSavedAlternate(7,token,false,current::get,checked);
            assert !Boolean.TRUE.equals(result.get("tested"))&&calls.get()==2&&tests.get()==1;
            result=setup.diagnoseSavedAlternate(7,token,true,current::get,host->{calls.incrementAndGet();return new SourceRouteChoice.Result(SourceRouteChoice.State.CERTIFICATE,-2);});
            assert !result.containsKey("address")&&calls.get()==3&&tests.get()==1;
            resource.set(new JSONObject(saved.toString()).put("name","Changed"));
            result=setup.diagnoseSavedAlternate(7,token,true,current::get,checked);
            assert !result.containsKey("address")&&calls.get()==3;
            resource.set(saved);proxies.set("[{\"id\":12}]");
            result=setup.diagnoseSavedAlternate(7,token,true,current::get,checked);
            assert !result.containsKey("address")&&calls.get()==3;
            proxies.set("[]");pauses.set("[{\"indexerId\":7,\"disabledTill\":\"2099-01-01T00:00:00Z\"}]");
            result=setup.diagnoseSavedAlternate(7,token,true,current::get,checked);
            assert !result.containsKey("address")&&calls.get()==3;
            assert "source_limited".equals(result.get("alternateSearchReason"));
            pauses.set("[{\"indexerId\":7,\"disabledTill\":\"uncertain\"}]");
            result=setup.diagnoseSavedAlternate(7,token,true,current::get,checked);
            assert "pause_unknown".equals(result.get("alternateSearchReason"))&&calls.get()==3;
            pauses.set("[]");testStatus.set(429);
            result=setup.diagnoseSavedAlternate(7,token,true,current::get,checked);
            assert !result.containsKey("address")&&calls.get()==5&&tests.get()==2&&mutations.get()==0;
            result=setup.diagnoseSavedAlternate(7,token,true,current::get,host->{current.set(false);return new SourceRouteChoice.Result(SourceRouteChoice.State.TCP,-2);});
            assert !result.containsKey("address")&&tests.get()==2&&mutations.get()==0;
            // A successful HTTP Test can finish after a concurrent Prowlarr edit.
            current.set(true);testStatus.set(200);editDuringTest.set(true);
            result=setup.diagnoseSavedAlternate(7,token,true,current::get,checked);
            assert !result.containsKey("address")&&!Boolean.TRUE.equals(result.get("tested"));
            assert tests.get()==3&&mutations.get()==0&&"Concurrent edit".equals(resource.get().getString("name"));
        }finally{server.stop(0);}
        System.out.println("Saved alternate diagnostic: exact fresh URL/token, no custom fields/tags, one unsaved Test, certificate/pause/429/epoch refusal, no PUT/Save");
    }
    static void send(com.sun.net.httpserver.HttpExchange x,int status,String text)throws IOException{
        byte[] data=text.getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(status,data.length);x.getResponseBody().write(data);x.close();
    }
}
