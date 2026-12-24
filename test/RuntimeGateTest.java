package dev.hck.homecinema;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class RuntimeGateTest{
    public static void main(String[] args)throws Exception{
        RuntimeGate gate=new RuntimeGate();
        AtomicInteger preps=new AtomicInteger();
        try{gate.prepare(()->{throw new java.io.IOException("first attempt");});throw new AssertionError();}
        catch(java.io.IOException expected){}
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try{
            CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
            Future<?> one=pool.submit(()->{try{gate.prepare(()->{preps.incrementAndGet();entered.countDown();release.await();});}catch(Exception e){throw new RuntimeException(e);}});
            assert entered.await(2,TimeUnit.SECONDS);
            Future<?> two=pool.submit(()->{try{gate.prepare(()->{preps.incrementAndGet();});}catch(Exception e){throw new RuntimeException(e);}});
            release.countDown();one.get(2,TimeUnit.SECONDS);two.get(2,TimeUnit.SECONDS);
            assert preps.get()==1;
            gate.lockPackages();
            AtomicBoolean waitingInterrupted=new AtomicBoolean(),enteredPackages=new AtomicBoolean();
            CountDownLatch waiting=new CountDownLatch(1);
            Thread t=new Thread(()->{waiting.countDown();try{gate.lockPackages();enteredPackages.set(true);gate.unlockPackages();}catch(InterruptedException e){waitingInterrupted.set(true);}});
            t.start();assert waiting.await(2,TimeUnit.SECONDS);t.interrupt();t.join(2000);
            assert waitingInterrupted.get()&&!enteredPackages.get();
            RuntimeGate next=new RuntimeGate();
            AtomicBoolean secondRuntimeEntered=new AtomicBoolean();
            CountDownLatch nextWaiting=new CountDownLatch(1);
            Future<?> other=pool.submit(()->{
                nextWaiting.countDown();
                try{next.lockPackages();try{secondRuntimeEntered.set(true);}finally{next.unlockPackages();}}
                catch(InterruptedException e){Thread.currentThread().interrupt();}
            });
            assert nextWaiting.await(2,TimeUnit.SECONDS);
            try{other.get(100,TimeUnit.MILLISECONDS);throw new AssertionError("second runtime bypassed package lock");}
            catch(TimeoutException expected){}
            assert !secondRuntimeEntered.get();
            gate.unlockPackages();other.get(2,TimeUnit.SECONDS);
            assert secondRuntimeEntered.get();
            gate.lockPackages();gate.unlockPackages();
            System.out.println("Shared runtime preparation once, failed preparation retriable, package wait cancellation isolated");
        }finally{pool.shutdownNow();}
    }
}
