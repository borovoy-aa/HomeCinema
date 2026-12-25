package dev.hck.homecinema;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

public final class NetworkChangeSignalTest {
    public static void main(String[] args)throws Exception{
        NetworkChangeSignal signal=new NetworkChangeSignal();
        assert signal.consume();
        assert !signal.consume();

        // LinkProperties, capabilities and availability may arrive in a burst.
        signal.changed();signal.changed();signal.changed();
        assert signal.consume();
        assert !signal.consume();

        // New changes during/after a worker refresh must remain pending.
        CountDownLatch consumed=new CountDownLatch(1);
        CountDownLatch changed=new CountDownLatch(1);
        Thread callback=new Thread(()->{
            try{consumed.await();signal.changed();}
            catch(InterruptedException e){Thread.currentThread().interrupt();}
            finally{changed.countDown();}
        });
        callback.start();
        signal.changed();
        assert signal.consume();
        consumed.countDown();
        changed.await();
        callback.join();
        assert signal.consume();
        assert !signal.consume();

        // Closing with a pending callback drops it; late events cannot reopen.
        signal.changed();
        assert signal.close();
        signal.changed();
        assert !signal.consume();
        assert !signal.close();

        // Concurrent lifecycle cleanup has exactly one owner.
        NetworkChangeSignal racing=new NetworkChangeSignal();
        CountDownLatch start=new CountDownLatch(1);
        AtomicInteger owners=new AtomicInteger();
        Runnable close=()->{
            try{start.await();if(racing.close())owners.incrementAndGet();}
            catch(InterruptedException e){Thread.currentThread().interrupt();}
        };
        Thread first=new Thread(close), second=new Thread(close);
        first.start();second.start();start.countDown();
        first.join();second.join();
        assert owners.get()==1;
        assert !racing.consume();
        System.out.println("NetworkChangeSignalTest PASS");
    }
}
