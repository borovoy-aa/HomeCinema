package dev.hck.homecinema;
import java.io.*;
import java.nio.file.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import javax.net.ssl.*;
import org.json.*;
import dev.hck.diag.TvFileFormat;

/** Actual Hub.API pinned TLS (no mock endpoint). Receiver's 50% cancellation
 * threshold is sampled by its production progress counter; the precise 50%
 * byte barrier is tested independently by TvFileInboxBoundariesTest. */
public final class TvFileWireBoundariesTest {
  static void must(boolean v,String m){if(!v)throw new AssertionError(m);}
  static void empty(File dir){must(dir.list()!=null&&dir.list().length==0,"part survived cancellation");}
  public static void main(String[] args)throws Exception{
    File root=Files.createTempDirectory("tv-file-wire-boundary").toFile();File source=new File(root,"fixture.mp4");
    byte[] block=new byte[TvFileFormat.BLOCK];new Random(82).nextBytes(block);block[4]='f';block[5]='t';block[6]='y';block[7]='p';
    try(OutputStream out=new FileOutputStream(source)){for(int i=0;i<256;i++)out.write(block);} // exact 8 MiB synthetic wire bytes, not a decodable film
    Identity identity=(Identity)TvFileProtocolTest.make(Identity.class,new Class<?>[]{File.class},new File(root,"cert.p12"));
    KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(identity.store,identity.password);SSLContext tls=SSLContext.getInstance("TLS");tls.init(km.getKeyManagers(),null,null);
    Hub.API api=new Hub.API("127.0.0.1",Protocol.memory(),"http://127.0.0.1:9",()->false,()->false);
    String id=Identity.token().substring(0,32),key=Identity.token();Protocol.values.put("key."+id,key);
    JSONObject cfg=new JSONObject().put("host","127.0.0.1").put("id",id).put("key",key).put("pin",identity.pin());
    Class<?> link=Class.forName("dev.hck.tv.Link"),transfer=Class.forName("dev.hck.tv.Link$TvFileTransfer"),offer=Class.forName("dev.hck.tv.Link$TvFileOffer"),inbox=Class.forName("dev.hck.tv.TvFileInbox");
    Method fetch=link.getDeclaredMethod("fileOffer",JSONObject.class,transfer),receive=link.getDeclaredMethod("receiveFile",JSONObject.class,offer,inbox,transfer,LongConsumer.class,BooleanSupplier.class),cancel=transfer.getDeclaredMethod("cancel");cancel.setAccessible(true);
    AtomicBoolean permitted=new AtomicBoolean(true);api.makeSecure(tls.getServerSocketFactory(),new String[]{"TLSv1.2"});api.start(3000,true);
    try{
      for(String mode:new String[]{"before_body","half","post_verified"}){
        api.tvFiles.cancel();must(api.tvFiles.issue(id,key,source,permitted::get),"offer");Object ticket=TvFileProtocolTest.call(fetch,cfg,TvFileProtocolTest.make(transfer,new Class<?>[0]));must(ticket!=null,"offer ticket");
        Object token=TvFileProtocolTest.make(transfer,new Class<?>[0]);File dir=new File(root,mode);Object dest=TvFileProtocolTest.make(inbox,new Class<?>[]{File.class},dir);
        long length=source.length();AtomicLong barrier=new AtomicLong();AtomicBoolean triggered=new AtomicBoolean(false);
        if(mode.equals("before_body")){cancel.invoke(token);triggered.set(true);}
        LongConsumer progress=n->{if(mode.equals("half")&&n>=length/2&&triggered.compareAndSet(false,true)){barrier.set(n);api.tvFiles.cancel();}};
        BooleanSupplier authorized=()->{if(mode.equals("post_verified")&&"verified".equals(api.tvFiles.info().get("tvFileState"))){triggered.set(true);return false;}return true;};
        try{TvFileProtocolTest.call(receive,cfg,ticket,dest,token,progress,authorized);throw new AssertionError("unexpected commit "+mode);}catch(IOException expected){}
        must(triggered.get(),"did not reach requested barrier "+mode);empty(dir);
        if(mode.equals("half"))must(barrier.get()>=length/2&&barrier.get()<length/2+1048576+TvFileFormat.BLOCK,"half barrier out of tolerance");
        if(mode.equals("post_verified"))must("verified".equals(api.tvFiles.info().get("tvFileState")),"did not confirm sender bytes first");
        System.out.println("TV_WIRE_BOUNDARY_PASS "+mode+" bytes="+barrier.get());
      }
      api.tvFiles.cancel();must(api.tvFiles.issue(id,key,source,permitted::get),"recovery offer");Object token=TvFileProtocolTest.make(transfer,new Class<?>[0]);Object ticket=TvFileProtocolTest.call(fetch,cfg,token);File dir=new File(root,"saved");Object dest=TvFileProtocolTest.make(inbox,new Class<?>[]{File.class},dir);
      File committed=(File)TvFileProtocolTest.call(receive,cfg,ticket,dest,token,(LongConsumer)n->{},(BooleanSupplier)()->true);String original=TvFileProtocolTest.hash(source);must(original.equals(TvFileProtocolTest.hash(committed)),"recovery exact digest");
      permitted.set(false);api.tvFiles.cancel();api.stop();Files.delete(source.toPath());Object restarted=TvFileProtocolTest.make(inbox,new Class<?>[]{File.class},dir);Method receipt=inbox.getDeclaredMethod("receipt");receipt.setAccessible(true);File restored=(File)receipt.invoke(restarted);must(restored!=null&&original.equals(TvFileProtocolTest.hash(restored)),"local bytes independent of source/gateway");
      System.out.println("TV_WIRE_BOUNDARIES_PASS verified_local_bytes_after_server_stop_source_delete; no decode claim");
    }finally{api.tvFiles.cancel();api.stop();try(java.util.stream.Stream<Path> paths=Files.walk(root.toPath())){for(Path p:paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);}}
  }
}
