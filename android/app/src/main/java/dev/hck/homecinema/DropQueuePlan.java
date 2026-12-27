package dev.hck.homecinema;

import java.security.SecureRandom;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.function.BooleanSupplier;

/** In-memory authorization state for the separate, phone-approved multi-file
 * inbox. No I/O, no timers, no access to the original single-file consent. */
final class DropQueuePlan {
    static final int MAX_ITEMS=10;
    static final long MAX_BYTES=8L*1024*1024*1024, RESERVE=512L*1024*1024;
    static final long APPROVAL_MS=120_000, READY_MS=2*60*60*1000L, TICKET_MS=45_000;
    enum Status { PENDING, READY, RECEIVING, DONE, FAILED, CANCELLED }
    static final class Entry {
        final String name, mime; final long bytes;
        Entry(String name,String mime,long bytes){this.name=name;this.mime=mime;this.bytes=bytes;}
    }
    static final class Grant {
        final String token, sha256; final int index; final Entry entry;
        Grant(String token,int index,Entry entry,String sha256){this.token=token;this.index=index;this.entry=entry;this.sha256=sha256;}
    }
    final String id;
    final List<Entry> manifest;
    final long bytes;
    private final String session;
    private final LongSupplier clock,space;
    private final SecureRandom random=new SecureRandom();
    private final Status[] states;
    private long deadline;
    private boolean approved,closed;
    private Grant grant;
    private long grantUntil;
    private int active=-1;
    private Grant activeGrant;

    DropQueuePlan(String session,List<Entry> input,LongSupplier clock,LongSupplier space){
        if(session==null||session.isEmpty()||input==null||input.isEmpty()||input.size()>MAX_ITEMS)
            throw new IllegalArgumentException("manifest");
        this.session=session;this.clock=clock;this.space=space;
        List<Entry> entries=new ArrayList<>();
        Set<String> names=new HashSet<>();
        long total=0;
        for(Entry entry:input){
            if(entry==null||!NodeDrop.validName(entry.name)||!Objects.equals(entry.mime,NodeDrop.mime(entry.name))
                ||entry.bytes<16||entry.bytes>MAX_BYTES-total
                ||!names.add(entry.name.toLowerCase(Locale.ROOT)))throw new IllegalArgumentException("entry");
            total+=entry.bytes;entries.add(entry);
        }
        if(total>capacity(space.getAsLong()))throw new IllegalArgumentException("space");
        manifest=Collections.unmodifiableList(entries);bytes=total;states=new Status[entries.size()];
        Arrays.fill(states,Status.PENDING);deadline=clock.getAsLong()+APPROVAL_MS;id=token();
    }
    static long capacity(long free){return free<=RESERVE?0:Math.min(MAX_BYTES,free-RESERVE);}
    private String token(){byte[] b=new byte[32];random.nextBytes(b);return Base64.getUrlEncoder().withoutPadding().encodeToString(b);}
    private boolean current(String session){return !closed&&this.session.equals(session)&&clock.getAsLong()<deadline;}
    /** Owner confirms this immutable manifest ID, not a client-provided copy. */
    synchronized boolean approve(String exactId,boolean confirmed){
        if(closed||approved||!confirmed||!id.equals(exactId)||clock.getAsLong()>=deadline||bytes>capacity(space.getAsLong()))return false;
        approved=true;Arrays.fill(states,Status.READY);deadline=clock.getAsLong()+READY_MS;return true;
    }
    synchronized Grant prepare(String browser,int index,String name,String mime,long count,String sha256){
        if(!current(browser)||!approved||active!=-1||index<0||index>=states.length||states[index]!=Status.READY)return null;
        if(grant!=null&&clock.getAsLong()<grantUntil)return null;
        grant=null;
        Entry entry=manifest.get(index);
        if(!entry.name.equals(name)||!entry.mime.equals(mime)||entry.bytes!=count||
            sha256==null||!sha256.matches("[a-f0-9]{64}")||count>capacity(space.getAsLong()))return null;
        // Do not start another item until the preceding items finished or were cancelled.
        for(int i=0;i<index;i++)if(states[i]!=Status.DONE&&states[i]!=Status.CANCELLED)return null;
        grant=new Grant(token(),index,entry,sha256);grantUntil=clock.getAsLong()+TICKET_MS;return grant;
    }
    synchronized Grant claim(String browser,String token,long count){
        if(!current(browser)||!approved||active!=-1||grant==null||clock.getAsLong()>=grantUntil||
            !grant.token.equals(token)||grant.entry.bytes!=count||count>capacity(space.getAsLong()))return null;
        Grant result=grant;grant=null;activeGrant=result;active=result.index;states[active]=Status.RECEIVING;return result;
    }
    /** The writer publishes with a tiny atomic, no-overwrite operation under
     * the same lock as cancellation. Never perform bulk I/O in this callback. */
    synchronized boolean commit(Grant expected,BooleanSupplier publish){
        if(expected==null||expected!=activeGrant||active<0||states[active]!=Status.RECEIVING)return false;
        if(!publish.getAsBoolean())return false;
        int index=active;active=-1;activeGrant=null;states[index]=Status.DONE;return true;
    }
    /** Release the active slot only when the writer actually finishes cleanup.
     * A cancellation therefore cannot race the next file's temporary write. */
    synchronized boolean failed(Grant expected){
        if(expected==null||expected!=activeGrant||active<0)return false;
        int index=active;active=-1;activeGrant=null;
        if(states[index]==Status.RECEIVING)states[index]=Status.FAILED;
        return true;
    }
    synchronized boolean writing(Grant expected){
        return expected!=null&&expected==activeGrant&&active>=0&&states[active]==Status.RECEIVING;
    }
    synchronized boolean retry(String browser,int index){
        if(!current(browser)||!approved||active!=-1||index<0||index>=states.length||states[index]!=Status.FAILED)return false;
        if(manifest.get(index).bytes>capacity(space.getAsLong()))return false;
        states[index]=Status.READY;return true;
    }
    /** Returning true for the active element means the outer owner must abort
     * the stream and delete only its temporary file. Completed items survive. */
    synchronized boolean cancelItem(int index){
        if(!approved||index<0||index>=states.length||states[index]==Status.DONE||states[index]==Status.CANCELLED)return false;
        if(grant!=null&&grant.index==index)grant=null;
        // Keep active occupied until the writer acknowledges cleanup.
        states[index]=Status.CANCELLED;return true;
    }
    synchronized void cancelAll(){
        closed=true;grant=null;
        for(int i=0;i<states.length;i++)if(states[i]!=Status.DONE)states[i]=Status.CANCELLED;
    }
    synchronized boolean expired(){return closed||clock.getAsLong()>=deadline;}
    synchronized boolean approved(){return approved;}
    synchronized boolean finished(){
        for(Status state:states)if(state!=Status.DONE&&state!=Status.CANCELLED)return false;
        return true;
    }
    synchronized List<Status> snapshot(){return Collections.unmodifiableList(Arrays.asList(states.clone()));}
}
