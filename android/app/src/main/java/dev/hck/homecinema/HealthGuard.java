package dev.hck.homecinema;

import java.util.*;

/** A single immutable snapshot, updated on the existing 48 s service sampler.
 * No extra worker; no inference of safety from missing/stale counters. */
final class HealthGuard {
    static final long FRESH_MS=96000;
    private static final class State {
        final long at; final HealthPolicy.Assessment assessment;
        State(long at,HealthPolicy.Assessment assessment){this.at=at;this.assessment=assessment;}
    }
    private volatile State state=new State(-1,HealthPolicy.Assessment.unknown());
    HealthPolicy.Assessment update(long now,Map<String,Object> sample,boolean nativeEnabled){
        State previous=state;
        int held=fresh(previous,now)?previous.assessment.critical:0;
        HealthPolicy.Assessment a=HealthPolicy.evaluate(held,sample,nativeEnabled);
        state=new State(now,a);
        return a;
    }
    private static boolean fresh(State s,long now){return s.at>=0&&now>=s.at&&now-s.at<FRESH_MS;}
    boolean defers(long now,boolean enabled){State s=state;return enabled&&fresh(s,now)&&s.assessment.critical!=0;}
    Map<String,Object> info(long now,boolean enabled){
        State s=state;boolean fresh=fresh(s,now);HealthPolicy.Assessment a=fresh?s.assessment:HealthPolicy.Assessment.unknown();
        Map<String,Object> m=new LinkedHashMap<>();
        m.put("enabled",enabled);m.put("severity",a.severity());m.put("warning",a.warning);m.put("critical",a.critical);
        m.put("known",a.known);m.put("backend",a.backend);m.put("deferred",enabled&&a.critical!=0);
        m.put("sampleAgeSec",fresh?(now-s.at)/1000:-1);return m;
    }
}
