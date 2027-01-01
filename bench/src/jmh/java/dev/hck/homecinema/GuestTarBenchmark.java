package dev.hck.homecinema;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.openjdk.jmh.annotations.*;

/**
 * Alpine rootfs extraction done by the Prowlarr setup wizard: gunzip, tar parsing,
 * guest-path resolution and file writes. The archive is synthetic, with the shape of
 * an Alpine minirootfs: a few large binaries, many small files and busybox symlinks.
 */
@State(Scope.Benchmark)
public class GuestTarBenchmark {
    byte[] archive;
    Path parent;
    Path root;

    @Setup(Level.Trial)
    public void archive() throws IOException {
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(gz)) {
            Random random = new Random(3);
            String[] dirs = {"bin", "etc", "etc/apk", "etc/apk/keys", "etc/ssl", "lib", "lib/apk", "lib/apk/db",
                "sbin", "usr", "usr/bin", "usr/sbin", "usr/lib", "usr/share", "usr/share/apk", "var", "var/cache"};
            for (String d : dirs) entry(out, d + "/", '5', 0755, null, "");
            entry(out, "bin/busybox", '0', 0755, bytes(random, 800_000), "");
            entry(out, "lib/ld-musl-x86_64.so.1", '0', 0755, bytes(random, 600_000), "");
            entry(out, "lib/libcrypto.so.3", '0', 0755, bytes(random, 4_000_000), "");
            entry(out, "lib/libssl.so.3", '0', 0755, bytes(random, 600_000), "");
            entry(out, "sbin/apk", '0', 0755, bytes(random, 150_000), "");
            entry(out, "etc/alpine-release", '0', 0644, "3.25.0\n".getBytes(StandardCharsets.UTF_8), "");
            for (int i = 0; i < 400; i++) {
                String dir = i % 4 == 0 ? "bin" : i % 4 == 1 ? "sbin" : i % 4 == 2 ? "usr/bin" : "usr/sbin";
                entry(out, dir + "/applet" + i, '2', 0777, null, "/bin/busybox");
            }
            for (int i = 0; i < 150; i++)
                entry(out, "usr/share/apk/file" + i + ".conf", '0', 0644, bytes(random, 200 + random.nextInt(8000)), "");
            entry(out, "usr/lib/libcrypto.so.3", '2', 0777, null, "../../lib/libcrypto.so.3");
            out.write(new byte[1024]);
        }
        archive = gz.toByteArray();
    }

    @Setup(Level.Invocation)
    public void directory() throws IOException {
        // Prefer RAM-backed storage: disk speed of the benchmark machine would dominate and add noise.
        Path shm = Path.of("/dev/shm");
        parent = Files.isDirectory(shm) && Files.isWritable(shm)
            ? Files.createTempDirectory(shm, "hc-bench-rootfs")
            : Files.createTempDirectory("hc-bench-rootfs");
        root = parent.resolve("alpine");
    }

    @TearDown(Level.Invocation)
    public void clean() throws IOException {
        GuestTar.remove(parent);
    }

    @Benchmark
    public Path extract() throws IOException {
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(archive))) {
            new GuestTar(root).extract(in);
        }
        return root;
    }

    private static byte[] bytes(Random random, int size) {
        byte[] b = new byte[size];
        // Half random, half zeros: compresses roughly like real binaries.
        for (int i = 0; i < size / 2; i++) b[i] = (byte) random.nextInt();
        return b;
    }

    private static void entry(GZIPOutputStream out, String name, char type, int mode, byte[] data, String link)
            throws IOException {
        int size = data == null ? 0 : data.length;
        byte[] h = new byte[512];
        put(h, 0, 100, name);
        put(h, 100, 8, String.format("%07o", mode));
        put(h, 108, 8, "0000000");
        put(h, 116, 8, "0000000");
        put(h, 124, 12, String.format("%011o", size));
        put(h, 136, 12, String.format("%011o", 1_700_000_000L));
        for (int i = 148; i < 156; i++) h[i] = ' ';
        h[156] = (byte) type;
        put(h, 157, 100, link);
        put(h, 257, 6, "ustar");
        put(h, 263, 2, "00");
        int sum = 0;
        for (byte b : h) sum += b & 255;
        put(h, 148, 8, String.format("%06o", sum));
        out.write(h);
        if (data != null) {
            out.write(data);
            out.write(new byte[(512 - size % 512) % 512]);
        }
    }

    private static void put(byte[] h, int at, int len, String value) {
        byte[] b = value.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(b, 0, h, at, Math.min(len, b.length));
    }
}
