package dev.hck.homecinema;

import java.io.*;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.function.LongSupplier;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/** Single local casting relay. No files, no recording, max one 512 KiB chunk in memory.
 * PC requests byte ranges; sender reads the selected local File only on demand. */
final class PanelCast {
    static final int CHUNK=512*1024;
    static final long MAX_FILE=20L*1024*1024*1024;
    private final PanelSessions sessions;
    private final LongSupplier clock;
    private final SecureRandom random=new SecureRandom();
    private PanelSessions.Session receiver,sender;
    private String code,type;
    private long expires,size,nextId,receiverSeen,senderSeen;
    private int attempts;
    private Stream active;
    private Request pending;
    private static final class Request {
        final long id,offset; final int length;
        byte[] bytes;
        Request(long id,long offset,int length){this.id=id;this.offset=offset;this.length=length;}
    }
    PanelCast(PanelSessions sessions){this(sessions,System::nanoTime);}
    PanelCast(PanelSessions sessions,LongSupplier clock){this.sessions=sessions;this.clock=clock;}
    private boolean valid(){
        if(receiver==null)return false;
        if(clock.getAsLong()-expires>=0||!sessions.stillActive(receiver)||sender!=null&&(!sessions.stillActive(sender)||clock.getAsLong()-senderSeen>TimeUnit.SECONDS.toNanos(20)||clock.getAsLong()-receiverSeen>TimeUnit.SECONDS.toNanos(20))){cancel();return false;}
        return true;
    }
    synchronized void expire(){valid();}
    synchronized void cancel(){
        if(active!=null){active.closed=true;active.buffer=null;if(active.abort!=null)active.abort.run();}
        receiver=null;sender=null;code=null;type=null;size=0;active=null;pending=null;
        notifyAll();
    }
    synchronized void cancelFor(PanelSessions.Session session){if(session==receiver||session==sender)cancel();}
    synchronized JSONObject create(PanelSessions.Session session)throws Exception{
        if(!session.admin||valid())return null;
        receiver=session;receiverSeen=clock.getAsLong();code=String.format(Locale.ROOT,"%08d",random.nextInt(100000000));attempts=0;
        expires=clock.getAsLong()+TimeUnit.MINUTES.toNanos(2);
        return new JSONObject().put("code",code).put("role","receiver");
    }
    synchronized JSONObject join(PanelSessions.Session session,String offered,long bytes,String mime)throws Exception{
        if(!session.admin||!valid()||session==receiver||sender!=null)return null;
        if(++attempts>5||!code.equals(offered)){if(attempts>=5)cancel();return null;}
        if(bytes<=0||bytes>MAX_FILE||!("video/mp4".equals(mime)||"video/webm".equals(mime)||"video/quicktime".equals(mime)))return null;
        sender=session;senderSeen=receiverSeen=clock.getAsLong();size=bytes;type=mime;code=null;expires=clock.getAsLong()+TimeUnit.MINUTES.toNanos(45);
        return new JSONObject().put("role","sender");
    }
    synchronized JSONObject status(PanelSessions.Session session)throws Exception{
        if(!valid())return new JSONObject().put("state","idle");
        if(session!=receiver&&session!=sender)return new JSONObject().put("state","busy");
        if(session==receiver)receiverSeen=clock.getAsLong();else senderSeen=clock.getAsLong();
        JSONObject out=new JSONObject().put("state",sender==null?"waiting":"ready").put("role",session==receiver?"receiver":"sender");
        if(session==receiver&&sender!=null)out.put("type",type);
        if(session==sender&&pending!=null&&pending.bytes==null)out.put("id",pending.id).put("offset",pending.offset).put("length",pending.length);
        return out;
    }
    synchronized boolean accept(PanelSessions.Session session,long id,byte[] data){
        if(!valid()||session!=sender||pending==null||pending.id!=id||pending.bytes!=null||data.length!=pending.length)return false;
        pending.bytes=data;notifyAll();return true;
    }
    synchronized boolean senderAuthorized(PanelSessions.Session session){return valid()&&session==sender;}
    synchronized int expected(PanelSessions.Session session,long id){
        return valid()&&session==sender&&pending!=null&&pending.id==id&&pending.bytes==null?pending.length:-1;
    }
    static final class Open {
        final long start,end,total; final String type; final InputStream stream; final boolean partial;
        Open(long start,long end,long total,String type,InputStream stream,boolean partial){this.start=start;this.end=end;this.total=total;this.type=type;this.stream=stream;this.partial=partial;}
    }
    synchronized Open open(PanelSessions.Session session,String range){return open(session,range,null);}
    synchronized Open open(PanelSessions.Session session,String range,Runnable abort){
        if(!valid()||session!=receiver||sender==null||active!=null)return null;
        long start=0,end=size-1;boolean partial=range!=null;
        if(partial){
            if(!range.matches("bytes=[0-9]{1,12}-[0-9]{0,12}"))return null;
            String[] v=range.substring(6).split("-",-1);
            try{start=Long.parseLong(v[0]);if(!v[1].isEmpty())end=Math.min(end,Long.parseLong(v[1]));}catch(NumberFormatException e){return null;}
        }
        if(start<0||start>=size||end<start)return null;
        active=new Stream(start,end,abort);return new Open(start,end,size,type,active,partial);
    }
    private final class Stream extends InputStream {
        private long offset,end; private boolean closed;
        private byte[] buffer; private int position; private final Runnable abort;
        Stream(long start,long end,Runnable abort){offset=start;this.end=end;this.abort=abort;}
        @Override public int read()throws IOException{byte[] one=new byte[1];return read(one,0,1)<0?-1:one[0]&255;}
        @Override public int read(byte[] target,int off,int len)throws IOException{
            if(len==0)return 0;
            synchronized(PanelCast.this){
                if(closed||!valid()||active!=this)throw new IOException("cast stopped");
                if(offset>end)return -1;
                if(buffer==null||position==buffer.length){
                    buffer=null;position=0;
                    Request req=new Request(++nextId,offset,(int)Math.min(CHUNK,end-offset+1));
                    pending=req;
                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
                    while(req.bytes==null){
                        if(closed||!valid()||active!=this)throw new IOException("cast stopped");
                        long wait=deadline-System.nanoTime();
                        if(wait<=0){cancel();throw new IOException("cast timed out");}
                        try{PanelCast.this.wait(Math.max(1,Math.min(250,TimeUnit.NANOSECONDS.toMillis(wait))));}
                        catch(InterruptedException e){Thread.currentThread().interrupt();close();throw new IOException("cast interrupted");}
                    }
                    if(closed||!valid()||active!=this)throw new IOException("cast stopped");
                    buffer=req.bytes;pending=null;
                }
                int count=Math.min(len,buffer.length-position);
                System.arraycopy(buffer,position,target,off,count);position+=count;offset+=count;
                return count;
            }
        }
        @Override public void close(){
            synchronized(PanelCast.this){closed=true;buffer=null;if(active==this){active=null;pending=null;}PanelCast.this.notifyAll();}
        }
    }
}
