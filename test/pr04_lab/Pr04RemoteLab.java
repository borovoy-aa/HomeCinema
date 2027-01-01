package dev.hck.homecinema;
import java.io.IOException;
/** No sockets or devices. The clock values model only the lease boundary. */
public class Pr04RemoteLab {
    public static void main(String[] args) throws Exception {
        TvRemoteSessionTest.Fixture f = new TvRemoteSessionTest.Fixture();
        f.controller.begin("session", "lab");
        int cold = 0, warm = 0;
        for (int i=0; i<1000; i++) {
            if (i>0 && i%100==0) {
                f.clock.now+=TvRemoteSession.IDLE_MS;
                f.controller.expire("session");
            }
            String key = i%2==0 ? "UP" : "RIGHT";
            if (Boolean.TRUE.equals(f.key("session","lab",key).get("warm"))) warm++; else cold++;
            if(f.sent.size()!=i+1 || !key.equals(f.sent.get(i))) throw new AssertionError("wrong sequence");
        }
        f.controller.endAll();
        if(warm!=990 || cold!=10 || f.opens!=10 || f.closes!=10) throw new AssertionError("lease mismatch");
        TvChangeTest.Mem m=new TvChangeTest.Mem();
        TvChangeTest.Tv tv=new TvChangeTest.Tv(m,0);
        String permit=(String)TvChangeTest.call(tv,m,TvChange.PREPARE,null,1000,true).get("permit");
        TvChangeTest.call(tv,m,TvChange.APPLY,permit,1001,true);
        tv.state=1; // Owner explicitly enabled the app instead of the original DEFAULT.
        boolean blocked=false;
        try { TvChangeTest.call(tv,m,TvChange.RESTORE,null,1002,true); }
        catch(IOException expected){ blocked=true; }
        if(!blocked || tv.state!=1 || tv.mutations.size()!=1 || m.read().isEmpty())throw new AssertionError("external edit overwritten");
        System.out.println("Fixture: 1000 ordered keys, 990 warm, 1 initial + 9 post-idle reconnects, no duplicate. Rollback left owner edit untouched. No real-time or hardware metrics.");
    }
}
