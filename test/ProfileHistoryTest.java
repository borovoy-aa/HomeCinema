package dev.hck.homecinema;
import org.json.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public class ProfileHistoryTest{
    static String profile(int rev,String code){
        return new JSONObject().put("rev",rev).put("managedParser",true)
            .put("tvs","private-pairing").put("apiKey","private-key")
            .put("plugins",new JSONArray().put(new JSONObject().put("url","https://example.test/a.js").put("source",code))).toString();
    }
    static void denied(ProfileHistory h,String id)throws Exception{
        try{h.read(id);throw new AssertionError("Unexpected access");}catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        File dir=Files.createTempDirectory("node01-profile-history").toFile();
        try{
            ProfileHistory h=new ProfileHistory(dir);
            h.record(profile(1,"original"),1000);
            h.record(profile(1,"original"),1001);
            assert h.list().length()==1;
            JSONObject first=h.list().getJSONObject(0);
            assert first.getInt("rev")==1&&first.getInt("plugins")==1;
            String copy=h.read(first.getString("id"));
            assert !copy.contains("private-pairing")&&!copy.contains("private-key")&&copy.contains("original");
            denied(h,"../settings.xml");
            h.record(profile(2,"other"),1002);
            h.record(profile(3,"original"),1003);
            JSONArray versions=h.versions(profile(4,"current"),"https://example.test/a.js");
            assert versions.length()==2;
            assert versions.getJSONObject(0).getInt("rev")==3;
            assert !versions.toString().contains("original")&&!versions.toString().contains("other");
            assert h.pluginSource(profile(4,"current"),versions.getJSONObject(0).getString("id"),"https://example.test/a.js").equals("original");
            assert h.versions(profile(4,"original"),"https://example.test/a.js").length()==1;
            try{h.pluginSource(profile(4,"current"),versions.getJSONObject(0).getString("id"),"https://example.test/not-installed.js");throw new AssertionError();}catch(IOException expected){}
            // Newer revisions are retained, bounded both by entries and bytes.
            for(int i=2;i<=10;i++)h.record(profile(i,"code"+i),1000+i);
            JSONArray rows=h.list();assert rows.length()==ProfileHistory.MAX_ENTRIES;
            assert rows.getJSONObject(0).getInt("rev")==10;
            assert rows.getJSONObject(rows.length()-1).getInt("rev")==5;
            denied(h,first.getString("id"));
            JSONObject last=rows.getJSONObject(0);Path tamper=new File(dir,last.getString("id")).toPath();
            Files.writeString(tamper,profile(10,"changed"));denied(h,last.getString("id"));
            // Maximum profile-size snapshots cannot consume unbounded disk.
            String body="x".repeat(2400000);
            for(int i=11;i<=14;i++)h.record(profile(i,body),1000+i);
            long size=0;for(File f:Objects.requireNonNull(dir.listFiles()))size+=f.length();
            assert size<=ProfileHistory.MAX_TOTAL;
            assert h.list().getJSONObject(0).getInt("rev")==14;
            assert h.read(h.list().getJSONObject(0).getString("id")).contains(body);
            // Different Activity instances have independent ProfileHistory
            // objects but share the same on-disk staging and retention.
            ProfileHistory other=new ProfileHistory(dir);
            java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(2);
            try{
                java.util.concurrent.Future<?> firstWrite=pool.submit(()->{
                    try{for(int i=20;i<25;i++)h.record(profile(i,"first"+i),1000+i);}
                    catch(Exception e){throw new RuntimeException(e);}
                });
                java.util.concurrent.Future<?> secondWrite=pool.submit(()->{
                    try{for(int i=25;i<30;i++)other.record(profile(i,"second"+i),1000+i);}
                    catch(Exception e){throw new RuntimeException(e);}
                });
                firstWrite.get(5,java.util.concurrent.TimeUnit.SECONDS);
                secondWrite.get(5,java.util.concurrent.TimeUnit.SECONDS);
                JSONArray concurrent=h.list();
                assert concurrent.length()<=ProfileHistory.MAX_ENTRIES;
                for(int i=0;i<concurrent.length();i++)h.read(concurrent.getJSONObject(i).getString("id"));
            }finally{pool.shutdownNow();}
            System.out.println("Profile history: versioned copies, duplicate suppression, secret fields excluded, traversal/corruption rejected, count and disk caps");
        }finally{for(File f:Objects.requireNonNull(dir.listFiles()))f.delete();dir.delete();}
    }
}
