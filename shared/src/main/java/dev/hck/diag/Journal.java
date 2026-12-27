package dev.hck.diag;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

// Fixed-schema, private local diagnostics. No arbitrary messages or payloads.
// Buffered file writes are scheduled only while new events exist.
public final class Journal {
    public static final int FILE_LIMIT=256*1024;
    private static final int QUEUE_LIMIT=256;
    private static final Set<String> CODES=Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "phone.start","phone.test_mark","phone.panel_command","phone.panel_tls","phone.tv_toolbox","phone.stop","phone.page","phone.action","phone.method","phone.ok","phone.error",
        "phone.action_begin","phone.action_end","phone.call_begin","phone.call_end","phone.call_target","phone.panel_begin","phone.panel_end",
        "phone.lifecycle","phone.service","phone.parser","phone.online","phone.torrent",
        "phone.cinema_failure","phone.network","phone.net_doctor","phone.doh_test","phone.p2p_test","phone.p2p_reason","phone.scoped_search","phone.scoped_failure","phone.source_probe","phone.source_probe_result","phone.scoped_route","phone.p2p_transfer","phone.adb","phone.search","phone.search_result","phone.search_groups","phone.search_http","phone.search_projection","phone.search_health","phone.search_trace","phone.online_request","phone.diag_media","phone.diag_playback","phone.diag_attempt","phone.content_attempt","phone.content_stages","phone.content_size","phone.content_error","phone.tv_file","phone.export","phone.crash","phone.metrics","phone.metrics_io","phone.metrics_backend","phone.health_guard","phone.metrics_memory","phone.torr_load","phone.parser_load","phone.online_load",
        "tv.action_begin","tv.action_end","tv.call_begin","tv.call_end",
        "tv.start","tv.stop","tv.key","tv.click","tv.screen","tv.media","tv.playquality","tv.buffer","tv.quality_requested","tv.player_phase","tv.web_error","tv.hls_error","tv.hls_stage","tv.play_route","tv.media_error","tv.media_http","tv.media_console",
        "tv.request","tv.search_trace","tv.search_more","tv.lan_test","tv.diag_media","tv.diag_playback","tv.file","tv.profile","tv.link","tv.crash","tv.exit","tv.sync","tv.js_error","journal.drop"
    )));
    private final File dir, current, previous;
    private final ScheduledExecutorService writer=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"node01-journal");t.setDaemon(true);return t;});
    private final ArrayDeque<String> queue=new ArrayDeque<>();
    // Disk I/O must never hold the producer lock used by UI/service callbacks.
    private final Object diskLock=new Object();
    private long last, dropped;
    private boolean scheduled;
    private static Journal instance;
    private static boolean crashHandlerInstalled;
    public static synchronized Journal open(File files){
        if(instance==null)instance=new Journal(new File(files,"node01-diagnostics"));
        return instance;
    }
    public static synchronized void installCrashHandler(String code){
        if(crashHandlerInstalled||instance==null||!Arrays.asList("phone.crash","tv.crash").contains(code))return;
        crashHandlerInstalled=true;
        Thread.UncaughtExceptionHandler old=Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread,error)->{
            try{
                int kind=error instanceof OutOfMemoryError?1:error instanceof IllegalStateException?2:error instanceof SecurityException?3:
                         error instanceof NullPointerException?4:error instanceof IOException?5:6;
                long frame=0,line=0;
                for(StackTraceElement e:error.getStackTrace()){
                    if(e.getClassName().startsWith("dev.hck.")){
                        frame=(e.getClassName()+"#"+e.getMethodName()).hashCode();line=e.getLineNumber();break;
                    }
                }
                instance.log(code,kind,frame,line);instance.flush();
            }catch(Throwable ignored){}
            if(old!=null)old.uncaughtException(thread,error);
        });
    }
    public Journal(File folder){
        dir=folder;current=new File(dir,"events.tsv");previous=new File(dir,"events.old.tsv");
        // Do not read old logs on the main thread. The timestamp-derived sequence
        // remains monotonic while the process lives; server preserves source clock.
    }
    public static boolean code(String name){return CODES.contains(name);}
    public static int onlineRoute(String path){
        String[] routes={"/online.js","/lite/events","/lifeevents","/externalids","/lite/withsearch","/lite/vkmovie","/lite/rutubemovie","/lite/rutubemovie/play"};
        for(int i=0;i<routes.length;i++)if(routes[i].equals(path))return i+2;
        return 10;
    }
    public synchronized void log(String name,long a,long b,long c){
        if(!code(name))return;
        long now=System.currentTimeMillis();
        long seq=Math.max(last+1,now*1000);last=seq;
        if(queue.size()>=QUEUE_LIMIT){queue.removeFirst();dropped++;}
        queue.addLast(now+"\t"+seq+"\t"+name+"\t"+a+"\t"+b+"\t"+c);
        schedule();
    }
    // Called while holding the producer lock. Manual exports do not enqueue
    // another timer; at most one pending timed flush is needed.
    private synchronized void schedule(){
        if(scheduled)return;
        scheduled=true;
        writer.schedule(()->{
            synchronized(this){scheduled=false;}
            try{flush();}catch(IOException ignored){}
        },2,TimeUnit.SECONDS);
    }
    public void flush()throws IOException{
        synchronized(diskLock){flushLocked();}
    }
    private void flushLocked()throws IOException{
        final byte[] bytes;
        final long lost;
        final int size;
        synchronized(this){
            if(queue.isEmpty()&&dropped==0)return;
            size=queue.size();lost=dropped;dropped=0;
            if(lost>0){
                long now=System.currentTimeMillis();long seq=Math.max(last+1,now*1000);last=seq;
                queue.addLast(now+"\t"+seq+"\tjournal.drop\t"+lost+"\t0\t0");
            }
            bytes=(String.join("\n",queue)+"\n").getBytes(StandardCharsets.UTF_8);
            queue.clear();
        }
        try{
            if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("journal directory");
            if(current.length()+bytes.length>FILE_LIMIT){
                Files.deleteIfExists(previous.toPath());
                if(current.isFile())Files.move(current.toPath(),previous.toPath());
            }
            try(OutputStream out=new FileOutputStream(current,true)){out.write(bytes);}
        }catch(IOException failure){
            // The write may be partial. Count possible lost rows, rather than
            // replaying an ambiguous batch or growing the bounded queue.
            synchronized(this){dropped+=lost+size;}
            throw failure;
        }
    }
    public List<String> after(long seq,int count)throws IOException{
        if(count<=0)return Collections.emptyList();
        synchronized(diskLock){
            flushLocked();List<String> rows=new ArrayList<>();
            for(File f:new File[]{previous,current}){
                if(!f.isFile()||f.length()>FILE_LIMIT)continue;
                try(BufferedReader reader=new BufferedReader(new InputStreamReader(new FileInputStream(f),StandardCharsets.UTF_8))){
                    for(String row;(row=reader.readLine())!=null;){
                        if(!valid(row))continue;
                        if(sequence(row)>seq){rows.add(row);if(rows.size()>=count)return rows;}
                    }
                }
            }
            return rows;
        }
    }
    public static long sequence(String row){try{return Long.parseLong(row.split("\t",3)[1]);}catch(Exception e){return -1;}}
    public static boolean valid(String row){
        if(row==null||row.length()>180)return false;
        String[] s=row.split("\t",-1);if(s.length!=6||!code(s[2]))return false;
        try{
            for(int i:new int[]{0,1,3,4,5})Long.parseLong(s[i]);
            long time=Long.parseLong(s[0]),seq=Long.parseLong(s[1]);
            return time>0&&time<4000000000000L&&seq>0;
        }catch(NumberFormatException e){return false;}
    }
    public String snapshot()throws IOException{return String.join("\n",after(0,20000));}
    private static final int PULSE_LIMIT=64*1024;
    private static final class Tail{
        final String text;final boolean cut;
        Tail(String text,boolean cut){this.text=text;this.cut=cut;}
    }
    private static Tail suffix(File file,int max)throws IOException{
        if(!file.isFile())return new Tail("",false);
        try(RandomAccessFile in=new RandomAccessFile(file,"r")){
            long len=in.length();
            if(len>FILE_LIMIT)return new Tail("",true);
            if(max<=0)return new Tail("",len>0);
            int n=(int)Math.min(len,max);long start=len-n;
            byte[] b=new byte[n];in.seek(start);in.readFully(b);
            int from=0;if(start>0){while(from<n&&b[from]!='\n')from++;if(from<n)from++;}
            return new Tail(new String(b,from,n-from,StandardCharsets.UTF_8),start>0);
        }
    }
    private static Tail tailPair(File old,File current)throws IOException{
        // At most 64 KiB total per origin. Read the latest ring first.
        Tail recent=suffix(current,PULSE_LIMIT);
        int bytes=recent.text.getBytes(StandardCharsets.UTF_8).length;
        Tail earlier=recent.cut?new Tail("",true):suffix(old,Math.max(0,PULSE_LIMIT-bytes-1));
        return new Tail(earlier.text+(earlier.text.isEmpty()?"":"\n")+recent.text,recent.cut||earlier.cut);
    }
    private static synchronized Tail remoteTail(File folder)throws IOException{
        return tailPair(new File(folder,"tv.old.tsv"),new File(folder,"tv.tsv"));
    }
    /** Called only by manual Pulse inspection, never a periodic poll. */
    public String pulseSnapshot()throws IOException{
        Tail phone;
        synchronized(diskLock){flushLocked();phone=tailPair(previous,current);}
        Tail tv=remoteTail(dir);
        return (phone.cut?"PHONE_CUT":"PHONE")+"\n"+phone.text+"\n"+(tv.cut?"TV_CUT":"TV")+"\n"+tv.text;
    }

    // TV rows are accepted only after authentication and schema validation.
    // Store in a separate ring with anonymized slot number, no device address.
    public static synchronized void appendRemote(File files,int slot,List<String> rows)throws IOException{
        if(slot<1||slot>128||rows.size()>128)throw new IOException("invalid batch");
        StringBuilder data=new StringBuilder();long received=System.currentTimeMillis();
        for(String row:rows){
            if(!valid(row)||!(row.split("\t")[2].startsWith("tv.")||row.split("\t")[2].equals("journal.drop")))throw new IOException("invalid event");
            data.append(slot).append('\t').append(received).append('\t').append(row).append('\n');
        }
        File folder=new File(files,"node01-diagnostics");
        if(!folder.isDirectory()&&!folder.mkdirs())throw new IOException("journal directory");
        File now=new File(folder,"tv.tsv"),old=new File(folder,"tv.old.tsv");
        byte[] bytes=data.toString().getBytes(StandardCharsets.UTF_8);
        if(now.length()+bytes.length>FILE_LIMIT){
            Files.deleteIfExists(old.toPath());if(now.isFile())Files.move(now.toPath(),old.toPath());
        }
        try(OutputStream out=new FileOutputStream(now,true)){out.write(bytes);}
    }
    public static synchronized String remoteSnapshot(File files)throws IOException{
        File folder=new File(files,"node01-diagnostics");StringBuilder out=new StringBuilder();
        Set<String> seen=new HashSet<>();
        for(File f:new File[]{new File(folder,"tv.old.tsv"),new File(folder,"tv.tsv")}){
            if(!f.isFile()||f.length()>FILE_LIMIT)continue;
            try(BufferedReader reader=new BufferedReader(new InputStreamReader(new FileInputStream(f),StandardCharsets.UTF_8))){
                for(String row;(row=reader.readLine())!=null;){
                    int idx=row.indexOf('\t'),second=row.indexOf('\t',idx+1);if(idx<1||second<idx+1||!valid(row.substring(second+1)))continue;
                    // Retry after a lost ACK can repeat a batch; omit duplicates from export.
                    if(seen.add(row.substring(0,idx)+"\t"+row.substring(second+1)))out.append(row).append('\n');
                }
            }
        }return out.toString();
    }
}
