package dev.hck.homecinema;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.util.HashMap;
import dev.hck.diag.LanProbe;
import java.util.concurrent.TimeUnit;

// Session-local evidence only. A persisted ACK is never proof of live connectivity.
final class Presence {
    static final long TTL_MS=150000;
    private static final java.util.concurrent.atomic.AtomicLong GENERATIONS=new java.util.concurrent.atomic.AtomicLong();
    final long generation=GENERATIONS.incrementAndGet();
    private static final class Seen {
        final String key,ip;
        final long at,clientCode;
        Seen(String key,String ip,long at){this(key,ip,at,-1);}
        Seen(String key,String ip,long at,long clientCode){this.key=key;this.ip=ip;this.at=at;this.clientCode=clientCode;}
    }
    private final ConcurrentHashMap<String,Seen> seen=new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String,Seen> profiles=new ConcurrentHashMap<>();
    private static final class Ack {
        final String key,result;final int rev;final long at;
        Ack(String key,int rev,String result,long at){this.key=key;this.rev=rev;this.result=result;this.at=at;}
    }
    private final ConcurrentHashMap<String,Ack> acks=new ConcurrentHashMap<>();
    private static final class LanSample {
        final String key;
        final long sequence,received;
        final int bytes,transfer,setup;
        LanSample(String key,long sequence,int bytes,int transfer,int setup){
            this.key=key;this.sequence=sequence;this.bytes=bytes;this.transfer=transfer;this.setup=setup;received=System.currentTimeMillis();
        }
    }
    private final ConcurrentHashMap<String,LanSample> lan=new ConcurrentHashMap<>();
    void recordLan(String id,String key,String row){
        try{
            String[] f=row.split("\\t",-1);
            if(f.length!=6||!"tv.lan_test".equals(f[2]))return;
            long sequence=Long.parseLong(f[1]);
            int bytes=Integer.parseInt(f[3]),transfer=Integer.parseInt(f[4]),setup=Integer.parseInt(f[5]);
            if(sequence<=0||bytes!=LanProbe.BYTES||transfer<1||setup<0||transfer+((long)setup)>LanProbe.TIMEOUT_MS)return;
            lan.compute(id,(k,old)->old!=null&&old.key.equals(key)&&old.sequence>=sequence?old:new LanSample(key,sequence,bytes,transfer,setup));
        }catch(RuntimeException ignored){}
    }
    Map<String,Object> lanResult(String id,String key){
        LanSample s=lan.get(id);
        if(s==null||!s.key.equals(key))return null;
        Map<String,Object> out=new HashMap<>();
        out.put("mbps",s.bytes*8.0/(s.transfer*1000.0));out.put("transferMs",s.transfer);out.put("setupMs",s.setup);out.put("received",s.received);
        return out;
    }
    private final ConcurrentHashMap<String,PlaybackEvidence> playback=new ConcurrentHashMap<>();
    String startPlayback(String id,String key,int height){return startPlayback(id,key,height,0,0);}
    String startPlayback(String id,String key,int height,int revision,int epoch){
        return startPlayback(id,key,height,revision,epoch,false);
    }
    String startPlayback(String id,String key,int height,int revision,int epoch,boolean benchmark){
        if(!PlaybackEvidence.validHeight(height)||benchmark&&height!=360)return null;
        PlaybackEvidence sample=new PlaybackEvidence(key,height,now(),revision,epoch,benchmark);playback.put(id,sample);return sample.token;
    }
    PlaybackEvidence playbackAttempt(String id){return playback.get(id);}
    Map<String,Object> playbackResult(String id,String key){return playbackResult(id,key,0,0);}
    Map<String,Object> playbackResult(String id,String key,int revision,int epoch){
        PlaybackEvidence s=playback.get(id);return s==null||!s.context(revision,epoch)?null:s.snapshot(key,now());
    }
    private final ConcurrentHashMap<String,ContentPlaybackEvidence> contentPlayback=new ConcurrentHashMap<>();
    String startContent(String id,String key,int revision,int epoch,int engine,int format){
        if(revision<=0||epoch<=0||!dev.hck.diag.ContentPlaybackReport.route(engine,format))return null;
        ContentPlaybackEvidence sample=new ContentPlaybackEvidence(key,revision,epoch,engine,format,now());
        contentPlayback.put(id,sample);return sample.token;
    }
    ContentPlaybackEvidence contentAttempt(String id){return contentPlayback.get(id);}
    Map<String,Object> contentResult(String id,String key,int revision,int epoch){
        ContentPlaybackEvidence sample=contentPlayback.get(id);return sample==null?null:sample.snapshot(key,revision,epoch,now());
    }
    static long now(){return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());}
    void record(String id,String key,String ip){record(id,key,ip,null);}
    void record(String id,String key,String ip,String clientCode){
        long code=-1;
        if(clientCode!=null&&clientCode.matches("[1-9][0-9]{0,8}"))code=Long.parseLong(clientCode);
        long at=now();
        Seen next=new Seen(key,ip,at,code);
        ToolkitWatch w=toolkitWatch;
        if(w!=null&&w.id.equals(id)){
            recordToolkit(id,next);
        }else{
            seen.put(id,next);
            ProfileReceipt r=receipt;
            if(r!=null&&r.id.equals(id)&&(r.code!=code||!r.key.equals(key)||!r.peer.equals(ip))){
                invalidateToolkit(r,at);
            }
        }
    }
    static final class TvEvidence {
        final boolean gateway;final long ageMs,clientCode,ackAgeMs;
        final int expected,ackRevision;final String ackResult;
        TvEvidence(boolean gateway,long ageMs,long clientCode,int expected,int ackRevision,String ackResult,long ackAgeMs){
            this.gateway=gateway;this.ageMs=ageMs;this.clientCode=clientCode;
            this.expected=expected;this.ackRevision=ackRevision;this.ackResult=ackResult;this.ackAgeMs=ackAgeMs;
        }
        boolean recent(){return gateway&&ageMs>=0&&ageMs<=Presence.TTL_MS;}
        String profileState(){
            if(!recent())return ackRevision>0?"stale":"unknown";
            if(ackRevision<=0||expected<=0||ackAgeMs<0)return "unknown";
            if(ackRevision!=expected||ackAgeMs>Presence.TTL_MS)return "stale";
            return "ok".equals(ackResult)?"confirmed":"pending".equals(ackResult)?"pending":"error".equals(ackResult)?"error":"unknown";
        }
    }
    // Session-local history scoped to the active authenticated key; no address or key reaches JSON.
    TvEvidence panelEvidence(String id,String key,int expected,boolean gateway,long now){
        Seen s=seen.get(id);Ack a=acks.get(id);
        long age=s!=null&&s.key.equals(key)&&s.at<=now?now-s.at:-1;
        long code=age>=0?s.clientCode:-1;
        long ackAge=a!=null&&a.key.equals(key)&&a.at<=now?now-a.at:-1;
        return new TvEvidence(gateway,age,code,expected,
            ackAge>=0?a.rev:-1,ackAge>=0?a.result:null,ackAge);
    }
    long age(String id,String key){
        Seen s=seen.get(id);
        return s!=null&&s.key.equals(key)?Math.max(0,now()-s.at):-1;
    }
    String peer(String id,String key){
        Seen s=seen.get(id);
        return s!=null&&s.key.equals(key)?s.ip:"";
    }
    void profile(String id,String key,String peer){profiles.put(id,new Seen(key,peer,now()));}
    void ack(String id,String key,int rev,String result){acks.put(id,new Ack(key,rev,result,now()));}
    Map<String,Object> linkEvidence(String id,String key,int rev,long since){
        Map<String,Object> out=new HashMap<>();
        long now=now();Seen p=profiles.get(id);Ack a=acks.get(id);
        boolean freshProfile=p!=null&&p.key.equals(key)&&p.at>=since&&now-p.at<=TTL_MS&&now>=p.at;
        boolean freshAck=a!=null&&a.key.equals(key)&&a.rev==rev&&a.at>=since&&now-a.at<=TTL_MS&&now>=a.at;
        if(freshAck){
            out.put("profileAck",a.rev+":"+a.result);
            out.put("linkState","ok".equals(a.result)?"confirmed":"error".equals(a.result)?"profile_error":"profile_pending");
        }else if(freshProfile)out.put("linkState","profile_pending");
        if(freshProfile)out.put("profileAge",Math.max(0,now-p.at)/1000);
        return out;
    }
    // PR02: one volatile, read-only observation window for the visible phone
    // card; session lifetime, no disk, network queries, scheduler or TV code.
    static final class ToolkitWatch {
        final String id, key, peer, phoneVersion;
        final int port, revision, epoch;
        final long token;
        volatile long deadline;
        ToolkitWatch(String id,String key,String peer,int port,int rev,int epoch,String version,long token) {
            this.id=id;this.key=key;this.peer=peer;this.port=port;this.revision=rev;
            this.epoch=epoch;this.phoneVersion=version;this.token=token;
        }
        boolean same(String id,String key,String peer,int port,int rev,int epoch,String version) {
            return this.id.equals(id)&&this.key.equals(key)&&this.peer.equals(peer)&&this.port==port
                &&this.revision==rev&&this.epoch==epoch&&this.phoneVersion.equals(version);
        }
    }
    private static final class ProfileReceipt {
        final String id,key,peer; final int revision,epoch;
        final long code,when,wall;
        ProfileReceipt(String id,String key,String peer,int revision,int epoch,long code,long when,long wall) {
            this.id=id;this.key=key;this.peer=peer;this.revision=revision;this.epoch=epoch;
            this.code=code;this.when=when;this.wall=wall;
        }
    }
    private volatile ToolkitWatch toolkitWatch;
    private long watchSerial;
    private volatile ProfileReceipt receipt;
    // Serialize only the selected evidence row. Rotate the observation lease
    // on a change even before the first profile receipt exists. A previously
    // admitted request can no longer publish, irrespective of clock granularity.
    private synchronized void recordToolkit(String id,Seen next){
        ToolkitWatch w=toolkitWatch;
        Seen prev=seen.put(id,next);
        if(w==null||!w.id.equals(id)||prev==null)return;
        if(prev.clientCode==next.clientCode&&prev.key.equals(next.key)&&prev.ip.equals(next.ip))return;
        receipt=null;newestProfile=Long.MIN_VALUE;
        ToolkitWatch replacement=new ToolkitWatch(w.id,w.key,w.peer,w.port,w.revision,w.epoch,w.phoneVersion,++watchSerial);
        replacement.deadline=w.deadline;toolkitWatch=replacement;
    }
    private synchronized void invalidateToolkit(ProfileReceipt expected,long at){
        if(receipt!=expected)return;
        receipt=null;newestProfile=Math.max(newestProfile,at);
    }
    private long newestProfile=Long.MIN_VALUE;
    synchronized ToolkitWatch watchToolkit(String id,String key,String peer,int port,int rev,int epoch,String version,long now) {
        ToolkitWatch w=toolkitWatch;
        if(w==null||now>w.deadline||!w.same(id,key,peer,port,rev,epoch,version)){
            receipt=null;newestProfile=Long.MIN_VALUE;
            w=new ToolkitWatch(id,key,peer,port,rev,epoch,version,++watchSerial);
            toolkitWatch=w;
        }
        w.deadline=now+30000; // renewed only by existing foreground dashboard reads
        return w;
    }
    synchronized void closeToolkit(){toolkitWatch=null;receipt=null;newestProfile=Long.MIN_VALUE;}
    boolean toolkitWatching(){return toolkitWatch!=null;}
    ToolkitWatch toolkitRequest(String id,String key,String peer,long now){
        ToolkitWatch w=toolkitWatch;
        return w!=null&&now<=w.deadline&&w.id.equals(id)&&w.key.equals(key)&&w.peer.equals(peer)?w:null;
    }
    // A matched /profile is itself allowed to advance the current client
    // version. Transfer its admission only to the lease created by that very
    // record, never to a replacement already made by an unrelated ACK/visit.
    synchronized ToolkitWatch recordProfileAndWatch(ToolkitWatch expected,String id,String key,String peer,String version,long received){
        boolean admitted=expected!=null&&expected==toolkitWatch&&received<=expected.deadline&&
            now()<=expected.deadline&&expected.id.equals(id)&&expected.key.equals(key)&&expected.peer.equals(peer);
        record(id,key,peer,version);
        return admitted?toolkitWatch:null;
    }
    synchronized void observeToolkit(ToolkitWatch w,String version,int revision,int epoch,long started){
        if(w==null||w!=toolkitWatch||now()>w.deadline||w.revision!=revision||w.epoch!=epoch)return;
        toolkitProfile(w.id,w.key,w.peer,version,revision,epoch,started,System.currentTimeMillis());
    }
    // Called after authentication; key, peer and exact network never leave the native ledger.
    synchronized void toolkitProfile(String id,String key,String peer,String version,int revision,int epoch,long started,long wall){
        if(started<=newestProfile)return;
        newestProfile=started;
        if(version==null||!version.matches("[1-9][0-9]{0,8}")||revision<=0||epoch<=0||wall<=0){
            receipt=null;return;
        }
        receipt=new ProfileReceipt(id,key,peer,revision,epoch,Long.parseLong(version),started,wall);
    }
    synchronized Map<String,Object> toolkitProfileAt(String id,String key,String peer,int revision,int epoch,long now){
        ProfileReceipt r=receipt;Seen latest=seen.get(id);
        if(r==null||!r.id.equals(id)||!r.key.equals(key)||!r.peer.equals(peer)||r.revision!=revision||
            r.epoch!=epoch||now<r.when||now-r.when>TTL_MS||latest==null||!latest.key.equals(key)||
            !latest.ip.equals(peer)||latest.clientCode!=r.code)return null;
        Map<String,Object> out=new HashMap<>();
        out.put("observedAt",r.wall);out.put("tvCode",r.code);out.put("source","authenticated_profile");
        return out;
    }
    /** Capture the opaque lease and its receipt under the same lock. A
     * request which captured a replaced lease must not label a new receipt
     * with the previous token. Holding this lock involves local data only. */
    synchronized Map<String,Object> readToolkit(ToolkitWatch expected,long now){
        if(expected==null||expected!=toolkitWatch||now>expected.deadline)return null;
        Map<String,Object> out=new HashMap<>();
        out.put("scope",expected.token);
        Map<String,Object> inbound=toolkitProfileAt(expected.id,expected.key,expected.peer,expected.revision,expected.epoch,now);
        if(inbound!=null)out.put("inbound",inbound);
        return out;
    }
    private static final class PlaybackCapability {
        final String key;final int revision,epoch;final boolean torrent,online;long reported=-1;
        PlaybackCapability(String key,int revision,int epoch,boolean torrent,boolean online){this.key=key;this.revision=revision;this.epoch=epoch;this.torrent=torrent;this.online=online;}
    }
    private final Map<String,PlaybackCapability> playbackCapabilities=new HashMap<>();
    synchronized void playbackCapability(String id,String key,int revision,int epoch,boolean supported){playbackCapability(id,key,revision,epoch,supported,false);}
    synchronized void playbackCapability(String id,String key,int revision,int epoch,boolean supported,boolean torrent){playbackCapability(id,key,revision,epoch,supported,torrent,false);}
    synchronized void playbackCapability(String id,String key,int revision,int epoch,boolean supported,boolean torrent,boolean online){
        if(!supported||revision<=0||epoch<=0){playbackCapabilities.remove(id);return;}
        PlaybackCapability old=playbackCapabilities.get(id);
        if(old!=null&&old.key.equals(key)&&old.revision==revision&&old.epoch==epoch&&old.torrent==torrent&&old.online==online)return;
        if(playbackCapabilities.size()<16||old!=null)
            playbackCapabilities.put(id,new PlaybackCapability(key,revision,epoch,torrent,online));
    }
    synchronized boolean playbackCapable(String id,String key,int revision,int epoch){
        PlaybackCapability c=playbackCapabilities.get(id);
        return c!=null&&c.key.equals(key)&&c.revision==revision&&c.epoch==epoch;
    }
    synchronized boolean torrentCapable(String id,String key,int revision,int epoch){
        PlaybackCapability c=playbackCapabilities.get(id);return c!=null&&c.torrent&&playbackCapable(id,key,revision,epoch);
    }
    synchronized boolean onlineCapable(String id,String key,int revision,int epoch){
        PlaybackCapability c=playbackCapabilities.get(id);return c!=null&&c.online&&playbackCapable(id,key,revision,epoch);
    }
    synchronized void recordPlayback(String id,String key,String ip,int revision,int epoch){
        PlaybackCapability c=playbackCapabilities.get(id);
        if(c==null||!c.key.equals(key)||c.revision!=revision||c.epoch!=epoch)return;
        long now=now();c.reported=now;
        Seen previous=seen.get(id);
        if(previous!=null&&previous.key.equals(key))seen.put(id,new Seen(key,ip,now,previous.clientCode));
    }
    synchronized boolean recentPlayback(String id,String key,int revision,int epoch){
        PlaybackCapability c=playbackCapabilities.get(id);long now=now();
        return c!=null&&c.key.equals(key)&&c.revision==revision&&c.epoch==epoch&&c.reported>=0&&
            now>=c.reported&&now-c.reported<=TTL_MS;
    }
    synchronized void forget(String id){if(toolkitWatch!=null&&id.equals(toolkitWatch.id))closeToolkit();
        if(receipt!=null&&id.equals(receipt.id))receipt=null;playbackCapabilities.remove(id);seen.remove(id);lan.remove(id);playback.remove(id);contentPlayback.remove(id);profiles.remove(id);acks.remove(id);}
}
