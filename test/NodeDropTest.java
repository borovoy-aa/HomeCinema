package dev.hck.homecinema;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class NodeDropTest {
    static byte[] sample(){byte[] data=new byte[64];System.arraycopy(new byte[]{(byte)137,80,78,71,13,10,26,10},0,data,0,8);return data;}
    static NodeDrop.Outcome send(NodeDrop d,String code,String name,long size,InputStream input){
        return d.receive(code,name,size,input,()->{},()->true);
    }
    static NodeDrop.Outcome send(NodeDrop d,String code,String name,byte[] data){return send(d,code,name,data.length,new ByteArrayInputStream(data));}
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("node-drop-test");
        try{
            AtomicLong now=new AtomicLong(10),free=new AtomicLong(1L<<30);
            NodeDrop d=new NodeDrop(root.toFile(),now::get,free::get);
            byte[] png=sample();
            assert send(d,"12345678","good.png",png)==NodeDrop.Outcome.REJECTED;
            assert send(d,"12345678","../bad.png",png)==NodeDrop.Outcome.BAD_FILE;
            assert send(d,"12345678","good.apk",png)==NodeDrop.Outcome.BAD_FILE;
            assert send(d,"12345678","a%2Fb.png",png)==NodeDrop.Outcome.BAD_FILE;
            assert send(d,"12345678","good.png",NodeDrop.MAX_BYTES+1,new ByteArrayInputStream(png))==NodeDrop.Outcome.BAD_FILE;
            String code=d.issue();assert code!=null;
            now.addAndGet(NodeDrop.WINDOW_NS+1);
            assert send(d,code,"good.png",png)==NodeDrop.Outcome.REJECTED;
            code=d.issue();
            String wrong=code.equals("00000000")?"00000001":"00000000";
            for(int i=0;i<5;i++)assert send(d,wrong,"good.png",png)==NodeDrop.Outcome.REJECTED;
            assert send(d,code,"good.png",png)==NodeDrop.Outcome.REJECTED;
            code=d.issue();
            assert send(d,code,"safe.png",new byte[64])==NodeDrop.Outcome.BAD_FILE;
            assert d.receipt()==null&&!Files.exists(root.resolve(".incoming"));
            assert send(d,code,"safe.png",png)==NodeDrop.Outcome.REJECTED;
            code=d.issue();
            assert send(d,code,"safe.png",128,new ByteArrayInputStream(png))==NodeDrop.Outcome.FAILED;
            assert d.receipt()==null&&!Files.exists(root.resolve(".incoming"));
            code=d.issue();free.set(NodeDrop.RESERVE_BYTES+10);
            assert send(d,code,"safe.png",png)==NodeDrop.Outcome.NO_SPACE;
            assert !Files.exists(root.resolve(".incoming"));
            free.set(1L<<30);code=d.issue();
            AtomicBoolean allowed=new AtomicBoolean(true);
            InputStream revoked=new ByteArrayInputStream(png){
                @Override public synchronized int read(byte[] b,int off,int len){int n=super.read(b,off,len);allowed.set(false);return n;}
            };
            assert d.receive(code,"safe.png",png.length,revoked,()->{},allowed::get)==NodeDrop.Outcome.FAILED;
            assert !Files.exists(root.resolve(".incoming"));
            // Cancellation while blocked in a real read aborts the exact transport.
            code=d.issue();final String inFlight=code;
            CountDownLatch reading=new CountDownLatch(1),abort=new CountDownLatch(1);
            AtomicReference<NodeDrop.Outcome> result=new AtomicReference<>();
            InputStream stalled=new InputStream(){
                public int read()throws IOException{throw new EOFException();}
                public int read(byte[] b,int off,int len)throws IOException{
                    reading.countDown();try{if(!abort.await(2,TimeUnit.SECONDS))throw new IOException();}catch(InterruptedException e){throw new IOException();}throw new EOFException();
                }
            };
            Thread worker=new Thread(()->result.set(d.receive(inFlight,"safe.png",png.length,stalled,abort::countDown,()->true)));
            worker.start();assert reading.await(2,TimeUnit.SECONDS);
            assert d.issue()==null;
            d.cancel();worker.join(3000);assert !worker.isAlive()&&result.get()==NodeDrop.Outcome.FAILED;
            assert !Files.exists(root.resolve(".incoming"))&&d.receipt()==null;
            // A real short watchdog aborts a read without needing a polling loop:
            // start the transfer with only 100 ms left in the consent window.
            code=d.issue();now.addAndGet(NodeDrop.WINDOW_NS-TimeUnit.MILLISECONDS.toNanos(100));
            CountDownLatch timeoutAbort=new CountDownLatch(1);
            InputStream timed=new InputStream(){
                public int read()throws IOException{throw new EOFException();}
                public int read(byte[] b,int off,int len)throws IOException{
                    try{if(!timeoutAbort.await(2,TimeUnit.SECONDS))throw new IOException("watchdog did not abort");}
                    catch(InterruptedException e){throw new IOException();}throw new EOFException();
                }
            };
            assert d.receive(code,"safe.png",png.length,timed,timeoutAbort::countDown,()->true)==NodeDrop.Outcome.FAILED;
            assert timeoutAbort.getCount()==0&&!Files.exists(root.resolve(".incoming"));
            // Mid-stream free space change must abort and clean up, not commit a partial file.
            code=d.issue();final int big=2*1024*1024;
            InputStream lowDisk=new InputStream(){
                int at;
                public int read(){return at<big?(at<8?png[at++]&255:((at++&255))):-1;}
                public int read(byte[] b,int off,int len){
                    if(at>=big)return -1;int n=Math.min(len,big-at);
                    for(int i=0;i<n;i++)b[off+i]=(byte)read();
                    if(at>512*1024)free.set(NodeDrop.RESERVE_BYTES-1);
                    return n;
                }
            };
            assert send(d,code,"safe.png",big,lowDisk)==NodeDrop.Outcome.NO_SPACE;
            assert d.receipt()==null&&!Files.exists(root.resolve(".incoming"));free.set(1L<<30);
            // One file, no overwrite; restart preserves only the complete receipt.
            code=d.issue();
            assert send(d,code,"%D0%A2%D0%B5%D1%81%D1%82.png",png)==NodeDrop.Outcome.OK;
            assert Arrays.equals(Files.readAllBytes(d.receipt().toPath()),png);
            assert d.receipt().getName().equals("Тест.png");
            assert d.issue()==null&&send(d,code,"other.png",png)==NodeDrop.Outcome.REJECTED;
            NodeDrop restored=new NodeDrop(root.toFile(),now::get,free::get);
            assert restored.receipt()!=null&&restored.issue()==null;
            assert restored.deleteReceipt();
            Files.write(root.resolve(".incoming"),png);
            restored=new NodeDrop(root.toFile(),now::get,free::get);
            assert restored.receipt()==null&&!Files.exists(root.resolve(".incoming"));
            // Large body without allocation: generated stream, maximum read block bounded.
            int bytes=2*1024*1024+16;
            AtomicInteger largest=new AtomicInteger();
            InputStream generated=new InputStream(){
                int at=0;
                public int read(){return at<bytes?(at<8?png[at++]&255:((at++&255))):-1;}
                public int read(byte[] b,int off,int len){largest.accumulateAndGet(len,Math::max);if(at>=bytes)return -1;int n=Math.min(len,bytes-at);
                    for(int i=0;i<n;i++)b[off+i]=(byte)read();return n;}
            };
            assert send(restored,restored.issue(),"large.png",bytes,generated)==NodeDrop.Outcome.OK;
            assert restored.receipt().length()==bytes&&largest.get()<=32768;
            assert restored.deleteReceipt();
            System.out.println("NODE Drop: consent, expiry, attempts, filename/header/size, no overwrite, revoke/cancel, low disk, cleanup, bounded reads");
        }finally{
            try(java.util.stream.Stream<Path> paths=Files.walk(root)){paths.sorted(java.util.Comparator.reverseOrder()).forEach(p->{try{Files.delete(p);}catch(IOException ignored){}});}
        }
    }
}
