package dev.hck.homecinema;

import android.content.SharedPreferences;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.net.ssl.*;
import org.json.*;

// Exercise the real API and TV HTTPS client on loopback with in-memory preferences.
public class Protocol {
    static final ConcurrentHashMap<String,Object> values=new ConcurrentHashMap<>();
    static SharedPreferences memory() {
        ClassLoader loader=Protocol.class.getClassLoader();
        SharedPreferences.Editor editor=(SharedPreferences.Editor)java.lang.reflect.Proxy.newProxyInstance(loader,
            new Class[]{SharedPreferences.Editor.class}, (proxy,m,a)-> {
                if(m.getName().startsWith("put"))values.put((String)a[0],a[1]);
                if(m.getName().equals("remove"))values.remove(a[0]);
                if(m.getName().equals("commit"))return true;
                return proxy;
            });
        return (SharedPreferences)java.lang.reflect.Proxy.newProxyInstance(loader,new Class[]{SharedPreferences.class},
            (proxy,m,a)->m.getName().equals("edit")?editor:
                m.getName().equals("getAll")?new java.util.HashMap<>(values):values.getOrDefault(a[0],a[1]));
    }
    static String request(JSONObject cfg,String path,int rev) throws Exception {
        Method get=Class.forName("dev.hck.tv.Link").getDeclaredMethod("get",JSONObject.class,String.class,int.class,String.class);
        get.setAccessible(true);
        try{return (String)get.invoke(null,cfg,path,rev,"ok");}
        catch(InvocationTargetException e){throw (Exception)e.getCause();}
    }
    static String requestResult(JSONObject cfg,String path,String result)throws Exception{return requestResult(cfg,path,-1,result);}
    static String requestResult(JSONObject cfg,String path,int revision,String result)throws Exception{
        Method get=Class.forName("dev.hck.tv.Link").getDeclaredMethod("get",JSONObject.class,String.class,int.class,String.class);
        get.setAccessible(true);
        try{return (String)get.invoke(null,cfg,path,revision,result);}
        catch(InvocationTargetException e){throw (Exception)e.getCause();}
    }
    static void deniedResult(JSONObject cfg,String path,String result)throws Exception{
        try{requestResult(cfg,path,result);throw new AssertionError("Unexpected diagnostic access");}catch(IOException expected){}
    }
    static void deniedContent(JSONObject cfg,String path,int rev,String value)throws Exception{
        try{requestResult(cfg,path,rev,value);throw new AssertionError("Unexpected content evidence acceptance");}catch(IOException expected){}
    }
    static String legacyProfile(JSONObject cfg,int revision,String result)throws Exception{
        Method connect=Class.forName("dev.hck.tv.Link").getDeclaredMethod("connect",JSONObject.class,String.class,int.class,String.class,int.class);
        connect.setAccessible(true);
        javax.net.ssl.HttpsURLConnection c=(javax.net.ssl.HttpsURLConnection)connect.invoke(null,cfg,"/profile",revision,result,6500);
        c.setRequestProperty("X-Node01-Content-Capability","0");
        c.setRequestProperty("X-Node01-Search-Capability","0");
        try{return new String(c.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}finally{c.disconnect();}
    }
    static final class SearchPage {
        final JSONArray rows;final String token;final int status;
        SearchPage(JSONArray rows,String token,int status){this.rows=rows;this.token=token;this.status=status;}
    }
    static SearchPage searchPage(JSONObject cfg,String path,int rev,String group,String token)throws Exception{
        Method connect=Class.forName("dev.hck.tv.Link").getDeclaredMethod("connect",JSONObject.class,String.class,int.class,String.class,int.class);
        connect.setAccessible(true);
        HttpsURLConnection c=(HttpsURLConnection)connect.invoke(null,cfg,path,rev,"ok",28000);
        if(group!=null)c.setRequestProperty("X-Node01-Search-Continuation",group);
        if(token!=null)c.setRequestProperty("X-Node01-Search-More",token);
        try{
            int status=c.getResponseCode();
            return new SearchPage(status==200?new JSONArray(new String(c.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)):new JSONArray(),
                c.getHeaderField("X-Node01-Search-More"),status);
        }finally{c.disconnect();}
    }
    static SearchPage linkSearchPage(JSONObject cfg,int rev,String group,String token)throws Exception{
        Class<?> link=Class.forName("dev.hck.tv.Link");
        Method method=token==null?link.getDeclaredMethod("searchWithContinuation",JSONObject.class,String.class,int.class,int.class,String.class):
            link.getDeclaredMethod("searchMore",JSONObject.class,int.class,String.class);
        method.setAccessible(true);
        Object result;
        try{result=token==null?method.invoke(null,cfg,"query=fixture",0,rev,group):method.invoke(null,cfg,rev,token);}
        catch(InvocationTargetException e){throw (Exception)e.getCause();}
        Field body=result.getClass().getDeclaredField("body"),more=result.getClass().getDeclaredField("continuation");
        body.setAccessible(true);more.setAccessible(true);String handle=(String)more.get(result);
        return new SearchPage(new JSONArray((String)body.get(result)),handle.isEmpty()?null:handle,200);
    }
    static byte[] diagnostic(JSONObject cfg,String name,String token)throws Exception{
        Method method=Class.forName("dev.hck.tv.Link").getDeclaredMethod("diagnostic",JSONObject.class,String.class,String.class);
        method.setAccessible(true);
        try{return (byte[])method.invoke(null,cfg,name,token);}
        catch(InvocationTargetException e){throw (Exception)e.getCause();}
    }
    static byte[] diagnostic(JSONObject cfg,String name)throws Exception{
        Method method=Class.forName("dev.hck.tv.Link").getDeclaredMethod("diagnostic",JSONObject.class,String.class);
        method.setAccessible(true);
        try{return (byte[])method.invoke(null,cfg,name);}
        catch(InvocationTargetException e){throw (Exception)e.getCause();}
    }
    static dev.hck.diag.LanProbe.Result lan(JSONObject cfg)throws Exception{
        Method method=Class.forName("dev.hck.tv.Link").getDeclaredMethod("lanTest",JSONObject.class);
        method.setAccessible(true);
        try{return (dev.hck.diag.LanProbe.Result)method.invoke(null,cfg);}
        catch(InvocationTargetException e){throw (Exception)e.getCause();}
    }
    static String post(JSONObject cfg,String body)throws Exception{
        Method method=Class.forName("dev.hck.tv.Link").getDeclaredMethod("request",JSONObject.class,String.class,int.class,String.class,String.class);
        method.setAccessible(true);
        try{return (String)method.invoke(null,cfg,"/telemetry",-1,"",body);}
        catch(InvocationTargetException e){throw (Exception)e.getCause();}
    }
    static void denied(JSONObject cfg,String path)throws Exception{
        try{request(cfg,path,-1);throw new AssertionError("Unexpected access");}catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        File file=new File(Files.createTempDirectory("hc-protocol").toFile(),"test.p12");
        file.getParentFile().deleteOnExit();file.deleteOnExit();new File(file+".secret").deleteOnExit();
        Constructor<Identity> constructor=Identity.class.getDeclaredConstructor(File.class);
        constructor.setAccessible(true);
        Identity identity=constructor.newInstance(file);
        assert constructor.newInstance(file).pin().equals(identity.pin());
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(identity.store,identity.password);
        SSLContext ssl=SSLContext.getInstance("TLS");
        ssl.init(km.getKeyManagers(),null,null);
        HttpServer parser=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        java.util.concurrent.atomic.AtomicBoolean torrReady=new java.util.concurrent.atomic.AtomicBoolean(true),onlineReady=new java.util.concurrent.atomic.AtomicBoolean(false);
        HttpServer online=HttpServer.create(new InetSocketAddress("127.0.0.1",19118),0);
        String localAccess=Identity.token();
        java.util.concurrent.atomic.AtomicReference<String> onlineCredential=new java.util.concurrent.atomic.AtomicReference<>(localAccess);
        java.util.concurrent.atomic.AtomicInteger onlineCalls=new java.util.concurrent.atomic.AtomicInteger();
        online.createContext("/externalids",x->{
            onlineCalls.incrementAndGet();
            if(!localAccess.equals(x.getRequestHeaders().getFirst("lcrqpasswd"))){
                x.sendResponseHeaders(403,-1);x.close();return;
            }
            assert !x.getRequestURI().toString().contains(localAccess);
            byte[] data="{\"kinopoisk_id\":\"0\"}".getBytes("UTF-8");
            x.getResponseHeaders().set("Content-Type","application/json");x.sendResponseHeaders(200,data.length);
            x.getResponseBody().write(data);x.close();
        });
        Hub.API api=new Hub.API("127.0.0.1",memory(),"http://127.0.0.1:"+parser.getAddress().getPort(),()->true,torrReady::get,onlineReady::get,onlineCredential::get);
        api.makeSecure(ssl.getServerSocketFactory(),new String[]{"TLSv1.2"});
        String secret=Identity.token();
        java.util.concurrent.atomic.AtomicBoolean hasSources=new java.util.concurrent.atomic.AtomicBoolean(true);
        java.util.concurrent.atomic.AtomicInteger queries=new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger selectedMode=new java.util.concurrent.atomic.AtomicInteger();
        List<String> selectedQueries=Collections.synchronizedList(new ArrayList<>());
        String selectedRows="[{\"id\":1,\"enable\":true,\"protocol\":\"torrent\",\"name\":\"A\"},{\"id\":2,\"enable\":true,\"protocol\":\"torrent\",\"name\":\"B\"}]";
        parser.createContext("/api/v1/indexer",x->{
            if(!secret.equals(x.getRequestHeaders().getFirst("X-Api-Key"))){
                x.sendResponseHeaders(401,-1);x.close();return;
            }
            byte[] data=(selectedMode.get()!=0?selectedRows:hasSources.get()?"[{\"id\":1,\"protocol\":\"torrent\",\"enable\":true},{\"id\":2,\"protocol\":\"torrent\",\"enable\":false},{\"id\":3,\"protocol\":\"usenet\",\"enable\":true}]":"[]").getBytes("UTF-8");
            x.sendResponseHeaders(200,data.length);x.getResponseBody().write(data);x.close();
        });
        java.util.concurrent.atomic.AtomicBoolean externalProxy=new java.util.concurrent.atomic.AtomicBoolean(false);
        parser.createContext("/api/v1/indexerproxy",x->{
            byte[] data=(externalProxy.get()?"[{\"id\":1}]":"[]").getBytes("UTF-8");
            x.sendResponseHeaders(200,data.length);x.getResponseBody().write(data);x.close();
        });
        parser.createContext("/api/v1/indexerstatus",x->{
            if(!secret.equals(x.getRequestHeaders().getFirst("X-Api-Key"))){x.sendResponseHeaders(401,-1);x.close();return;}
            byte[] data=(selectedMode.get()==1?"[{\"indexerId\":2,\"disabledTill\":\"2100-01-01T00:00:00Z\"}]":"[]").getBytes("UTF-8");
            x.sendResponseHeaders(200,data.length);x.getResponseBody().write(data);x.close();
        });
        String base="http://127.0.0.1:"+parser.getAddress().getPort();
        byte[] torrent="d8:announce17:udp://example.org4:infod4:name4:testee".getBytes("UTF-8");
        java.util.concurrent.atomic.AtomicBoolean continuationFixture=new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicInteger continuationDownloads=new java.util.concurrent.atomic.AtomicInteger();
        parser.createContext("/1/download",x->{
            String q=x.getRequestURI().getQuery();
            // The six files belong to source 1. In real Prowlarr they share
            // /1/download and differ by opaque fields, not source-id paths.
            if(q!=null&&q.matches("fixture=1[0-5]")){
                continuationDownloads.incrementAndGet();
                x.getResponseHeaders().set("Location","magnet:?xt=urn:btih:fixture"+q.substring(8));
                x.sendResponseHeaders(302,-1);x.close();return;
            }
            x.sendResponseHeaders(200,torrent.length);x.getResponseBody().write(torrent);x.close();
        });
        parser.createContext("/api/v1/search",x->{
            queries.incrementAndGet();
            if(!secret.equals(x.getRequestHeaders().getFirst("X-Api-Key"))){
                x.sendResponseHeaders(401,-1);x.close();return;
            }
            if(selectedMode.get()!=0){
                String q=x.getRequestURI().getQuery();selectedQueries.add(q);
                String body=q.endsWith("&indexerIds=2")?"[{\"indexerId\":2,\"protocol\":\"torrent\",\"indexer\":\"B\",\"title\":\"Generated clip\",\"magnetUrl\":\"magnet:?xt=urn:btih:1111111111111111111111111111111111111111&tr=https%3A%2F%2Ftracker.invalid%2Fa\"}]":"[]";
                byte[] data=body.getBytes("UTF-8");x.sendResponseHeaders(200,data.length);x.getResponseBody().write(data);x.close();return;
            }
            if(continuationFixture.get()){
                JSONArray rows=new JSONArray();
                for(int n=10;n<16;n++)rows.put(new JSONObject().put("protocol","torrent").put("indexerId",1)
                    .put("title","Fixture "+n).put("downloadUrl",base+"/1/download?fixture="+n));
                byte[] data=rows.toString().getBytes("UTF-8");
                x.sendResponseHeaders(200,data.length);x.getResponseBody().write(data);x.close();return;
            }
            byte[] data=new JSONArray()
                .put(new JSONObject().put("indexerId",1).put("protocol","torrent").put("magnetUrl","magnet:?xt=urn:btih:example")
                    .put("downloadUrl","http://localhost/?apikey="+secret).put("extra",secret).put("seeders",2))
                .put(new JSONObject().put("indexerId",1).put("protocol","torrent").put("magnetUrl","magnet:?xt=urn:btih:example").put("seeders",9))
                .put(new JSONObject().put("indexerId",1).put("protocol","torrent").put("magnetUrl","magnet:?xt=urn:btih:example&tr=udp%3A%2F%2Ftest.invalid").put("seeders",1))
                .put(new JSONObject().put("indexerId",1).put("protocol","torrent").put("downloadUrl","http://localhost/?apikey="+secret))
                .put(new JSONObject().put("indexerId",1).put("protocol","torrent").put("downloadUrl",base+"/1/download?apikey="+secret))
                .toString().getBytes("UTF-8");
            x.sendResponseHeaders(200,data.length);x.getResponseBody().write(data);x.close();
        });
        String id=Identity.token().substring(0,32),ticket=Identity.token();
        values.put("managedParserKey",secret);
        values.put("config",new JSONObject().put("managedParser",true).put("plugins",new JSONArray().put(new JSONObject().put("name","Enabled").put("source","test-enabled")).put(new JSONObject().put("name","Disabled").put("source","must-not-send").put("enabled",false))).put("rev",12)
            .put("parser","http://invalid.example").put("apiKey","legacy-secret").toString());
        values.put("ticket."+ticket,id);values.put("expires."+ticket,System.currentTimeMillis()+60000L);
        JSONObject cfg=new JSONObject().put("host","127.0.0.1").put("id",id).put("ticket",ticket).put("pin",identity.pin());
        parser.start();online.start();
        try{
            String lost=Identity.token().substring(0,32),oldKey=Identity.token(),lostTicket=Identity.token();
            long now=System.currentTimeMillis();
            values.put("key."+lost,oldKey);
            Enrollment.issue(memory(),lost,lostTicket,now);
            String staged=Enrollment.redeem(memory(),lost,lostTicket,now+1);
            assert staged!=null&&Enrollment.redeem(memory(),lost,lostTicket,now+2).equals(staged);
            assert Enrollment.authorize(memory(),lost,oldKey,now+Enrollment.KEY_MS+10)==1;
            assert Enrollment.authorize(memory(),lost,staged,now+Enrollment.KEY_MS+10)==0;
            assert Enrollment.redeem(memory(),lost,lostTicket,now+Enrollment.TICKET_MS+1)==null;
            String superseded=Identity.token();Enrollment.issue(memory(),lost,superseded,now+3);
            assert Enrollment.redeem(memory(),lost,lostTicket,now+4)==null;
            String staged2=Enrollment.redeem(memory(),lost,superseded,now+4);
            assert Enrollment.forget(memory(),lost);
            assert Enrollment.authorize(memory(),lost,oldKey,now+5)==0;
            assert Enrollment.authorize(memory(),lost,staged2,now+5)==0;
            assert Enrollment.redeem(memory(),lost,superseded,now+5)==null;
            ParserSearch.Sources sources=ParserSearch.sources(base,secret);
            assert sources.total==2&&sources.enabled==1;
            assert new ParserSearch.Sources(0,0).label().contains("Нет индексаторов");
            String magnet=TorrentMagnet.from(torrent);
            String hash=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-1").digest("d4:name4:teste".getBytes("UTF-8")));
            assert magnet.equals("magnet:?xt=urn:btih:"+hash+"&tr=udp%3A%2F%2Fexample.org"):magnet;
            assert TorrentMagnet.from("d4:infod4:name4:test7:privatei1eee".getBytes("UTF-8")).isEmpty();
            api.start(5000,true);
            assert request(cfg,"/enroll-probe",-1).equals("{}");
            assert !values.containsKey("pendingKey."+id);
            denied(new JSONObject(cfg.toString()).put("ticket",Identity.token()),"/enroll-probe");
            denied(new JSONObject(cfg.toString()).put("pin",Identity.token()),"/enroll-probe");
            denied(cfg,"/profile");
            assert api.presence.age(id,"invalid")==-1;
            // Existing TV credential remains active while enrollment response is in-flight.
            String previousKey=Identity.token();values.put("key."+id,previousKey);
            JSONObject oldCfg=new JSONObject(cfg.toString());oldCfg.remove("ticket");oldCfg.put("key",previousKey);
            String key=new JSONObject(request(cfg,"/enroll",-1)).getString("key");
            assert previousKey.equals(values.get("key."+id));
            assert new JSONObject(request(cfg,"/enroll",-1)).getString("key").equals(key);
            assert new JSONObject(request(oldCfg,"/profile",-1)).getInt("rev")==12;
            // Simulate expired enrollment ticket after response delivery; the staged
            // key is still usable for its separately bounded first request.
            values.put("expires."+ticket,System.currentTimeMillis()-1L);
            Class<?> discovery=Class.forName("dev.hck.tv.HomeDiscovery");
            java.lang.reflect.Method matches=discovery.getDeclaredMethod("matchesName",String.class,String.class);
            matches.setAccessible(true);
            String name=Hub.discoveryName(identity.pin());
            assert Boolean.TRUE.equals(matches.invoke(null,name,identity.pin()));
            assert Boolean.TRUE.equals(matches.invoke(null,name+" (2)",identity.pin()));
            assert Boolean.FALSE.equals(matches.invoke(null,name+"wrong",identity.pin()));
            assert Boolean.FALSE.equals(matches.invoke(null,name,Identity.token()));
            // The name is only a discovery hint: subsequent HTTPS still pins the certificate.
            // Manual repair is one literal private address, exact saved key and
            // pin, no enrollment ticket or persistent modification.
            Class<?> tvLink=Class.forName("dev.hck.tv.Link");
            java.lang.reflect.Method manual=tvLink.getDeclaredMethod("manualHost",String.class);
            manual.setAccessible(true);
            for(String host:new String[]{"10.0.0.9","172.16.2.3","192.168.1.10"})
                assert Boolean.TRUE.equals(manual.invoke(null,host));
            for(String host:new String[]{"127.0.0.1","8.8.8.8","192.168.1.1/path","192.168.1.1:18761",
                    "192.168.001.10","172.32.0.1","example.org","192.168.256.1"})
                assert Boolean.FALSE.equals(manual.invoke(null,host));
            java.lang.reflect.Method manualCandidate=tvLink.getDeclaredMethod("manualCandidate",JSONObject.class,String.class);
            manualCandidate.setAccessible(true);
            JSONObject replacement=(JSONObject)manualCandidate.invoke(null,oldCfg,"192.168.1.10");
            assert replacement.getString("host").equals("192.168.1.10")&&replacement.getString("key").equals(previousKey)&&
                replacement.getString("pin").equals(oldCfg.getString("pin"))&&replacement.getString("id").equals(id)&&
                !replacement.has("ticket")&&!oldCfg.getString("host").equals(replacement.getString("host"));


            denied(cfg,"/enroll");
            denied(cfg,"/enroll-probe");
            JSONObject expiredTicket=new JSONObject(cfg.toString());
            cfg.remove("ticket");cfg.put("key",key);
            assert api.presence.age(id,key)==-1;
            String profile=request(cfg,"/profile",-1);
            assert key.equals(values.get("key."+id));
            denied(oldCfg,"/profile");denied(expiredTicket,"/enroll");
            assert !values.containsKey("pendingKey."+id);
            assert api.presence.age(id,key)>=0&&api.presence.age(id,key)<10000;
            assert "profile_pending".equals(api.presence.linkEvidence(id,key,12,0).get("linkState"));
            assert api.presence.linkEvidence(id,key,12,Presence.now()+10000).isEmpty();
            assert api.presence.peer(id,key).equals("127.0.0.1");
            assert api.presence.age(id,"other-key")==-1;
            // Real pinned HTTPS /profile and enrollment authorization, not a
            // fabricated dashboard flag or an ADB/connectivity check.
            api.diagnosticEpoch=()->7;
            try{
                api.presence.watchToolkit(id,key,"127.0.0.1",5555,12,7,"phone-40",Presence.now());
                denied(oldCfg,"/profile");
                assert api.presence.toolkitProfileAt(id,key,"127.0.0.1",12,7,Presence.now())==null;
                Method connect=Class.forName("dev.hck.tv.Link").getDeclaredMethod("connect",JSONObject.class,String.class,int.class,String.class,int.class);
                connect.setAccessible(true);
                HttpsURLConnection prof=(HttpsURLConnection)connect.invoke(null,cfg,"/profile",12,"ok",6500);
                try{prof.setRequestProperty("X-Node01-Client-Code","40");assert prof.getResponseCode()==200;
                    try(InputStream body=prof.getInputStream()){body.readAllBytes();}
                }finally{prof.disconnect();}
                Map<String,Object> observed=api.presence.toolkitProfileAt(id,key,"127.0.0.1",12,7,Presence.now());
                assert observed!=null&&"authenticated_profile".equals(observed.get("source"))&&Long.valueOf(40).equals(observed.get("tvCode"));
                assert !observed.containsKey("playback")&&!observed.containsKey("remote")&&!observed.containsKey("file");
                assert api.presence.toolkitProfileAt(id,key,"127.0.0.1",12,8,Presence.now())==null;
            }finally{api.presence.closeToolkit();api.diagnosticEpoch=()->0;}
            assert new Presence().age(id,key)==-1;
            assert !profile.contains(secret)&&!profile.contains("legacy-secret")&&!profile.contains("invalid.example")&&new JSONObject(profile).getInt("rev")==12;
            assert !profile.contains("must-not-send") && new JSONObject(profile).getJSONArray("plugins").length()==1;
            assert legacyProfile(cfg,12,"ok").equals("{}");
            JSONObject upgraded=new JSONObject(request(cfg,"/profile",12));assert upgraded.optBoolean("contentEvidence")&&upgraded.optBoolean("searchContinuation")&&upgraded.has("rev");
            JSONObject same=new JSONObject(requestResult(cfg,"/profile",12,"offline.content.more.torr"));assert same.optBoolean("contentEvidence")&&same.optBoolean("searchContinuation")&&!same.has("rev");
            assert new JSONObject(request(cfg,"/profile",-1)).getString("torr").equals("http://127.0.0.1:18090");
            // Online profile remains available when the Torrent service is down.
            torrReady.set(false);onlineReady.set(true);
            JSONObject onlyOnline=new JSONObject(request(cfg,"/profile",12));
            assert onlyOnline.getBoolean("online")&&onlyOnline.getString("torr").isEmpty()&&onlyOnline.getString("pass").isEmpty();
            String endpoint="/online/externalids?serial=0";
            denied(new JSONObject(cfg.toString()).put("key",Identity.token()),endpoint);
            denied(cfg,"/online/admin");
            assert onlineCalls.get()==0;
            String protectedResult=request(cfg,endpoint,-1);
            assert onlineCalls.get()==1&&!protectedResult.contains(localAccess);
            assert new JSONObject(new JSONObject(protectedResult).getString("body")).getString("kinopoisk_id").equals("0");
            onlineCredential.set("");
            denied(cfg,endpoint);
            assert onlineCalls.get()==1;
            onlineCredential.set(localAccess);
            torrReady.set(true);onlineReady.set(false);
            denied(cfg,endpoint);
            assert onlineCalls.get()==1;
            File media=new File("android/binaries/assets/diagnostic-media");
            api.diagnosticMedia=assetName->new FileInputStream(new File(media,assetName));
            assert new JSONObject(request(cfg,"/profile",12)).getBoolean("diagnosticMedia");
            for(String fileName:java.util.Objects.requireNonNull(media.list())){
                assert dev.hck.diag.DiagnosticMedia.allowed(fileName);
                assert java.util.Arrays.equals(diagnostic(cfg,fileName),Files.readAllBytes(new File(media,fileName).toPath()));
            }
            deniedResult(cfg,"/diagnostic-media/../../tv.apk","");
            deniedResult(cfg,"/diagnostic-media/360_6.ts","");
            deniedResult(cfg,"/diagnostic-media/360.m3u8?external=url","");
            deniedResult(new JSONObject(cfg.toString()).put("key",Identity.token()),"/diagnostic-media/360.m3u8","");
            deniedResult(new JSONObject(cfg.toString()).put("pin",Identity.token()),"/diagnostic-media/360.m3u8","");
            final String finishPath="/diagnostic-playback/result";
            deniedResult(cfg,"/diagnostic-playback/start","720");
            String attempt=new JSONObject(requestResult(cfg,"/diagnostic-playback/start","360")).getString("attempt");
            assert "checking".equals(api.presence.playbackResult(id,key,12,0).get("status"));
            deniedResult(cfg,finishPath,attempt+":1:2"); // no transfer is not playback
            diagnostic(cfg,"360.m3u8",attempt);
            deniedResult(cfg,finishPath,attempt+":1:2"); // manifest alone is not playback
            try{diagnostic(cfg,"1080_0.ts",attempt);throw new AssertionError("Wrong quality accepted");}catch(IOException expected){}
            diagnostic(cfg,"360_0.ts",attempt);
            deniedResult(cfg,finishPath,attempt+":1:1"); // at least two presented frames
            assert "{}".equals(requestResult(cfg,finishPath,attempt+":1:2"));
            assert "presented".equals(api.presence.playbackResult(id,key,12,0).get("status"));
            assert api.presence.playbackResult(id,"other-key",12,0)==null;
            deniedResult(cfg,finishPath,attempt+":1:2"); // one-shot
            assert new Presence().playbackResult(id,key)==null; // new gateway session
            String next=new JSONObject(requestResult(cfg,"/diagnostic-playback/start","1080")).getString("attempt");
            deniedResult(cfg,finishPath,attempt+":3:0"); // previous attempt cannot overwrite
            assert "{}".equals(requestResult(cfg,finishPath,next+":3:0"));
            assert "failed".equals(api.presence.playbackResult(id,key,12,0).get("status"));
            // Full opt-in local benchmark uses the same authenticated channel but
            // does not allow quick reports, incomplete segments, or early completion.
            String benchmark=new JSONObject(requestResult(cfg,"/diagnostic-playback/start","360:benchmark1")).getString("attempt");
            deniedResult(cfg,finishPath,benchmark+":1:2");
            diagnostic(cfg,"360.m3u8",benchmark);
            for(int part=0;part<5;part++)diagnostic(cfg,"360_"+part+".ts",benchmark);
            deniedResult(cfg,finishPath,benchmark+":b1:2:20:0:0:40000");
            diagnostic(cfg,"360_5.ts",benchmark);
            deniedResult(cfg,finishPath,benchmark+":b1:2:20:0:0:40000");
            Thread.sleep(5500);
            assert "{}".equals(requestResult(cfg,finishPath,benchmark+":b1:2:20:0:0:40000"));
            assert api.presence.playbackResult(id,key,12,0).get("benchmarkVersion").equals(1);
            deniedResult(cfg,finishPath,benchmark+":b1:2:20:0:0:40000");
            // Same gateway with changed network epoch or profile revision must not
            // accept a late result, even if a saved binding still exists.
            java.util.concurrent.atomic.AtomicInteger diagnosticEpoch=new java.util.concurrent.atomic.AtomicInteger(5);
            api.diagnosticEpoch=diagnosticEpoch::get;
            String staleNetwork=new JSONObject(requestResult(cfg,"/diagnostic-playback/start","360")).getString("attempt");
            diagnosticEpoch.set(6);
            deniedResult(cfg,finishPath,staleNetwork+":3:0");
            deniedResult(cfg,"/diagnostic-media/360.m3u8",staleNetwork);
            assert api.presence.playbackResult(id,key,12,6)==null;
            String staleProfile=new JSONObject(requestResult(cfg,"/diagnostic-playback/start","360")).getString("attempt");
            String beforeChange=(String)values.get("config");
            values.put("config",new JSONObject(beforeChange).put("rev",13).toString());
            deniedResult(cfg,finishPath,staleProfile+":3:0");
            assert api.presence.playbackResult(id,key,13,6)==null;
            values.put("config",beforeChange);api.diagnosticEpoch=()->0;
            // Same authenticated gateway, exact revision and network, no URL or external I/O.
            onlineReady.set(true);diagnosticEpoch.set(11);api.diagnosticEpoch=diagnosticEpoch::get;
            final String contentStart="/content-attempt/start",contentEnd="/content-attempt/result";
            deniedContent(cfg,contentStart,11,"2:2");deniedContent(cfg,contentStart,12,"1:2");
            String contentOld=new JSONObject(requestResult(cfg,contentStart,12,"2:2")).getString("attempt");
            String contentCurrent=new JSONObject(requestResult(cfg,contentStart,12,"2:2")).getString("attempt");
            String valid=":1:15:2:1920:1080:0:0:100";
            deniedContent(cfg,contentEnd,12,contentOld+valid);
            deniedContent(cfg,contentEnd,12,contentCurrent+":1:8:2:1920:1080:0:0:100");
            diagnosticEpoch.set(12);deniedContent(cfg,contentEnd,12,contentCurrent+valid);diagnosticEpoch.set(11);
            deniedContent(cfg,contentEnd,11,contentCurrent+valid);
            assert "{}".equals(requestResult(cfg,contentEnd,12,contentCurrent+valid));
            assert "player_frames".equals(api.presence.contentResult(id,key,12,11).get("status"));
            deniedContent(cfg,contentEnd,12,contentCurrent+valid);
            assert api.presence.contentResult(id,key,12,12)==null;
            onlineReady.set(false);api.diagnosticEpoch=()->0;
            PlaybackEvidence videoSample=new PlaybackEvidence(key,2160,1);
            assert videoSample.permits(key,videoSample.token,"2160.m3u8",2);
            assert !videoSample.permits(key,videoSample.token,"2160.m3u8",1+PlaybackEvidence.RUN_MS+1);
            videoSample.delivered(key,videoSample.token,"2160.m3u8",2);
            videoSample.delivered(key,videoSample.token,"2160_0.ts",3);
            assert videoSample.finish(key,videoSample.token,2,3,4);
            assert "decoded".equals(videoSample.snapshot(key,5).get("status"));
            assert videoSample.snapshot(key,4+PlaybackEvidence.FRESH_MS+1)==null;
            System.out.println("Local playback evidence: exact TV/session/quality, manifest+segment, separate decoded/presented, one-shot and expiry");
            api.diagnosticMedia=assetName->new ByteArrayInputStream(new byte[262145]);
            deniedResult(cfg,"/diagnostic-media/360.m3u8","");
            api.diagnosticMedia=null;
            System.out.println("Diagnostic media: exact bytes for 21 fixed assets, TLS/auth, traversal and size checks");
            request(cfg,"/ack",11);assert !values.containsKey("ack."+id);
            request(cfg,"/ack",12);assert "12:ok".equals(values.get("ack."+id));
            assert "confirmed".equals(api.presence.linkEvidence(id,key,12,0).get("linkState"));
            // Two authenticated TVs: only the selected TV receives its exception.
            String secondId=Identity.token().substring(0,32),secondKey=Identity.token();
            values.put("key."+secondId,secondKey);
            JSONObject second=new JSONObject(cfg.toString()).put("id",secondId).put("key",secondKey);
            String u="https://example.test/one.js",v="https://example.test/two.js";
            String oldProfile=(String)values.get("config");
            values.put("config",new JSONObject(oldProfile).put("rev",13).put("plugins",new JSONArray()
                .put(new JSONObject().put("url",u).put("source","first"))
                .put(new JSONObject().put("url",v).put("source","second").put("enabled",false)))
                .put("tvOverrides",new JSONObject().put(id,new JSONObject().put(u,false).put(v,true))).toString());
            JSONObject selected=new JSONObject(request(cfg,"/profile",12)),inherited=new JSONObject(request(second,"/profile",12));
            assert selected.getJSONArray("plugins").getJSONObject(0).getString("url").equals(v);
            assert inherited.getJSONArray("plugins").getJSONObject(0).getString("url").equals(u);
            assert !selected.has("tvOverrides")&&!inherited.has("tvOverrides")&&!selected.toString().contains(secondId)&&!inherited.toString().contains(id);
            request(cfg,"/ack",13);request(second,"/ack",13);
            assert "13:ok".equals(values.get("ack."+id))&&"13:ok".equals(values.get("ack."+secondId));
            // The real TV poll/ACK route used to parse the complete JSON tree
            // on every call. Warm one large synthetic profile, then prove that
            // forty unchanged authenticated operations allocate no new tree.
            String large=new JSONObject(oldProfile).put("rev",14).put("plugins",new JSONArray().put(
                new JSONObject().put("url","https://example.test/large.js").put("source","x".repeat(48*1024)))).toString();
            values.put("config",large);
            assert new JSONObject(request(cfg,"/profile",12)).getInt("rev")==14;
            long cachedHeaders=Hub.profileReads.headerParseCount(),cachedFull=Hub.profileReads.fullParseCount();
            for(int i=0;i<20;i++){
                assert legacyProfile(cfg,14,"ok").equals("{}");
                assert request(cfg,"/ack",14).equals("{}");
            }
            assert Hub.profileReads.headerParseCount()==cachedHeaders&&Hub.profileReads.fullParseCount()==cachedFull;
            // Cache invalidates on exact content, even if an external edit keeps
            // the same revision. A stale enabled flag must not authorize search.
            values.put("config",new JSONObject(large).put("managedParser",false).toString());
            denied(cfg,"/search?query=example");
            assert queries.get()==0;
            assert Hub.profileReads.headerParseCount()==cachedHeaders+1&&Hub.profileReads.fullParseCount()==cachedFull;
            values.put("config","{broken");
            denied(cfg,"/profile");denied(cfg,"/profile");
            assert Hub.profileReads.headerParseCount()==cachedHeaders+2&&Hub.profileReads.fullParseCount()==cachedFull;
            System.out.println("Profile polling: 40 authenticated unchanged requests / ACKs, 0 header and 0 full JSON parses after warmup; same-revision flag edit and malformed profile fail closed");
            values.put("config",oldProfile);
            hasSources.set(false);
            try{request(cfg,"/search?query=example&categories=2000",-1);throw new AssertionError("Expected no sources");}
            catch(IOException expected){assert expected.getClass().getSimpleName().equals("NoSources"):expected;}
            assert queries.get()==0;
            assert Hub.lastSearch.contains("Нет индексаторов");
            hasSources.set(true);
            api.searchGuard=()->ScopedProxyRoute.SearchGuard.RESTORED;
            try{request(cfg,"/search?query=example", -1);throw new AssertionError("Stale route released query");}
            catch(IOException expected){assert expected.getClass().getSimpleName().equals("RouteRestored"):expected;}
            api.searchGuard=()->ScopedProxyRoute.SearchGuard.PENDING;
            try{request(cfg,"/search?query=example", -1);throw new AssertionError("Pending route released query");}
            catch(IOException expected){assert expected.getClass().getSimpleName().equals("RoutePending"):expected;}
            assert queries.get()==0;
            api.searchGuard=()->ScopedProxyRoute.SearchGuard.READY;
            String results=request(cfg,"/search?query=example&categories=2000",-1);
            assert queries.get()==1;
            assert !results.contains(secret)&&new JSONArray(results).length()==3&&results.contains("magnet:")&&results.contains(hash);
            assert new JSONArray(results).getJSONObject(0).getInt("seeders")==9;
            assert Hub.lastSearch.contains("дублей 1");
            continuationFixture.set(true);
            diagnosticEpoch.set(21);api.diagnosticEpoch=diagnosticEpoch::get;
            java.util.concurrent.atomic.AtomicBoolean direct=new java.util.concurrent.atomic.AtomicBoolean(true);
            api.continuationDirect=direct::get;
            final String path="/search?query=fixture",more="/search-more";
            final String group=Identity.token().substring(0,32),otherGroup=Identity.token().substring(0,32);
            SearchPage legacy=searchPage(cfg,path,12,null,null);
            assert legacy.status==200&&legacy.rows.length()==4&&legacy.token==null;
            SearchPage first=linkSearchPage(cfg,12,group,null),alt=searchPage(cfg,path,12,group,null);
            assert first.status==200&&first.rows.length()==4&&first.token!=null&&first.token.matches("[0-9a-f]{32}");
            assert alt.token!=null&&!alt.token.equals(first.token);
            int beforeQueries=queries.get(),beforeDownloads=continuationDownloads.get();
            assert searchPage(second,more,12,null,first.token).status==403;
            assert searchPage(cfg,more,11,null,first.token).status==403;
            assert searchPage(cfg,more+"?query=fixture",12,null,first.token).status==403;
            assert searchPage(cfg,more,12,null,"bad").status==403;
            SearchPage continued=linkSearchPage(cfg,12,null,first.token);
            assert continued.status==200&&continued.rows.length()==6&&continued.token==null;
            assert queries.get()==beforeQueries&&continuationDownloads.get()==beforeDownloads+2;
            assert searchPage(cfg,more,12,null,first.token).status==403;
            SearchPage latest=searchPage(cfg,path,12,otherGroup,null);
            assert latest.token!=null&&searchPage(cfg,more,12,null,alt.token).status==403;
            diagnosticEpoch.incrementAndGet();
            assert searchPage(cfg,more,12,null,latest.token).status==403;
            SearchPage changed=searchPage(cfg,path,12,otherGroup,null);
            assert changed.token!=null;
            direct.set(false);
            assert searchPage(cfg,more,12,null,changed.token).status==403;
            assert searchPage(cfg,path,12,otherGroup,null).token==null;
            direct.set(true);
            SearchPage differentProfile=searchPage(cfg,path,12,otherGroup,null);
            assert differentProfile.token!=null;
            values.put("config",new JSONObject(oldProfile).put("fixtureChange",true).toString());
            assert searchPage(cfg,more,12,null,differentProfile.token).status==403;
            values.put("config",oldProfile);
            SearchPage beforeProxy=searchPage(cfg,path,12,otherGroup,null);
            assert beforeProxy.token!=null;
            int attemptsBeforeProxy=continuationDownloads.get();
            externalProxy.set(true);
            assert searchPage(cfg,more,12,null,beforeProxy.token).status==503;
            assert continuationDownloads.get()==attemptsBeforeProxy;
            SearchPage fallback=linkSearchPage(cfg,12,otherGroup,null);
            assert fallback.status==200&&fallback.rows.length()==4&&fallback.token==null;
            // Gateway keeps the original managed policy (inventory fixture
            // tested independently against actual Prowlarr). Only an exact
            // unchanged policy permits a continuation through HTTPS.
            direct.set(false);
            java.util.concurrent.atomic.AtomicInteger managedRevision=new java.util.concurrent.atomic.AtomicInteger(1);
            java.util.concurrent.atomic.AtomicBoolean managedLive=new java.util.concurrent.atomic.AtomicBoolean(true);
            api.continuationManaged=()->new ParserSearch.RoutePolicy(){
                public boolean live(){return managedLive.get();}
                public String snapshot(String b,String k){return live()?"fixture-managed-"+managedRevision.get():null;}
            };
            SearchPage owned=searchPage(cfg,path,12,otherGroup,null);
            assert owned.token!=null&&owned.rows.length()==4;
            int managedSearches=queries.get(),managedDownloads=continuationDownloads.get();
            SearchPage ownedMore=linkSearchPage(cfg,12,null,owned.token);
            assert ownedMore.status==200&&ownedMore.rows.length()==6&&queries.get()==managedSearches&&continuationDownloads.get()==managedDownloads+2;
            owned=searchPage(cfg,path,12,otherGroup,null);
            assert owned.token!=null;
            managedRevision.incrementAndGet();managedDownloads=continuationDownloads.get();
            assert searchPage(cfg,more,12,null,owned.token).status==503&&continuationDownloads.get()==managedDownloads;
            owned=searchPage(cfg,path,12,otherGroup,null);
            assert owned.token!=null;
            managedLive.set(false);managedDownloads=continuationDownloads.get();
            assert searchPage(cfg,more,12,null,owned.token).status==403&&continuationDownloads.get()==managedDownloads;
            api.continuationManaged=()->null;
            externalProxy.set(false);
            continuationFixture.set(false);api.diagnosticEpoch=()->0;api.continuationDirect=()->false;
            System.out.println("Search continuation HTTPS: opt-in only, two isolated tokens, no repeated search, single-use, TV/revision/network/route/config rejection");
            // Actual phone owner search and authenticated TV HTTPS request, not
            // just two fabricated counters. Arm/read itself must not query a source.
            api.diagnosticEpoch=()->30;
            values.put("deviceScope",new JSONObject().put("id",id).toString());
            api.presence.playbackCapability(id,key,12,30,true,true);
            api.presence.record(id,key,"127.0.0.1","30");api.presence.ack(id,key,12,"ok");
            String comparisonOwner=Identity.token().substring(0,32);
            int compareStart=queries.get();
            assert Boolean.TRUE.equals(api.torrentSearch(id,key,comparisonOwner,"fixture").get("compareAvailable"));
            String compareScope=api.comparisonScope(id,key);assert compareScope!=null;
            assert api.searchComparison.view(id,comparisonOwner,compareScope,true).get("status").equals("waiting");
            assert queries.get()==compareStart+1;
            assert request(cfg,"/search?query=fixture&type=search",12).startsWith("[");
            Map<String,Object> paired=api.searchComparison.view(id,comparisonOwner,compareScope,false);
            assert paired.get("status").equals("complete"):paired;
            assert paired.get("firstDifference").equals("none"):paired;
            assert paired.get("tvDisplay").equals("unknown")&&!paired.toString().contains("magnet")&&!paired.toString().contains(secret);
            assert queries.get()==compareStart+2;
            api.searchComparison.cancel(id,comparisonOwner);
            assert api.searchComparison.view(id,comparisonOwner,compareScope,false).get("status").equals("stale");
            // No new generation: wrong TV/query/owner/scope must not consume the offer or send any search.
            selectedMode.set(1);api.continuationDirect=()->true;
            String selectedOwner=Identity.token().substring(0,32),selectedQuery="owned-example";
            String fp=SavedSourceAlternate.scopedIdentity(ParserSearch.fingerprint(new JSONArray(selectedRows).getJSONObject(1).toString()));
            Map<String,Object> empty=api.torrentSearch(id,key,selectedOwner,selectedQuery);
            assert empty.get("status").equals("empty")&&empty.get("recoverableSourceIds").equals(Collections.singletonList(2)):empty;
            String original=(String)empty.get("searchId");
            assert original!=null&&((List<?>)empty.get("items")).isEmpty();
            selectedMode.set(2);
            assert api.torrentSearchSelected(id,key,comparisonOwner,original,selectedQuery,2,fp,()->true).get("status").equals("stale");
            assert api.torrentSearchSelected(id,key,selectedOwner,original,"changed",2,fp,()->true).get("status").equals("stale");
            assert api.torrentSearchSelected(id,key,selectedOwner,original,selectedQuery,2,fp,()->false).get("status").equals("stale");
            api.diagnosticEpoch=()->31;
            assert api.torrentSearchSelected(id,key,selectedOwner,original,selectedQuery,2,fp,()->true).get("status").equals("stale");
            api.diagnosticEpoch=()->30;
            assert api.torrentSearchSelected(Identity.token().substring(0,32),key,selectedOwner,original,selectedQuery,2,fp,()->true).get("status").equals("stale");
            Map<String,Object> recovered=api.torrentSearchSelected(id,key,selectedOwner,original,selectedQuery,2,fp,()->true);
            assert "ready".equals(recovered.get("status"))&&original.equals(recovered.get("searchId")):recovered;
            assert ((Number)recovered.get("leaseRemainingMs")).longValue()<=((Number)empty.get("leaseRemainingMs")).longValue();
            assert ((Number)recovered.get("selectedSourceId")).intValue()==2&&((List<?>)recovered.get("items")).size()==1;
            Map<?,?> picked=(Map<?,?>)((List<?>)recovered.get("items")).get(0);
            assert picked.get("source").equals("B")&&!picked.containsKey("magnet");
            assert api.torrentSearchSelected(id,key,selectedOwner,original,selectedQuery,2,fp,()->true).get("status").equals("stale");
            assert selectedQueries.equals(Arrays.asList("query=owned-example&type=search&indexerIds=1","query=owned-example&type=search&indexerIds=2")):selectedQueries;
            selectedMode.set(0);api.continuationDirect=()->false;
            values.remove("deviceScope");api.diagnosticEpoch=()->0;
            System.out.println("Search comparison protocol: real phone and authenticated TV fixture requests, read-only explicit pairing, no query on arm/read, gateway counters and unknown TV display");
            denied(new JSONObject(cfg.toString()).put("key",Identity.token()),"/diagnostic-lan");
            denied(cfg,"/diagnostic-lan?size=1");
            dev.hck.diag.LanProbe.Result sample=lan(cfg);
            assert sample.bytes==dev.hck.diag.LanProbe.BYTES&&sample.transferMs>0&&sample.setupMs>=0;
            try{lan(cfg);throw new AssertionError("LAN cooldown missing");}
            catch(IOException expected){assert expected.getClass().getSimpleName().equals("Busy");}
            PhoneTrace.files=Files.createTempDirectory("trace-protocol").toFile();
            long time=System.currentTimeMillis();
            String batch=new JSONArray().put(time+"\t"+(time*1000)+"\ttv.key\t22\t0\t0").toString();
            assert new JSONObject(post(cfg,batch)).getInt("accepted")==1;
            assert dev.hck.diag.Journal.remoteSnapshot(PhoneTrace.files).contains("tv.key");
            String speed=new JSONArray().put(time+"\t"+(time*1000+1)+"\ttv.lan_test\t8388608\t200\t10").toString();
            assert new JSONObject(post(cfg,speed)).getInt("accepted")==1;
            assert Math.abs((double)api.presence.lanResult(id,key).get("mbps")-335.54432)<0.001;
            assert api.presence.lanResult(id,"wrong")==null;
            assert dev.hck.diag.Journal.remoteSnapshot(PhoneTrace.files).contains("tv.lan_test");
            // Invalid / older measurements cannot replace the last valid result.
            String invalid=new JSONArray().put(time+"\t"+(time*1000+2)+"\ttv.lan_test\t1\t0\t10").toString();
            assert new JSONObject(post(cfg,invalid)).getInt("accepted")==1;
            assert (int)api.presence.lanResult(id,key).get("transferMs")==200;
            assert new JSONObject(post(cfg,speed)).getInt("accepted")==1;
            assert (int)api.presence.lanResult(id,key).get("transferMs")==200;

            try{post(cfg,new JSONArray().put("password=private").toString());throw new AssertionError();}catch(IOException expected){}
            JSONObject bad=new JSONObject(cfg.toString()).put("key",Identity.token());
            try{post(bad,batch);throw new AssertionError();}catch(IOException expected){}
            assert !dev.hck.diag.Journal.remoteSnapshot(PhoneTrace.files).contains("password");
            cfg.put("pin",Identity.token());denied(cfg,"/profile");
            cfg.put("pin",identity.pin());values.remove("key."+id);denied(cfg,"/profile");
            api.presence.forget(id);assert api.presence.age(id,key)==-1;
            System.out.println("TLS pin, ticket replay, profile, revision, ACK, authenticated presence, parser relay, authenticated telemetry and revocation OK");
        }finally{api.stop();parser.stop(0);online.stop(0);}
    }
}
