package dev.hck.homecinema;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONObject;

public final class PanelCastTest {
  public static void main(String[] args)throws Exception{
    AtomicLong mono=new AtomicLong(1);
    PanelSessions sessions=new PanelSessions(new PanelSessions.Store(){String s="";public String load(){return s;}public boolean save(String v){s=v;return true;}});
    PanelSessions.Session pc=sessions.redeem(sessions.issue(true).code).session;
    PanelSessions.Session phone=sessions.redeem(sessions.issue(true).code).session;
    PanelSessions.Session reader=sessions.redeem(sessions.issue(false).code).session;
    PanelSessions.Session outsider=sessions.redeem(sessions.issue(true).code).session;
    PanelCast cast=new PanelCast(sessions,mono::get);
    assert cast.create(reader)==null;
    String code=cast.create(pc).getString("code");
    assert cast.create(outsider)==null;
    assert cast.join(pc,code,100,"video/mp4")==null;
    assert cast.join(reader,code,100,"video/mp4")==null;
    assert cast.join(phone,code,PanelCast.MAX_FILE+1,"video/mp4")==null;
    assert cast.join(phone,code,2L*PanelCast.CHUNK,"video/mp4")!=null;
    assert cast.join(outsider,code,100,"video/mp4")==null;
    assert cast.open(outsider,"bytes=2-5")==null;
    assert cast.open(pc,"bytes=0-1,3-4")==null;
    PanelCast.Open o=cast.open(pc,"bytes=9-700000");assert o.partial&&o.start==9&&o.end==700000&&o.total==2L*PanelCast.CHUNK;
    ExecutorService worker=Executors.newSingleThreadExecutor();
    try{
      Future<byte[]> result=worker.submit(()->{try(InputStream stream=o.stream){return stream.readAllBytes();}});
      int chunks=0;
      for(long offset=9;offset<=700000;){
        JSONObject req=null;
        for(int retry=0;retry<200;retry++){req=cast.status(phone);if(req.has("id"))break;Thread.sleep(5);}
        assert req!=null&&req.has("id");
        long id=req.getLong("id");int len=req.getInt("length");
        assert req.getLong("offset")==offset&&len<=PanelCast.CHUNK;
        assert cast.expected(outsider,id)==-1;
        assert cast.expected(phone,id+1)==-1;
        assert !cast.accept(outsider,id,new byte[len]);
        assert !cast.accept(phone,id+1,new byte[len]);
        assert !cast.accept(phone,id,new byte[1]);
        byte[] data=new byte[len];for(int i=0;i<len;i++)data[i]=(byte)((offset+i)%251);
        assert cast.accept(phone,id,data);
        assert cast.expected(phone,id)==-1;
        offset+=len;chunks++;
      }
      byte[] received=result.get(3,TimeUnit.SECONDS);
      assert chunks==2&&received.length==700000-9+1;
      for(int i=0;i<received.length;i++)assert received[i]==(byte)((i+9)%251);
      PanelCast.Open next=cast.open(pc,"bytes=0-");assert next!=null;
      Future<Integer> waiting=worker.submit(()->next.stream.read());
      Thread.sleep(50);cast.cancelFor(outsider);
      assert !waiting.isDone();cast.cancelFor(phone);
      try{waiting.get(1,TimeUnit.SECONDS);throw new AssertionError("not stopped");}catch(ExecutionException expected){assert expected.getCause() instanceof IOException;}
      assert cast.status(pc).getString("state").equals("idle");
      code=cast.create(pc).getString("code");
      assert cast.join(phone,code,100,"video/webm")!=null;
      mono.set(TimeUnit.SECONDS.toNanos(21));
      assert cast.status(pc).getString("state").equals("idle");
      code=cast.create(pc).getString("code");assert cast.join(phone,code,100,"video/mp4")!=null;
      long start=mono.get();
      for(int seconds=15;seconds<3*60*60;seconds+=15){
        mono.set(start+TimeUnit.SECONDS.toNanos(seconds));
        assert cast.status(pc).getString("state").equals("ready");
        assert cast.status(phone).getString("state").equals("ready");
      }
      mono.set(start+TimeUnit.HOURS.toNanos(3));
      assert cast.status(pc).getString("state").equals("idle");
      code=cast.create(pc).getString("code");assert cast.join(phone,code,100,"video/mp4")!=null;
      sessions.revokeAll();assert cast.status(pc).getString("state").equals("idle");
      System.out.println("Panel Cast: two admin roles, exact range/chunk, no third browser, cancellation, inactivity and revocation");
    }finally{cast.cancel();worker.shutdownNow();}
  }
}