package dev.hck.homecinema;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** Uses the same activity executor constructor, without Android or service mutations. */
public final class IdleSerialExecutorTest {
    public static void main(String[] args)throws Exception{
        ThreadPoolExecutor worker=IdleSerialExecutor.create("fixture-ui-lane",100);
        try{
            List<Integer> done=Collections.synchronizedList(new ArrayList<>());
            AtomicReference<Thread> first=new AtomicReference<>();
            CountDownLatch release=new CountDownLatch(1);
            Future<?> one=worker.submit(()->{
                first.set(Thread.currentThread());try{release.await();}catch(InterruptedException e){throw new AssertionError(e);}
                done.add(1);
            });
            Future<?> two=worker.submit(()->{assert Thread.currentThread()==first.get();done.add(2);});
            release.countDown();one.get(3,TimeUnit.SECONDS);two.get(3,TimeUnit.SECONDS);
            assert done.equals(List.of(1,2));
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            while(worker.getPoolSize()!=0&&System.nanoTime()<deadline)Thread.sleep(20);
            assert worker.getPoolSize()==0 : "idle serial worker retained a thread";
            Thread restarted=worker.submit(Thread::currentThread).get(3,TimeUnit.SECONDS);
            assert restarted!=first.get();
        }finally{worker.shutdownNow();}
        ParserReturnGate external=new ParserReturnGate();
        for(int i=0;i<40;i++)assert !external.check(true);
        external.opening();assert external.check(true)&&!external.check(true);
        external.opening();external.failed();assert !external.check(true);
        external.opening();assert external.check(false)&&!external.check(true);
        assert external.check(false); // explicitly requested source refresh unaffected
        System.out.println("Activity serial lane: ordered tasks, zero live workers at idle, restart on demand; Prowlarr: 40 ordinary resumes yield zero checks, real open yields one, explicit refresh retained");
    }
}
