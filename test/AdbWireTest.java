package dev.hck.homecinema;
import java.io.*;
import java.util.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;

public final class AdbWireTest {
    static InputStream framed(String content){
        return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)){
            @Override public synchronized int read(byte[] b,int off,int len){
                if(available()==0)throw new AssertionError("Reader waited for EOF after complete reply");
                return super.read(b,off,Math.min(len,3));
            }
        };
    }
    public static void main(String[] args)throws Exception{
        AdbWire.Reply r=AdbWire.shell(framed("28\r\n\r\n__HC_test:0\r\n"),"__HC_test",100);
        assert r.status==0 && r.text.trim().equals("28");
        r=AdbWire.shell(framed("Failure\n__HC_test:1\n"),"__HC_test",100);
        assert r.status==1 && r.text.trim().equals("Failure");
        try{AdbWire.shell(new ByteArrayInputStream("unfinished".getBytes()),"__HC_test",100);throw new AssertionError();}catch(IOException expected){}
        byte[] source=new byte[5000];new Random(10).nextBytes(source);
        List<byte[]> frames=new ArrayList<>();List<Integer> progress=new ArrayList<>();
        AdbWire.push(new ByteArrayInputStream(source),source.length,framed("OKAY\0\0\0\0"),1024,"/data/local/tmp/hc-test.apk",
            (b,o,n)->frames.add(Arrays.copyOfRange(b,o,o+n)),progress::add);
        assert new String(frames.get(0),0,4).equals("SEND");
        assert new String(frames.get(0),8,frames.get(0).length-8).endsWith(",33188");
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        for(byte[] f:frames.subList(1,frames.size()-1)){
            assert new String(f,0,4).equals("DATA");
            assert ByteBuffer.wrap(f,4,4).order(ByteOrder.LITTLE_ENDIAN).getInt()==f.length-8;
            assert f.length<=1024;data.write(f,8,f.length-8);
        }
        assert Arrays.equals(source,data.toByteArray());
        assert new String(frames.get(frames.size()-1),0,4).equals("DONE");
        assert progress.get(progress.size()-1)==100;
        try{AdbWire.push(new ByteArrayInputStream(source),source.length,framed("FAIL\4\0\0\0"),1024,"/data/local/tmp/a.apk",(b,o,n)->{},p->{});throw new AssertionError();}catch(IOException expected){}
        System.out.println("ADB framing: shell terminators, fragmented replies, APK upload and errors OK");
    }
}
