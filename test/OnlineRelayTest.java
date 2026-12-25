package dev.hck.homecinema;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import com.sun.net.httpserver.*;
import org.json.*;
class OnlineRelayTest {
    private static final String LOCAL_ACCESS="a".repeat(64);
    static void reject(String base,String path,String query)throws Exception{
        try{OnlineRelay.fetch(base,path,query,LOCAL_ACCESS);throw new AssertionError("Accepted prohibited route");}
        catch(IOException expected){}
    }
    static void mainTest()throws Exception{
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        String base="http://127.0.0.1:"+server.getAddress().getPort();
        server.createContext("/online.js",r->{
            assert LOCAL_ACCESS.equals(r.getRequestHeaders().getFirst("lcrqpasswd"));
            assert !r.getRequestURI().toString().contains(LOCAL_ACCESS);
            byte[] data=("var local='"+base+"/lite/events'; var remote='https://example.invalid/video';").getBytes(StandardCharsets.UTF_8);
            r.getResponseHeaders().set("Content-Type","application/javascript; charset=utf-8");r.sendResponseHeaders(200,data.length);r.getResponseBody().write(data);r.close();
        });
        server.createContext("/externalids",r->{
            assert "serial=0".equals(r.getRequestURI().getQuery());
            String body=LOCAL_ACCESS.equals(r.getRequestHeaders().getFirst("lcrqpasswd"))
                ?"{\"kinopoisk_id\":\"0\"}":"error passwd";
            byte[] data=body.getBytes(StandardCharsets.UTF_8);
            r.getResponseHeaders().set("Content-Type","application/json");r.sendResponseHeaders(200,data.length);
            r.getResponseBody().write(data);r.close();
        });
        server.createContext("/lifeevents",r->{
            byte[] data=LOCAL_ACCESS.getBytes(StandardCharsets.UTF_8);
            r.getResponseHeaders().set("Content-Type","text/plain");r.sendResponseHeaders(200,data.length);
            r.getResponseBody().write(data);r.close();
        });
        server.createContext("/lite/events",r->{r.getResponseHeaders().set("Location","https://example.invalid/");r.sendResponseHeaders(302,-1);r.close();});
        server.createContext("/lite/vkmovie",r->{r.getResponseHeaders().set("Content-Type","video/mp4");r.sendResponseHeaders(200,1);r.getResponseBody().write(1);r.close();});
        // The actual pinned Rutube /play endpoint is explicitly an HLS
        // URL, even if the provider's signed path has no extension.
        server.createContext("/lite/rutubemovie/play",r->{
            assert LOCAL_ACCESS.equals(r.getRequestHeaders().getFirst("lcrqpasswd"));
            String body="missing".equals(r.getRequestURI().getQuery())?"{\"msg\":\"not found\"}":
                "{\"url\":\"https://example.invalid/signed?opaque=abc\",\"method\":\"play\"}";
            byte[] data=body.getBytes(StandardCharsets.UTF_8);
            r.getResponseHeaders().set("Content-Type","application/json");
            r.sendResponseHeaders(200,data.length);r.getResponseBody().write(data);r.close();
        });
        server.start();
        try{
            OnlineRelay.verifySession(base,LOCAL_ACCESS);
            try{OnlineRelay.verifySession(base,"b".repeat(64));throw new AssertionError("wrong credential accepted");}
            catch(IOException expected){}
            try{OnlineRelay.verifySession(base,"");throw new AssertionError("empty credential accepted");}
            catch(IOException expected){}
            JSONObject result=OnlineRelay.fetch(base,"/online.js",null,LOCAL_ACCESS);
            assert result.getString("body").contains("http://localhost/hc-online/lite/events");
            assert result.getString("body").contains("https://example.invalid/video");
            assert result.getString("mime").equals("application/javascript");
            JSONObject hint=new JSONObject(OnlineRelay.fetch(base,"/lite/rutubemovie/play","linkid=fixture",LOCAL_ACCESS).getString("body"));
            assert "hls".equals(hint.getString("node01_media_format"));
            assert "https://example.invalid/signed?opaque=abc".equals(hint.getString("url"));
            JSONObject missing=new JSONObject(OnlineRelay.fetch(base,"/lite/rutubemovie/play","missing",LOCAL_ACCESS).getString("body"));
            assert !missing.has("node01_media_format");
            reject(base,"/online.js","%75rl=https://example.invalid");
            reject(base,"/proxy","url=https://example.invalid");
            reject(base,"/lite/events",null);
            reject(base,"/lite/vkmovie",null);
            reject(base,"/../online.js",null);
            reject(base,"/lifeevents",null); // private credential echoed
            reject(base,"/admin",null);
            reject("https://example.invalid:443","/online.js",null);
            reject("http://localhost:19118","/online.js",null);
        }finally{server.stop(0);}
    }
    public static void main(String[] args)throws Exception{mainTest();System.out.println("Online relay: local URL rewrite, route restriction, redirect and binary content rejection verified");}
}
