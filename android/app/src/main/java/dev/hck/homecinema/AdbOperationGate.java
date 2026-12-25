package dev.hck.homecinema;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Phone and browser cannot inject keys during another ADB operation. */
final class AdbOperationGate {
    private static final AtomicBoolean BUSY=new AtomicBoolean();
    static Lease enter()throws IOException{
        if(!BUSY.compareAndSet(false,true))throw new IOException("Другая операция с телевизором выполняется");
        return new Lease();
    }
    static final class Lease implements AutoCloseable{
        private final AtomicBoolean released=new AtomicBoolean();
        private Lease(){}
        @Override public void close(){if(released.compareAndSet(false,true))BUSY.set(false);}
    }
}
