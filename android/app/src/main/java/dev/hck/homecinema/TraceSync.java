package dev.hck.homecinema;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** User-requested TV log collection, delivered on existing authenticated
 * profile requests only. No timers/networks of its own. */
final class TraceSync {
    private static final long TTL=TimeUnit.MINUTES.toNanos(3);
    private final LongSupplier clock;
    private final Set<String> pending=new HashSet<>();
    private long token,deadline,requestedAt,completedAt;private int total;
    TraceSync(){this(System::nanoTime);}
    TraceSync(LongSupplier clock){this.clock=clock;}
    synchronized void request(Collection<String> devices,long wall){
        pending.clear();for(String id:devices)if(id!=null&&id.matches("[0-9a-f]{32}")&&pending.size()<128)pending.add(id);
        total=pending.size();token=ThreadLocalRandom.current().nextLong(1,1L<<45);deadline=clock.getAsLong()+TTL;
        requestedAt=wall;completedAt=total==0?wall:0;
    }
    private boolean live(){return token!=0&&clock.getAsLong()-deadline<0;}
    synchronized long offer(String id){return live()&&pending.contains(id)?token:0;}
    synchronized boolean complete(String id,long supplied,long wall){
        if(!live()||token!=supplied||!pending.remove(id))return false;
        if(pending.isEmpty())completedAt=wall;return true;
    }
    synchronized Map<String,Object> status(){
        Map<String,Object> out=new HashMap<>();
        out.put("traceRequestedAt",requestedAt);out.put("traceCompletedAt",completedAt);
        out.put("traceExpected",total);out.put("traceReceived",total-pending.size());
        out.put("tracePending",live()&&!pending.isEmpty());return out;
    }
}
