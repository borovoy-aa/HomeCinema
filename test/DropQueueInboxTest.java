package dev.hck.homecinema;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
public final class DropQueueInboxTest {
    static byte[] payload(){byte[] b=new byte[128];byte[] png={(byte)137,80,78,71,13,10,26,10};System.arraycopy(png,0,b,0,8);return b;}
    static DropQueuePlan.Entry entry(String n){return new DropQueuePlan.Entry(n,"image/png",128);}
    static String id(Map<String,Object> row){return (String)row.get("id");}
    @SuppressWarnings("unchecked") static List<Map<String,Object>> rows(Map<String,Object> row,String key){return (List<Map<String,Object>>)row.get(key);}
    public static void main(String[] args)throws Exception{
        File dir=Files.createTempDirectory("queue-owner").toFile();
        try{
            AtomicLong now=new AtomicLong();AtomicBoolean live=new AtomicBoolean(true);
            long free=DropQueuePlan.MAX_BYTES+DropQueuePlan.RESERVE;
            DropQueueInbox inbox=new DropQueueInbox(dir,now::get,()->free);
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload()));
            String id=id(inbox.request("a",List.of(entry("one.png"),entry("two.png")),live::get));
            assert inbox.request("b",List.of(entry("b.png")),()->true)==null;
            assert inbox.browserInfo("b",id)==null;
            assert inbox.prepare("a",id,0,"one.png","image/png",128,hash)==null;
            assert !inbox.approve("wrong",true)&&inbox.approve(id,true);
            var g=inbox.prepare("a",id,0,"one.png","image/png",128,hash);assert g!=null;
            assert inbox.receive("b",id,g.token,128,new ByteArrayInputStream(payload()),()->{},()->true)==DropQueueWriter.Result.CANCELLED;
            assert inbox.receive("a",id,g.token,128,new ByteArrayInputStream(payload()),()->{},live::get)==DropQueueWriter.Result.OK;
            assert rows(inbox.phoneInfo(),"receipts").size()==1;
            var g2=inbox.prepare("a",id,1,"two.png","image/png",128,hash);assert g2!=null;
            CountDownLatch blocked=new CountDownLatch(1),release=new CountDownLatch(1);
            AtomicReference<DropQueueWriter.Result> result=new AtomicReference<>();
            InputStream input=new InputStream(){public int read(){return -1;}public int read(byte[] b,int o,int n)throws IOException{
                blocked.countDown();try{if(!release.await(3,TimeUnit.SECONDS))throw new IOException();}catch(InterruptedException e){throw new IOException(e);}return -1;
            }};
            Thread transfer=new Thread(()->result.set(inbox.receive("a",id,g2.token,128,input,release::countDown,live::get)));
            transfer.start();assert blocked.await(2,TimeUnit.SECONDS);
            assert inbox.transferActive();assert !inbox.cancelItem("b",id,1,false);
            inbox.cancelFor("a");transfer.join(3000);assert !transfer.isAlive()&&!inbox.transferActive();
            assert result.get()!=DropQueueWriter.Result.OK;assert rows(inbox.phoneInfo(),"receipts").size()==1;
            assert !new File(dir,"two.png").exists();
            String second=id(inbox.request("b",List.of(entry("other.png")),()->true));now.addAndGet(DropQueuePlan.APPROVAL_MS);
            assert !inbox.approve(second,true);
            assert inbox.request("b",List.of(entry("ONE.png")),()->true)==null;
            DropQueueInbox reopened=new DropQueueInbox(dir,now::get,()->free);
            var r=rows(reopened.phoneInfo(),"receipts").get(0);
            assert reopened.receipt(id(r))!=null&&reopened.delete(id(r));
            assert reopened.receipt(id(r))==null;
            System.out.println("DropQueueInbox: owner approval, cross-session denial, one-shot transfer, socket cancellation, durable receipts, expiry and collision PASS");
        }finally{File[] files=dir.listFiles();if(files!=null)for(File f:files)Files.deleteIfExists(f.toPath());Files.deleteIfExists(dir.toPath());}
    }
}
