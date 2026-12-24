package dev.hck.homecinema;
import java.util.concurrent.locks.ReentrantLock;

// One shared guest and serialized package mutations, independent service workers.
// Interrupting a waiting worker never cancels the worker already holding a gate.
final class RuntimeGate {
    interface Work { void run() throws Exception; }
    // The on-disk Alpine and package database outlive Service instances.
    // A stop/start while an old worker unwinds must not create a second lock.
    private static final ReentrantLock guest=new ReentrantLock(),packages=new ReentrantLock();
    private boolean prepared;
    void prepare(Work work)throws Exception{
        guest.lockInterruptibly();
        try{
            if(!prepared){work.run();prepared=true;}
        }finally{guest.unlock();}
    }
    void lockPackages()throws InterruptedException{packages.lockInterruptibly();}
    void unlockPackages(){packages.unlock();}
}
