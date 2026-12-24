package dev.hck.homecinema;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

// Compare the actual JNI path with the Java reference using only synthetic metainfo.
public class NativeTorrentTest {
    static byte[] ascii(String s){return s.getBytes(StandardCharsets.US_ASCII);}
    static byte[] fixture(int pieces)throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        b.write(ascii("d8:announce17:udp://example.org13:announce-listll17:udp://example.orgel27:https://example.org/ann?keyee4:infod6:pieces"+pieces+":"));
        byte[] block=new byte[pieces];Arrays.fill(block,(byte)255);b.write(block);
        b.write(ascii("4:name4:testee"));return b.toByteArray();
    }
    static String reference(byte[] b){
        try{return TorrentMagnet.fromJava(b);}catch(Exception bad){return "";}
    }
    static void parity(byte[] b)throws Exception{
        String nativeResult=TorrentMagnet.fromNative(b);
        if(nativeResult==null)throw new AssertionError("Native unexpectedly declined bounded fixture");
        String javaResult=reference(b);
        if(!nativeResult.equals(javaResult))throw new AssertionError("Mismatch on synthetic data");
    }
    public static void main(String[] args)throws Exception{
        boolean available=args.length>0;
        byte[] large=fixture(524288);
        String ref=reference(large);
        assert !ref.isEmpty()&&ref.contains("udp%3A%2F%2Fexample.org")&&!ref.contains("key"):ref;
        if(!available){
            assert NativeTorrent.scan(large)==null;
            assert TorrentMagnet.from(large).equals(ref);
            System.out.println("Torrent scanner absent: Java fallback passed");
            return;
        }
        NativeTorrent.setEnabled(false);
        assert NativeTorrent.scan(large)==null;
        assert TorrentMagnet.from(large).equals(ref);
        NativeTorrent.setEnabled(true);
        parity(large);
        parity(fixture(40));
        parity(ascii("d4:infod7:privatei1eee"));
        parity(ascii("d4:infod7:privatei1e7:privatei0eee"));
        parity(ascii("d4:infod4:name7:abc"));
        parity(ascii("d4:infodeeextra"));
        Random random=new Random(42);
        byte[] small=fixture(200);
        for(int i=0;i<800;i++){
            byte[] sample=Arrays.copyOf(small,random.nextBoolean()?small.length:random.nextInt(small.length)+1);
            sample[random.nextInt(sample.length)]=(byte)random.nextInt(256);
            parity(sample);
        }
        // More tracker ranges than native scratch capacity: explicitly use Java path.
        ByteArrayOutputStream many=new ByteArrayOutputStream();
        many.write(ascii("d13:announce-listl"));
        for(int i=0;i<300;i++)many.write(ascii("l17:udp://example.orge"));
        many.write(ascii("e4:infod4:name4:testee"));
        assert NativeTorrent.scan(many.toByteArray())==null;
        assert TorrentMagnet.from(many.toByteArray()).equals(reference(many.toByteArray()));
        for(int i=0;i<15;i++){TorrentMagnet.fromJava(large);TorrentMagnet.fromNative(large);}
        int n=80;long t=System.nanoTime();
        for(int i=0;i<n;i++)TorrentMagnet.fromJava(large);
        double javaTime=(System.nanoTime()-t)/1e6/n;t=System.nanoTime();
        for(int i=0;i<n;i++)TorrentMagnet.fromNative(large);
        double rustTime=(System.nanoTime()-t)/1e6/n;
        System.out.printf(Locale.ROOT,"Torrent metadata JNI parity + 800 mutations passed; 512KiB Java %.3f ms vs Rust %.3f ms (host only)%n",javaTime,rustTime);
    }
}
