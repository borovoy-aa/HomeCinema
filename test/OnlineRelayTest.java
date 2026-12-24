package dev.hck.homecinema;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import com.sun.net.httpserver.*;
import org.json.*;
class OnlineRelayTest {
    static void reject(String base,String path,String query)throws Exception{
        try{OnlineRelay.fetch(base,path,query);throw new AssertionError("Accepted prohibited route");}
        catch(IOException expected){}
    }
    static void mainTest()throws Exception{
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        String base="http://127.0.0.1:"+server.getAddress().getPort();
        server.createContext("/online.js",r->{
            byte[] data=("var local='"+base+"/lite/events'; var remote='https://example.invalid/video';").getBytes(StandardCharsets.UTF_8);
            r.getResponseHeaders().set("Content-Type","application/javascript; charset=utf-8");r.sendResponseHeaders(200,data.length);r.getResponseBody().write(data);r.close();
        });
        server.createContext("/lite/events",r->{r.getResponseHeaders().set("Location","https://example.invalid/");r.sendResponseHeaders(302,-1);r.close();});
        server.createContext("/lite/vkmovie",r->{r.getResponseHeaders().set("Content-Type","video/mp4");r.sendResponseHeaders(200,1);r.getResponseBody().write(1);r.close();});
        server.start();
        try{
            JSONObject result=OnlineRelay.fetch(base,"/online.js",null);
            assert result.getString("body").contains("http://localhost/hc-online/lite/events");
            assert result.getString("body").contains("https://example.invalid/video");
            assert result.getString("mime").equals("application/javascript");
            reject(base,"/online.js","%75rl=https://example.invalid");
            reject(base,"/proxy","url=https://example.invalid");
            reject(base,"/lite/events",null);
            reject(base,"/lite/vkmovie",null);
            reject(base,"/../online.js",null);
        }finally{server.stop(0);}
    }
    public static void main(String[] args)throws Exception{mainTest();System.out.println("Online relay: local URL rewrite, route restriction, redirect and binary content rejection verified");}
}
