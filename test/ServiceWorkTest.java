package dev.hck.homecinema;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ServiceWorkTest {
    public static void main(String[] args)throws Exception {
        ServiceWork monitor=new ServiceWork();
        CountDownLatch entered=new CountDownLatch(1),unblock=new CountDownLatch(1),complete=new CountDownLatch(1);
        List<String> transitions=Collections.synchronizedList(new ArrayList<>());
        AtomicInteger periodicCalls=new AtomicInteger();
        try{
            monitor.execute(()->{
                transitions.add("old tick");
                entered.countDown();
                try{unblock.await();}catch(InterruptedException ignored){Thread.currentThread().interrupt();}
            });
            assert entered.await(2,TimeUnit.SECONDS);
            ScheduledFuture<?> repeating=monitor.repeat(periodicCalls::incrementAndGet,0,1,TimeUnit.MILLISECONDS);
            // Model the UI callback: cancel and queue cleanup, without waiting
            // for the old tick or touching the old process from the new owner.
            repeating.cancel(false);
            monitor.execute(()->transitions.add("old cleanup"));
            monitor.execute(()->{transitions.add("new start");complete.countDown();});
            assert transitions.equals(Collections.singletonList("old tick"));
            unblock.countDown();
            assert complete.await(2,TimeUnit.SECONDS);
            assert transitions.equals(Arrays.asList("old tick","old cleanup","new start"));
            assert periodicCalls.get()==0;
            System.out.println("Service worker: nonblocking stop, cancelled periodic work, cleanup before next start");
        }finally{unblock.countDown();monitor.shutdown();}
    }
}
