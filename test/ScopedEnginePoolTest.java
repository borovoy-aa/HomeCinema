package dev.hck.homecinema;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

final class ScopedEnginePoolTest {
    static String marker(int id){return "node01-socks5-"+String.format("%032x",id);}
    static String user(int id){return "node01-"+String.format("%032x",id);}
    static String secret(int id){return String.format("%064x",id);}
    static String host(int id){return "approved"+id+".example.org";}
    static final class FakeSession implements ScopedEnginePool.Session{
        boolean alive=true,fail;int stops;
        public boolean live(){return alive;}
        public void stop()throws IOException{stops++;if(fail)throw new IOException("Fixture stop");alive=false;}
    }
    static final class RelaySession implements ScopedEnginePool.Session{
        final ScopedRelay relay;
        RelaySession(int id,Semaphore budget,AtomicInteger calls)throws IOException{
            relay=new ScopedRelay(host(id),user(id),secret(id),(h,p)->{
                assert h.equals(host(id))&&p==443;calls.incrementAndGet();
                throw new IOException("Synthetic denied; no network");
            },budget);
        }
        public boolean live(){return relay.running();}
        public void stop(){relay.close();}
    }
    static void reject(Action action)throws Exception{
        try{action.run();throw new AssertionError("Accepted");}catch(IOException expected){}
    }
    interface Action{void run()throws Exception;}
    static void slots()throws Exception{
        ScopedEnginePool<FakeSession> pool=new ScopedEnginePool<>();
        AtomicInteger epoch=new AtomicInteger(4),created=new AtomicInteger();
        ScopedEnginePool.Factory<FakeSession> factory=b->{created.incrementAndGet();return new FakeSession();};
        reject(()->pool.start(marker(1),5,epoch::get,factory));assert created.get()==0;
        FakeSession a=pool.start(marker(1),4,epoch::get,factory);
        FakeSession b=pool.start(marker(2),4,epoch::get,factory);
        FakeSession c=pool.start(marker(3),4,epoch::get,factory);
        assert a!=b&&b!=c&&pool.snapshot().size()==3;
        reject(()->pool.start(marker(1),4,epoch::get,factory));
        reject(()->pool.start(marker(4),4,epoch::get,factory));
        assert created.get()==3;
        a.fail=true;reject(()->pool.stop(marker(1)));assert pool.snapshot().size()==3&&pool.snapshot().get(0).stopping;
        assert pool.peek(marker(1))==null&&a.stops==1&&pool.peek(marker(2))==b;
        reject(()->pool.current(marker(1)));assert pool.current(marker(2))==b&&pool.current(marker(3))==c;
        reject(()->pool.stopAll());assert pool.snapshot().size()==1&&b.stops==1&&c.stops==1;
        a.fail=false;pool.stop(marker(1));assert pool.snapshot().isEmpty();
        reject(()->pool.start(marker(5),4,epoch::get,budget->{epoch.incrementAndGet();return new FakeSession();}));
        assert pool.snapshot().isEmpty();
        FakeSession previous=pool.start(marker(6),5,epoch::get,factory);
        epoch.incrementAndGet();
        reject(()->pool.start(marker(7),6,epoch::get,factory));
        assert pool.peek(marker(6))==null&&previous.stops==0&&pool.snapshot().size()==1;
        assert pool.current(marker(6))==null&&previous.stops==1;
        assert pool.snapshot().isEmpty();
    }
    static Socket client(int port)throws IOException{
        Socket s=new Socket("127.0.0.1",port);s.setSoTimeout(1500);return s;
    }
    static void exact(InputStream in,byte[] bytes)throws Exception{assert Arrays.equals(in.readNBytes(bytes.length),bytes);}
    static byte[] bytes(String text){return text.getBytes(StandardCharsets.US_ASCII);}
    static void auth(Socket s,int id,boolean pass)throws Exception{
        OutputStream out=s.getOutputStream();InputStream in=s.getInputStream();
        out.write(new byte[]{5,1,2});out.flush();exact(in,new byte[]{5,2});
        byte[] u=bytes(user(id)),p=bytes(secret(id));
        out.write(1);out.write(u.length);out.write(u);out.write(p.length);out.write(p);out.flush();
        exact(in,new byte[]{1,(byte)(pass?0:1)});
    }
    static int request(Socket s,String target)throws Exception{
        OutputStream out=s.getOutputStream();InputStream in=s.getInputStream();
        byte[] name=bytes(target);out.write(new byte[]{5,1,0,3,(byte)name.length});out.write(name);out.write(new byte[]{1,(byte)187});out.flush();
        byte[] reply=in.readNBytes(10);assert reply.length==10;return reply[1]&255;
    }
    static void awaitBudget(ScopedEnginePool<?> pool,int expected)throws Exception{
        for(int n=0;n<200&&pool.connectionBudget().availablePermits()!=expected;n++)Thread.sleep(10);
        assert pool.connectionBudget().availablePermits()==expected:"Shared permit leak";
    }
    static void relayIsolation()throws Exception{
        ScopedEnginePool<RelaySession> pool=new ScopedEnginePool<>();
        AtomicInteger epoch=new AtomicInteger(1),aCalls=new AtomicInteger(),bCalls=new AtomicInteger();
        RelaySession a=pool.start(marker(1),1,epoch::get,budget->new RelaySession(1,budget,aCalls));
        RelaySession b=pool.start(marker(2),1,epoch::get,budget->new RelaySession(2,budget,bCalls));
        assert a.relay.port()!=b.relay.port();
        try{
            try(Socket c=client(b.relay.port())){auth(c,1,false);}
            try(Socket c=client(a.relay.port())){auth(c,1,true);assert request(c,host(2))==2;}
            assert aCalls.get()==0&&bCalls.get()==0;
            awaitBudget(pool,ScopedEnginePool.MAX_CONNECTIONS);
            List<Socket> hold=new ArrayList<>();
            try{
                for(int n=0;n<4;n++){
                    int id=n%2+1;Socket c=client(id==1?a.relay.port():b.relay.port());
                    hold.add(c);auth(c,id,true);
                }
                awaitBudget(pool,0);
                try(Socket extra=client(b.relay.port())){
                    extra.getOutputStream().write(new byte[]{5,1,2});extra.getOutputStream().flush();
                    try{assert extra.getInputStream().read()==-1;}catch(SocketException closed){}
                }
                // Stop only marker A, B's authenticated clients and listener remain.
                pool.stop(marker(1));awaitBudget(pool,2);
                assert pool.current(marker(1))==null&&pool.current(marker(2))==b;
                Socket bClient=hold.get(1);assert request(bClient,host(2))==5;
                assert aCalls.get()==0&&bCalls.get()==1;
            }finally{for(Socket c:hold)c.close();}
            awaitBudget(pool,4);
            try(Socket c=client(b.relay.port())){auth(c,2,true);assert request(c,host(2))==5;}
            assert bCalls.get()==2&&aCalls.get()==0;
        }finally{pool.stopAll();}
        awaitBudget(pool,4);assert pool.snapshot().isEmpty();
    }
    public static void main(String[] args)throws Exception{
        slots();relayIsolation();
        System.out.println("ScopedEnginePool: per-marker lease, failed cleanup ownership, independent relay credentials and bounded aggregate sockets PASS");
    }
}
