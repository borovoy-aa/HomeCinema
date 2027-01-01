package dev.hck.homecinema;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.Blackhole;

/** ADB framing used when installing the TV client: shell replies and the sync upload of the APK. */
@State(Scope.Benchmark)
public class AdbWireBenchmark {
    static final String MARKER = "__HC_0123456789abcdef";
    static final int APK_SIZE = 8 * 1024 * 1024;

    byte[] shellReply;
    byte[] apk;
    final byte[] okay = "OKAY\0\0\0\0".getBytes(StandardCharsets.US_ASCII);

    @Setup
    public void setup() {
        // A "pm list packages"-sized reply, close to the 64 KiB limit Installer allows.
        StringBuilder reply = new StringBuilder();
        for (int i = 0; reply.length() < 60_000; i++)
            reply.append("package:com.vendor.tv.component").append(i).append("\r\n");
        reply.append(MARKER).append(":0\r\n");
        shellReply = reply.toString().getBytes(StandardCharsets.UTF_8);
        apk = new byte[APK_SIZE];
        new Random(7).nextBytes(apk);
    }

    @Benchmark
    public AdbWire.Reply shell() throws Exception {
        return AdbWire.shell(new ByteArrayInputStream(shellReply), MARKER, 65536);
    }

    @Benchmark
    public void push(Blackhole bh) throws Exception {
        AdbWire.push(new ByteArrayInputStream(apk), apk.length, new ByteArrayInputStream(okay), 256 * 1024,
            "/data/local/tmp/hc-bench.apk", (b, o, n) -> bh.consume(b[o + n - 1]), bh::consume);
    }
}
