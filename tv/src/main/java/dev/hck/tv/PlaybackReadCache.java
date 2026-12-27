package dev.hck.tv;
import java.io.IOException;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Bounded aligned range cache for native MediaDataSource. No Android,
 * network or player dependency; no speculation or background worker. */
final class PlaybackReadCache {
    static final int BLOCK=512*1024;
    interface Reader {
        byte[] range(long start,int count)throws IOException;
        void cancel();
    }
    private final long size;
    private final Reader reader;
    private final BooleanSupplier bindingCurrent;
    private volatile boolean closed;
    private byte[] page;
    private long pageStart=-1;
    PlaybackReadCache(long size,Reader reader,BooleanSupplier bindingCurrent){
        if(size<=0)throw new IllegalArgumentException();
        this.size=size;this.reader=Objects.requireNonNull(reader);this.bindingCurrent=Objects.requireNonNull(bindingCurrent);
    }
    long size()throws IOException{verify();return size;}
    private void verify()throws IOException{
        if(closed||!bindingCurrent.getAsBoolean())throw new IOException("Playback session ended");
    }
    synchronized int readAt(long position,byte[] destination,int offset,int count)throws IOException{
        Objects.requireNonNull(destination);
        if(position<0||offset<0||count<0||offset>destination.length-count)throw new IndexOutOfBoundsException();
        verify();if(count==0)return 0;if(position>=size)return -1;
        long start=position-position%BLOCK;
        if(page==null||start!=pageStart){
            page=null;pageStart=-1;
            int expected=(int)Math.min(BLOCK,size-start);
            byte[] bytes=reader.range(start,expected);
            verify();
            if(bytes==null||bytes.length!=expected)throw new IOException("Incomplete video range");
            page=bytes;pageStart=start;
        }
        int from=(int)(position-start),n=Math.min(page.length-from,count);
        System.arraycopy(page,from,destination,offset,n);return n;
    }
    void close(){
        closed=true;
        // May interrupt in-flight fetch without waiting on readAt's lock.
        reader.cancel();
        synchronized(this){page=null;pageStart=-1;}
    }
}
