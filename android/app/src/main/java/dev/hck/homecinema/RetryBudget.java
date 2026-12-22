package dev.hck.homecinema;

/** Monotonic, bounded restart policy. No timers or device APIs, so it can be tested on JVM. */
final class RetryBudget {
    private int attempts;
    private long next, healthySince=-1;
    void reset(){attempts=0;next=0;healthySince=-1;}
    boolean take(long now){
        if(attempts>=4||now<next)return false;
        next=now+30000L*(1L<<attempts);
        attempts++;
        healthySince=-1;
        return true;
    }
    void healthy(long now){
        if(healthySince<0)healthySince=now;
        if(now-healthySince>=600000){attempts=0;next=0;}
    }
    void unhealthy(){healthySince=-1;}
    int attempts(){return attempts;}
    boolean exhausted(){return attempts>=4;}
}
