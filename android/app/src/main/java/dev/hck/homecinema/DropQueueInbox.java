package dev.hck.homecinema;

import java.io.*;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/** Separate, bounded private inbox. Only one manifest/stream at a time.
 * Browser only sees its own immutable manifest; phone alone grants consent. */
final class DropQueueInbox {
    private static final ScheduledThreadPoolExecutor DEADLINES=new ScheduledThreadPoolExecutor(1,r->{
        Thread t=new Thread(r,"node01-queue-deadline");t.setDaemon(true);return t;
    });
    static{DEADLINES.setRemoveOnCancelPolicy(true);DEADLINES.setKeepAliveTime(1,TimeUnit.SECONDS);DEADLINES.allowCoreThreadTimeOut(true);}
    private static final SecureRandom RANDOM=new SecureRandom();
    private static final class Receipt{
        final File file;final String id;final long bytes;
        Receipt(File file){this.file=file;bytes=file.length();byte[] b=new byte[24];RANDOM.nextBytes(b);id=Base64.getUrlEncoder().withoutPadding().encodeToString(b);}
    }
    private static final class Transfer{
        final DropQueuePlan plan;final DropQueuePlan.Grant grant;final Runnable abort;
        volatile boolean cancelled;
        Transfer(DropQueuePlan p,DropQueuePlan.Grant g,Runnable a){plan=p;grant=g;abort=a;}
    }
    private final File directory;
    private final LongSupplier clock,free;
    private final LinkedHashMap<String,Receipt> receipts=new LinkedHashMap<>();
    private DropQueuePlan plan;
    private String owner;
    private BooleanSupplier ownerAllowed;
    private Transfer active;
    private boolean broken;
    DropQueueInbox(File directory){this(directory,()->TimeUnit.NANOSECONDS.toMillis(System.nanoTime()),directory::getUsableSpace);}
    DropQueueInbox(File directory,LongSupplier clock,LongSupplier free){
        this.directory=directory;this.clock=clock;this.free=free;
        try{
            Files.createDirectories(directory.toPath());
            if(!Files.isDirectory(directory.toPath(),LinkOption.NOFOLLOW_LINKS))throw new IOException();
            File[] files=directory.listFiles();
            if(files==null||files.length>2*DropQueuePlan.MAX_ITEMS)throw new IOException();
            long total=0;Set<String> names=new HashSet<>();
            for(File f:files){
                if(f.getName().startsWith(".queue-")&&f.getName().endsWith(".part")){
                    if(!Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS))throw new IOException();
                    Files.delete(f.toPath());continue;
                }
                if(!NodeDrop.validName(f.getName())||!Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS)||f.length()<16||
                    f.length()>DropQueuePlan.MAX_BYTES-total||!names.add(f.getName().toLowerCase(Locale.ROOT))||receipts.size()>=DropQueuePlan.MAX_ITEMS)
                    throw new IOException();
                total+=f.length();Receipt r=new Receipt(f);receipts.put(r.id,r);
            }
        }catch(IOException|RuntimeException failure){broken=true;}
    }
    private long receiptBytes(){long total=0;for(Receipt r:receipts.values())total+=r.bytes;return total;}
    private boolean ownerLive(){try{return ownerAllowed!=null&&ownerAllowed.getAsBoolean();}catch(RuntimeException unavailable){return false;}}
    private boolean ownerMatches(String browser,String id){return plan!=null&&Objects.equals(owner,browser)&&plan.id.equals(id)&&ownerLive();}
    private Runnable cancelLocked(){
        if(plan!=null)plan.cancelAll();
        if(active==null)return null;
        active.cancelled=true;return active.abort;
    }
    private static void abort(Runnable action){if(action!=null)try{action.run();}catch(RuntimeException ignored){}}
    void expire(){
        Runnable action=null;
        synchronized(this){if(plan!=null&&!plan.finished()&&(plan.expired()||!ownerLive()))action=cancelLocked();}
        abort(action);
    }
    void cancel(){Runnable action;synchronized(this){action=cancelLocked();}abort(action);}
    void cancelFor(String browser){Runnable action=null;synchronized(this){if(Objects.equals(owner,browser))action=cancelLocked();}abort(action);}
    synchronized boolean transferActive(){return active!=null;}
    synchronized boolean busy(){return active!=null||plan!=null&&!plan.finished()&&!plan.expired();}
    /** Bounded request only; does not authorize a byte of file data. */
    Map<String,Object> request(String browser,List<DropQueuePlan.Entry> entries,BooleanSupplier allowed){
        expire();
        synchronized(this){
            if(broken||active!=null||plan!=null&&!plan.finished()&&!plan.expired()||browser==null||allowed==null||!allowed.getAsBoolean())return null;
            try{
                DropQueuePlan candidate=new DropQueuePlan(browser,entries,clock,free);
                if(receipts.size()+candidate.manifest.size()>DropQueuePlan.MAX_ITEMS||candidate.bytes>DropQueuePlan.MAX_BYTES-receiptBytes())return null;
                Set<String> names=new HashSet<>();
                for(Receipt r:receipts.values())names.add(r.file.getName().toLowerCase(Locale.ROOT));
                for(DropQueuePlan.Entry e:candidate.manifest)if(!names.add(e.name.toLowerCase(Locale.ROOT)))return null;
                plan=candidate;owner=browser;ownerAllowed=allowed;return view(false);
            }catch(IllegalArgumentException invalid){return null;}
        }
    }
    boolean approve(String id,boolean confirmed){
        expire();synchronized(this){return !broken&&plan!=null&&ownerLive()&&plan.approve(id,confirmed);}
    }
    Map<String,Object> browserInfo(String browser,String id){
        expire();synchronized(this){return ownerMatches(browser,id)?view(false):null;}
    }
    Map<String,Object> phoneInfo(){
        expire();synchronized(this){
            Map<String,Object> out=view(true);
            List<Map<String,Object>> rows=new ArrayList<>();
            for(Receipt r:receipts.values())if(Files.isRegularFile(r.file.toPath(),LinkOption.NOFOLLOW_LINKS)&&r.file.length()==r.bytes)
                rows.add(row("id",r.id,"name",r.file.getName(),"bytes",r.bytes,"mime",NodeDrop.mime(r.file.getName())));
            out.put("receipts",rows);return out;
        }
    }
    private static Map<String,Object> row(Object... values){Map<String,Object> m=new HashMap<>();for(int i=0;i<values.length;i+=2)m.put((String)values[i],values[i+1]);return m;}
    private Map<String,Object> view(boolean phone){
        Map<String,Object> out=new HashMap<>();
        out.put("available",!broken);
        if(phone)out.put("capacity",Math.min(DropQueuePlan.capacity(free.getAsLong()),DropQueuePlan.MAX_BYTES-receiptBytes()));
        if(plan==null)return out;
        out.put("id",plan.id);out.put("bytes",plan.bytes);out.put("approved",plan.approved());
        List<Map<String,Object>> rows=new ArrayList<>();
        List<DropQueuePlan.Status> states=plan.snapshot();
        for(int i=0;i<states.size();i++){
            DropQueuePlan.Entry entry=plan.manifest.get(i);
            rows.add(row("index",i,"name",entry.name,"mime",entry.mime,"bytes",entry.bytes,"status",states.get(i).name().toLowerCase(Locale.ROOT)));
        }
        out.put("items",rows);out.put("busy",active!=null);return out;
    }
    synchronized File receipt(String id){
        Receipt r=broken?null:receipts.get(id);
        return r!=null&&Files.isRegularFile(r.file.toPath(),LinkOption.NOFOLLOW_LINKS)&&r.file.length()==r.bytes?r.file:null;
    }
    synchronized boolean delete(String id){
        if(active!=null)return false;
        File f=receipt(id);if(f==null)return false;
        try{Files.delete(f.toPath());receipts.remove(id);return true;}catch(IOException failure){return false;}
    }
    DropQueuePlan.Grant prepare(String browser,String id,int index,String name,String mime,long size,String sha){
        expire();synchronized(this){return !broken&&active==null&&ownerMatches(browser,id)?plan.prepare(browser,index,name,mime,size,sha):null;}
    }
    DropQueueWriter.Result receive(String browser,String id,String ticket,long count,InputStream input,Runnable socketAbort,BooleanSupplier allowed){
        expire();
        Transfer transfer;
        synchronized(this){
            if(broken||active!=null||socketAbort==null||input==null||!ownerMatches(browser,id)||!allowed.getAsBoolean())return DropQueueWriter.Result.CANCELLED;
            DropQueuePlan.Grant g=plan.claim(browser,ticket,count);
            if(g==null)return DropQueueWriter.Result.CANCELLED;
            active=transfer=new Transfer(plan,g,socketAbort);
        }
        ScheduledFuture<?> timer=null;
        DropQueueWriter.Result result=DropQueueWriter.Result.FAILED;
        try{
            timer=DEADLINES.schedule(()->timeout(transfer),NodeDrop.transferMillis(count),TimeUnit.MILLISECONDS);
            result=DropQueueWriter.write(transfer.plan,transfer.grant,directory.toPath(),input,free,
                ()->!transfer.cancelled&&allowed.getAsBoolean());
            return result;
        }finally{
            if(timer!=null)timer.cancel(false);
            synchronized(this){
                if(result==DropQueueWriter.Result.OK){
                    File f=new File(directory,transfer.grant.entry.name);
                    Receipt r=new Receipt(f);receipts.put(r.id,r);
                }else transfer.plan.failed(transfer.grant);
                if(active==transfer)active=null;
            }
        }
    }
    private void timeout(Transfer transfer){
        Runnable action=null;synchronized(this){if(active==transfer){transfer.cancelled=true;transfer.plan.cancelItem(transfer.grant.index);action=transfer.abort;}}abort(action);
    }
    boolean retry(String browser,String id,int index){
        expire();synchronized(this){return active==null&&ownerMatches(browser,id)&&plan.retry(browser,index);}
    }
    boolean cancelItem(String browser,String id,int index,boolean phone){
        Runnable action=null;boolean ok;
        synchronized(this){
            if(plan==null||!plan.id.equals(id)||(!phone&&!ownerMatches(browser,id)))return false;
            ok=plan.cancelItem(index);
            if(ok&&active!=null&&active.grant.index==index){active.cancelled=true;action=active.abort;}
        }
        abort(action);return ok;
    }
    boolean cancelPlan(String browser,String id,boolean phone){
        Runnable action;
        synchronized(this){if(plan==null||!plan.id.equals(id)||(!phone&&!ownerMatches(browser,id)))return false;action=cancelLocked();}
        abort(action);return true;
    }
}
