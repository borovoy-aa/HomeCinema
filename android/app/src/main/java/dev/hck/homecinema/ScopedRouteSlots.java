package dev.hck.homecinema;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * A durable, bounded registry for independently owned route journals.
 *
 * The caller supplies the EXISTING strict journal validator. This class
 * never treats a tag/port as proof of ownership, never mutates Prowlarr and
 * never stores a cleartext password. All read/compare/write operations must
 * be performed under SourceSetup.MUTATION in production; Store.write must
 * atomically replace the complete value (e.g. SharedPreferences.commit).
 *
 * Kept separate from the current single-route runtime until independent
 * engines, full ownership scans and route-specific rollback are integrated.
 */
final class ScopedRouteSlots {
    static final int MAX = 3;
    static final int MAX_ENTRY = 2048;
    private static final int MAX_ENVELOPE = 3 * (MAX_ENTRY * 6 + 2) + 32;
    private static final String HEADER = "NODE01-ROUTES/1\n";

    interface Store {
        String read() throws Exception;
        void write(String value) throws Exception;
    }
    interface Validator {
        Identity parse(String journal) throws Exception;
    }
    static final class Identity {
        final String marker, binding, username, fingerprint, origin;
        final int source, port, profile;
        Identity(String marker, String binding, int source, int port, String username,
                 String fingerprint, String origin, int profile) {
            this.marker = marker; this.binding = binding; this.source = source;
            this.port = port; this.username = username; this.fingerprint = fingerprint;
            this.origin = origin; this.profile = profile;
        }
    }
    static final class Entry {
        final Identity identity;
        final String journal;
        private Entry(Identity identity, String journal) {
            this.identity = identity; this.journal = journal;
        }
    }
    private final Store store;
    private final Validator validator;
    private final String binding;

    ScopedRouteSlots(Store store, Validator validator, String binding) throws IOException {
        if (store == null || validator == null || binding == null || !binding.matches("[a-f0-9]{64}"))
            throw new IOException("Invalid route registry");
        this.store = store; this.validator = validator; this.binding = binding;
    }

    private Entry entry(String raw) throws Exception {
        if (raw == null || raw.isEmpty() || raw.length() > MAX_ENTRY)
            throw new IOException("Invalid route entry");
        Identity id = validator.parse(raw);
        if (id == null || !binding.equals(id.binding) || id.marker == null ||
            !id.marker.matches("node01-socks5-[a-f0-9]{32}") || id.source < 0 ||
            id.port < 1 || id.port > 65535 || id.username == null ||
            id.fingerprint == null || id.origin == null || id.profile < 0 || id.profile > 7 || id.profile == 5 ||
            (id.source == 0 && id.username.isEmpty()) ||
            !(id.username.isEmpty() ? id.fingerprint.isEmpty() && id.origin.isEmpty() && id.profile == 0 :
              id.username.matches("node01-[a-f0-9]{32}") && id.fingerprint.matches("[a-f0-9]{64}") &&
              id.origin.matches("[a-f0-9]{64}")))
            throw new IOException("Unexpected route identity");
        return new Entry(id, raw);
    }

    private void validateAll(List<Entry> entries) throws IOException {
        if (entries.size() > MAX) throw new IOException("Route capacity");
        Set<String> markers = new HashSet<>(), usernames = new HashSet<>(), fingerprints = new HashSet<>();
        Set<Integer> sources = new HashSet<>(), ports = new HashSet<>();
        for (Entry e : entries) {
            Identity id = e.identity;
            // source=0 is provisional: at most one such source is allowed.
            if (!markers.add(id.marker) || !sources.add(id.source) ||
                !ports.add(id.port) || (!id.username.isEmpty() && (!usernames.add(id.username) || !fingerprints.add(id.fingerprint))))
                throw new IOException("Overlapping route ownership");
        }
    }

    List<Entry> read() throws Exception {
        String raw = store.read();
        if (raw == null || raw.isEmpty()) return Collections.emptyList();
        if (raw.length() > MAX_ENVELOPE) throw new IOException("Route registry limit");
        List<Entry> result = new ArrayList<>();
        if (!raw.startsWith(HEADER)) {
            // Legacy v1-v3: validate the entire existing single journal.
            // Do not write/upgrade it merely by inspecting status.
            result.add(entry(raw));
        } else {
            String[] lines = raw.substring(HEADER.length()).split("\n", -1);
            if (lines.length == 0 || lines.length > MAX) throw new IOException("Route registry limit");
            Base64.Decoder decoder = Base64.getUrlDecoder();
            Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
            for (String line : lines) {
                if (line.isEmpty() || line.length() > MAX_ENTRY*6 ||
                    !line.matches("[A-Za-z0-9_-]+")) throw new IOException("Malformed route registry");
                byte[] decoded;
                try { decoded = decoder.decode(line); }
                catch (IllegalArgumentException e) { throw new IOException("Malformed route registry", e); }
                String journal = new String(decoded, StandardCharsets.UTF_8);
                if (!encoder.encodeToString(journal.getBytes(StandardCharsets.UTF_8)).equals(line))
                    throw new IOException("Noncanonical route registry");
                result.add(entry(journal));
            }
        }
        validateAll(result);
        return Collections.unmodifiableList(result);
    }

    private void write(List<Entry> values) throws Exception {
        validateAll(values);
        // Keep zero/single-slot storage compatible with alpha.17. Multi-slot
        // values cannot be misread as a single JSON journal by old runtimes.
        if (values.isEmpty()) { store.write(""); return; }
        if (values.size() == 1) { store.write(values.get(0).journal); return; }
        StringJoiner joined = new StringJoiner("\n", HEADER, "");
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        for (Entry e : values) joined.add(encoder.encodeToString(e.journal.getBytes(StandardCharsets.UTF_8)));
        store.write(joined.toString());
    }

    /** Reserve one more distinct slot, never evict/replace an existing slot. */
    void reserve(String journal) throws Exception {
        List<Entry> entries = new ArrayList<>(read());
        entries.add(entry(journal));
        write(entries);
    }

    /**
     * Compare exact pre-mutation journal bytes, then update its durable phase.
     * Once assigned, source/port/credentials cannot migrate to a different slot.
     * Only provisional source=0 may acquire a nonzero source ID.
     */
    void update(String expected, String next) throws Exception {
        Entry previous = entry(expected), replacement = entry(next);
        Identity a = previous.identity, b = replacement.identity;
        if (!a.marker.equals(b.marker) || a.port != b.port ||
            !a.username.equals(b.username) || !a.fingerprint.equals(b.fingerprint) ||
            !a.origin.equals(b.origin) || a.profile != b.profile || (a.source != 0 && a.source != b.source))
            throw new IOException("Route identity changed");
        List<Entry> entries = new ArrayList<>(read());
        int i = index(entries, expected);
        entries.set(i, replacement);
        write(entries);
    }

    /** Only delete the exact journal after its authoritatively checked rollback. */
    void remove(String expected) throws Exception {
        entry(expected);
        List<Entry> entries = new ArrayList<>(read());
        entries.remove(index(entries, expected));
        write(entries);
    }

    private static int index(List<Entry> entries, String expected) throws IOException {
        for (int i = 0; i < entries.size(); i++)
            if (entries.get(i).journal.equals(expected)) return i;
        throw new IOException("Route journal changed");
    }
}
