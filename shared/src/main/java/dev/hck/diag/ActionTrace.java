package dev.hck.diag;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/** Numeric, one-shot operation correlation. A returned callback is not proof
 * of rendering, playback, delivery, or a successful downstream device action. */
public final class ActionTrace {
    public enum Channel {
        PHONE_ACTION("phone.action_begin","phone.action_end"),
        PHONE_CALL("phone.call_begin","phone.call_end"),
        TV_ACTION("tv.action_begin","tv.action_end"),
        TV_REQUEST("tv.call_begin","tv.call_end"),
        PANEL("phone.panel_begin","phone.panel_end");
        final String begin,end;
        Channel(String begin,String end){this.begin=begin;this.end=end;}
    }
    public static final int RETURNED=1,ERROR=2,CANCELLED=3,REJECTED=4,NOT_IMPLEMENTED=5,OBSERVED=6,UNOBSERVED=7,HANDLED=8,IGNORED=9;
    public interface Sink {void log(String code,long a,long b,long c);}
    private static final AtomicLong ids=new AtomicLong(ThreadLocalRandom.current().nextLong(1,1L<<45));
    private final Sink sink;private final Channel channel;private final long started;private final LongSupplier clock;
    private final AtomicBoolean ended=new AtomicBoolean();
    public final long id;
    private ActionTrace(Sink sink,Channel channel,int operation,long context,LongSupplier clock){
        this.sink=sink;this.channel=channel;this.clock=clock;started=clock.getAsLong();id=ids.incrementAndGet();
        safeLog(channel.begin,id,operation,Math.max(0,context));
    }
    public static ActionTrace begin(Sink sink,Channel channel,int operation,long context){
        return begin(sink,channel,operation,context,System::nanoTime);
    }
    static ActionTrace begin(Sink sink,Channel channel,int operation,long context,LongSupplier clock){
        if(operation<0||operation>4096)throw new IllegalArgumentException("operation");
        return new ActionTrace(sink,channel,operation,context,clock);
    }
    private void safeLog(String code,long a,long b,long c){try{sink.log(code,a,b,c);}catch(RuntimeException ignored){}}
    public void target(int slot){if(channel==Channel.PHONE_CALL&&slot>=1&&slot<=128)safeLog("phone.call_target",id,slot,0);}
    public long ageMs(){return Math.max(0,(clock.getAsLong()-started)/1000000);}
    public void end(int result){
        if(!ended.compareAndSet(false,true))return;
        if(!(result>=RETURNED&&result<=IGNORED||result>=100&&result<=599))result=ERROR;
        safeLog(channel.end,id,result,Math.min(86400000,ageMs()));
    }
}
