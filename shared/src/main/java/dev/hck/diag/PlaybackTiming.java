package dev.hck.diag;

import java.util.ArrayDeque;

/** Session-local monotonic evidence. No timer, no decoder polling.
 * Buffering before first frame is startup, not a playback stall. */
public final class PlaybackTiming {
    private static final long MAX=86_400_000, WINDOW=60_000, STABLE=120_000;
    private final long started;
    private long last,first=-1,stalled=-1,stableSince=-1,total;
    private int count;
    private boolean playing;
    private final ArrayDeque<Long> recent=new ArrayDeque<>();
    public PlaybackTiming(long started){this.started=started;last=started;}
    private boolean update(long now){
        if(now<last||now-started>MAX)return false;last=now;
        while(!recent.isEmpty()&&now-recent.peekFirst()>WINDOW)recent.removeFirst();return true;
    }
    public void firstFrame(long now){
        if(!update(now)||first>=0)return;
        first=now-started;playing=true;stableSince=now;
    }
    public void bufferingStart(long now){
        if(!update(now)||first<0||!playing||stalled>=0)return;
        stalled=now;stableSince=-1;if(count<Integer.MAX_VALUE)count++;
        if(recent.size()>=64)recent.removeFirst();
        recent.addLast(now);
    }
    public void bufferingEnd(long now){
        if(!update(now)||stalled<0)return;
        endStall(now);if(playing)stableSince=now;
    }
    private void endStall(long now){
        if(stalled>=0){total=Math.min(MAX,total+now-stalled);stalled=-1;}
    }
    // Explicit user pause/seek cannot become a fictitious network stall.
    public void pause(long now){
        if(!update(now))return;endStall(now);playing=false;stableSince=-1;
    }
    public void resume(long now){
        if(!update(now)||first<0||playing)return;
        playing=true;stableSince=now;
    }
    public void seek(long now){pause(now);}
    public Snapshot snapshot(long now){
        if(!update(now))return Snapshot.unknown();
        long duration=Math.min(MAX,total+(stalled<0?0:now-stalled));
        long stability=playing&&stalled<0&&stableSince>=0?now-stableSince:0;
        return new Snapshot(first,count,duration,recent.size(),stability,stalled>=0,
            recent.size()>=2?"lower":stability>=STABLE?"stable":"none");
    }
    public static final class Snapshot{
        public final long firstFrameMs,stallMs,stableMs;
        public final int stallCount,recentStalls;
        public final boolean buffering;
        public final String advice;
        Snapshot(long first,int count,long duration,int recent,long stable,boolean buffering,String advice){
            firstFrameMs=first;stallCount=count;stallMs=duration;recentStalls=recent;stableMs=stable;this.buffering=buffering;this.advice=advice;
        }
        static Snapshot unknown(){return new Snapshot(-1,0,0,0,0,false,"none");}
        public String wire(){return firstFrameMs+":"+stallCount+":"+stallMs+":"+recentStalls+":"+stableMs+":"+(buffering?1:0);}
        public static Snapshot parse(String value){
            if(value==null||value.length()>96||!value.matches("-?[0-9]+:[0-9]+:[0-9]+:[0-9]+:[0-9]+:[01]"))return null;
            try{
                String[] p=value.split(":");long first=Long.parseLong(p[0]),duration=Long.parseLong(p[2]),stable=Long.parseLong(p[4]);
                int count=Integer.parseInt(p[1]),recent=Integer.parseInt(p[3]);boolean buffering=p[5].equals("1");
                if(first<-1||first>MAX||duration<0||duration>MAX||stable<0||stable>MAX||count<0||recent<0||recent>64||recent>count||
                    first<0&&(count!=0||duration!=0||stable!=0||buffering)||buffering&&stable!=0)return null;
                return new Snapshot(first,count,duration,recent,stable,buffering,recent>=2?"lower":stable>=STABLE?"stable":"none");
            }catch(NumberFormatException invalid){return null;}
        }
    }
}
