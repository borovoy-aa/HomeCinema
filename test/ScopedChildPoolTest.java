package dev.hck.homecinema;
import java.io.*;
import java.net.Socket;
import java.util.concurrent.atomic.*;

/** Tests only injected synthetic child handles; no third-party connections. */
final class ScopedChildPoolTest {
    static final class Fake implements ScopedChildPool.Child {
        final long until;boolean alive=true,stuck;int opens,stops;
        Fake(long expiry){until=expiry;}
        public boolean alive(){return alive;}
        public long deadline(){return until;}
        public Socket open(String host,int port)throws IOException{
            assert host.equals("authorized.example.org")&&port==443;
            opens++;return new Socket();
        }
        public void stop()throws IOException{stops++;if(stuck)throw new IOException("not yet stopped");alive=false;}
    }
    static void denied(ScopedChildPool pool)throws Exception{
        try(Socket unused=pool.connect("authorized.example.org",443)){throw new AssertionError("unexpected connection");}
        catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        AtomicLong now=new AtomicLong(0);AtomicBoolean same=new AtomicBoolean(true);
        AtomicInteger starts=new AtomicInteger();AtomicReference<Fake> latest=new AtomicReference<>();
        try(ScopedChildPool pool=new ScopedChildPool(()->{
            starts.incrementAndGet();Fake child=new Fake(now.get()+600);
            latest.set(child);return child;
        },now::get,same::get,30)){
            assert pool.available()&&starts.get()==0;
            Socket first=pool.connect("authorized.example.org",443);
            Fake original=latest.get();assert starts.get()==1&&original.opens==1;
            now.set(580); // too little lifetime for a second request
            denied(pool);assert starts.get()==1&&original.stops==0;
            first.close();pool.finished(first);original.stuck=true;
            denied(pool);assert starts.get()==1&&original.stops==1&&original.alive;
            original.stuck=false;
            Socket second=pool.connect("authorized.example.org",443);
            assert starts.get()==2&&!original.alive&&original.stops==2;
            assert !second.isClosed();second.close();pool.finished(second);
            same.set(false);denied(pool);same.set(true);denied(pool);assert starts.get()==2&&!pool.available();
        }
        assert !latest.get().alive;
        AtomicBoolean network=new AtomicBoolean(true);
        try(ScopedChildPool changed=new ScopedChildPool(()->{network.set(false);return new Fake(1000);},()->0,network::get,30)){
            denied(changed);assert !changed.available();
        }
        System.out.println("Child lifecycle: lazy start, no rotation while active, unconfirmed stop fails closed, renewal, network invalidation and close PASS");
    }
}
