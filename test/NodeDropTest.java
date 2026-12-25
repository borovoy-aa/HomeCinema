package dev.hck.homecinema;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class NodeDropTest {
    static final String SESSION="fixture-session", OTHER="another-session";
    static final long GIB=1024L*1024*1024;
    static byte[] sample(){byte[] data=new byte[64];System.arraycopy(new byte[]{(byte)137,80,78,71,13,10,26,10},0,data,0,8);return data;}
    static String code(NodeDrop d){NodeDrop.Consent c=d.issue(NodeDrop.MAX_BYTES);assert c!=null;return c.code;}
    static NodeDrop.Prepared prep(NodeDrop d,String code,String name,long size){
        return d.prepare(code,name,size,SESSION,()->true);
    }
    static String ticket(NodeDrop d,String code,String name,long size){
        NodeDrop.Prepared p=prep(d,code,name,size);assert p.outcome==NodeDrop.Outcome.OK:p.outcome;assert p.ticket.length()==43;
        return p.ticket;
    }
    static NodeDrop.Outcome send(NodeDrop d,String code,String name,long size,InputStream input){
        NodeDrop.Prepared p=prep(d,code,name,size);
        return p.outcome!=NodeDrop.Outcome.OK?p.outcome:d.receive(p.ticket,SESSION,size,input,()->{},()->true);
    }
    static NodeDrop.Outcome send(NodeDrop d,String code,String name,byte[] data){return send(d,code,name,data.length,new ByteArrayInputStream(data));}
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("node-drop-test");
        try{
            AtomicLong now=new AtomicLong(10),free=new AtomicLong(16*GIB);
            NodeDrop d=new NodeDrop(root.toFile(),now::get,free::get);
            byte[] png=sample();
            // Long lengths and available-space arithmetic must not overflow or allocate data.
            assert NodeDrop.MAX_BYTES==8*GIB&&NodeDrop.capacity(Long.MAX_VALUE)==8*GIB;
            assert NodeDrop.capacity(NodeDrop.RESERVE_BYTES)==0;
            assert NodeDrop.capacity(NodeDrop.RESERVE_BYTES+123456789)==123456789;
            assert NodeDrop.parseSize("2147483648")==2*GIB;
            assert NodeDrop.parseSize("8589934592")==8*GIB;
            assert NodeDrop.parseSize("8589934593")==-1&&NodeDrop.parseSize("9223372036854775807")==-1;
            assert NodeDrop.parseSize("-1")==-1&&NodeDrop.parseSize("1.0")==-1;
            assert NodeDrop.transferMillis(64)>TimeUnit.MINUTES.toMillis(2);
            assert NodeDrop.transferMillis(8*GIB)==NodeDrop.MAX_TRANSFER_MS;
            NodeDrop.Consent selected=d.issue(2*GIB);
            assert selected.limit==2*GIB&&(long)d.info().get("dropLimit")==2*GIB;
            assert prep(d,selected.code,"big.mp4",2*GIB+1).outcome==NodeDrop.Outcome.LIMIT;
            String largeTicket=ticket(d,selected.code,"large.mp4",2*GIB);
            assert d.receive(largeTicket,OTHER,2*GIB,new ByteArrayInputStream(png),()->{},()->true)==NodeDrop.Outcome.REJECTED;
            assert d.receive(largeTicket,SESSION,2*GIB-1,new ByteArrayInputStream(png),()->{},()->true)==NodeDrop.Outcome.REJECTED;
            d.cancel();
            free.set(NodeDrop.RESERVE_BYTES+3*GIB+123);
            selected=d.issue(8*GIB);assert selected.limit==3*GIB+123;
            assert (long)d.browserInfo().get("dropCapacity")==3*GIB+123;
            largeTicket=ticket(d,selected.code,"large.mp4",3*GIB);
            // Ticket expiry is distinct from the phone code window.
            now.addAndGet(NodeDrop.TICKET_NS+1);
            assert d.receive(largeTicket,SESSION,3*GIB,new ByteArrayInputStream(png),()->{},()->true)==NodeDrop.Outcome.REJECTED;
            free.set(16*GIB);
            assert send(d,"12345678","good.png",png)==NodeDrop.Outcome.REJECTED;
            assert send(d,"12345678","../bad.png",png)==NodeDrop.Outcome.BAD_FILE;
            assert send(d,"12345678","good.apk",png)==NodeDrop.Outcome.BAD_FILE;
            assert send(d,"12345678","a%2Fb.png",png)==NodeDrop.Outcome.BAD_FILE;
            assert send(d,"12345678","good.png",NodeDrop.MAX_BYTES+1,new ByteArrayInputStream(png))==NodeDrop.Outcome.BAD_FILE;
            String code=code(d);
            now.addAndGet(NodeDrop.WINDOW_NS+1);
            assert send(d,code,"good.png",png)==NodeDrop.Outcome.REJECTED;
            code=code(d);
            String wrong=code.equals("00000000")?"00000001":"00000000";
            for(int i=0;i<5;i++)assert send(d,wrong,"good.png",png)==NodeDrop.Outcome.REJECTED;
            assert send(d,code,"good.png",png)==NodeDrop.Outcome.REJECTED;
            code=code(d);
            assert send(d,code,"safe.png",new byte[64])==NodeDrop.Outcome.BAD_FILE;
            assert d.receipt()==null&&!Files.exists(root.resolve(".incoming"));
            assert send(d,code,"safe.png",png)==NodeDrop.Outcome.REJECTED;
            code=code(d);
            assert send(d,code,"safe.png",128,new ByteArrayInputStream(png))==NodeDrop.Outcome.FAILED;
            assert d.receipt()==null&&!Files.exists(root.resolve(".incoming"));
            code=code(d);String prepared=ticket(d,code,"safe.png",png.length);free.set(NodeDrop.RESERVE_BYTES+10);
            assert d.receive(prepared,SESSION,png.length,new ByteArrayInputStream(png),()->{},()->true)==NodeDrop.Outcome.NO_SPACE;
            assert !Files.exists(root.resolve(".incoming"));
            free.set(16*GIB);code=code(d);
            AtomicBoolean allowed=new AtomicBoolean(true);
            InputStream revoked=new ByteArrayInputStream(png){
                @Override public synchronized int read(byte[] b,int off,int len){int n=super.read(b,off,len);allowed.set(false);return n;}
            };
            prepared=ticket(d,code,"safe.png",png.length);
            assert d.receive(prepared,SESSION,png.length,revoked,()->{},allowed::get)==NodeDrop.Outcome.FAILED;
            assert !Files.exists(root.resolve(".incoming"));
            // Transfer start consumes the ticket; cancellation aborts exact transport.
            code=code(d);final String inFlight=ticket(d,code,"safe.png",png.length);
            CountDownLatch reading=new CountDownLatch(1),abort=new CountDownLatch(1);
            AtomicReference<NodeDrop.Outcome> result=new AtomicReference<>();
            InputStream stalled=new InputStream(){
                public int read()throws IOException{throw new EOFException();}
                public int read(byte[] b,int off,int len)throws IOException{
                    reading.countDown();try{if(!abort.await(2,TimeUnit.SECONDS))throw new IOException();}catch(InterruptedException e){throw new IOException();}throw new EOFException();
                }
            };
            Thread worker=new Thread(()->result.set(d.receive(inFlight,SESSION,png.length,stalled,abort::countDown,()->true)));
            worker.start();assert reading.await(2,TimeUnit.SECONDS);
            assert d.issue(GIB)==null;d.cancel();worker.join(3000);
            assert !worker.isAlive()&&result.get()==NodeDrop.Outcome.FAILED;
            assert !Files.exists(root.resolve(".incoming"))&&d.receipt()==null;
            // Valid transfer may exceed 2-minute consent (fake elapsed time), then commit.
            code=code(d);prepared=ticket(d,code,"slow.png",png.length);
            InputStream slow=new ByteArrayInputStream(png){
                boolean advanced;
                @Override public synchronized int read(byte[] b,int off,int len){
                    if(!advanced){advanced=true;now.addAndGet(NodeDrop.WINDOW_NS+1);}
                    return super.read(b,off,len);
                }
            };
            assert d.receive(prepared,SESSION,png.length,slow,()->{},()->true)==NodeDrop.Outcome.OK;
            assert d.deleteReceipt();
            // Real watchdog through the test-only short active budget, not the code window.
            NodeDrop timedDrop=new NodeDrop(root.toFile(),now::get,free::get,()->100);
            prepared=ticket(timedDrop,code(timedDrop),"safe.png",png.length);
            CountDownLatch timeoutAbort=new CountDownLatch(1);
            InputStream timed=new InputStream(){
                public int read()throws IOException{throw new EOFException();}
                public int read(byte[] b,int off,int len)throws IOException{
                    try{if(!timeoutAbort.await(2,TimeUnit.SECONDS))throw new IOException("watchdog did not abort");}
                    catch(InterruptedException e){throw new IOException();}throw new EOFException();
                }
            };
            assert timedDrop.receive(prepared,SESSION,png.length,timed,timeoutAbort::countDown,()->true)==NodeDrop.Outcome.FAILED;
            assert timeoutAbort.getCount()==0&&!Files.exists(root.resolve(".incoming"));
            // Mid-stream free space change must abort and clean up.
            code=code(d);final int big=2*1024*1024;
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
            assert d.receipt()==null&&!Files.exists(root.resolve(".incoming"));free.set(16*GIB);
            // One file, no overwrite; restart preserves only the complete receipt.
            code=code(d);
            assert send(d,code,"%D0%A2%D0%B5%D1%81%D1%82.png",png)==NodeDrop.Outcome.OK;
            assert Arrays.equals(Files.readAllBytes(d.receipt().toPath()),png);
            assert d.receipt().getName().equals("Тест.png");
            assert d.issue(GIB)==null&&send(d,code,"other.png",png)==NodeDrop.Outcome.REJECTED;
            NodeDrop restored=new NodeDrop(root.toFile(),now::get,free::get);
            assert restored.receipt()!=null&&restored.issue(GIB)==null;
            assert restored.deleteReceipt();
            Files.write(root.resolve(".incoming"),png);
            restored=new NodeDrop(root.toFile(),now::get,free::get);
            assert restored.receipt()==null&&!Files.exists(root.resolve(".incoming"));
            // Large declared lengths are validated and partial failure does not leave files.
            prepared=ticket(restored,code(restored),"large.mp4",8*GIB);
            assert restored.receive(prepared,SESSION,8*GIB,new ByteArrayInputStream(new byte[0]),()->{},()->true)==NodeDrop.Outcome.FAILED;
            assert !Files.exists(root.resolve(".incoming"));
            // Generated body > old 64 MiB cap, only one 32 KiB read buffer.
            int bytes=70*1024*1024+16;
            AtomicInteger largest=new AtomicInteger();
            InputStream generated=new InputStream(){
                int at;
                public int read(){return at<bytes?(at<8?png[at++]&255:((at++&255))):-1;}
                public int read(byte[] b,int off,int len){largest.accumulateAndGet(len,Math::max);if(at>=bytes)return -1;int n=Math.min(len,bytes-at);
                    for(int i=0;i<n;i++)b[off+i]=(byte)read();return n;}
            };
            assert send(restored,code(restored),"large.png",bytes,generated)==NodeDrop.Outcome.OK;
            assert restored.receipt().length()==bytes&&largest.get()<=32768;
            assert restored.deleteReceipt();
            System.out.println("NODE Drop large: 8 GiB boundary, selected/dynamic quota, session-ticket, separate consent/transfer deadline, >64 MiB bounded reads, cancel/disk/cleanup");
        }finally{
            try(java.util.stream.Stream<Path> paths=Files.walk(root)){paths.sorted(java.util.Comparator.reverseOrder()).forEach(p->{try{Files.delete(p);}catch(IOException ignored){}});}
        }
    }
}
