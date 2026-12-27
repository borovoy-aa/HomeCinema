package dev.hck.homecinema;

import java.io.IOException;
import java.net.Socket;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * Rotates a single short-lived, source-bound child beneath a stable relay.
 * Factory must launch the exact selected implementation and its allowlist.
 * No fallback, retries, timers, or background startup. All acquisition is
 * demand-driven after relay authentication. A network change invalidates this
 * pool until its owner creates a new explicitly authorized session.
 */
final class ScopedChildPool implements ScopedRelay.Connector,AutoCloseable {
    interface Child {
        boolean alive();
        long deadline();
        Socket open(String host,int port)throws IOException;
        void stop()throws IOException;
    }
    interface Factory {Child start()throws IOException;}
    private final Factory factory;
    private final LongSupplier clock;
    private final BooleanSupplier sameNetwork;
    private final long minimum;
    private final Set<Socket> active=Collections.newSetFromMap(new IdentityHashMap<>());
    private Child child;
    private volatile boolean closed,invalidated;
    ScopedChildPool(Factory factory,LongSupplier clock,BooleanSupplier sameNetwork,long minimum){
        if(factory==null||clock==null||sameNetwork==null||minimum<=0)throw new IllegalArgumentException("Pool configuration");
        this.factory=factory;this.clock=clock;this.sameNetwork=sameNetwork;this.minimum=minimum;
    }
    private boolean network(){
        if(!invalidated&&!sameNetwork.getAsBoolean())invalidated=true;
        return !invalidated;
    }
    synchronized boolean available(){return !closed&&network();}
    boolean passiveAvailable(){return !closed&&!invalidated&&sameNetwork.getAsBoolean();}
    synchronized boolean idle(){return active.isEmpty();}
    private boolean usable(Child c){
        return c!=null&&c.alive()&&c.deadline()>=clock.getAsLong()+minimum;
    }
    private void retire()throws IOException{
        if(child==null)return;
        child.stop(); // must positively confirm shutdown, no overlapping child
        if(child.alive())throw new IOException("Old child still running");
        child=null;
    }
    @Override public synchronized Socket connect(String host,int port)throws IOException{
        if(closed||!network())throw new IOException("Session no longer valid");
        if(!usable(child)){
            // Let existing streams drain. Never kill a valid active socket to
            // renew for a second request; the hard deadline remains authoritative.
            if(!active.isEmpty())throw new IOException("Waiting for existing requests");
            retire();
            child=factory.start();
            if(!usable(child)){retire();throw new IOException("New child unavailable");}
        }
        if(!network())throw new IOException("Network changed during start");
        Socket result=child.open(host,port);
        if(result==null)throw new IOException("Child did not provide a socket");
        if(!network()||closed){try{result.close();}catch(IOException ignored){}throw new IOException("Network changed during connection");}
        active.add(result);return result;
    }
    @Override public synchronized void finished(Socket socket){
        active.remove(socket);
    }
    @Override public synchronized void close()throws IOException{
        closed=true;
        for(Socket socket:active)try{socket.close();}catch(IOException ignored){}
        active.clear();
        retire();
    }
}
