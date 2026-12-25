package dev.hck.homecinema;

import org.json.JSONException;
import org.json.JSONObject;
import java.util.concurrent.atomic.AtomicLong;
import java.lang.ref.WeakReference;

/**
 * One immutable profile header for status/ACK/search and unchanged TV polls.
 * The exact saved String is the cache key, not the revision alone. Never
 * retain a projected JSONObject or share plugin arrays between TV requests.
 */
final class ProfileReadCache {
    private static final int MAX_CACHED_CHARS=3*1024*1024;
    static final class Header {
        final int revision,revisionOrUnknown;
        final boolean managedParser;
        Header(JSONObject profile){
            revision=profile.optInt("rev",0);
            revisionOrUnknown=profile.optInt("rev",-1);
            managedParser=profile.optBoolean("managedParser");
        }
    }
    private WeakReference<String> source=new WeakReference<>(null);
    private Header value;
    private boolean malformed;
    private long headerParses;
    private final AtomicLong fullParses=new AtomicLong();

    synchronized Header header(String raw)throws JSONException{
        String saved=source.get();
        if(raw!=null&&saved!=null&&(raw==saved||raw.equals(saved))){
            if(malformed)throw new JSONException("Invalid profile");
            return value;
        }
        // Reference only the bounded exact String already owned by preferences.
        // A replaced profile may be reclaimed immediately; no old plugin tree or text is retained.
        source.clear();value=null;malformed=false;
        boolean cache=raw!=null&&raw.length()<=MAX_CACHED_CHARS;
        ++headerParses;
        try{
            if(raw==null)throw new JSONException("Invalid profile");
            Header parsed=new Header(new JSONObject(raw));
            if(cache){source=new WeakReference<>(raw);value=parsed;}
            return parsed;
        }catch(JSONException bad){
            if(cache){source=new WeakReference<>(raw);malformed=true;}
            // Never cache or expose a parser exception containing a profile value.
            throw new JSONException("Invalid profile");
        }
    }
    JSONObject full(String raw)throws JSONException{
        fullParses.incrementAndGet();
        return new JSONObject(raw);
    }
    // Deterministic host/CI proof; no public API or log of profile contents.
    synchronized long headerParseCount(){return headerParses;}
    long fullParseCount(){return fullParses.get();}
}
