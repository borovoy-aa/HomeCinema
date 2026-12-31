package dev.hck.homecinema;

import java.security.SecureRandom;
import dev.hck.diag.PlaybackTiming;
import java.util.*;

/** Single-process local registry for explicitly selected media commands.
 * No network calls, public ports, playback starts or raw source disclosure.
 * Integration must supply a current authenticated binding and actual player
 * evidence, not a network or search-health approximation. */
final class PlaybackCommandStore {
    static final long RESULT_MS=120000,COMMAND_MS=60000,HISTORY_MS=600000,LOADING_MS=90000,SESSION_IDLE_MS=600000,PLAYER_FRESH_MS=45000;
    static final int MAX_RESULTS=64,MAX_COMMANDS=128,MAX_TVS=16;
    enum Kind { PERSONAL, TORRENT, ONLINE }
    enum State { OFFERED, ACCEPTED, LOADING, PLAYING, PAUSED, ENDED, FAILED, CANCELLED, EXPIRED, REPLACED }
    private static final SecureRandom RANDOM=new SecureRandom();
    private static boolean id(String s){return s!=null&&s.matches("[a-f0-9]{32}");}
    private static String token(){
        byte[] raw=new byte[16];RANDOM.nextBytes(raw);char[] hex="0123456789abcdef".toCharArray();StringBuilder b=new StringBuilder(32);
        for(byte v:raw)b.append(hex[(v&255)>>>4]).append(hex[v&15]);return b.toString();
    }
    static final class Scope {
        final String tv, binding;final long gateway;final int network,revision;
        Scope(String tv,String binding,long gateway,int network,int revision){
            if(!id(tv)||binding==null||!binding.matches("[a-f0-9]{64}")||gateway<=0||network<=0||revision<=0)
                throw new IllegalArgumentException("Unproved TV identity");
            this.tv=tv;this.binding=binding;this.gateway=gateway;this.network=network;this.revision=revision;
        }
        boolean same(Scope s){return s!=null&&tv.equals(s.tv)&&binding.equals(s.binding)&&gateway==s.gateway&&network==s.network&&revision==s.revision;}
    }
    static final class Media {
        final Kind kind;final String privateReference,title,onlineDescriptor;final Set<Integer> qualities;final PlaybackContent content;final long resumePosition;
        Media(Kind kind,String privateReference,String title,Set<Integer> qualities){
            this(kind,privateReference,title,qualities,null,0);
        }
        Media(Kind kind,String privateReference,String title,Set<Integer> qualities,PlaybackContent content){
            this(kind,privateReference,title,qualities,content,0);
        }
        Media(Kind kind,String privateReference,String title,Set<Integer> qualities,PlaybackContent content,long resumePosition){
            this(kind,privateReference,title,qualities,content,resumePosition,null);
        }
        static Media online(String title,Set<Integer> qualities,String descriptor){
            return new Media(Kind.ONLINE,"online",title,qualities,null,0,descriptor);
        }
        private Media(Kind kind,String privateReference,String title,Set<Integer> qualities,PlaybackContent content,long resumePosition,String descriptor){
            if(descriptor!=null&&(kind!=Kind.ONLINE||content!=null||descriptor.isEmpty()||descriptor.length()>32768))throw new IllegalArgumentException("Invalid online descriptor");
            if(kind==null||privateReference==null||privateReference.isEmpty()||privateReference.length()>8192||
                title==null||title.isEmpty()||title.length()>256||title.codePoints().anyMatch(cp->Character.isISOControl(cp)||Character.getType(cp)==Character.FORMAT)||
                resumePosition<0||resumePosition>86400000L||qualities==null||qualities.size()>8||qualities.stream().anyMatch(q->q==null||!quality(q)))throw new IllegalArgumentException("Invalid result");
            this.kind=kind;this.privateReference=privateReference;this.title=title;this.content=content;this.resumePosition=resumePosition;this.onlineDescriptor=descriptor;
            this.qualities=Collections.unmodifiableSet(new HashSet<>(qualities));
        }
    }
    private static boolean quality(int q){return q==144||q==240||q==360||q==480||q==720||q==1080||q==1440||q==2160;}
    private static final class Result {
        final Scope scope;final Media media;final String id;final long created;
        Result(Scope scope,Media media,String id,long now){this.scope=scope;this.media=media;this.id=id;created=now;}
    }
    private static final class Command {
        final Scope scope;final String command,result,replace;final Media media;final int quality;
        final long created,startPosition;long updated,access,position,duration,reportSequence,playerUpdated=-1;int height;String session="",failure="";
        State state=State.OFFERED,lastStage=State.OFFERED;
        List<QualityAdvisor.Sample> usefulRates=Collections.emptyList();
        QualityAdvisor.Rendition rendition;
        long renditionEpoch;
        PlaybackTiming.Snapshot timing;
        Command(Scope scope,String commandId,Result r,int quality,String replace,long startPosition,long now){
            this.scope=scope;command=commandId;result=r.id;media=r.media;this.quality=quality;this.replace=replace;this.startPosition=startPosition;created=updated=access=now;
        }
        boolean request(Scope s,String resultId,int q,String replacement,long start){
            return scope.same(s)&&result.equals(resultId)&&quality==q&&replace.equals(replacement)&&startPosition==start;
        }
        void set(State state,long now){
            this.state=state;updated=now;
            // Keep last independently reached milestone even after a terminal outcome.
            if(state==State.OFFERED||state==State.ACCEPTED||state==State.LOADING||state==State.PLAYING)lastStage=state;
        }
    }
    enum Operation { PLAY, PAUSE, SEEK }
    private static final long CONTROL_MS=10000;
    private static final class Control {
        final Scope scope;final String id,session;final Operation operation;final long target,created;
        String outcome="pending";long updated;boolean claimed;
        Control(Scope scope,String id,String session,Operation operation,long target,long now){
            this.scope=scope;this.id=id;this.session=session;this.operation=operation;this.target=target;created=updated=now;
        }
        boolean same(Scope s,String token,Operation op,long position){
            return scope.same(s)&&session.equals(token)&&operation==op&&target==position;
        }
        Map<String,Object> view(boolean first){
            Map<String,Object> m=answer(outcome);m.put("controlId",id);m.put("sessionId",session);
            m.put("operation",operation.name().toLowerCase(Locale.ROOT));
            if(operation==Operation.SEEK)m.put("positionMs",target);
            if(first)m.put("firstClaim",true);
            return m;
        }
    }
    private final LinkedHashMap<String,Control> controls=new LinkedHashMap<>();
    private final LinkedHashMap<String,Result> results=new LinkedHashMap<>();
    private final LinkedHashMap<String,Command> commands=new LinkedHashMap<>();
    private final Map<String,Command> active=new HashMap<>();
    private long last=-1;
    private boolean tick(long now){
        if(now<0||now<last){
            // A regressed/restarted monotonic context may not resurrect an
            // expired offer. Clear all volatile capabilities fail-closed.
            results.clear();commands.clear();active.clear();controls.clear();last=now;return false;
        }
        last=now;
        results.values().removeIf(r->now-r.created>=RESULT_MS);
        Iterator<Command> it=commands.values().iterator();
        while(it.hasNext()){
            Command c=it.next();
            if((c.state==State.OFFERED||c.state==State.ACCEPTED)&&now-c.created>=COMMAND_MS)c.set(State.EXPIRED,now);
            if(c.state==State.LOADING&&now-c.updated>=LOADING_MS){c.failure="timeout";c.set(State.FAILED,now);}
            if((c.state==State.PLAYING||c.state==State.PAUSED)&&now-Math.max(c.updated,c.access)>=SESSION_IDLE_MS)c.set(State.EXPIRED,now);
            if(terminal(c.state)&&now-c.updated>=HISTORY_MS){it.remove();}
        }
        active.values().removeIf(c->terminal(c.state));
        for(Control c:controls.values())if(c.outcome.equals("pending")){
            Command session=active.get(c.scope.tv);
            if(session==null||!session.scope.same(c.scope)||!session.session.equals(c.session)){
                c.outcome="cancelled";c.updated=now;
            }else if(now-c.created>=CONTROL_MS){c.outcome="expired";c.updated=now;}
        }
        controls.values().removeIf(c->!c.outcome.equals("pending")&&now-c.updated>=HISTORY_MS);
        return true;
    }
    private static boolean terminal(State s){return s==State.ENDED||s==State.FAILED||s==State.CANCELLED||s==State.EXPIRED||s==State.REPLACED;}
    private static Map<String,Object> answer(String reason){Map<String,Object> m=new LinkedHashMap<>();m.put("status",reason);return m;}
    /** Authorized summary contains no privateReference or binding secret. */
    private Map<String,Object> view(Command c,boolean claimed){
        Map<String,Object> m=answer(c.state.name().toLowerCase(Locale.ROOT));
        m.put("lastStage",c.lastStage.name().toLowerCase(Locale.ROOT));
        m.put("commandId",c.command);m.put("resultId",c.result);m.put("tvId",c.scope.tv);
        m.put("title",c.media.title);m.put("kind",c.media.kind.name().toLowerCase(Locale.ROOT));m.put("quality",c.quality);
        if(c.media.content!=null){m.put("bytes",c.media.content.size());m.put("mime",c.media.content.mime());}
        if(c.startPosition>0)m.put("startPositionMs",c.startPosition);
        if(c.playerUpdated>=0){m.put("playerAgeMs",last-c.playerUpdated);m.put("playerFresh",last-c.playerUpdated<PLAYER_FRESH_MS);m.put("reportSequenced",c.reportSequence>0);}
        m.put("positionMs",c.position);if(c.duration>0)m.put("durationMs",c.duration);
        if(c.height>0)m.put("actualHeight",c.height);
        if(!c.session.isEmpty())m.put("sessionId",c.session);
        if(!c.failure.isEmpty())m.put("reason",c.failure);
        if(!terminal(c.state)&&(c.media.content!=null&&c.duration>0||c.media.kind==Kind.ONLINE)){
            double bitrate=c.media.content==null?(c.rendition==null||c.rendition.averageBps==0?-1:c.rendition.averageBps/1000000d):QualityAdvisor.bitrate(c.media.content.size(),c.duration);
            QualityAdvisor.Route route=c.media.kind==Kind.ONLINE?QualityAdvisor.Route.DIRECT_TV:c.media.kind==Kind.TORRENT?QualityAdvisor.Route.RELAY:QualityAdvisor.Route.LOCAL_FILE;
            QualityAdvisor.Estimate estimate=QualityAdvisor.estimate(route,c.session,bitrate,c.usefulRates,last);
            Map<String,Object> quality=new HashMap<>();
            quality.put("status",estimate.status);quality.put("method",c.media.kind==Kind.ONLINE?"player_payload":"native_media_range");quality.put("direction",c.media.kind==Kind.ONLINE?"source_to_tv":"phone_to_tv");
            quality.put("sourceLegUnknown",c.media.kind==Kind.TORRENT);
            if(bitrate>0){
                quality.put("bitrateMbps",bitrate);
                quality.put("bitrateBasis",c.media.kind==Kind.ONLINE?"declared_hls_average":"file_average");
                // 20 seconds is a calculation, not an allocated/player buffer.
                QualityAdvisor.BufferPlan plan=QualityAdvisor.buffer(bitrate,20,0,0,0,0,0,false);
                quality.put("bufferEstimateBytes",plan.targetBytes);quality.put("bufferEstimateSeconds",20);
                quality.put("bufferApplied",false);
            }
            // A read-only observation from the exact current player, not
            // an allocation, cache setting or predicted amount of RAM.
            if(c.rendition!=null&&c.rendition.bufferedMs>=0&&c.playerUpdated>=0&&last-c.playerUpdated<PLAYER_FRESH_MS&&
                (c.duration==0||c.rendition.bufferedMs<=c.duration-c.position+1)){
                quality.put("observedForwardBufferMs",c.rendition.bufferedMs);
                quality.put("observedForwardBufferAgeMs",last-c.playerUpdated);
            }
            if(c.rendition!=null&&c.rendition.peakBps>0){
                double peak=c.rendition.peakBps/1000000d;
                quality.put("declaredPeakMbps",peak);
                if(estimate.limit>0)quality.put("peakRisk",peak>estimate.limit);
            }
            if(estimate.limit>0)quality.put("recommendedMbps",estimate.limit);
            Double rate=estimate.rates.get(c.media.kind==Kind.ONLINE?QualityAdvisor.Leg.SOURCE_TO_TV:QualityAdvisor.Leg.PHONE_TO_TV);
            if(rate!=null)quality.put("measuredMbps",rate);
            long latest=-1;int count=0;
            for(QualityAdvisor.Sample sample:c.usefulRates)if(sample.valid(c.session,last)){latest=Math.max(latest,sample.last);count++;}
            quality.put("samples",count);if(latest>=0)quality.put("ageMs",last-latest);
            m.put("streamQuality",quality);
        }
        if(c.timing!=null){
            PlaybackTiming.Snapshot t=c.timing;
            Map<String,Object> evidence=new HashMap<>();
            if(t.firstFrameMs>=0)evidence.put("firstFrameMs",t.firstFrameMs);
            evidence.put("stallCount",t.stallCount);evidence.put("stallMs",t.stallMs);
            evidence.put("recentStalls",t.recentStalls);evidence.put("stableMs",t.stableMs);
            evidence.put("buffering",t.buffering);evidence.put("advice",t.advice);
            m.put("playbackTiming",evidence);
        }
        if(claimed)m.put("firstClaim",true);
        return m;
    }
    synchronized String register(Scope scope,Media media,long now){
        if(scope==null||media==null||!tick(now)||results.size()>=MAX_RESULTS)return null;
        String result=token();while(results.containsKey(result))result=token();
        results.put(result,new Result(scope,media,result,now));return result;
    }
    /** Explicit owner choice, with an exact replacement session ID if playing.
     * Same commandId returns its existing outcome; it may never launch twice. */
    synchronized Map<String,Object> offer(Scope scope,String commandId,String resultId,int q,String replace,boolean confirmed,long now){
        return offer(scope,commandId,resultId,q,replace,0,confirmed,now);
    }
    synchronized Media resultMedia(Scope scope,String id,long now){
        if(scope==null||!id(id)||!tick(now))return null;Result r=results.get(id);
        return r!=null&&r.scope.same(scope)?r.media:null;
    }
    synchronized Map<String,Object> offer(Scope scope,String commandId,String resultId,int q,String replace,long startPosition,boolean confirmed,long now){
        if(scope==null||!id(commandId)||!id(resultId)||replace==null||!replace.isEmpty()&&!id(replace)||startPosition<0||startPosition>86400000L||!confirmed||!tick(now))return answer("refused");
        Command previous=commands.get(commandId);
        if(previous!=null)return previous.request(scope,resultId,q,replace,startPosition)?view(previous,false):answer("conflict");
        Result r=results.get(resultId);
        if(r==null||!r.scope.same(scope))return answer("stale_result");
        if(q!=0&&!r.media.qualities.contains(q))return answer("unsupported_quality");
        if(startPosition!=0&&startPosition!=r.media.resumePosition)return answer("stale_resume");
        if(commands.size()>=MAX_COMMANDS)return answer("capacity");
        for(Command c:commands.values())if(c.scope.tv.equals(scope.tv)&&(c.state==State.OFFERED||c.state==State.ACCEPTED))
            return answer("pending");
        Command current=active.get(scope.tv);
        if(current!=null&&!current.scope.same(scope))return answer("stale_binding");
        if(current==null&&!replace.isEmpty()||current!=null&&!replace.equals(current.session))return answer("replacement_required");
        if(current==null&&active.size()>=MAX_TVS)return answer("capacity");
        Command c=new Command(scope,commandId,r,q,replace,startPosition,now);commands.put(commandId,c);Map<String,Object> first=view(c,false);first.put("firstOffer",true);return first;
    }
    /** Called only by the paired TV using its exact current proof. One first
     * claim marker; repeated ACK returns prior state and no new start. */
    synchronized Map<String,Object> claim(Scope scope,String commandId,long now){
        if(scope==null||!id(commandId)||!tick(now))return answer("refused");
        Command c=commands.get(commandId);
        if(c==null||!c.scope.same(scope))return answer("unknown");
        if(c.state!=State.OFFERED)return view(c,false);
        Command current=active.get(scope.tv);
        if(current==null&&!c.replace.isEmpty()||current!=null&&(!current.scope.same(scope)||!c.replace.equals(current.session))){
            c.failure="replacement_changed";c.set(State.FAILED,now);return view(c,false);
        }
        c.session=token();c.set(State.ACCEPTED,now);return view(c,true);
    }
    /** TV must confirm actual loading, not merely acknowledge the command.
     * Only now is the exact previously confirmed replaced session retired. */
    synchronized Map<String,Object> begin(Scope scope,String commandId,String sessionId,long now){
        if(scope==null||!id(commandId)||!id(sessionId)||!tick(now))return answer("refused");
        Command c=commands.get(commandId);
        if(c==null||!c.scope.same(scope)||!c.session.equals(sessionId))return answer("unknown");
        if(c.state!=State.ACCEPTED)return view(c,false);
        Command prior=active.get(scope.tv);
        if(prior==null&&!c.replace.isEmpty()||prior!=null&&(!prior.scope.same(scope)||!c.replace.equals(prior.session))||
            prior==null&&active.size()>=MAX_TVS){c.failure="replacement_changed";c.set(State.FAILED,now);return view(c,false);}
        if(prior!=null)prior.set(State.REPLACED,now);
        c.set(State.LOADING,now);active.put(scope.tv,c);return view(c,false);
    }
    /** Local server transport resolver ONLY; never call this for JSON output.
     * Session remains valid independent of the short command-start window. */
    synchronized Media source(Scope scope,String sessionId,long now){
        if(scope==null||!id(sessionId)||!tick(now))return null;
        Command c=active.get(scope.tv);
        if(c==null||!c.scope.same(scope)||!c.session.equals(sessionId)||terminal(c.state))return null;
        c.access=now;return c.media;
    }
    synchronized Media reportSource(Scope scope,String sessionId,long now){
        if(scope==null||!id(sessionId)||!tick(now))return null;
        Command c=active.get(scope.tv);
        return c!=null&&c.scope.same(scope)&&c.session.equals(sessionId)&&!terminal(c.state)?c.media:null;
    }
    synchronized Map<String,Object> report(Scope scope,String sessionId,State state,long position,long duration,int height,int presentedFrames,String failure,long now){
        return report(scope,sessionId,state,position,duration,height,presentedFrames,failure,now,null);
    }
    synchronized Map<String,Object> report(Scope scope,String sessionId,State state,long position,long duration,int height,int presentedFrames,String failure,long now,String timing){
        return report(scope,sessionId,state,position,duration,height,presentedFrames,failure,now,timing,0);
    }
    synchronized Map<String,Object> report(Scope scope,String sessionId,State state,long position,long duration,int height,int presentedFrames,String failure,long now,String timing,long sequence){
        return report(scope,sessionId,state,position,duration,height,presentedFrames,failure,now,timing,sequence,null);
    }
    synchronized Map<String,Object> report(Scope scope,String sessionId,State state,long position,long duration,int height,int presentedFrames,String failure,long now,String timing,long sequence,String rates){
        if(scope==null||!id(sessionId)||!tick(now)||state==null||sequence<0)return answer("refused");
        Command c=active.get(scope.tv);
        if(c==null||!c.scope.same(scope)||!c.session.equals(sessionId)||terminal(c.state))return answer("unknown");
        if(sequence<=c.reportSequence&&(sequence>0||c.reportSequence>0))return answer("stale_event");
        if(position<0||duration<0||position>86400000L||duration>86400000L||duration>0&&position>duration||height!=0&&(height<64||height>4320))return answer("invalid");
        if(state!=State.PLAYING&&state!=State.PAUSED&&state!=State.ENDED&&state!=State.FAILED)return answer("invalid");
        if(state==State.PAUSED&&c.state==State.LOADING)return answer("invalid");
        if(state==State.PLAYING&&presentedFrames<=0)return answer("unconfirmed_frame");
        if(state==State.ENDED&&c.state==State.LOADING)return answer("unconfirmed_frame");
        if(presentedFrames<0||presentedFrames>10000000)return answer("invalid");
        if(state==State.FAILED){
            if(!Arrays.asList("network","decode","access","unsupported","player","timeout").contains(failure))return answer("invalid");
            c.failure=failure;
        }
        PlaybackTiming.Snapshot observed=PlaybackTiming.Snapshot.parse(timing);
        if(observed!=null && (presentedFrames>0)==(observed.firstFrameMs>=0) &&
            (c.timing==null || (c.timing.firstFrameMs==observed.firstFrameMs &&
             observed.stallCount>=c.timing.stallCount && observed.stallMs>=c.timing.stallMs)))c.timing=observed;
        if(c.height!=height||position<c.position-1000){c.usefulRates=Collections.emptyList();c.rendition=null;}
        c.position=position;c.duration=duration;c.height=height;c.reportSequence=sequence;c.playerUpdated=now;c.set(state,now);
        if(terminal(state))active.remove(scope.tv);
        else usefulRanges(scope,sessionId,rates,now);
        return view(c,false);
    }
    synchronized void usefulRanges(Scope scope,String session,String header,long now){
        if(scope==null||!id(session)||!tick(now))return;
        Command c=active.get(scope.tv);
        if(c==null||!c.scope.same(scope)||!c.session.equals(session))return;
        // Each authenticated, accepted report replaces its snapshot. Empty or
        // malformed data explicitly revokes old samples (seek, switch, expiry).
        c.usefulRates=Collections.emptyList();c.rendition=null;
        if(c.media.kind==Kind.ONLINE){
            QualityAdvisor.Rendition current=QualityAdvisor.parseRendition(session,header,now);
            if(current!=null&&c.reportSequence>0&&current.epoch>=c.renditionEpoch){
                c.rendition=current;c.renditionEpoch=current.epoch;c.usefulRates=current.samples;
            }else if(c.renditionEpoch==0){
                c.usefulRates=QualityAdvisor.parsePlayerPayload(session,header,now);
            }
        }else c.usefulRates=QualityAdvisor.parseNativeRanges(session,header,now);
    }
    /** Desired playback state, not a toggle. A seek is a final absolute
     * position (no slider updates), and external/uncontrolled players must
     * not call this path. TV claim and result are tied to the active session. */
    synchronized Map<String,Object> control(Scope scope,String controlId,String sessionId,Operation op,long target,boolean playerSupportsControl,long now){
        if(scope==null||!id(controlId)||!id(sessionId)||op==null||!playerSupportsControl||!tick(now))return answer("refused");
        Control prior=controls.get(controlId);
        if(prior!=null)return prior.same(scope,sessionId,op,target)?prior.view(false):answer("conflict");
        Command session=active.get(scope.tv);
        if(session==null||!session.scope.same(scope)||!session.session.equals(sessionId)||
            session.state!=State.PLAYING&&session.state!=State.PAUSED)return answer("no_session");
        if(op==Operation.SEEK?(target<0||session.duration<=0||target>session.duration):target!=0)return answer("invalid");
        if(controls.size()>=MAX_COMMANDS)return answer("capacity");
        for(Control c:controls.values())if(c.scope.tv.equals(scope.tv)&&c.outcome.equals("pending"))return answer("pending_other");
        // Already desired state is an acknowledged no-op; never wake or toggle.
        Control c=new Control(scope,controlId,sessionId,op,target,now);
        if(session.reportSequence>0&&session.playerUpdated>=0&&now-session.playerUpdated<PLAYER_FRESH_MS&&
            (op==Operation.PLAY&&session.state==State.PLAYING||op==Operation.PAUSE&&session.state==State.PAUSED))c.outcome="applied";
        controls.put(controlId,c);Map<String,Object> reply=c.view(false);if(c.outcome.equals("pending"))reply.put("firstOffer",true);return reply;
    }
    synchronized Map<String,Object> controlStatus(Scope scope,String controlId,long now){
        if(scope==null||!id(controlId)||!tick(now))return answer("refused");
        Control c=controls.get(controlId);
        return c!=null&&c.scope.same(scope)?c.view(false):answer("unknown");
    }
    synchronized Map<String,Object> claimControl(Scope scope,String controlId,long now){
        if(scope==null||!id(controlId)||!tick(now))return answer("refused");
        Control c=controls.get(controlId);
        if(c==null||!c.scope.same(scope))return answer("unknown");
        boolean first=c.outcome.equals("pending")&&!c.claimed;
        if(first)c.claimed=true;
        return c.view(first);
    }
    synchronized Map<String,Object> controlResult(Scope scope,String controlId,boolean applied,long now){
        if(scope==null||!id(controlId)||!tick(now))return answer("refused");
        Control c=controls.get(controlId);
        if(c==null||!c.scope.same(scope))return answer("unknown");
        if(!c.outcome.equals("pending"))return c.view(false);
        if(!c.claimed)return answer("unclaimed");
        Command session=active.get(scope.tv);
        if(session==null||!session.scope.same(scope)||!session.session.equals(c.session))return answer("no_session");
        // An ACK alone is not evidence of a change. Require fresh matching
        // player telemetry received after the command was offered.
        if(applied&&(session.playerUpdated<=c.created||
            c.operation==Operation.PLAY&&session.state!=State.PLAYING||
            c.operation==Operation.PAUSE&&session.state!=State.PAUSED||
            c.operation==Operation.SEEK&&Math.abs(session.position-c.target)>5000))return answer("awaiting_player");
        c.outcome=applied?"applied":"failed";c.updated=now;return c.view(false);
    }
    synchronized boolean hasActive(String tv,long now){return id(tv)&&tick(now)&&active.containsKey(tv);}
    synchronized Map<String,Object> active(Scope scope,long now){
        if(scope==null||!tick(now))return answer("refused");
        Command c=active.get(scope.tv);
        return c!=null&&c.scope.same(scope)?view(c,false):answer("idle");
    }
    /** A failed launch must not remain available on a future remote retry. */
    synchronized void cancelOffer(Scope scope,String commandId,long now){
        if(scope==null||!id(commandId)||!tick(now))return;
        Command c=commands.get(commandId);
        if(c!=null&&c.scope.same(scope)&&(c.state==State.OFFERED||c.state==State.ACCEPTED))c.set(State.CANCELLED,now);
    }
    synchronized Map<String,Object> status(Scope scope,String commandId,long now){
        if(scope==null||!id(commandId)||!tick(now))return answer("refused");
        Command c=commands.get(commandId);return c!=null&&c.scope.same(scope)?view(c,false):answer("unknown");
    }
    synchronized void cancelUnconfirmed(String tv,long now){
        if(!id(tv)||!tick(now))return;
        for(Command c:commands.values())if(c.scope.tv.equals(tv)&&(c.state==State.OFFERED||c.state==State.ACCEPTED))c.set(State.CANCELLED,now);
        for(Control c:controls.values())if(c.scope.tv.equals(tv)&&c.outcome.equals("pending")){c.outcome="cancelled";c.updated=now;}
    }
    synchronized void invalidateAll(long now){
        if(!tick(now))return;
        for(Command c:commands.values())if(!terminal(c.state))c.set(State.CANCELLED,now);
        results.clear();active.clear();
    }
    /** Revocation or gateway/network transition retires all access for that TV. */
    synchronized void invalidate(String tv,long now){
        if(!id(tv)||!tick(now))return;
        for(Command c:commands.values())if(c.scope.tv.equals(tv)&&!terminal(c.state))c.set(State.CANCELLED,now);
        results.values().removeIf(r->r.scope.tv.equals(tv));active.remove(tv);
    }
}
