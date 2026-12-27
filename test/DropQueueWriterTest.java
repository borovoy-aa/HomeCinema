package dev.hck.homecinema;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
final class DropQueueWriterTest {
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("queue-fixture");
        try{
            byte[] payload=new byte[128];byte[] magic={(byte)137,80,78,71,13,10,26,10};System.arraycopy(magic,0,payload,0,8);
            long free=DropQueuePlan.MAX_BYTES+DropQueuePlan.RESERVE;
            String sum=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
            var plan=new DropQueuePlan("a",List.of(new DropQueuePlan.Entry("first.png","image/png",128),new DropQueuePlan.Entry("second.png","image/png",128)),()->0,()->free);
            assert plan.approve(plan.id,true);
            var first=plan.prepare("a",0,"first.png","image/png",128,sum);assert plan.claim("a",first.token,128)==first;
            assert DropQueueWriter.write(plan,first,dir,new ByteArrayInputStream(payload),()->free,()->true)==DropQueueWriter.Result.OK;
            assert Arrays.equals(Files.readAllBytes(dir.resolve("first.png")),payload);
            var bad=plan.prepare("a",1,"second.png","image/png",128,"a".repeat(64));assert plan.claim("a",bad.token,128)==bad;
            assert DropQueueWriter.write(plan,bad,dir,new ByteArrayInputStream(payload),()->free,()->true)==DropQueueWriter.Result.BAD_FILE;
            assert !Files.exists(dir.resolve("second.png"));
            assert plan.retry("a",1);
            var retry=plan.prepare("a",1,"second.png","image/png",128,sum);assert plan.claim("a",retry.token,128)==retry;
            Files.writeString(dir.resolve("second.png"),"keep me");
            assert DropQueueWriter.write(plan,retry,dir,new ByteArrayInputStream(payload),()->free,()->true)==DropQueueWriter.Result.CONFLICT;
            assert Files.readString(dir.resolve("second.png")).equals("keep me");
            try(var stream=Files.list(dir)){assert stream.count()==2;}
            System.out.println("DropQueueWriter: exact bytes and SHA-256, private fixed-buffer write, atomic no-overwrite, mismatch cleanup");
        }finally{try(var stream=Files.list(dir)){for(Path p:stream.toList())Files.delete(p);}Files.delete(dir);}
    }
}
