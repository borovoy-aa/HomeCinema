package dev.hck.homecinema;

import java.io.IOException;
import java.util.List;

public final class ScopedRouteSlotsTest {
    private static final String BINDING = "a".repeat(64);
    private static final class Memory implements ScopedRouteSlots.Store {
        String value = ""; int writes; boolean fail;
        public String read() { return value; }
        public void write(String next) throws Exception {
            if (fail) throw new IOException("Synthetic atomic failure");
            value = next; writes++;
        }
    }
    private static String journal(char marker, int source, int port, char key, String phase) {
        return journal(marker, source, port, key, key, 'a', phase);
    }
    private static String journal(char marker, int source, int port, char user, char fingerprint, char binding, String phase) {
        return "node01-socks5-" + String.valueOf(marker).repeat(32) + "|" +
            String.valueOf(binding).repeat(64) + "|" + source + "|" + port + "|node01-" +
            String.valueOf(user).repeat(32) + "|" + String.valueOf(fingerprint).repeat(64) +
            "|" + "f".repeat(64) + "|3|" + phase;
    }
    // Minimal synthetic journal format tests registry independent of JSON and Android.
    // Production adapter MUST use existing ScopedProxyRoute.Journal.parse.
    private static ScopedRouteSlots.Identity parse(String raw) throws Exception {
        String[] s = raw.split("\\|", -1);
        if (s.length != 9 || !List.of("apply","active","revert","preadd").contains(s[8])) throw new IOException("Shape");
        return new ScopedRouteSlots.Identity(s[0],s[1],Integer.parseInt(s[2]),
            Integer.parseInt(s[3]),s[4],s[5],s[6],Integer.parseInt(s[7]));
    }
    @FunctionalInterface private interface Action { void run() throws Exception; }
    private static void reject(Memory memory, Action action) throws Exception {
        String prior = memory.value; int writes = memory.writes;
        boolean rejected = false;
        try { action.run(); } catch (IOException | IllegalArgumentException expected) { rejected = true; }
        ok(rejected && prior.equals(memory.value) && writes == memory.writes);
    }
    private static void ok(boolean value) { if (!value) throw new AssertionError("registry"); }
    public static void main(String[] args) throws Exception {
        Memory m = new Memory();
        ScopedRouteSlots slots = new ScopedRouteSlots(m,ScopedRouteSlotsTest::parse,BINDING);
        String a = journal('1',1,1081,'1',"active");
        String b = journal('2',2,1082,'2',"apply");
        String c = journal('3',0,1083,'3',"preadd");
        m.value = a; // legacy: read-only until explicit mutation
        ok(slots.read().size() == 1 && m.writes == 0);
        slots.reserve(b); ok(slots.read().size() == 2 && m.writes == 1 && m.value.startsWith("NODE01-ROUTES/1\n"));
        ScopedRouteSlots resumed = new ScopedRouteSlots(m,ScopedRouteSlotsTest::parse,BINDING);
        ok(resumed.read().get(0).journal.equals(a) && resumed.read().get(1).journal.equals(b));
        reject(m, () -> slots.reserve(journal('4',1,1084,'4',"apply"))); // duplicate source
        reject(m, () -> slots.reserve(journal('1',4,1084,'4',"apply"))); // duplicate marker
        reject(m, () -> slots.reserve(journal('4',4,1081,'4',"apply"))); // duplicate listener port
        reject(m, () -> slots.reserve(journal('4',4,1084,'1',"apply"))); // duplicate credential
        reject(m, () -> slots.reserve(journal('4',4,1084,'4','1','a',"apply"))); // reused password fingerprint
        reject(m, () -> slots.reserve(journal('4',4,1084,'4','4','b',"apply"))); // other parser binding
        slots.reserve(c); ok(slots.read().size() == 3);
        reject(m, () -> slots.reserve(journal('4',4,1084,'4',"apply"))); // cap
        String assigned = journal('3',3,1083,'3',"active");
        slots.update(c, assigned);
        reject(m, () -> slots.update(c,assigned)); // stale expected input
        reject(m, () -> slots.update(assigned,journal('3',4,1083,'3',"active"))); // move ownership
        reject(m, () -> slots.update(assigned,journal('3',3,1083,'4',"active"))); // switch credential
        reject(m, () -> slots.update(assigned,journal('3',3,1083,'3','4','a',"active"))); // switch fingerprint
        reject(m, () -> slots.remove(c)); // stale rollback
        m.fail = true;
        reject(m, () -> slots.remove(a)); // write failure preserves all slots
        m.fail = false;
        slots.remove(a); ok(slots.read().size() == 2 && slots.read().get(0).journal.equals(b));
        reject(m, () -> slots.remove(a)); // unrelated/removal retry refused
        slots.remove(b); ok(m.value.equals(assigned)); // one slot stays legacy-compatible
        slots.reserve(journal('4',0,1084,'4',"preadd"));
        reject(m, () -> slots.reserve(journal('5',0,1085,'5',"preadd"))); // only one provisional slot
        m.value = "NODE01-ROUTES/1\n%%%"; reject(m, () -> slots.reserve(a)); // never rewrite malformed input
        m.value = "unexpected journal"; reject(m, () -> slots.remove(a)); // never adopt orphan/malformed
        System.out.println("ScopedRouteSlotsTest PASS (bounded registry, exact update, rollback, atomic failure)");
    }
}
