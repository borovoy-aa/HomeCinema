package dev.hck.tv;
import dev.hck.diag.TvFileFormat;
import java.io.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.atomic.*;
public final class TvFileInboxBoundariesTest {
  interface Op {void run() throws Exception;}
  static void must(boolean v,String m){if(!v)throw new AssertionError(m);}
  static void fails(Op op)throws Exception{try{op.run();throw new AssertionError("unexpected commit");}catch(IOException expected){}}
  static void empty(TvFileInbox inbox,File dir){must(inbox.receipt()==null,"unexpected visible receipt");must(dir.list()!=null&&dir.list().length==0,"part survived cancellation");}
  static final long FREE=10L*1024*1024*1024;
  public static void main(String[] args)throws Exception{
    byte[] data=new byte[4*1024*1024];new java.util.Random(812).nextBytes(data);data[4]='f';data[5]='t';data[6]='y';data[7]='p';
    String hash=TvFileFormat.hex(TvFileFormat.sha256().digest(data));
    File dir=Files.createTempDirectory("tv-inbox-boundary").toFile();AtomicLong free=new AtomicLong(FREE);
    try{
      TvFileInbox inbox=new TvFileInbox(dir,free::get);
      fails(()->inbox.receive("fixture.mp4",data.length,new ByteArrayInputStream(data),hash::equals,()->false,n->{}));empty(inbox,dir);
      // Cut at EXACT 50%, independent of progress paint throttling.
      AtomicInteger read=new AtomicInteger();InputStream half=new ByteArrayInputStream(data){@Override public synchronized int read(byte[] b,int o,int l){if(read.get()==data.length/2)return -1;int n=super.read(b,o,Math.min(l,data.length/2-read.get()));if(n>0)read.addAndGet(n);return n;}};
      fails(()->inbox.receive("fixture.mp4",data.length,half,hash::equals,()->true,n->{}));must(read.get()==data.length/2,"not exact half");empty(inbox,dir);
      AtomicBoolean allowed=new AtomicBoolean(true);fails(()->inbox.receive("fixture.mp4",data.length,new ByteArrayInputStream(data),sha->{must(hash.equals(sha),"digest at barrier");allowed.set(false);return true;},allowed::get,n->{}));empty(inbox,dir);
      free.set(TvFileFormat.RESERVE+data.length-1);fails(()->inbox.receive("fixture.mp4",data.length,new ByteArrayInputStream(data),hash::equals,()->true,n->{}));empty(inbox,dir);
      free.set(FREE);fails(()->inbox.receive("fixture.mp4",data.length,new ByteArrayInputStream(data),sha->{free.set(TvFileFormat.RESERVE-1);return hash.equals(sha);},()->true,n->{}));empty(inbox,dir);
      free.set(FREE);fails(()->inbox.receive("fixture.mp4",data.length,new ByteArrayInputStream(data),sha->false,()->true,n->{}));empty(inbox,dir);
      File committed=inbox.receive("fixture.mp4",data.length,new ByteArrayInputStream(data),hash::equals,()->true,n->{});must(Arrays.equals(data,Files.readAllBytes(committed.toPath())),"payload mismatch");
      for(String name:new String[]{"fixture.mp4","other.mp4"})fails(()->inbox.receive(name,data.length,new ByteArrayInputStream(data),hash::equals,()->true,n->{}));
      TvFileInbox restarted=new TvFileInbox(dir,free::get);must(restarted.receipt()!=null&&Arrays.equals(data,Files.readAllBytes(restarted.receipt().toPath())),"restart/overwrite");
      must(restarted.delete(),"delete");Files.write(dir.toPath().resolve(".receiving"),Arrays.copyOf(data,100));empty(new TvFileInbox(dir,free::get),dir);
      System.out.println("TV_INBOX_BOUNDARIES_PASS abort=0/50/precommit reserve=initial/final duplicate=same/other recovery=verified");
    }finally{try(java.util.stream.Stream<Path> paths=Files.walk(dir.toPath())){for(Path p:paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);}}
  }
}
