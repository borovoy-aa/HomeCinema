package dev.hck.homecinema;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public class TraceSyncTest {
    public static void main(String[] args){
        AtomicLong clock=new AtomicLong(1);TraceSync sync=new TraceSync(clock::get);
        String first="0123456789abcdef0123456789abcdef",second="fedcba9876543210fedcba9876543210";
        assert sync.offer(first)==0&&!Boolean.TRUE.equals(sync.status().get("tracePending"));
        sync.request(Arrays.asList(first,second,"untrusted","my-file.mp4"),100);
        long token=sync.offer(first);assert token>0&&sync.offer(second)==token&&sync.offer("untrusted")==0;
        assert !sync.complete(first,token+1,101)&&!sync.complete("untrusted",token,101);
        assert sync.complete(first,token,102);assert sync.offer(first)==0&&sync.offer(second)==token;
        assert (int)sync.status().get("traceReceived")==1&&Boolean.TRUE.equals(sync.status().get("tracePending"));
        clock.addAndGet(TimeUnit.MINUTES.toNanos(3));
        assert sync.offer(second)==0&&!sync.complete(second,token,103)&&!Boolean.TRUE.equals(sync.status().get("tracePending"));
        assert (int)sync.status().get("traceExpected")==2&&(long)sync.status().get("traceCompletedAt")==0;
        sync.request(Arrays.asList(first,second),200);token=sync.offer(first);
        assert sync.complete(first,token,201)&&sync.complete(second,token,202);
        assert (long)sync.status().get("traceCompletedAt")==202;
        assert !sync.status().toString().contains(first)&&!sync.status().toString().contains(second);
        System.out.println("TV trace sync: explicit request, authenticated identity/token, partial/offline expiry, completed snapshot status without device IDs");
    }
}