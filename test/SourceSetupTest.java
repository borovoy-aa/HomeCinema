package dev.hck.homecinema;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.json.*;

public final class SourceSetupTest {
    private static JSONObject source(String id,String name,String privacy)throws Exception{
        return new JSONObject().put("name",name).put("definitionName",id)
            .put("implementation","Cardigann").put("protocol","torrent").put("privacy",privacy)
            .put("supportsSearch",true).put("fields",new JSONArray().put(new JSONObject().put("name","secret").put("value","never-leak")));
    }
    private static void declaredAlternative()throws Exception{
        JSONObject source=source("open-fixture","Open Fixture","public")
            .put("enable",true).put("tags",new JSONArray())
            .put("fields",new JSONArray().put(new JSONObject().put("name","baseUrl").put("value","https://primary.example.com/")))
            .put("indexerUrls",new JSONArray().put("https://primary.example.com/")
                .put("https://primary.example.com/another/").put("http://insecure.example.com/")
                .put("https://user:secret@untrusted.example.com/").put("https://alt.example.com/?query=1")
                .put("https://127.0.0.1/").put("https://alt.example.com/root/").put("https://third.example.com/"))
            .put("legacyUrls",new JSONArray().put("https://legacy.example.com/"));
        String primary=ScopedProxyRoute.candidateToken(source);
        assert primary!=null;
        assert SourceSetup.alternateCandidate(source,"stale")==null;
        JSONObject alternate=SourceSetup.alternateCandidate(source,primary);
        assert alternate!=null&&"https://alt.example.com/root/".equals(SourceSetup.candidateAddress(alternate));
        assert "alt.example.com".equals(ScopedProxyRoute.candidateOrigin(alternate,ScopedProxyRoute.candidateToken(alternate)));
        assert "https://primary.example.com/".equals(SourceSetup.candidateAddress(source));
        assert SourceSetup.alternateCandidate(new JSONObject(source.toString()).put("id",12),primary)==null;
        assert SourceSetup.alternateCandidate(new JSONObject(source.toString()).put("tags",new JSONArray().put(1)),primary)==null;
        assert SourceSetup.alternateCandidate(new JSONObject(source.toString()).put("privacy","private"),primary)==null;
        JSONObject without=new JSONObject(source.toString()).put("indexerUrls",new JSONArray().put("https://primary.example.com/"));
        assert SourceSetup.alternateCandidate(without,primary)==null;
        System.out.println("Declared alternate: exact fresh catalog URL, bounded choice, no mutation, invalid/legacy/private/saved source refused");
    }
    private static String rejection(String message)throws Exception{
        return new JSONArray().put(new JSONObject().put("propertyName","")
            .put("errorMessage",message).put("attemptedValue","never-leak")).toString();
    }
    private static void draftCase(SourceSetup setup,String id,String token,SourceSetup.DraftGate gate,
            AtomicInteger tests,AtomicInteger saves,AtomicInteger status,AtomicReference<String> response,
            int code,String body,String category,String evidence,int reportedStatus)throws Exception{
        int before=tests.get();status.set(code);response.set(body);
        Map<String,Object> result=setup.testDraft(id,token,true,()->true,gate);
        assert Boolean.valueOf(category.equals("none")).equals(result.get("tested")):result;
        assert Boolean.TRUE.equals(result.get("testDispatched"))&&Boolean.FALSE.equals(result.get("saved"));
        assert category.equals(result.get("draftFailureCategory")):result;
        assert evidence.equals(result.get("draftFailureEvidence")):result;
        assert Integer.valueOf(code).equals(result.get("draftLocalHttpStatus")):result;
        assert reportedStatus==0?!result.containsKey("draftReportedUpstreamHttpStatus"):
            Integer.valueOf(reportedStatus).equals(result.get("draftReportedUpstreamHttpStatus"));
        assert !result.containsKey("draftExternalHttpStatus");
        assert !result.toString().contains("never-leak")&&!result.toString().contains("fixture.example.org")
            &&!result.toString().contains("fixture-local-key"):result;
        assert tests.get()==before+1&&saves.get()==0;
    }
    private static void draftOnly()throws Exception{
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        JSONObject good=source("draft-fixture","Draft Fixture","public")
            .put("fields",new JSONArray().put(new JSONObject().put("name","baseUrl").put("value","https://fixture.example.org/")))
            .put("indexerUrls",new JSONArray().put("https://fixture.example.org/"));
        AtomicReference<JSONArray> schema=new AtomicReference<>(new JSONArray().put(good));
        AtomicReference<JSONArray> installed=new AtomicReference<>(new JSONArray());
        AtomicReference<JSONObject> sent=new AtomicReference<>();
        AtomicReference<Runnable> onTest=new AtomicReference<>(()->{});
        AtomicReference<String> response=new AtomicReference<>("{}");
        AtomicInteger tests=new AtomicInteger(),saves=new AtomicInteger(),gates=new AtomicInteger(),status=new AtomicInteger(200);
        server.createContext("/api/v1/indexer/schema",x->send(x,200,schema.get().toString()));
        server.createContext("/api/v1/appprofile",x->send(x,200,"[{\"id\":1}]"));
        server.createContext("/api/v1/indexer/test",x->{
            tests.incrementAndGet();
            try{
                sent.set(new JSONObject(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));
                onTest.get().run();send(x,status.get(),response.get());
            }catch(Exception e){send(x,500,"{}");}
        });
        server.createContext("/api/v1/indexer",x->{
            if("POST".equals(x.getRequestMethod())){saves.incrementAndGet();send(x,500,"{}");}
            else send(x,200,installed.get().toString());
        });
        server.start();
        try{
            SourceSetup setup=new SourceSetup("http://127.0.0.1:"+server.getAddress().getPort(),"fixture-local-key");
            String id=SourceSetup.id(good),token=ScopedProxyRoute.candidateToken(good);
            SourceSetup.DraftGate gate=(candidate,selection)->{
                assert token.equals(selection)&&ScopedProxyRoute.candidateOrigin(candidate,selection)!=null;
                assert !candidate.has("id")&&candidate.getJSONArray("tags").length()==0;
                gates.incrementAndGet();
            };
            AtomicBoolean current=new AtomicBoolean(true);
            Map<String,Object> result=setup.testDraft(id,token,true,current::get,gate);
            assert Boolean.TRUE.equals(result.get("tested"))&&Boolean.TRUE.equals(result.get("testDispatched"))&&Boolean.FALSE.equals(result.get("saved"));
            assert tests.get()==1&&saves.get()==0&&gates.get()==2&&sent.get().getInt("appProfileId")==1
                &&sent.get().getBoolean("enable")&&!sent.get().has("id")&&sent.get().getJSONArray("tags").length()==0;
            assert Boolean.FALSE.equals(setup.testDraft(id,token,false,current::get,gate).get("testDispatched"));
            assert Boolean.FALSE.equals(setup.testDraft(id,"0".repeat(64),true,current::get,gate).get("testDispatched"));
            assert Boolean.FALSE.equals(setup.testDraft(id,token,true,()->false,gate).get("testDispatched"));
            assert Boolean.FALSE.equals(setup.testDraft(id,token,true,current::get,(c,t)->{throw new IOException("Route conflict");}).get("testDispatched"));
            schema.set(new JSONArray().put(good).put(good));
            assert Boolean.FALSE.equals(setup.testDraft(id,token,true,current::get,gate).get("testDispatched"));
            schema.set(new JSONArray().put(good));
            installed.set(new JSONArray().put(new JSONObject(good.toString()).put("id",7).put("enable",false)));
            assert Boolean.FALSE.equals(setup.testDraft(id,token,true,current::get,gate).get("testDispatched"));
            installed.set(new JSONArray());
            assert tests.get()==1&&saves.get()==0;
            status.set(400);result=setup.testDraft(id,token,true,current::get,gate);
            assert Boolean.FALSE.equals(result.get("tested"))&&Boolean.TRUE.equals(result.get("testDispatched"))&&tests.get()==2&&saves.get()==0;
            status.set(200);onTest.set(()->current.set(false));
            result=setup.testDraft(id,token,true,current::get,gate);
            assert Boolean.FALSE.equals(result.get("tested"))&&Boolean.TRUE.equals(result.get("testDispatched"))&&tests.get()==3&&saves.get()==0;
            current.set(true);onTest.set(()->schema.set(new JSONArray().put(new JSONObject(good.toString()).put("priority",11))));
            result=setup.testDraft(id,token,true,current::get,gate);
            assert Boolean.FALSE.equals(result.get("tested"))&&Boolean.TRUE.equals(result.get("testDispatched"))&&tests.get()==4&&saves.get()==0;
            // Pinned failure forms, bounded error extraction, local/API
            // status separation and stale failure suppression.
            schema.set(new JSONArray().put(good));onTest.set(()->{});
            String empty="Query successful, but no results were returned from your indexer. This may be an issue with the indexer, your indexer category settings, or other indexer settings such as search freeleech only etc. See the FAQ for details.";
            String noQuery="No rss feed query available. This may be an issue with the indexer or your indexer category settings.";
            String unsupported="Indexer does not support the current query. Check if the categories and or searching for movies are supported. Check the log for more details.";
            String[] unknown={"","{}","[]","invalid JSON",rejection(empty)+" invalid",
                new JSONArray().put(new JSONObject().put("propertyName","key").put("errorMessage",empty)).toString(),
                new JSONArray().put(new JSONObject().put("propertyName","").put("errorMessage",empty))
                    .put(new JSONObject().put("propertyName","").put("errorMessage","never-leak")).toString(),
                rejection("Unable to connect to indexer. This is typically caused by DNS/SSL issues. never-leak"),
                rejection("Unrecognized never-leak"),
                new JSONArray().put(new JSONObject().put("propertyName","").put("errorMessage",empty)
                    .put("attemptedValue","x".repeat(16384)+"never-leak")).toString()};
            for(String value:unknown)draftCase(setup,id,token,gate,tests,saves,status,response,
                400,value,"test_rejected","local_api",0);
            draftCase(setup,id,token,gate,tests,saves,status,response,400,rejection(empty),"no_results","validation_message",0);
            draftCase(setup,id,token,gate,tests,saves,status,response,400,rejection(noQuery),"no_test_query","validation_message",0);
            draftCase(setup,id,token,gate,tests,saves,status,response,400,rejection(unsupported),"unsupported_query","validation_message",0);
            draftCase(setup,id,token,gate,tests,saves,status,response,400,rejection("Indexer feed is not supported: never-leak"),"parser_rejected","validation_message",0);
            draftCase(setup,id,token,gate,tests,saves,status,response,400,rejection("Indexer returned result for RSS URL, Credentials appears to be invalid. Response: never-leak"),"source_auth","validation_message",0);
            draftCase(setup,id,token,gate,tests,saves,status,response,400,rejection("Unable to connect to indexer, possibly due to a timeout. Try again or check your network settings. never-leak"),"source_timeout_reported","validation_message",0);
            String dnsPrefix="Unable to connect to indexer. This is typically caused by DNS/SSL issues. Check DNS settings, ensure IPv6 is working or disabled, consider using different DNS servers, or try a VPN/proxy if needed. See: 'https://wiki.servarr.com/prowlarr/troubleshooting#dns-ssl-connection-issues' ";
            String dns=new JSONArray().put(new JSONObject().put("propertyName","")
                .put("errorMessage",dnsPrefix+"Name or service not known (fixture.example.org:443)")
                .put("detailedDescription","Name or service not known")).toString();
            draftCase(setup,id,token,gate,tests,saves,status,response,400,dns,"source_dns_reported","validation_message",0);
            String uncertain=new JSONArray().put(new JSONObject().put("propertyName","")
                .put("errorMessage",dnsPrefix+"Resource temporarily unavailable (fixture.example.org:443)")
                .put("detailedDescription","Resource temporarily unavailable")).toString();
            draftCase(setup,id,token,gate,tests,saves,status,response,400,uncertain,"test_rejected","local_api",0);
            String unrelated=new JSONArray().put(new JSONObject().put("propertyName","")
                .put("errorMessage","Different failure. never-leak")
                .put("detailedDescription","Name or service not known")).toString();
            draftCase(setup,id,token,gate,tests,saves,status,response,400,unrelated,"test_rejected","local_api",0);
            int[] codes={401,403,429,503};
            String[] statusNames={"Unauthorized","Forbidden","TooManyRequests","ServiceUnavailable"};
            String[] localCategories={"local_auth","local_access_denied","local_rate_limit","local_service_unavailable"};
            String[] reportedCategories={"source_auth","source_access_denied","source_rate_limit","source_http_error"};
            for(int i=0;i<codes.length;i++){
                String prefix=i==3?"Unable to connect to indexer, indexer's server is unavailable. Try again later. ":
                    "Unable to connect to indexer, check the log above the ValidationFailure for more details. ";
                String reported=rejection(prefix+"HTTP request failed: ["+codes[i]+":"+statusNames[i]+"] [GET] at [https://fixture.example.org/never-leak]");
                draftCase(setup,id,token,gate,tests,saves,status,response,codes[i],reported,localCategories[i],"local_api",0);
                draftCase(setup,id,token,gate,tests,saves,status,response,400,reported,reportedCategories[i],"validation_message",codes[i]);
            }
            for(String bad:new String[]{"","[]","invalid JSON","{\"never-leak\":1}","x".repeat(16385)})
                draftCase(setup,id,token,gate,tests,saves,status,response,200,bad,"local_response_invalid","local_api",0);
            draftCase(setup,id,token,gate,tests,saves,status,response,200,"{}","none","none",0);
            draftCase(setup,id,token,gate,tests,saves,status,response,200,"\"{}\"" ,"none","none",0);
            status.set(400);response.set(rejection(empty));onTest.set(()->current.set(false));
            int before=tests.get();result=setup.testDraft(id,token,true,current::get,gate);
            assert "stale".equals(result.get("draftFailureCategory"))&&!result.containsKey("draftLocalHttpStatus")
                &&!result.containsKey("draftReportedUpstreamHttpStatus")&&tests.get()==before+1&&saves.get()==0:result;
            current.set(true);onTest.set(()->schema.set(new JSONArray().put(new JSONObject(good.toString()).put("priority",12))));
            before=tests.get();result=setup.testDraft(id,token,true,current::get,gate);
            assert "stale".equals(result.get("draftFailureCategory"))&&!result.containsKey("draftLocalHttpStatus")
                &&tests.get()==before+1&&saves.get()==0:result;
            System.out.println("Draft diagnostics: distinct local and reported upstream statuses, bounded/invalid bodies, known rejection reasons, no secrets, stale failures discarded, no Save");
            System.out.println("Unsaved draft: ordinary Test once, no Save; cancel/stale/saved/duplicate/conflict blocked; failed Test and changed network/schema not accepted");
        }finally{server.stop(0);}
    }
    public static void main(String[] args)throws Exception{
        declaredAlternative();draftOnly();
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        Map<String,JSONObject> installed=new java.util.concurrent.ConcurrentHashMap<>();
        AtomicBoolean testPass=new AtomicBoolean(false);
        AtomicInteger saves=new AtomicInteger(),tests=new AtomicInteger();
        JSONObject ru=source("rutor","RuTor","public");
        JSONObject nnm=source("nnmclub","NoNaMe Club","public");
        JSONObject bfg=source("bigfangroup","BigFANGroup","public");
        JSONObject extra=source("internetarchive","Open Test","public");
        JSONObject privateSource=source("closed","Closed","private");
        installed.put(SourceSetup.id(extra),new JSONObject(extra.toString()).put("enable",true));
        installed.put(SourceSetup.id(nnm),new JSONObject(nnm.toString()).put("enable",false));
        server.createContext("/api/v1/indexer/schema",x->send(x,200,new JSONArray().put(ru).put(nnm).put(bfg).put(extra).put(privateSource).toString()));
        server.createContext("/api/v1/appprofile",x->send(x,200,"[{\"id\":1}]"));
        server.createContext("/api/v1/indexer/test",x->{
            tests.incrementAndGet();
            try{
                JSONObject body=new JSONObject(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                assert body.getBoolean("enable")&&body.getInt("appProfileId")==1;
                assert !body.optString("definitionName").equals("closed");
                send(x,body.optString("definitionName").equals("bigfangroup")&&!testPass.get()?400:200,"{}");
            }catch(Exception e){send(x,500,"{}");}
        });
        server.createContext("/api/v1/indexer",x->{
            if(x.getRequestMethod().equals("POST")){
                try{
                    JSONObject body=new JSONObject(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                    assert !body.optString("definitionName").equals("bigfangroup")||testPass.get();
                    assert installed.putIfAbsent(SourceSetup.id(body),body)==null;
                    saves.incrementAndGet();send(x,201,"{}");
                }catch(Exception e){send(x,500,"{}");}
            }else send(x,200,new JSONArray(new ArrayList<>(installed.values())).toString());
        });
        server.start();
        try{
            SourceSetup setup=new SourceSetup("http://127.0.0.1:"+server.getAddress().getPort(),"my-local-key");
            JSONArray catalog=setup.catalog();
            assert catalog.length()==4&&!catalog.toString().contains("never-leak");
            try{setup.add("Cardigann|closed");throw new AssertionError("Private source accepted");}catch(IOException expected){}
            String partial=setup.starter();
            assert partial.contains("1 из 3")&&partial.contains("Отключены: NoNaMe Club")
                &&partial.contains("Не подключены: BigFANGroup");
            assert tests.get()==2&&saves.get()==1&&installed.size()==3;
            assert !installed.get(SourceSetup.id(nnm)).getBoolean("enable");
            assert installed.get(SourceSetup.id(extra)).getBoolean("enable");
            testPass.set(true);
            String retried=setup.starter();
            assert retried.contains("2 из 3")&&retried.contains("Отключены: NoNaMe Club")&&!retried.contains("Не подключены");
            assert tests.get()==3&&saves.get()==2;
            assert setup.starter().equals(retried)&&saves.get()==2&&tests.get()==3;
            try{setup.add(SourceSetup.id(ru));throw new AssertionError("Duplicate accepted");}catch(IOException expected){}
            installed.clear();
            assert setup.starter().contains("3 из 3")&&saves.get()==5&&tests.get()==6;
            assert installed.size()==3&&!installed.containsKey(SourceSetup.id(extra));
            try{setup.starter(()->true);throw new AssertionError("Cancellation ignored");}catch(InterruptedException expected){}
            assert saves.get()==5;
            // Direct candidate's Test succeeds, but a changed readiness gate
            // before Save must never write the source.
            installed.remove(SourceSetup.id(ru));
            ru.put("fields",new JSONArray().put(new JSONObject().put("name","baseUrl").put("value","https://fixture.example.org/")))
                .put("indexerUrls",new JSONArray().put("https://fixture.example.org/"));
            JSONObject pending=setup.prepareCandidate(SourceSetup.id(ru));
            int testsBefore=tests.get();AtomicInteger gates=new AtomicInteger();
            try{
                setup.addPrepared(pending,ScopedProxyRoute.candidateToken(pending),()->{
                    if(gates.incrementAndGet()==2)throw new IOException("Synthetic network changed");
                });
                throw new AssertionError("Changed readiness saved source");
            }catch(IOException expected){assert gates.get()==2;}
            assert tests.get()==testsBefore+1&&saves.get()==5&&!installed.containsKey(SourceSetup.id(ru));
            try{
                setup.starter(()->tests.get()>testsBefore+1);
                throw new AssertionError("Cancelled Test was saved");
            }catch(InterruptedException expected){
                assert tests.get()==testsBefore+2&&saves.get()==5&&!installed.containsKey(SourceSetup.id(ru));
            }
            System.out.println("Source wizard: three-source setup, independent failure, retry, disabled preserved, duplicate rejected, private excluded, no secrets, cancellation");
        }finally{server.stop(0);}
    }
    private static void send(com.sun.net.httpserver.HttpExchange x,int status,String data)throws IOException{
        byte[] b=data.getBytes(StandardCharsets.UTF_8);
        x.sendResponseHeaders(status,b.length);x.getResponseBody().write(b);x.close();
    }
}
