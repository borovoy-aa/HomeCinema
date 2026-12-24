package dev.hck.homecinema;

import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.*;
import org.json.*;

public final class SourceSetupTest {
    public static void main(String[] args)throws Exception{
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        AtomicBoolean installed=new AtomicBoolean(false),testPass=new AtomicBoolean(false);
        AtomicInteger saves=new AtomicInteger(),tests=new AtomicInteger();
        JSONObject publicSource=new JSONObject().put("name","Open Test").put("definitionName","internetarchive")
            .put("implementation","Cardigann").put("protocol","torrent").put("privacy","public")
            .put("supportsSearch",true).put("fields",new JSONArray().put(new JSONObject().put("name","secret").put("value","never-leak")));
        JSONObject privateSource=new JSONObject(publicSource.toString()).put("definitionName","closed").put("privacy","private");
        server.createContext("/api/v1/indexer/schema",x->send(x,200,new JSONArray().put(publicSource).put(privateSource).toString()));
        server.createContext("/api/v1/appprofile",x->send(x,200,"[{\"id\":1}]"));
        server.createContext("/api/v1/indexer/test",x->{
            tests.incrementAndGet();
            try{
                JSONObject body=new JSONObject(new String(x.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                assert body.getBoolean("enable")&&body.getInt("appProfileId")==1;
                assert SourceSetup.STARTER.equals(SourceSetup.id(body));
                send(x,testPass.get()?200:400,"{}");
            }catch(Exception e){send(x,500,"{}");}
        });
        server.createContext("/api/v1/indexer",x->{
            if(x.getRequestMethod().equals("POST")){
                assert testPass.get();saves.incrementAndGet();installed.set(true);send(x,201,"{}");
            }else send(x,200,installed.get()?new JSONArray().put(new JSONObject(publicSource.toString()).put("enable",true)).toString():"[]");
        });
        server.start();
        try{
            SourceSetup setup=new SourceSetup("http://127.0.0.1:"+server.getAddress().getPort(),"my-local-key");
            JSONArray catalog=setup.catalog();
            assert catalog.length()==1&&!catalog.toString().contains("never-leak");
            assert !catalog.getJSONObject(0).getBoolean("installed");
            try{setup.add("Cardigann|closed");throw new AssertionError("Private source accepted");}catch(java.io.IOException expected){}
            try{setup.starter();throw new AssertionError("Failed source saved");}catch(java.io.IOException expected){}
            assert tests.get()==1&&saves.get()==0;
            testPass.set(true);assert setup.starter();
            assert saves.get()==1&&setup.catalog().getJSONObject(0).getBoolean("enabled");
            try{setup.add(SourceSetup.STARTER);throw new AssertionError("Duplicate accepted");}catch(java.io.IOException expected){}
            assert saves.get()==1;assert !setup.starter();assert saves.get()==1;
            System.out.println("Source wizard: private excluded, secrets omitted, failed test not saved, success saved once, duplicate rejected");
        }finally{server.stop(0);}
    }
    private static void send(com.sun.net.httpserver.HttpExchange x,int status,String data)throws IOException{
        byte[] b=data.getBytes(StandardCharsets.UTF_8);
        x.sendResponseHeaders(status,b.length);x.getResponseBody().write(b);x.close();
    }
}
