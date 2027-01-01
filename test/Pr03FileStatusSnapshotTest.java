package dev.hck.homecinema;

import java.io.*;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

/** Controlled provider latency, not actual Android Binder timing. Status
 * consumers must neither perform provider IO nor wait on active stream IO. */
public final class Pr03FileStatusSnapshotTest {
    static final String ID="1".repeat(32),KEY="a".repeat(64);
    static void must(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static final class Content implements PlaybackContent {
        final AtomicInteger probes=new AtomicInteger(),routeProbes=new AtomicInteger();
        final AtomicBoolean permitted=new AtomicBoolean(true),route=new AtomicBoolean(true);
        volatile CountDownLatch entered,release;
        public long size(){return Pr03SafCopySourceTest.BYTES.length;}
        public String mime(){return "video/mp4";}
        public boolean permitted(){
            probes.incrementAndGet();
            CountDownLatch e=entered,r=release;
            if(e!=null&&r!=null){
                e.countDown();
                try{if(!r.await(5,TimeUnit.SECONDS))throw new AssertionError("provider fixture failed to release");}
                catch(InterruptedException interrupted){Thread.currentThread().interrupt();return false;}
            }
            return permitted.get();
        }
        boolean route(){routeProbes.incrementAndGet();return route.get();}
        public InputStream open(MediaRange range,BooleanSupplier alive){
            return range.guard(new ByteArrayInputStream(Pr03SafCopySourceTest.BYTES),alive);
        }
    }
    static String state(TvFileShare s){return (String)s.info().get("tvFileState");}
    static String ticket(TvFileShare s){return (String)s.offer(ID,KEY).get("ticket");}
    public static void main(String[] args)throws Exception{
        AtomicLong mono=new AtomicLong(1000);AtomicBoolean current=new AtomicBoolean(true);
        TvFileShare s=new TvFileShare(mono::get);Content c=new Content();
        must("idle".equals(state(s)),"initial idle");
        must(s.issueCopy(ID,KEY,"fixture.mp4",c,current::get,c::route),"offer");
        int before=c.probes.get(),routeBefore=c.routeProbes.get();
        for(int i=0;i<20;i++){
            Map<String,Object> info=s.info();
            must("offered".equals(info.get("tvFileState"))&&ID.equals(info.get("tvFileTarget")),"pending offer snapshot");
        }
        int polls=c.probes.get()-before,routePolls=c.routeProbes.get()-routeBefore;
        System.out.println("PR03_STATUS idle_offer_polls=20 provider_callbacks="+polls+" route_callbacks="+routePolls);

        String token=ticket(s);must(token!=null,"offer check");
        TvFileShare.Open opened=s.open(ID,KEY,token,()->{});must(opened!=null,"body");
        must("sending".equals(state(s)),"sending snapshot");
        c.entered=new CountDownLatch(1);c.release=new CountDownLatch(1);
        mono.addAndGet(TimeUnit.MILLISECONDS.toNanos(251));
        ExecutorService pool=Executors.newFixedThreadPool(2);
        boolean blocked=false;String during=null;
        try{
            Future<Integer> read=pool.submit(()->opened.body.read(new byte[32768]));
            must(c.entered.await(2,TimeUnit.SECONDS),"active provider callback not reached");
            CountDownLatch statusEntered=new CountDownLatch(1);
            Future<String> status=pool.submit(()->{statusEntered.countDown();return state(s);});
            must(statusEntered.await(2,TimeUnit.SECONDS),"status thread start");
            long start=System.nanoTime();
            try{during=status.get(250,TimeUnit.MILLISECONDS);}catch(TimeoutException waiting){blocked=true;}
            long waitedMs=(System.nanoTime()-start)/1000000;
            System.out.println("PR03_STATUS active_provider_blocked_status="+blocked+" status_wait_ms="+waitedMs);
            c.release.countDown();
            must(read.get(2,TimeUnit.SECONDS)>0,"active body resumed");
            if(during==null)during=status.get(2,TimeUnit.SECONDS);
        }finally{c.release.countDown();pool.shutdownNow();}
        c.entered=null;c.release=null;
        must("sending".equals(during),"active status snapshot");
        opened.body.close();must("failed".equals(state(s)),"partial close snapshot");

        // Actual I/O remains the authorization boundary; offered is pending,
        // not proof of availability. OS/route grants are still revalidated.
        must(s.issueCopy(ID,KEY,"fixture.mp4",c,current::get,c::route),"expiry offer");
        mono.addAndGet(TimeUnit.MINUTES.toNanos(6));
        before=c.probes.get();String expired=state(s);int expiryPolls=c.probes.get()-before;
        System.out.println("PR03_STATUS expired_poll_provider_callbacks="+expiryPolls);
        must("expired".equals(expired)&&!s.info().containsKey("tvFileTarget"),"visible TTL expiry");
        must(s.offer(ID,KEY).isEmpty(),"expired ticket denied");

        must(s.issueCopy(ID,KEY,"fixture.mp4",c,current::get,c::route),"revocation offer");
        c.permitted.set(false);must(s.offer(ID,KEY).isEmpty()&&"expired".equals(state(s)),"real offer still checks revoked grant");
        c.permitted.set(true);
        must(s.issueCopy(ID,KEY,"fixture.mp4",c,current::get,c::route),"route change offer");
        c.route.set(false);must(s.offer(ID,KEY).isEmpty()&&"expired".equals(state(s)),"real offer still checks route");
        c.route.set(true);
        must(s.issueCopy(ID,KEY,"fixture.mp4",c,current::get,c::route),"explicit cancel offer");
        s.cancelPersonal();must("idle".equals(state(s))&&!s.info().containsKey("tvFileTarget"),"explicit cancel snapshot");

        must(s.issueCopy(ID,KEY,"fixture.mp4",c,current::get,c::route),"successful snapshot offer");
        token=ticket(s);TvFileShare.Open successful=s.open(ID,KEY,token,()->{});must(successful!=null,"successful snapshot open");
        String digest=Pr03SafCopySourceTest.drain(successful);
        must("verifying".equals(state(s)),"full body snapshot");
        must(s.verify(ID,KEY,token,digest),"hash authorization");
        must("verified".equals(state(s))&&!s.info().containsKey("tvFileTarget"),"verified status means confirmed bytes only");
        must(s.issueCopy(ID,KEY,"fixture.mp4",c,current::get,c::route),"confirm timeout offer");
        token=ticket(s);TvFileShare.Open timed=s.open(ID,KEY,token,()->{});must(timed!=null,"confirm timeout open");
        digest=Pr03SafCopySourceTest.drain(timed);
        mono.addAndGet(TimeUnit.MINUTES.toNanos(3));
        must("expired".equals(state(s))&&!s.verify(ID,KEY,token,digest),"verify deadline still enforced");
        must(polls==0&&routePolls==0&&expiryPolls==0&&!blocked,"dashboard status performed provider IO or waited on stream monitor");
        System.out.println("PR03_FILE_STATUS_PASS");
    }
}
