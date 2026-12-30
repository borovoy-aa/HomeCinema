package dev.hck.homecinema;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

/** The source diagnostic uses the same service deadline as ordinary phone/TV searches. */
public final class Review40ScopedAdmissionTest {
    public static void main(String[] args)throws Exception{
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        AtomicInteger hits=new AtomicInteger();server.createContext("/",x->{hits.incrementAndGet();Retained40.send(x,200,"[]");});
        server.start();
        try{
            String base="http://127.0.0.1:"+server.getAddress().getPort();
            ScopedProxyRoute.HttpApi api=new ScopedProxyRoute.HttpApi(base,"a".repeat(32));
            String path="/api/v1/search?query=Synthetic&type=search&indexerIds=1";
            api.request("GET",path,null);assert hits.get()==1;
            for(int code:new int[]{429,503}){
                SearchResults.WAITS.remember(base,code,code==429?20:30);
                try{api.request("GET",path,null);throw new AssertionError("diagnostic search contacted service");}
                catch(ScopedProxyRoute.LocalHttpStatus e){assert e.code==code&&e.retry>0&&e.locallyHeld;}
                assert hits.get()==1;
            }
        }finally{server.stop(0);}
        System.out.println("Source diagnostic respects ordinary LOCAL service cooldown, without a search GET");
    }
}
