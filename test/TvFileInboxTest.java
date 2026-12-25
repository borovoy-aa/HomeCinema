package dev.hck.tv;

import dev.hck.diag.TvFileFormat;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.atomic.*;

public final class TvFileInboxTest {
    static byte[] picture(){
        byte[] b=new byte[1024*1024+19];b[0]=(byte)137;b[1]=80;b[2]=78;b[3]=71;b[4]=13;b[5]=10;b[6]=26;b[7]=10;return b;
    }
    interface Task {void run()throws Exception;}
    static void fail(Task task)throws Exception{try{task.run();throw new AssertionError("Unexpected commit");}catch(IOException expected){}}
    public static void main(String[] args)throws Exception{
        File dir=Files.createTempDirectory("node-tv-inbox").toFile();
        AtomicLong free=new AtomicLong(10L*1024*1024*1024);
        TvFileInbox inbox=new TvFileInbox(dir,free::get);
        byte[] b=picture();String digest=TvFileFormat.hex(TvFileFormat.sha256().digest(b));
        assert TvFileFormat.capacity(TvFileFormat.RESERVE)==0;
        assert TvFileFormat.capacity(Long.MAX_VALUE)==TvFileFormat.MAX;
        assert TvFileFormat.mime("../x.png")==null&&TvFileFormat.mime("a.pdf")==null;
        assert TvFileFormat.mime("Фото.png").equals("image/png");
        fail(()->inbox.receive("../x.png",b.length,new ByteArrayInputStream(b),sha->true,()->true,n->{}));
        fail(()->inbox.receive("x.png",b.length,new ByteArrayInputStream(new byte[22]),sha->true,()->true,n->{}));
        fail(()->inbox.receive("x.png",b.length,new ByteArrayInputStream(java.util.Arrays.copyOf(b,100)),sha->true,()->true,n->{}));
        fail(()->inbox.receive("x.png",b.length,new ByteArrayInputStream(b),sha->false,()->true,n->{}));
        assert inbox.receipt()==null&&dir.list().length==0;
        AtomicBoolean alive=new AtomicBoolean(true);
        fail(()->inbox.receive("x.png",b.length,new ByteArrayInputStream(b),sha->{alive.set(false);return true;},alive::get,n->{}));
        fail(()->inbox.receive("x.png",b.length,new ByteArrayInputStream(b),sha->true,()->true,n->{free.set(0);}));
        assert inbox.receipt()==null&&dir.list().length==0;
        free.set(10L*1024*1024*1024);
        AtomicInteger biggest=new AtomicInteger();
        InputStream bounded=new ByteArrayInputStream(b){
            @Override public synchronized int read(byte[] bytes,int off,int len){biggest.accumulateAndGet(len,Math::max);return super.read(bytes,off,len);}
        };
        assert inbox.receive("x.png",b.length,bounded,digest::equals,()->true,n->{}).length()==b.length;
        assert biggest.get()<=TvFileFormat.BLOCK;
        assert new TvFileInbox(dir,free::get).receipt().length()==b.length;
        fail(()->inbox.receive("other.png",b.length,new ByteArrayInputStream(b),sha->true,()->true,n->{}));
        assert inbox.delete();assert dir.list().length==0;
        Files.write(new File(dir,".receiving").toPath(),new byte[10]);
        assert new TvFileInbox(dir,free::get).receipt()==null&&dir.list().length==0;
        Files.delete(dir.toPath());
        System.out.println("TV inbox: header/name/limits, truncation, reserve, digest, revocation and one-slot persisted receipt OK");
    }
}
