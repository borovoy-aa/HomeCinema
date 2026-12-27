package dev.hck.homecinema;

import org.json.*;
import java.util.*;
import java.util.concurrent.atomic.*;

public final class OnlineOwnerSearchTest {
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        AtomicLong now=new AtomicLong(100);
        var store=new OnlineCandidates(now::get);
        var scope=new PlaybackCommandStore.Scope("b".repeat(32),"c".repeat(64),1,1,1);
        var calls=new ArrayList<String>();
        String client="f".repeat(32);
        JSONObject row=new JSONObject().put("translate","Synthetic fixture").put("method","play").put("url","https://fixture.invalid/movie.mp4");
        JSONObject result=new JSONObject().put("mime","application/json").put("body",new JSONObject().put("type","movie").put("data",new JSONArray().put(row)).toString());
        var response=OnlineOwnerSearch.run(store,scope,client,"Synthetic A&B",2020,()->true,(path,query)->{
            calls.add(path);check(query.equals("title=Synthetic+A%26B&year=2020&serial=0&rjson=true"));
            if(path.equals("/lite/rutubemovie"))throw new java.net.SocketTimeoutException();
            return result;
        });
        check(calls.equals(List.of("/lite/vkmovie","/lite/rutubemovie"))&&response.get("status").equals("partial"));
        check(((List<?>)response.get("items")).size()==1&&!response.toString().contains("fixture.invalid"));
        check(response.toString().contains("timeout"));
        calls.clear();var active=new AtomicBoolean(true);
        var cancelled=OnlineOwnerSearch.run(store,scope,client,"Fixture",2020,active::get,(path,query)->{calls.add(path);active.set(false);return result;});
        check(cancelled.get("status").equals("stale")&&calls.size()==1);
        calls.clear();var invalid=OnlineOwnerSearch.run(store,scope,client,"Fixture",0,()->true,(path,q)->{calls.add(path);return result;});
        check(invalid.get("status").equals("invalid_query")&&calls.isEmpty());
        System.out.println("Online owner search: explicit query, two fixed routes, partial timeout, cancel prevents second request, no URL PASS");
    }
}
