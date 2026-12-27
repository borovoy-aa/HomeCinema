package dev.hck.tv;

import android.media.MediaDataSource;
import java.io.IOException;
import org.json.JSONObject;

/** Native MediaPlayer data source pinned to a single authorized server
 * session. The framework reads on its media worker, no WebView or proxy. */
final class TvPlaybackDataSource extends MediaDataSource {
    private final PlaybackReadCache cache;
    TvPlaybackDataSource(Link link,JSONObject binding,int revision,String session,long size)throws Exception{
        Link.PlaybackLink transport=link.new PlaybackLink(binding,revision,session,size);
        cache=new PlaybackReadCache(size,transport,transport::currentBinding);
    }
    @Override public long getSize()throws IOException{return cache.size();}
    @Override public int readAt(long position,byte[] buffer,int offset,int size)throws IOException{
        return cache.readAt(position,buffer,offset,size);
    }
    @Override public void close(){cache.close();}
}
