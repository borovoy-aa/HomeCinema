package dev.hck.homecinema;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONArray;
import org.json.JSONObject;

/** Synthetic fixture only; no external source or media. */
public final class SearchAccountingTest {
    private static JSONObject row(String target,String title){
        return new JSONObject().put("protocol","torrent").put("downloadUrl",target).put("title",title);
    }
    private static JSONArray fixture(boolean reversed){
        List<Object> rows=new ArrayList<>();
        rows.add(row("magnet:?xt=urn:btih:first","First"));
        rows.add(row("magnet:?xt=urn:btih:second","Second"));
        rows.add(row("magnet:?xt=urn:btih:first","First"));
        rows.add(row("https://invalid.example.invalid/path","Invalid"));
        for(int i=1;i<=6;i++)rows.add(row("local:"+i,"Candidate "+i));
        if(reversed)Collections.reverse(rows);
        return new JSONArray(rows);
    }
    private static void run(boolean reversed)throws Exception{
        List<String> queried=new ArrayList<>();
        SearchResults.Projection p=SearchResults.project(fixture(reversed),"fixture-secret",
            link->link.matches("local:[1-6]"),(link,deadline)->{
                queried.add(link);
                int n=Integer.parseInt(link.substring(6));
                return n%2==1?"magnet:?xt=urn:btih:converted"+n:"";
            },4,10,()->0);
        assert p.input==10&&p.torrents==10&&p.unique()==4&&p.inline==2&&p.converted==2;
        assert p.duplicates()==1&&p.invalid==1&&p.failed==2&&p.skipped==2&&p.attempted==4;
        assert p.completeAccounting()&&p.rows().length()==4;
        assert queried.size()==4&&!queried.contains("https://invalid.example.invalid/path");
    }
    private static void actualParser()throws Exception{
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        String base="http://127.0.0.1:"+server.getAddress().getPort();
        AtomicInteger downloads=new AtomicInteger();
        AtomicInteger invalid=new AtomicInteger();
        server.createContext("/api/v1/indexer",x->SearchIsolationTest.respond(x,200,
            "[{\"protocol\":\"torrent\",\"enable\":true,\"id\":1}]"));
        server.createContext("/api/v1/indexerstatus",x->SearchIsolationTest.respond(x,200,"[]"));
        server.createContext("/api/v1/search",x->{
            JSONArray rows=fixture(false);
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.getJSONObject(i);
                String link=row.getString("downloadUrl");
                if(link.startsWith("local:"))row.put("downloadUrl",base+"/"+link.substring(6)+"/download");
                if(link.startsWith("https:"))row.put("downloadUrl",base+"/invalid");
            }
            SearchIsolationTest.respond(x,200,rows.toString());
        });
        server.createContext("/invalid",x->{invalid.incrementAndGet();SearchIsolationTest.respond(x,500,"{}");});
        for(int i=1;i<=6;i++){
            final int n=i;
            server.createContext("/"+n+"/download",x->{
                downloads.incrementAndGet();
                if(n%2==1){x.getResponseHeaders().set("Location","magnet:?xt=urn:btih:converted"+n);x.sendResponseHeaders(302,-1);x.close();}
                else SearchIsolationTest.respond(x,404,"{}");
            });
        }
        server.start();
        try{
            ParserSearch.Result result=SearchIsolationTest.search(base,2000);
            assert result.rows.length()==4&&downloads.get()==4&&invalid.get()==0:result.status;
            assert result.accounting.completeAccounting();
            assert result.status.contains("не проверены по лимиту 2")&&result.status.contains("непригодных 1");
        }finally{server.stop(0);}
    }
    public static void main(String[] args)throws Exception{
        run(false);run(true);actualParser();
        AtomicLong clock=new AtomicLong();
        SearchResults.Projection slow=SearchResults.project(fixture(true),"fixture-secret",link->link.startsWith("local:"),
            (link,end)->{clock.set(end);return "";},4,10,clock::get);
        assert slow.attempted==1&&slow.failed==1&&slow.skipped==5&&slow.inline==2&&slow.duplicates()==1;
        assert slow.completeAccounting(); // inline rows after expired conversion budget survive
        JSONArray malformed=new JSONArray().put(7).put(JSONObject.NULL)
            .put(row("magnet:?xt=one&apikey=fixture-secret","secret"))
            .put(row("local:1","fixture-secret"))
            .put(row("magnet:?xt=ok","Valid"));
        SearchResults.Projection rejected=SearchResults.project(malformed,"fixture-secret",link->link.startsWith("local:"),
            (link,end)->"magnet:?xt=converted",4,10,()->0);
        assert rejected.invalid==3&&rejected.failed==1&&rejected.inline==1&&rejected.completeAccounting();
        assert !rejected.rows().toString().contains("fixture-secret");
        assert SearchResults.inlineCount(malformed)==1;
        System.out.println("Search accounting: 10 rows -> 4 unique, 1 duplicate, 1 invalid, 2 failed, 2 skipped; reversed, expired budget, malformed and secrets OK");
    }
}
