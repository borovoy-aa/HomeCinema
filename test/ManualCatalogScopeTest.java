package dev.hck.homecinema;
import com.sun.net.httpserver.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import java.lang.reflect.*;

// Controlled local API only. No external catalogue.
public final class ManualCatalogScopeTest {
    static ParserSearch.Result ordinary(String base, Set<Integer> excluded,BooleanSupplier live)throws Exception{
        Method m;
        try{m=ParserSearch.class.getDeclaredMethod("searchOrdinary",String.class,String.class,String.class,String.class,List.class,int.class,Set.class,BooleanSupplier.class);}
        catch(NoSuchMethodException absent){
            // Reproduce actual baseline dispatch, not a class-loading failure.
            return ParserSearch.search(base,"fixture-local-key","Synthetic scope","search",Collections.emptyList(),1000);
        }
        try{return (ParserSearch.Result)m.invoke(null,base,"fixture-local-key","Synthetic scope","search",Collections.emptyList(),1000,excluded,live);}
        catch(InvocationTargetException e){Throwable cause=e.getCause();if(cause instanceof Exception)throw (Exception)cause;throw e;}
    }
    public static void main(String[] args)throws Exception{
        HttpServer svc=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        ExecutorService threads=Executors.newCachedThreadPool();svc.setExecutor(threads);
        AtomicBoolean live=new AtomicBoolean(true);
        AtomicReference<String> inventory=new AtomicReference<>("[{\"id\":1,\"enable\":true,\"protocol\":\"torrent\",\"implementation\":\"Torznab\"},{\"id\":2,\"enable\":true,\"protocol\":\"torrent\",\"implementation\":\"Cardigann\"},{\"id\":3,\"enable\":true,\"protocol\":\"torrent\",\"implementation\":\"Torznab\"}]");
        List<Integer> gets=Collections.synchronizedList(new ArrayList<>());
        svc.createContext("/api/v1/indexer",x->SearchIsolationTest.respond(x,200,inventory.get()));
        svc.createContext("/api/v1/indexerstatus",x->SearchIsolationTest.respond(x,200,"[]"));
        svc.createContext("/api/v1/indexerproxy",x->SearchIsolationTest.respond(x,200,"[]"));
        svc.createContext("/api/v1/search",x->{
            String q=x.getRequestURI().getQuery();
            for(String token:q.split("&"))if(token.startsWith("indexerIds="))gets.add(Integer.parseInt(token.substring(11)));
            SearchIsolationTest.respond(x,200,"[]");
        });
        svc.start();
        try{
            String base="http://127.0.0.1:"+svc.getAddress().getPort();
            Set<Integer> all=new TreeSet<>(Arrays.asList(1,2,3));
            ordinary(base,Collections.emptySet(),live::get);
            assert new TreeSet<>(gets).equals(all):"Legacy ordinary sources changed "+gets;
            gets.clear();
            ordinary(base,Collections.singleton(3),live::get);
            assert gets.size()==2&&new TreeSet<>(gets).equals(new TreeSet<>(Arrays.asList(1,2))):
                "Ordinary scope dispatched newly manual-only ID 3; observed "+gets;
            gets.clear();live.set(false);
            try{ordinary(base,Collections.singleton(3),live::get);throw new AssertionError("A stale catalogue policy admitted a request");}
            catch(java.io.IOException expected){assert gets.isEmpty():gets;}
            live.set(true);
            try{ordinary(base,all,live::get);throw new AssertionError("An all-excluded ordinary inventory must not become an unscoped query");}
            catch(ParserSearch.NoSources expected){assert gets.isEmpty():gets;}
            // The exclusion is numeric and persists when the classified definition changes.
            inventory.set(inventory.get().replace("\"id\":3,\"enable\":true,\"protocol\":\"torrent\",\"implementation\":\"Torznab\"","\"id\":3,\"enable\":true,\"protocol\":\"torrent\",\"implementation\":\"Cardigann\""));
            ordinary(base,Collections.singleton(3),live::get);
            assert gets.size()==2&&!gets.contains(3):gets;
            System.out.println("Manual scope proof: unrestricted 1,2,3; designated 3 quarantined; legacy 1,2 preserved; stale/all-excluded = zero dispatch; changed ID still quarantined");
        }finally{svc.stop(0);threads.shutdownNow();}
    }
}
