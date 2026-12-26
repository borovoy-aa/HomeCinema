package dev.hck.tv;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Two slots per local page. Raw gateway credentials never enter WebView.
 * A local handle is consumed before any I/O and cannot be reused. */
final class SearchMoreWindow {
    private final LongSupplier now;
    private final List<Slot> slots=new ArrayList<>(2);
    private final SecureRandom random=new SecureRandom();
    private String group="";
    SearchMoreWindow(){this(System::nanoTime);}
    SearchMoreWindow(LongSupplier now){this.now=now;}
    static final class Slot {
        final String group,scope;
        final long started;
        private String handle="",remote="";
        Slot(String group,String scope,long started){this.group=group;this.scope=scope;this.started=started;}
    }
    static final class Claim {
        final Slot slot;
        final String remote;
        Claim(Slot slot,String remote){this.slot=slot;this.remote=remote;}
    }
    synchronized Slot begin(String group,String scope){
        if(!validToken(group)||scope.isEmpty())return null;
        if(!this.group.equals(group)){clear();this.group=group;}
        prune(scope);
        if(slots.size()>=2)return null;
        Slot slot=new Slot(group,scope,now.getAsLong());slots.add(slot);return slot;
    }
    synchronized boolean current(Slot slot,String scope){
        prune(scope);
        return slot!=null&&slots.contains(slot)&&group.equals(slot.group)&&slot.scope.equals(scope);
    }
    synchronized String offer(Slot slot,String scope,String remote){
        if(!current(slot,scope)||!validToken(remote)){discard(slot);return "";}
        byte[] raw=new byte[16];random.nextBytes(raw);
        StringBuilder text=new StringBuilder(32);
        for(byte b:raw){text.append(Character.forDigit((b>>>4)&15,16));text.append(Character.forDigit(b&15,16));}
        slot.handle=text.toString();slot.remote=remote;return slot.handle;
    }
    synchronized Claim take(String group,String scope,String handle){
        prune(scope);
        if(!this.group.equals(group)||!validToken(handle))return null;
        for(Slot slot:slots)if(slot.handle.equals(handle)&&validToken(slot.remote)){
            String remote=slot.remote;slot.handle="";slot.remote="";
            return new Claim(slot,remote);
        }
        return null;
    }
    synchronized void discard(Slot slot){
        if(slot!=null){slot.remote="";slot.handle="";slots.remove(slot);}
    }
    synchronized void cancel(String expectedGroup){if(validToken(expectedGroup)&&group.equals(expectedGroup))clear();}
    synchronized void clear(){
        for(Slot slot:new ArrayList<>(slots))discard(slot);
        group="";
    }
    private void prune(String scope){
        long time=now.getAsLong();
        for(Slot slot:new ArrayList<>(slots))if(!scope.equals(slot.scope)||time-slot.started>=TimeUnit.SECONDS.toNanos(60))discard(slot);
    }
    static boolean validToken(String s){return s!=null&&s.matches("[a-f0-9]{32}");}
}
