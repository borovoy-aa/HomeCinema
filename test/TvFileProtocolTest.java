package dev.hck.homecinema;

import dev.hck.diag.TvFileFormat;
import java.io.*;
import java.nio.file.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import javax.net.ssl.*;
import org.json.*;

public final class TvFileProtocolTest {
    static Object call(Method method,Object... args)throws Exception{
        method.setAccessible(true);try{return method.invoke(null,args);}catch(InvocationTargetException e){throw (Exception)e.getCause();}
    }
    static Object make(Class<?> cls,Class<?>[] types,Object... args)throws Exception{
        Constructor<?> c=cls.getDeclaredConstructor(types);c.setAccessible(true);return c.newInstance(args);
    }
    static String hash(File f)throws Exception{
        java.security.MessageDigest d=TvFileFormat.sha256();byte[] block=new byte[32768];
        try(InputStream input=new FileInputStream(f)){int n;while((n=input.read(block))!=-1)d.update(block,0,n);}
        return TvFileFormat.hex(d.digest());
    }
    public static void main(String[] args)throws Exception{
        File root=Files.createTempDirectory("node-tv-file-wire").toFile();
        File source=new File(root,"fixture.mp4");
        byte[] block=new byte[TvFileFormat.BLOCK];new Random(82).nextBytes(block);
        block[4]='f';block[5]='t';block[6]='y';block[7]='p';
        try(OutputStream out=new FileOutputStream(source)){for(int i=0;i<2240;i++)out.write(block);} // 70 MiB, synthetic data only
        Identity identity=(Identity)make(Identity.class,new Class<?>[]{File.class},new File(root,"cert.p12"));
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(identity.store,identity.password);SSLContext tls=SSLContext.getInstance("TLS");tls.init(km.getKeyManagers(),null,null);
        Hub.API api=new Hub.API("127.0.0.1",Protocol.memory(),"http://127.0.0.1:9",()->false,()->false);
        String id=Identity.token().substring(0,32),key=Identity.token(),otherId=Identity.token().substring(0,32),otherKey=Identity.token();
        Protocol.values.put("key."+id,key);Protocol.values.put("key."+otherId,otherKey);
        JSONObject cfg=new JSONObject().put("host","127.0.0.1").put("id",id).put("key",key).put("pin",identity.pin());
        JSONObject other=new JSONObject(cfg.toString()).put("id",otherId).put("key",otherKey);
        AtomicBoolean allowed=new AtomicBoolean(true);
        api.makeSecure(tls.getServerSocketFactory(),new String[]{"TLSv1.2"});api.start(3000,true);
        try{
            Class<?> link=Class.forName("dev.hck.tv.Link"),transfer=Class.forName("dev.hck.tv.Link$TvFileTransfer"),
                offer=Class.forName("dev.hck.tv.Link$TvFileOffer"),inbox=Class.forName("dev.hck.tv.TvFileInbox");
            Method fetch=link.getDeclaredMethod("fileOffer",JSONObject.class,transfer);
            Method receive=link.getDeclaredMethod("receiveFile",JSONObject.class,offer,inbox,transfer,LongConsumer.class,BooleanSupplier.class);
            Object token=make(transfer,new Class<?>[0]);
            assert call(fetch,cfg,token)==null;
            assert api.tvFiles.issue(id,key,source,allowed::get);
            assert !api.tvFiles.issue(otherId,otherKey,source,allowed::get);
            assert call(fetch,other,make(transfer,new Class<?>[0]))==null;
            Protocol.denied(new JSONObject(cfg.toString()).put("key",otherKey),"/tv-file/offer");
            Protocol.denied(cfg,"/tv-file/offer?path=fixture.mp4");
            Protocol.denied(cfg,"/tv-file/body"); // a valid pairing alone grants no file
            Object selected=call(fetch,cfg,token);assert selected!=null;
            File tvDir=new File(root,"tv");
            Object receiver=make(inbox,new Class<?>[]{File.class},tvDir);
            // The exact TV/phone binding from the offer is retained. A re-pair
            // or changed target refuses before sending the old random ticket.
            try{call(receive,other,selected,receiver,make(transfer,new Class<?>[0]),(LongConsumer)n->{},(BooleanSupplier)allowed::get);throw new AssertionError("Stale binding");}
            catch(IOException expected){}
            assert tvDir.list().length==0;
            AtomicLong progress=new AtomicLong();
            File committed=(File)call(receive,cfg,selected,receiver,token,(LongConsumer)progress::set,(BooleanSupplier)allowed::get);
            assert committed.length()==source.length()&&progress.get()==source.length()&&hash(committed).equals(hash(source));
            assert "verified".equals(api.tvFiles.info().get("tvFileState"));
            assert call(fetch,cfg,make(transfer,new Class<?>[0]))==null;
            File altDir=new File(root,"tv2");
            Object secondInbox=make(inbox,new Class<?>[]{File.class},altDir);
            try{call(receive,cfg,selected,secondInbox,make(transfer,new Class<?>[0]),(LongConsumer)n->{},(BooleanSupplier)allowed::get);throw new AssertionError("Replay");}
            catch(IOException expected){}
            assert altDir.list().length==0;
            assert api.tvFiles.issue(id,key,source,allowed::get);
            Object next=call(fetch,cfg,make(transfer,new Class<?>[0]));assert next!=null;api.tvFiles.cancel();
            try{call(receive,cfg,next,secondInbox,make(transfer,new Class<?>[0]),(LongConsumer)n->{},(BooleanSupplier)allowed::get);throw new AssertionError("Revoked");}
            catch(IOException expected){}
            assert altDir.list().length==0;
            // Pure clock/stream checks supplement the actual TLS path.
            AtomicLong mono=new AtomicLong(0);TvFileShare share=new TvFileShare(mono::get);
            AtomicBoolean socketAborted=new AtomicBoolean(false);
            assert share.issue(id,key,source,allowed::get);
            String ticket=(String)share.offer(id,key).get("ticket");
            assert share.open(otherId,otherKey,ticket,()->{})==null;
            TvFileShare.Open open=share.open(id,key,ticket,()->socketAborted.set(true));assert open!=null;
            assert open.body.read(block)>0;share.cancel();assert socketAborted.get();
            try{open.body.read(block);throw new AssertionError();}catch(IOException expected){}
            assert share.offer(id,key).isEmpty();
            assert share.issue(id,key,source,allowed::get);
            mono.addAndGet(TimeUnit.MINUTES.toNanos(6));assert share.offer(id,key).isEmpty();
            assert share.issue(id,key,source,allowed::get);
            ticket=(String)share.offer(id,key).get("ticket");open=share.open(id,key,ticket,()->{});
            try(InputStream stream=open.body){while(stream.read(block)>0){}}
            assert !share.verify(id,key,ticket,"0".repeat(64));
            assert "failed".equals(share.info().get("tvFileState"));
            System.out.println("TV file actual 70 MiB pinned TLS receipt, SHA-256 peer agreement, wrong TV/ticket/query/key, replay, cancel, expiry, mismatch OK");
        }finally{
            api.tvFiles.cancel();api.stop();try(java.util.stream.Stream<Path> entries=Files.walk(root.toPath())){for(Path p:entries.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);}
        }
    }
}
