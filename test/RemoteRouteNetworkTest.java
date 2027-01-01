package dev.hck.homecinema;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Real route identity, real lease; no Android networking or external IPs. */
public final class RemoteRouteNetworkTest {
    interface Op { void run() throws Exception; }
    static void mustReject(Op op)throws Exception {
        try { op.run(); throw new AssertionError("stale or unknown route accepted"); }
        catch (IOException expected) { }
    }
    static final Hub.ToolboxTarget SAVED=new Hub.ToolboxTarget("192.168.1.20",5555,"fixture");
    static RemoteRoute.Path lan(long net){return RemoteRoute.Path.of(net,net,false);}
    static void closeWhileRouteReadIsPending() throws Exception {
        CountDownLatch entered=new CountDownLatch(1);
        CountDownLatch release=new CountDownLatch(1);
        CountDownLatch closing=new CountDownLatch(1);
        ExecutorService threads=Executors.newFixedThreadPool(2);
        TvRemoteSession<String,Integer> s=new TvRemoteSession<>(String::equals,System::currentTimeMillis,TvRemoteSession::closeQuietly);
        s.begin("lease","tv");
        try {
            Future<?> sending=threads.submit(()->{
                try {mustReject(()->s.send("lease","tv",20,()->{throw new AssertionError("closed lease opened link");},
                    ()->{entered.countDown();try{return release.await(6,TimeUnit.SECONDS);}
                        catch(InterruptedException e){throw new AssertionError(e);}}));}
                catch(Exception e){throw new AssertionError(e);}
            });
            assert entered.await(2,TimeUnit.SECONDS);
            Future<Boolean> close=threads.submit(()->{closing.countDown();return s.end("lease");});
            assert closing.await(2,TimeUnit.SECONDS);
            // A handshake between threads, not a latency benchmark: end must complete
            // before the simulated slow route read is explicitly allowed to return.
            assert close.get(2,TimeUnit.SECONDS);
            release.countDown();
            sending.get(2,TimeUnit.SECONDS);
        } finally {release.countDown();threads.shutdownNow();}
    }
    public static void main(String[] args)throws Exception {
        closeWhileRouteReadIsPending();
        assert lan(100).same(RemoteRoute.Path.of(0,100,false)); // only Wi-Fi, no default/Internet
        assert !RemoteRoute.Path.of(900,100,false).same(RemoteRoute.Path.of(900,101,false)); // VPN same, Wi-Fi changes
        assert RemoteRoute.Path.of(0,0,false)==null;
        assert RemoteRoute.Path.of(0,100,true)==null;
        assert RemoteRoute.Path.of(900,0,false).same(RemoteRoute.Path.of(900,0,false)); // same visible VPN, underlying cannot be inferred
        assert !RemoteRoute.Path.of(900,0,false).same(RemoteRoute.Path.of(901,0,false));
        AtomicLong net=new AtomicLong(100);
        AtomicInteger opens=new AtomicInteger(),presses=new AtomicInteger(),closes=new AtomicInteger();
        TvRemoteSession<RemoteRoute,Integer> wire=new TvRemoteSession<>(RemoteRoute::same,System::currentTimeMillis,TvRemoteSession::closeQuietly);
        RemoteRoute a=new RemoteRoute("tv",SAVED,lan(100)),b=new RemoteRoute("tv",SAVED,lan(101));
        TvRemoteSession.Factory<Integer> ordinary=()->new TvRemoteSession.Link<Integer>(){
            public void connect(){opens.incrementAndGet();}
            public boolean ready(){return true;}
            public void press(Integer k){presses.incrementAndGet();}
            public void close(){closes.incrementAndGet();}
        };
        assert a.same(new RemoteRoute("tv",SAVED,lan(100)))&&!a.same(b);
        assert !a.same(new RemoteRoute("other",SAVED,lan(100)));
        assert !a.matches(null,SAVED)&&!a.matches(lan(100),null);
        assert !a.matches(lan(100),new Hub.ToolboxTarget("192.168.1.21",5555,"fixture"));
        assert !a.matches(lan(100),new Hub.ToolboxTarget("192.168.1.20",5556,"fixture"));
        assert !a.matches(lan(100),new Hub.ToolboxTarget("192.168.1.20",5555,"changed"));
        mustReject(()->new RemoteRoute("tv",SAVED,null));

        // Reused address after Wi-Fi change: old lease must not even open a link.
        wire.begin("A",a);net.set(101);
        mustReject(()->wire.send("A",b,20,ordinary,()->b.matches(lan(net.get()),SAVED)));
        assert opens.get()==0&&presses.get()==0;
        wire.end("A");wire.begin("B",b);
        wire.send("B",b,20,ordinary,()->b.matches(lan(net.get()),SAVED));
        assert opens.get()==1&&presses.get()==1;
        wire.end("B");

        // Network changes during a slow handshake, and after dispatch but before ACK.
        for(boolean duringConnect:new boolean[]{true,false}){
            net.set(100);wire.begin("new",a);int before=presses.get(),closedBefore=closes.get();
            mustReject(()->wire.send("new",a,20,()->new TvRemoteSession.Link<Integer>(){
                public void connect(){if(duringConnect)net.set(101);}
                public boolean ready(){return true;}
                public void press(Integer k){presses.incrementAndGet();net.set(101);}
                public void close(){closes.incrementAndGet();}
            },()->a.matches(lan(net.get()),SAVED)));
            assert presses.get()-before==(duringConnect?0:1)&&closes.get()==closedBefore+1;
            wire.end("new");
        }
        System.out.println("Remote network scope PASS: unchanged saved target, changed default network, missing network, cold connect cancellation, ambiguous completion without replay.");
    }
}
