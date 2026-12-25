package dev.hck.homecinema;

import java.util.concurrent.atomic.AtomicInteger;

/** One coalesced dirty bit, with a terminal closed state. No timers or I/O. */
final class NetworkChangeSignal {
    private static final int IDLE=0, PENDING=1, CLOSED=2;
    private final AtomicInteger state=new AtomicInteger(PENDING);
    void changed(){state.compareAndSet(IDLE,PENDING);}
    boolean consume(){return state.compareAndSet(PENDING,IDLE);}
    boolean close(){return state.getAndSet(CLOSED)!=CLOSED;}
}
