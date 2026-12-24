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
        // Overwrite several generations and verify both size limit and newest event.
        for(int batch=0;batch<90;batch++){
            for(int i=0;i<128;i++)j.log("tv.request",1,i,200);
            j.flush();
        }
        assert Files.size(root.resolve("local/events.tsv"))<=Journal.FILE_LIMIT;
        assert Files.size(root.resolve("local/events.old.tsv"))<=Journal.FILE_LIMIT;
        j.log("tv.exit",1,0,0);assert j.snapshot().contains("tv.exit");
        Journal.appendRemote(root.toFile(),1,two);Journal.appendRemote(root.toFile(),1,two);
        String remote=Journal.remoteSnapshot(root.toFile());
        assert remote.lines().count()==2;
        try{Journal.appendRemote(root.toFile(),1,Arrays.asList("bad secret"));throw new AssertionError();}catch(IOException expected){}
        assert !Journal.remoteSnapshot(root.toFile()).contains("secret");
        assert remote.startsWith("1\t");
        System.out.println("Journal schema, buffering, cursor, rotation, remote dedup and privacy OK");
    }
}
