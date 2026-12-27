package dev.hck.diag;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Per-player useful HTTPS transfer windows. No background timer, probes or
 * test bytes. The caller adds only exact completed full media ranges. */
public final class RangeRateMeter {
    public static final long FRESH_MS=60000,MIN_ACTIVE_MS=1000,MAX_WALL_MS=10000,MAX_GAP_MS=1000;
    private static final int FULL_RANGE=512*1024,MAX_WINDOWS=3;
    private static final class Window {
        final long first,last,bytes,active;
        Window(long first,long last,long bytes,long active){this.first=first;this.last=last;this.bytes=bytes;this.active=active;}
    }
    private final ArrayDeque<Window> finished=new ArrayDeque<>();
    private long first=-1,last=-1,bytes,active;
    private void resetPartial(){first=last=-1;bytes=active=0;}
    public synchronized void complete(int count,long start,long end){
        if(count!=FULL_RANGE||start<0||end<=start||end-start>MAX_WALL_MS)return;
        if(last>=0&&start<last){
            // Clock/order regression means these intervals are incomparable.
            resetPartial();finished.clear();
        }
        if(first>=0&&(start-last>MAX_GAP_MS||end-first>MAX_WALL_MS))resetPartial();
        if(first<0)first=start;
        last=end;bytes+=count;active+=end-start;
        if(active>=MIN_ACTIVE_MS){
            finished.addLast(new Window(first,last,bytes,active));
            while(finished.size()>MAX_WINDOWS)finished.removeFirst();
            resetPartial();
        }
    }
    /** Ages relative to report; no device wall-clock or session tokens in the
     * header. Server independently validates freshness and non-overlap. */
    public synchronized String snapshot(long now){
        if(now<0)return "";
        finished.removeIf(w->now<w.last||now-w.last>FRESH_MS);
        List<String> values=new ArrayList<>();
        for(Window window:finished){
            if(now-window.first>FRESH_MS+MAX_WALL_MS)continue;
            values.add(window.bytes+":"+window.active+":"+(now-window.first)+":"+(now-window.last));
        }
        return String.join(",",values);
    }
}
