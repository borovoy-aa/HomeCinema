package io.github.seancheung.airplayer.service;
import java.security.SecureRandom;
import java.util.Arrays;
public final class ReceiverPolicyTest {
    static void require(boolean b) { if(!b) throw new AssertionError(); }
    public static void main(String[] args) {
        ReceiverPolicy p=new ReceiverPolicy();
        require(p.expired(1)); require(!p.media(1));
        p.begin(100);
        require(!p.expired(299999)); require(p.media(299999));
        require(!p.expired(599998)); require(p.expired(599999)); require(!p.media(599999));
        p.stop(); require(!p.media(600000)); p.begin(600000); require(p.media(600001));
        require(p.expired(599999)); p.stop();
        byte[] identity=ReceiverPolicy.newIdentity(new SecureRandom());
        require((identity[0]&3)==2);
        require(Arrays.equals(identity,ReceiverPolicy.decodeIdentity(ReceiverPolicy.encodeIdentity(identity))));
        require(ReceiverPolicy.decodeIdentity("aabbccddeeff")!=null); // syntactically valid local MAC, not used as fallback
        require(ReceiverPolicy.decodeIdentity("001122334455")==null);
        require(ReceiverPolicy.decodeIdentity("zzzzzzzzzzzz")==null);
        require(ReceiverPolicy.decodeIdentity("020000")==null);
        try { ReceiverPolicy.newIdentity(new SecureRandom(){@Override public void nextBytes(byte[] b){throw new IllegalStateException("rng");}}); throw new AssertionError(); }
        catch(IllegalStateException expected) {}
        System.out.println("ReceiverPolicy: idle, late packet, stop/restart, identity bounds, RNG fail-closed OK");
    }
}
