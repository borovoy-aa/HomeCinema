package io.github.seancheung.airplayer.service;
import java.security.SecureRandom;
import java.util.Arrays;
public final class ReceiverPolicyTest {
    static void require(boolean b) { if(!b) throw new AssertionError(); }
    public static void main(String[] args) {
        ReceiverPolicy p=new ReceiverPolicy();
        require(p.expired(1)); require(!p.media(1));
        p.begin(100);
        require(!p.expired(120099)); require(p.expired(120100)); require(!p.media(120100));
        p.begin(100);require(p.media(120099));
        require(!p.expired(420098)); require(p.expired(420099)); require(!p.media(420099));
        p.stop(); require(!p.media(600000)); p.begin(600000); require(p.media(600001));
        require(p.expired(599999)); p.stop();
        p.begin(1000);require(!p.recentMedia(1000));require(!p.canRegister(1000));require(p.pin(1001));require(p.canRegister(1001));
        require(p.pin(61000));require(p.expired(61001));require(!p.canRegister(61001));require(!p.media(61001));require(!p.completePin(61001));
        p.stop();p.begin(70000);require(p.pin(70001));require(p.claimRegistration(70002));require(!p.claimRegistration(70003));require(p.completePin(70002));require(!p.pin(70003));
        require(!p.recentMedia(70004));require(p.media(70005));require(p.recentMedia(70005));
        require(!p.recentMedia(73005));require(!p.pin(73006));
        p.stop();require(!p.recentMedia(73006));
        byte[] identity=ReceiverPolicy.newIdentity(new SecureRandom());
        require((identity[0]&3)==2);
        require(Arrays.equals(identity,ReceiverPolicy.decodeIdentity(ReceiverPolicy.encodeIdentity(identity))));
        require(ReceiverPolicy.decodeIdentity("aabbccddeeff")!=null); // syntactically valid local MAC, not used as fallback
        require(ReceiverPolicy.decodeIdentity("001122334455")==null);
        require(ReceiverPolicy.decodeIdentity("zzzzzzzzzzzz")==null);
        require(ReceiverPolicy.decodeIdentity("020000")==null);
        try { ReceiverPolicy.newIdentity(new SecureRandom(){@Override public void nextBytes(byte[] b){throw new IllegalStateException("rng");}}); throw new AssertionError(); }
        catch(IllegalStateException expected) {}
        System.out.println("ReceiverPolicy: two-minute initial wait, idle, non-refreshing 60s PIN, no second challenge, actual media-observed state, stop/restart, identity bounds, RNG fail-closed OK");
    }
}
