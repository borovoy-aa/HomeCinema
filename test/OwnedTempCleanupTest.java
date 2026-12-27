package dev.hck.homecinema;

import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.CountDownLatch;

public final class OwnedTempCleanupTest {
    static Path write(Path path,long length,long at)throws Exception{
        Files.write(path,new byte[(int)length]);Files.setLastModifiedTime(path,FileTime.fromMillis(at));return path;
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("node01-clean-test");
        try{
            Path cache=Files.createDirectories(root.resolve("cache")),files=Files.createDirectories(root.resolve("files"));
            Path updates=Files.createDirectory(cache.resolve("updates")),probes=Files.createDirectories(files.resolve("runtime/tmp"));
            long now=System.currentTimeMillis(),old=now-OwnedTempCleanup.AGE-1000;
            Path incomplete=write(updates.resolve("node01.partial"),80,old);
            Path ready=write(updates.resolve("NODE01.apk"),200,old);
            Path stale=write(probes.resolve("net-doctor-123.tmp"),30,old);
            Path fresh=write(probes.resolve("net-doctor-124.tmp"),20,now);
            Path journal=write(probes.resolve("journal.tmp"),90,old);
            Files.createSymbolicLink(probes.resolve("net-doctor-125.tmp"),ready);
            OwnedTempCleanup.Plan plan=OwnedTempCleanup.preview(cache,files,now);
            assert plan.entries.size()==2&&plan.bytes()==110&&!plan.busy;
            try{OwnedTempCleanup.clean(plan,"wrong",now);throw new AssertionError("wrong token");}catch(java.io.IOException expected){}
            write(stale,60,old); // changed after preview
            Map<String,Object> result=OwnedTempCleanup.clean(plan,plan.token,now+100);
            assert result.get("bytes").equals(80L)&&result.get("skipped").equals(1);
            assert !Files.exists(incomplete)&&Files.exists(stale)&&Files.exists(ready)&&Files.exists(fresh)&&Files.exists(journal);
            assert Files.isSymbolicLink(probes.resolve("net-doctor-125.tmp"));
            CountDownLatch locked=new CountDownLatch(1),release=new CountDownLatch(1);
            Thread holder=new Thread(()->{OwnedTempCleanup.PROBE_LOCK.lock();try{locked.countDown();release.await();}catch(Exception ignored){}finally{OwnedTempCleanup.PROBE_LOCK.unlock();}});
            holder.start();locked.await();
            try{assert OwnedTempCleanup.preview(cache,files,now).busy;}finally{release.countDown();holder.join();}
            OwnedTempCleanup.Plan later=OwnedTempCleanup.preview(cache,files,now);
            try{OwnedTempCleanup.clean(later,later.token,now+120001);throw new AssertionError("stale plan");}catch(java.io.IOException expected){}
            assert Files.exists(stale);
            System.out.println("Owned temporary cleanup: exact allowlist, age, token, changed file, busy lock, symlink and expiry PASS");
        }finally{try(java.util.stream.Stream<Path> walk=Files.walk(root)){walk.sorted(Comparator.reverseOrder()).forEach(p->{try{Files.deleteIfExists(p);}catch(Exception ignored){}});}}
    }
}
