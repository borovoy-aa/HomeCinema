package dev.hck.homecinema;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import org.openjdk.jmh.annotations.*;

/** Public .torrent metadata to magnet link, as done for search results without a magnet. */
@State(Scope.Benchmark)
public class TorrentMagnetBenchmark {
    // Shape of the metadata: a single video file, or a season folder with many files.
    @Param({"single", "season"})
    String shape;

    byte[] torrent;

    @Setup
    public void setup() throws Exception {
        boolean season = shape.equals("season");
        torrent = torrent(season ? 40 : 1, season ? 4000 : 700, 12);
        String expected = TorrentMagnet.fromJava(torrent);
        if (expected.isEmpty() || !expected.equals(TorrentMagnet.fromNative(torrent)))
            throw new IllegalStateException("JNI unavailable or Java and JNI disagree");
    }

    @Benchmark
    public String javaParser() throws Exception {
        return TorrentMagnet.fromJava(torrent);
    }

    @Benchmark
    public String jniParser() throws Exception {
        return TorrentMagnet.fromNative(torrent);
    }

    // files video files, pieces SHA-1 piece hashes, trackers announce URLs.
    static byte[] torrent(int files, int pieces, int trackers) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write('d');
        str(out, "announce");
        str(out, "udp://tracker0.example.org:6969/announce");
        str(out, "announce-list");
        out.write('l');
        for (int i = 0; i < trackers; i++) {
            out.write('l');
            str(out, (i % 2 == 0 ? "udp" : "https") + "://tracker" + i + ".example.org:6969/announce");
            out.write('e');
        }
        out.write('e');
        str(out, "comment");
        str(out, "Home video collection");
        str(out, "created by");
        str(out, "qBittorrent v4.6.5");
        str(out, "creation date");
        num(out, 1717000000);
        str(out, "info");
        out.write('d');
        if (files > 1) {
            str(out, "files");
            out.write('l');
            for (int i = 0; i < files; i++) {
                out.write('d');
                str(out, "length");
                num(out, 1_400_000_000L + i * 7919L);
                str(out, "path");
                out.write('l');
                str(out, "Season 01");
                str(out, String.format("Episode S01E%02d 1080p WEB-DL.mkv", i + 1));
                out.write('e');
                out.write('e');
            }
            out.write('e');
        } else {
            str(out, "length");
            num(out, 2_800_000_000L);
        }
        str(out, "name");
        str(out, files > 1 ? "Series Season 01 1080p" : "Movie 2024 1080p WEB-DL.mkv");
        str(out, "piece length");
        num(out, 4 * 1024 * 1024);
        str(out, "pieces");
        byte[] hashes = new byte[pieces * 20];
        new Random(42).nextBytes(hashes);
        out.write((hashes.length + ":").getBytes(StandardCharsets.US_ASCII));
        out.write(hashes);
        out.write('e');
        out.write('e');
        return out.toByteArray();
    }

    private static void str(ByteArrayOutputStream out, String s) throws Exception {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.write((b.length + ":").getBytes(StandardCharsets.US_ASCII));
        out.write(b);
    }

    private static void num(ByteArrayOutputStream out, long v) throws Exception {
        out.write(("i" + v + "e").getBytes(StandardCharsets.US_ASCII));
    }
}
