package dev.hck.homecinema;

/** One module's bounded monotonic start/recovery policy, with no thread,
 * alarms or I/O. The initial explicit start is separate from three recovery
 * attempts. Loss of Wi-Fi never replenishes the budget. */
final class RetryBudget {
    private static final long[] DELAYS={5000,20000,60000};
    private static final long STABLE_MS=600000, WINDOW_MS=600000;
    private int attempts;
    private boolean started,expired;
    private long due=-1,failedSince=-1,healthySince=-1,last=-1;
    synchronized void reset(){attempts=0;started=false;expired=false;due=failedSince=healthySince=last=-1;}
    /** A separately confirmed manual start already dispatched by the caller. */
    synchronized void markStarted(){reset();started=true;}
    synchronized boolean take(long now){
        if(now<0||last>now){expired=true;return false;}last=now;
        healthySince=-1;
        if(!started){started=true;return true;}
        if(expired||attempts>=DELAYS.length)return false;
        if(failedSince<0)failedSince=now;
        if(now-failedSince>=WINDOW_MS){expired=true;return false;}
        if(due<0){due=now+DELAYS[attempts];return false;}
        if(now<due)return false;
        attempts++;due=-1;return true;
    }
    synchronized void healthy(long now){
        if(now<0||last>now){expired=true;healthySince=-1;return;}last=now;
        started=true;
        if(healthySince<0)healthySince=now;
        // Cancel a scheduled retry once the module responds again without
        // refilling the budget until ten continuous minutes of success.
        due=-1;
        if(now-healthySince>=STABLE_MS){attempts=0;failedSince=-1;expired=false;}
    }
    synchronized void unhealthy(){healthySince=-1;}
    synchronized int attempts(){return attempts;}
    synchronized boolean exhausted(){return expired||attempts>=DELAYS.length;}
    synchronized long waitMillis(long now){return exhausted()||due<0?0:Math.max(0,due-now);}
}
