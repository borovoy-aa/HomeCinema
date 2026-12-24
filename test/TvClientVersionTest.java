package dev.hck.homecinema;

import java.io.IOException;
public class TvClientVersionTest {
    interface Checked {void run() throws Exception;}
    static void rejects(Checked c)throws Exception{
        try{c.run();throw new AssertionError("expected IOException");}catch(IOException expected){}
    }
    public static void main(String[] a)throws Exception{
        assert !TvClientVersion.installed("\n");
        assert !TvClientVersion.installed("package:dev.hck.tv.test\n");
        assert TvClientVersion.installed("package:dev.hck.tv\r\n");
        rejects(()->TvClientVersion.installed("Error: Android unavailable\n"));
        assert TvClientVersion.code("Packages:\n  Package [dev.hck.tv]:\n    versionCode=11 minSdk=26 targetSdk=35\n")==11;
        rejects(()->TvClientVersion.code("Unable to find package"));
        rejects(()->TvClientVersion.code("versionCode=10\nversionCode=11\n"));
        TvClientVersion absent=new TvClientVersion(0,11), old=new TvClientVersion(9,11),
            current=new TvClientVersion(11,11), newer=new TvClientVersion(12,11);
        assert absent.status().equals("absent")&&absent.permits("install")&&!absent.permits("update");
        assert old.status().equals("outdated")&&old.permits("update")&&!old.permits("install");
        assert current.status().equals("current")&&!current.permits("update")&&!current.permits("install")&&current.permits("link");
        assert newer.status().equals("newer")&&!newer.permits("install")&&!newer.permits("update")&&!newer.permits("link");
        assert old.report("checked").get("current").equals(9L);
        assert old.report("checked").get("target").equals(11L);
        System.out.println("TV package version and operation gates OK");
    }
}
