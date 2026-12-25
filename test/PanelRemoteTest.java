package dev.hck.homecinema;

import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class PanelRemoteTest {
    static final class Fixture implements PanelRemote.Provider{
        final AtomicInteger connections=new AtomicInteger(),keys=new AtomicInteger(),closes=new AtomicInteger();
        final AtomicLong now=new AtomicLong();
        final AtomicBoolean permitted=new AtomicBoolean(true);
        final AtomicReference<PanelRemote.Target> target=new AtomicReference<>(new PanelRemote.Target("fixture-one","192.168.1.88",5555,"never-expose-tv-key","Гостиная"));
        final AtomicBoolean ambiguous=new AtomicBoolean();
        volatile CountDownLatch entered,leave;
        final PanelRemote remote=new PanelRemote(this,now::get);
        public PanelRemote.Target current(){return target.get();}
        public TvRemoteSession.Link<TvToolbox.Key> link(PanelRemote.Target t){
            return new TvRemoteSession.Link<TvToolbox.Key>(){
                volatile boolean open;
                public void connect(){connections.incrementAndGet();open=true;}
                public boolean ready(){return open;}
                public void press(TvToolbox.Key key)throws Exception{
                    keys.incrementAndGet();
                    if(entered!=null){entered.countDown();if(!leave.await(2,TimeUnit.SECONDS))throw new IllegalStateException();}
                    if(ambiguous.get())throw new java.io.IOException("lost reply");
                }
                public void close(){open=false;closes.incrementAndGet();}
            };
        }
        String revision()throws Exception{return remote.snapshot().getString("revision");}
        String open(Object owner)throws Exception{
            PanelRemote.Reply response=remote.open(owner,revision(),permitted::get);
            assert response.status==200;
            return response.data.getString("session");
        }
    }
    public static void main(String[] args)throws Exception{
        assert PanelStatus.selectedId(java.util.List.of("one","two"),"two").equals("two");
        assert PanelStatus.selectedId(java.util.List.of("one","two"),"old").isEmpty();
        assert PanelStatus.selectedId(java.util.List.of("one","two"),null).isEmpty();
        assert PanelStatus.selectedId(java.util.List.of("one"),null).equals("one");
        assert PanelStatus.selectedId(java.util.List.of("one"),"old").equals("one");
        assert PanelStatus.selectedId(java.util.List.of(),null).isEmpty();
        Fixture f=new Fixture();Object owner=new Object(),second=new Object();
        String rev=f.revision();
        assert !f.remote.snapshot().toString().contains("never-expose-tv-key");
        assert !f.remote.snapshot().toString().contains("192.168.");
        assert f.remote.open(owner,"stale",f.permitted::get).status==409;
        String token=f.open(owner);
        assert f.remote.open(second,rev,f.permitted::get).status==503;
        assert f.remote.press(second,token,1,TvToolbox.Key.OK).status==409;
        assert f.remote.press(owner,token,2,TvToolbox.Key.OK).status==409;
        assert f.keys.get()==0&&f.connections.get()==0;
        PanelRemote.Reply first=f.remote.press(owner,token,1,TvToolbox.Key.OK);
        assert first.status==200&&!first.data.getBoolean("warm");
        assert f.remote.press(owner,token,1,TvToolbox.Key.OK).status==409;
        PanelRemote.Reply warm=f.remote.press(owner,token,2,TvToolbox.Key.LEFT);
        assert warm.status==200&&warm.data.getBoolean("warm")&&f.connections.get()==1&&f.keys.get()==2;
        f.remote.close(second,token);
        assert f.remote.press(owner,token,3,TvToolbox.Key.UP).status==200;
        f.now.addAndGet(TvRemoteSession.IDLE_MS+1);f.remote.expire();
        assert f.remote.press(owner,token,4,TvToolbox.Key.DOWN).status==200&&f.connections.get()==2;
        f.target.set(new PanelRemote.Target("fixture-two","192.168.1.89",5555,"other","Кухня"));
        assert f.remote.press(owner,token,5,TvToolbox.Key.HOME).status==409&&f.keys.get()==4;
        assert f.remote.open(owner,rev,f.permitted::get).status==409;
        String networkLease=f.open(owner);
        f.target.set(new PanelRemote.Target("fixture-two","192.168.1.89",5555,"other","Кухня",1));
        assert f.remote.press(owner,networkLease,1,TvToolbox.Key.OK).status==409;
        String next=f.open(owner);f.permitted.set(false);
        assert f.remote.press(owner,next,1,TvToolbox.Key.OK).status==409&&f.keys.get()==4;
        f.permitted.set(true);String competing=f.open(owner);
        try(AdbOperationGate.Lease other=AdbOperationGate.enter()){
            assert f.remote.press(owner,competing,1,TvToolbox.Key.OK).status==503&&f.keys.get()==4;
        }
        String busy=f.open(owner);f.entered=new CountDownLatch(1);f.leave=new CountDownLatch(1);
        ExecutorService work=Executors.newSingleThreadExecutor();
        try{
            Future<PanelRemote.Reply> pending=work.submit(()->f.remote.press(owner,busy,1,TvToolbox.Key.OK));
            assert f.entered.await(1,TimeUnit.SECONDS);
            assert f.remote.press(owner,busy,2,TvToolbox.Key.OK).status==503;
            f.leave.countDown();assert pending.get(3,TimeUnit.SECONDS).status==200;
            assert f.keys.get()==5;
        }finally{work.shutdownNow();}
        f.entered=null;f.leave=null;
        f.ambiguous.set(true);
        assert f.remote.press(owner,busy,2,TvToolbox.Key.OK).status==503;
        assert f.remote.press(owner,busy,2,TvToolbox.Key.OK).status==409&&f.keys.get()==6;
        f.ambiguous.set(false);String old=f.open(owner);f.now.addAndGet(PanelRemote.LEASE_MS+1);
        f.remote.expire();assert f.remote.press(owner,old,1,TvToolbox.Key.OK).status==409;
        String finalLease=f.open(owner);f.remote.cancelAll();
        assert f.remote.press(owner,finalLease,1,TvToolbox.Key.OK).status==409;
        System.out.println("Panel remote policy: selected revision, roles, fresh route, exclusive ordered keys, warm reuse, lease timeout, ambiguous failure no replay, ADB mutual exclusion");
    }
}
