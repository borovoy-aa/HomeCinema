package dev.hck.homecinema;

public final class PlaybackHistoryTest{
    static String id(int n){return String.format("%064x",n);}
    public static void main(String[] args){
        PlaybackHistory h=new PlaybackHistory();long now=1000000;
        assert !h.record("private/path.mp4",10000,60000,"paused",now);
        assert !h.record(id(1),0,60000,"playing",now);
        assert h.record(id(1),15000,60000,"playing",now);
        assert !h.record(id(1),18000,60000,"playing",now+15000);
        assert h.find(id(1),now+15000).position==15000;
        assert h.record(id(1),19000,60000,"paused",now+20000);
        assert h.record(id(1),22000,60000,"ended",now+23000);
        assert h.find(id(1),now+23000).position==22000;
        assert !h.record(id(1),24000,60000,"failed",now+25000);
        String encoded=h.encode(now+25000);
        assert !encoded.contains("mp4")&&!encoded.contains("/");
        PlaybackHistory restored=PlaybackHistory.decode(encoded,now+25000);
        assert restored.find(id(1),now+25000).position==22000;
        assert restored.record(id(1),59000,60000,"ended",now+30000);
        assert restored.find(id(1),now+30000)==null;
        for(int i=0;i<40;i++)assert restored.record(id(i),2000,60000,"paused",now+40000+i);
        assert restored.count(now+40040)==PlaybackHistory.MAX&&restored.find(id(0),now+40040)==null;
        assert restored.remove(id(39));assert restored.count(now+40040)==31;
        assert restored.encode(now+40040).length()<PlaybackHistory.MAX_TEXT;
        assert PlaybackHistory.decode(restored.encode(now+40040),now+40040).count(now+40040)==31;
        assert PlaybackHistory.decode(encoded+"corrupt",now+25000).count(now+25000)==0;
        assert PlaybackHistory.decode(encoded,now-1).count(now-1)==0;
        assert PlaybackHistory.decode(encoded,now+PlaybackHistory.TTL+100000).count(now+PlaybackHistory.TTL+100000)==0;
        restored.clear();assert restored.encode(now+40040).isEmpty();
        System.out.println("Personal playback history: bounded private IDs, pause/exit checkpoints, persistence, expiry, no completed resume PASS");
    }
}
