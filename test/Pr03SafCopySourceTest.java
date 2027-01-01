package dev.hck.homecinema;

import dev.hck.diag.TvFileFormat;
import java.io.*;
import java.lang.reflect.Method;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

public final class Pr03SafCopySourceTest {
  static final String ID="1".repeat(32), KEY="a".repeat(64);
  static final byte[] BYTES=new byte[1048576];
  static {new java.util.Random(43).nextBytes(BYTES);BYTES[4]='f';BYTES[5]='t';BYTES[6]='y';BYTES[7]='p';}
  static void must(boolean v,String why){if(!v)throw new AssertionError(why);}
  static final class Content implements PlaybackContent {
    final AtomicBoolean permitted=new AtomicBoolean(true),badHeader=new AtomicBoolean(false);
    final AtomicInteger opened=new AtomicInteger(),closed=new AtomicInteger(),maxRead=new AtomicInteger(),checked=new AtomicInteger();
    long n=BYTES.length;
    public long size(){return n;}
    public String mime(){return "video/mp4";}
    public boolean permitted(){checked.incrementAndGet();return permitted.get();}
    public InputStream open(MediaRange range,BooleanSupplier alive)throws IOException{
      if(!permitted.get()||!alive.getAsBoolean())throw new IOException("revoked");
      opened.incrementAndGet();byte[] data=BYTES;
      if(badHeader.get()){data=BYTES.clone();data[4]=0;}
      InputStream track=new ByteArrayInputStream(data){
        boolean done;
        public synchronized int read(byte[] b,int off,int len){maxRead.accumulateAndGet(len,Math::max);return super.read(b,off,len);}
        public void close(){if(!done){done=true;closed.incrementAndGet();}}
      };
      return range.guard(track,()->alive.getAsBoolean()&&permitted.get());
    }
  }
  static boolean issue(TvFileShare share,Content content,BooleanSupplier current,BooleanSupplier route,String name)throws Exception{
    Method method;
    try{method=TvFileShare.class.getDeclaredMethod("issueCopy",String.class,String.class,String.class,PlaybackContent.class,BooleanSupplier.class,BooleanSupplier.class);}
    catch(NoSuchMethodException missing){throw new AssertionError("Missing scoped SAF copy source; TvFileShare only accepts File receipts",missing);}
    method.setAccessible(true);
    return (Boolean)method.invoke(share,ID,KEY,name,content,current,route);
  }
  static String ticket(TvFileShare share){return (String)share.offer(ID,KEY).get("ticket");}
  static void deniedRead(InputStream body)throws Exception{try{body.read(new byte[32768]);throw new AssertionError("revoked stream read");}catch(IOException expected){}}
  static String drain(TvFileShare.Open open)throws Exception{
    java.security.MessageDigest md=TvFileFormat.sha256();
    try(InputStream in=open.body){byte[] b=new byte[65536];long count=0;int n;while((n=in.read(b))!=-1){count+=n;md.update(b,0,n);}must(count==BYTES.length,"length");}
    return TvFileFormat.hex(md.digest());
  }
  public static void main(String[] args)throws Exception{
    AtomicLong now=new AtomicLong(1000);AtomicBoolean current=new AtomicBoolean(true),route=new AtomicBoolean(true),aborted=new AtomicBoolean();
    TvFileShare s=new TvFileShare(now::get);
    Content c=new Content();
    must(!issue(s,c,current::get,route::get,"../fixture.mp4"),"path rejected");
    c.n=TvFileFormat.MAX+1;must(!issue(s,c,current::get,route::get,"fixture.mp4"),"size cap");c.n=BYTES.length;
    c.permitted.set(false);must(!issue(s,c,current::get,route::get,"fixture.mp4"),"no grant");c.permitted.set(true);
    must(issue(s,c,current::get,route::get,"fixture.mp4"),"offer");
    must(!issue(s,c,current::get,route::get,"fixture2.mp4"),"single slot");
    String ticket=ticket(s);must(ticket!=null,"ticket");
    must(s.offer("2".repeat(32),KEY).isEmpty(),"other TV");
    must(s.open(ID,"b".repeat(64),ticket,()->{})==null,"wrong binding");
    TvFileShare.Open open=s.open(ID,KEY,ticket,()->aborted.set(true));
    must(open!=null,"open");must(s.open(ID,KEY,ticket,()->{})==null,"one use");
    String digest=drain(open);must(digest.equals(TvFileFormat.hex(TvFileFormat.sha256().digest(BYTES))),"exact bytes");
    must(s.verify(ID,KEY,ticket,digest),"hash verified");
    must(c.opened.get()==c.closed.get(),"descriptors closed");
    must(c.maxRead.get()<=TvFileFormat.BLOCK,"bounded read");
    must(c.checked.get()<20,"no binder-equivalent grant check per chunk");
    must(issue(s,c,current::get,route::get,"fixture.mp4"),"reoffer");
    ticket=ticket(s);current.set(false);must(s.open(ID,KEY,ticket,()->{})==null,"revoked before body");current.set(true);
    must(issue(s,c,current::get,route::get,"fixture.mp4"),"second reoffer");
    ticket=ticket(s);open=s.open(ID,KEY,ticket,()->{});must(open!=null,"open after grant restore");
    must(open.body.read(new byte[32768])>0,"initial bytes");current.set(false);deniedRead(open.body);open.body.close();current.set(true);
    must(issue(s,c,current::get,route::get,"fixture.mp4"),"route fixture");
    ticket=ticket(s);open=s.open(ID,KEY,ticket,()->{});must(open!=null,"open route");
    must(open.body.read(new byte[32768])>0,"initial route bytes");route.set(false);now.addAndGet(TimeUnit.MILLISECONDS.toNanos(251));deniedRead(open.body);open.body.close();route.set(true);
    must(issue(s,c,current::get,route::get,"fixture.mp4"),"late revoke offer");
    ticket=ticket(s);open=s.open(ID,KEY,ticket,()->{});digest=drain(open);c.permitted.set(false);
    must(!s.verify(ID,KEY,ticket,digest),"source revoked after byte stream before confirm");c.permitted.set(true);
    s.cancel();
    must(issue(s,c,current::get,route::get,"fixture.mp4"),"changed header offer");ticket=ticket(s);c.badHeader.set(true);
    try{must(s.open(ID,KEY,ticket,()->{})==null,"changed header must never publish body");}catch(IOException expected){}c.badHeader.set(false);
    s.cancel();
    must(issue(s,c,current::get,route::get,"fixture.mp4"),"cancel offer");ticket=ticket(s);open=s.open(ID,KEY,ticket,()->aborted.set(true));must(open!=null,"cancel open");
    s.cancel();must(aborted.get(),"close active socket");deniedRead(open.body);
    must(issue(s,c,current::get,route::get,"fixture.mp4"),"expiry offer");now.addAndGet(TimeUnit.MINUTES.toNanos(6));must(s.offer(ID,KEY).isEmpty(),"offer TTL");
    must(c.opened.get()==c.closed.get(),"all descriptors released");
    System.out.println("PR03_SAF_SOURCE_PASS valid transfer, exact SHA-256, scoped binding, cap, replay, pre/mid/post grant revocation, route change, changed header, cancellation, expiry, bounded read");
  }
}
