package dev.hck.homecinema;

import android.content.ContentResolver;
import android.media.MediaDataSource;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.*;

/** Explicit local-only metadata inspection. MediaExtractor reads through an
 * ordinary local file descriptor with a small read/time/callback budget. It does
 * not decode, seek frames, generate thumbnails, retain URIs or open URLs. */
final class LocalMediaProbe {
    private LocalMediaProbe(){}
    static Map<String,Object> inspect(ContentResolver resolver,Uri uri,CancellationSignal cancel){
        MediaDoctor.Budget budget=new MediaDoctor.Budget();
        try(ParcelFileDescriptor pfd=resolver.openFileDescriptor(uri,"r",cancel)){
            if(pfd==null||pfd.getStatSize()<=0)return MediaDoctor.status("unavailable");
            // Duplicate ownership: the stream may be closed by the media
            // framework; the original PFD still has its own try-with-resources.
            long bytes=pfd.getStatSize();
            try(Source source=new Source(new ParcelFileDescriptor.AutoCloseInputStream(
                    ParcelFileDescriptor.dup(pfd.getFileDescriptor())),bytes,budget,cancel)){
                MediaExtractor extractor=new MediaExtractor();
                try{
                    cancel.throwIfCanceled();budget.check();
                    extractor.setDataSource(source);
                    budget.check();cancel.throwIfCanceled();
                    int count=extractor.getTrackCount();
                    if(count<=0)return MediaDoctor.status("unavailable");
                    List<MediaDoctor.Track> tracks=new ArrayList<>();
                    boolean truncated=count>MediaDoctor.MAX_TRACKS;
                    for(int i=0;i<Math.min(count,MediaDoctor.MAX_TRACKS);i++){
                        cancel.throwIfCanceled();budget.check();
                        try{
                            MediaFormat format=extractor.getTrackFormat(i);
                            tracks.add(new MediaDoctor.Track(format.getString(MediaFormat.KEY_MIME),
                                integer(format,MediaFormat.KEY_WIDTH),integer(format,MediaFormat.KEY_HEIGHT),
                                integer(format,MediaFormat.KEY_CHANNEL_COUNT),integer(format,MediaFormat.KEY_SAMPLE_RATE),
                                frameRate(format),number(format,MediaFormat.KEY_DURATION)));
                        }catch(RuntimeException unsupported){truncated=true;}
                    }
                    budget.check();cancel.throwIfCanceled();
                    return MediaDoctor.describe(tracks,bytes,truncated);
                }finally{extractor.release();}
            }
        }catch(IOException|RuntimeException unavailable){
            return MediaDoctor.status(budget.exhausted()||cancel.isCanceled()?"limited":"unavailable");
        }
    }
    private static int integer(MediaFormat format,String key){
        try{return format.getInteger(key);}catch(RuntimeException absent){return 0;}
    }
    private static long number(MediaFormat format,String key){
        try{return format.getLong(key);}catch(RuntimeException absent){return 0;}
    }
    private static double frameRate(MediaFormat format){
        try{return format.getFloat(MediaFormat.KEY_FRAME_RATE);}catch(RuntimeException absent){
            return integer(format,MediaFormat.KEY_FRAME_RATE);
        }
    }
    /** All reads are positional and local: no unchecked offsets, partial
     * unbounded loops or allocation based on the file's own metadata. */
    private static final class Source extends MediaDataSource {
        private final ParcelFileDescriptor.AutoCloseInputStream stream;
        private final FileChannel channel;
        private final long bytes;
        private final MediaDoctor.Budget budget;
        private final CancellationSignal cancel;
        private boolean closed;
        Source(ParcelFileDescriptor.AutoCloseInputStream stream,long bytes,MediaDoctor.Budget budget,CancellationSignal cancel){
            this.stream=stream;channel=stream.getChannel();this.bytes=bytes;this.budget=budget;this.cancel=cancel;
        }
        private void check()throws IOException{
            if(closed)throw new IOException("Closed media source");
            if(cancel.isCanceled())throw new IOException("Cancelled inspection");
            budget.check();
        }
        @Override public synchronized long getSize()throws IOException{check();return bytes;}
        @Override public synchronized int readAt(long position,byte[] buffer,int offset,int size)throws IOException{
            check();
            if(position<0||buffer==null||offset<0||size<0||offset>buffer.length-size)throw new IOException("Invalid read");
            if(size==0){budget.reserve(0);return 0;}
            if(position>=bytes){budget.reserve(0);return -1;}
            int requested=(int)Math.min((long)size,bytes-position);
            budget.reserve(requested);
            int n=channel.read(ByteBuffer.wrap(buffer,offset,requested),position);
            check();
            if(n==0)throw new IOException("No local media data");
            return n;
        }
        @Override public synchronized void close()throws IOException{
            if(closed)return;
            closed=true;stream.close();
        }
    }
}
