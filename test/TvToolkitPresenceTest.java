package dev.hck.homecinema;

import java.lang.reflect.Method;

/** Exercises the production Presence (not a fake network or a parallel model).
 * Reflection permits this same test to execute and report an assertion on U. */
public final class TvToolkitPresenceTest {
    public static void main(String[] args) throws Exception {
        final Presence p = new Presence();
        final String a = "tv-a", b = "tv-b", key = "opaque-lease-A", ip = "192.0.2.1";
        Method record, read;
        try {
            record = Presence.class.getDeclaredMethod("toolkitProfile", String.class,String.class,
                String.class,String.class,int.class,int.class,long.class,long.class);
            read = Presence.class.getDeclaredMethod("toolkitProfileAt",String.class,String.class,
                String.class,int.class,int.class,long.class);
        } catch(NoSuchMethodException missing) {
            throw new AssertionError("An authenticated profile has no queryable TV/network/version-bound observation", missing);
        }
        long n = Presence.now(), wall = 1700000000000L;
        p.record(a,key,ip,"40"); p.ack(a,key,2,"ok");
        assert read.invoke(p,a,key,ip,2,7,n) == null : "ACK is not a scoped profile receipt";
        record.invoke(p,a,key,ip,"40",2,7,n,wall);
        java.util.Map row = (java.util.Map)read.invoke(p,a,key,ip,2,7,n);
        assert row != null && Long.valueOf(wall).equals(row.get("observedAt")) && Long.valueOf(40).equals(row.get("tvCode"));
        assert !row.toString().contains(key) && !row.toString().contains(ip);
        assert !row.containsKey("remote") && !row.containsKey("playback") && !row.containsKey("files");
        assert read.invoke(p,b,key,ip,2,7,n) == null : "same IP/name is not identity";
        assert read.invoke(p,a,"lease-B",ip,2,7,n) == null;
        assert read.invoke(p,a,key,"192.0.2.2",2,7,n) == null;
        assert read.invoke(p,a,key,ip,3,7,n) == null;
        assert read.invoke(p,a,key,ip,2,8,n) == null;
        assert read.invoke(p,a,key,ip,2,7,n + Presence.TTL_MS + 1) == null;
        assert read.invoke(p,a,key,ip,2,7,n-1) == null;
        // A later authenticated event reported a different client version.
        p.record(a,key,ip,"41");
        assert read.invoke(p,a,key,ip,2,7,n) == null;
        p.record(a,key,ip,"40"); // a second /ack is not a new /profile
        assert read.invoke(p,a,key,ip,2,7,n)==null : "old receipt revived after a client-code round trip";
        p.record(a,key,ip,"41");
        n=Presence.now(); // compare constructed event times to the latest real ingress
        record.invoke(p,a,key,ip,"41",2,7,n+100,wall+100);
        record.invoke(p,a,key,ip,"40",2,7,n+1,wall+1);
        row=(java.util.Map)read.invoke(p,a,key,ip,2,7,n+101);
        assert row!=null && Long.valueOf(41).equals(row.get("tvCode")) : "late observation replaced newer receipt";
        p.forget(a);
        assert read.invoke(p,a,key,ip,2,7,n+101)==null;
        // A -> B -> A cannot revive a ticket, even with identical name/IP.
        long now=Presence.now();
        Presence.ToolkitWatch wa=p.watchToolkit(a,key,ip,5555,2,7,"phone-40",now);
        assert p.toolkitRequest(b,key,ip,now)==null&&p.toolkitRequest(a,"not-authorized",ip,now)==null;
        Presence.ToolkitWatch first=p.toolkitRequest(a,key,ip,now);
        assert first==wa;
        p.watchToolkit(b,key,ip,5555,2,7,"phone-40",now);
        Presence.ToolkitWatch wa2=p.watchToolkit(a,key,ip,5555,2,7,"phone-40",now);
        assert wa2!=wa && wa2.token!=wa.token;
        p.record(a,key,ip,"40"); p.observeToolkit(first,"40",2,7,now);
        assert p.toolkitProfileAt(a,key,ip,2,7,now)==null;
        p.observeToolkit(wa2,"40",2,7,now);
        assert p.toolkitProfileAt(a,key,ip,2,7,now)!=null;
        assert p.toolkitRequest(a,key,ip,now+30001)==null;
        assert p.watchToolkit(a,key,ip,5555,2,7,"phone-41",now)!=wa2;
        assert p.toolkitProfileAt(a,key,ip,2,7,now)==null;
        p.closeToolkit();p.observeToolkit(wa2,"40",2,7,now+1);
        assert p.toolkitProfileAt(a,key,ip,2,7,now+1)==null;
        // A first profile can be in flight while an authenticated ACK reports
        // a different client code and then the original code. Even when no
        // receipt exists yet, the old in-flight observation has lost scope.
        Presence pending=new Presence();
        long started=Presence.now();
        pending.watchToolkit(a,key,ip,5555,2,7,"phone-40",started);
        Presence.ToolkitWatch old=pending.toolkitRequest(a,key,ip,started);
        assert old!=null;
        pending.record(a,key,ip,"40");pending.record(a,key,ip,"41");
        pending.record(a,key,ip,"40");
        pending.observeToolkit(old,"40",2,7,started);
        assert pending.toolkitProfileAt(a,key,ip,2,7,Presence.now())==null :
            "late first receipt crossed a version round trip";
        Presence.ToolkitWatch fresh=pending.toolkitRequest(a,key,ip,started);
        assert fresh!=null&&fresh!=old : "version change did not invalidate the admitted request";
        // Same millisecond timestamp is legal: generation, not delay, is the barrier.
        pending.observeToolkit(fresh,"40",2,7,started);
        assert pending.toolkitProfileAt(a,key,ip,2,7,Presence.now())!=null :
            "fresh profile after round trip did not recover";
        System.out.println("PR02 scoped authenticated inbound receipt: PASS (one-way only)");
    }
}
