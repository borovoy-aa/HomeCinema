package dev.hck.homecinema;

import java.util.*;

/** Bounded local resume metadata. No names, paths, media URLs, network or
 * automatic playback. Persist only after the separate owner opt-in. */
final class PlaybackHistory {
    static final int MAX=32,MAX_TEXT=4096;
    static final long TTL=90L*24*60*60*1000, CHECKPOINT=60000;
    static final long MAX_DURATION=86400000;
    static final class Position {
        final long position,duration,at;
        Position(long position,long duration,long at){this.position=position;this.duration=duration;this.at=at;}
    }
    private final LinkedHashMap<String,Position> rows=new LinkedHashMap<>();
    private static boolean id(String id){return id!=null&&id.matches("[0-9a-f]{64}");}
    private static boolean validTime(long now,long at){return now>=0&&at>=0&&at<=now&&now-at<=TTL;}
    private static boolean validPosition(long position,long duration){
        return duration>0&&duration<=MAX_DURATION&&position>=1000&&position<duration&&duration-position>5000;
    }
    private void expire(long now){rows.values().removeIf(p->!validTime(now,p.at));}
    synchronized Position find(String key,long now){
        expire(now);return id(key)?rows.get(key):null;
    }
    /** Frequent playing heartbeats are deliberately not all disk writes.
     * Pause and exit are immediate, a completed video is removed. */
    synchronized boolean record(String key,long position,long duration,String event,long now){
        if(!id(key)||now<0||duration<=0||duration>MAX_DURATION||position<0||position>duration||
            event==null||!event.matches("playing|paused|ended"))return false;
        expire(now);Position prior=rows.get(key);
        if(position<1000||duration-position<=5000){
            // Do not erase a resume merely because a new video is starting or
            // a transient frame reports position zero. Ended near end clears.
            if(event.equals("ended")&&duration-position<=5000)return rows.remove(key)!=null;
            return false;
        }
        if(!validPosition(position,duration))return false;
        if(prior!=null&&event.equals("playing")&&now-prior.at<CHECKPOINT)return false;
        if(prior!=null&&prior.position==position&&prior.duration==duration&&now-prior.at<CHECKPOINT)return false;
        rows.remove(key);
        rows.put(key,new Position(position,duration,now));
        while(rows.size()>MAX)rows.remove(rows.keySet().iterator().next());
        return true;
    }
    synchronized boolean remove(String key){return id(key)&&rows.remove(key)!=null;}
    synchronized void clear(){rows.clear();}
    synchronized int count(long now){expire(now);return rows.size();}
    synchronized String encode(long now){
        expire(now);StringBuilder out=new StringBuilder();
        for(Map.Entry<String,Position> row:rows.entrySet()){
            Position p=row.getValue();
            out.append(row.getKey()).append(':').append(p.position).append(':').append(p.duration).append(':').append(p.at).append('\n');
        }
        return out.toString();
    }
    static PlaybackHistory decode(String encoded,long now){
        PlaybackHistory result=new PlaybackHistory();
        if(encoded==null||encoded.length()>MAX_TEXT||now<0)return result;
        String[] rows=encoded.split("\n",-1);
        if(rows.length>MAX+1)return result;
        for(String row:rows){
            if(row.isEmpty())continue;
            String[] parts=row.split(":",-1);
            if(parts.length!=4||!id(parts[0])||!parts[1].matches("[0-9]{1,9}")||
                !parts[2].matches("[0-9]{1,9}")||!parts[3].matches("[0-9]{1,19}"))return new PlaybackHistory();
            try{
                long pos=Long.parseLong(parts[1]),duration=Long.parseLong(parts[2]),at=Long.parseLong(parts[3]);
                if(!validPosition(pos,duration)||result.rows.containsKey(parts[0]))return new PlaybackHistory();
                if(validTime(now,at))result.rows.put(parts[0],new Position(pos,duration,at));
            }catch(NumberFormatException bad){return new PlaybackHistory();}
        }
        return result;
    }
}
