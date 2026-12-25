package dev.hck.homecinema;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Existing Activity command lanes kept serial; release their threads when idle.
 * No task migration, shutdown on pause, extra periodic timer, or service coupling. */
final class IdleSerialExecutor {
    private IdleSerialExecutor(){}
    static ThreadPoolExecutor create(String name){return create(name,20000);}
    static ThreadPoolExecutor create(String name,long idleMs){
        ThreadPoolExecutor executor=new ThreadPoolExecutor(1,1,idleMs,TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(),task->new Thread(task,name));
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }
}
