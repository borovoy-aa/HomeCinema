package dev.hck.diag;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public class JournalTest {
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("node01-journal-test");
        Journal j=new Journal(root.resolve("local").toFile());
        j.log("tv.key",22,0,0);
        j.log("password=SECRET",1,2,3);
        j.log("tv.media",3,10,0);
        List<String> two=j.after(0,20);assert two.size()==2;
        assert j.after(Journal.sequence(two.get(0)),128).size()==1;
        assert !j.snapshot().contains("SECRET");
        assert !Journal.valid("123\t123000\ttv.click\tsecret\t0\t0");
        Journal overflow=new Journal(root.resolve("overflow").toFile());
        for(int i=0;i<300;i++)overflow.log("phone.action",1,i,0);
        List<String> bounded=overflow.after(0,400);
        assert bounded.size()<=257&&bounded.stream().anyMatch(row->row.contains("\tjournal.drop\t44\t"));
        // Overwrite several generations and verify both size limit and newest event.
        for(int batch=0;batch<90;batch++){
            for(int i=0;i<128;i++)j.log("tv.request",1,i,200);
            j.flush();
        }
        assert Files.size(root.resolve("local/events.tsv"))<=Journal.FILE_LIMIT;
        assert Files.size(root.resolve("local/events.old.tsv"))<=Journal.FILE_LIMIT;
        j.log("tv.exit",1,0,0);assert j.snapshot().contains("tv.exit");
        String pulse=j.pulseSnapshot();assert pulse.startsWith("PHONE_CUT\n")&&pulse.contains("tv.exit")&&pulse.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<132000;
        Journal.appendRemote(root.toFile(),1,two);Journal.appendRemote(root.toFile(),1,two);
        String remote=Journal.remoteSnapshot(root.toFile());
        assert remote.lines().count()==2;
        try{Journal.appendRemote(root.toFile(),1,Arrays.asList("bad secret"));throw new AssertionError();}catch(IOException expected){}
        assert !Journal.remoteSnapshot(root.toFile()).contains("secret");
        assert remote.startsWith("1\t");
        // Concurrent producers and explicit export must retain increasing sequence,
        // without producer calls waiting for the disk lock.
        Journal concurrent=new Journal(root.resolve("concurrent").toFile());
        java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(3);
        try{
            java.util.concurrent.Future<?> export=pool.submit(()->{for(int i=0;i<30;i++)try{concurrent.snapshot();}catch(IOException e){throw new RuntimeException(e);}});
            java.util.concurrent.Future<?> first=pool.submit(()->{for(int i=0;i<60;i++)concurrent.log("phone.action",1,i,0);});
            java.util.concurrent.Future<?> second=pool.submit(()->{for(int i=0;i<60;i++)concurrent.log("phone.action",2,i,0);});
            first.get(5,java.util.concurrent.TimeUnit.SECONDS);second.get(5,java.util.concurrent.TimeUnit.SECONDS);export.get(5,java.util.concurrent.TimeUnit.SECONDS);
            List<String> rows=concurrent.after(0,200);assert rows.size()==120:rows.size();
            long last=0;for(String row:rows){long seq=Journal.sequence(row);assert seq>last;last=seq;}
            assert concurrent.after(0,0).isEmpty();
        }finally{pool.shutdownNow();}
        Path blocked=Files.createFile(root.resolve("blocked"));
        Journal failing=new Journal(blocked.toFile());
        failing.log("phone.action",1,0,0);
        try{failing.flush();throw new AssertionError("Expected disk failure");}catch(IOException expected){}
        Files.delete(blocked);Files.createDirectory(blocked);
        failing.log("phone.action",2,0,0);
        List<String> recovered=failing.after(0,10);
        assert recovered.size()==2&&recovered.get(1).contains("\tjournal.drop\t1\t");
        System.out.println("Journal schema, buffering, cursor, rotation, remote dedup and privacy OK");
    }
}
