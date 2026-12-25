package dev.hck.homecinema;
import java.util.*;
public final class TvAppInfoTest {
    public static void main(String[] args){
        String pkg="com.apple.atve.androidtv.appletv";
        assert TvAppInfo.containsPackage("package:"+pkg+"\n",pkg);
        assert !TvAppInfo.containsPackage("package:"+pkg+".lookalike\n",pkg);
        Map<String,Object> version=TvAppInfo.version("  versionCode=14301 minSdk=26\n  versionName=14.3.1\n");
        assert version.get("versionCode").equals(14301L)&&version.get("versionName").equals("14.3.1");
        assert TvAppInfo.launcher("priority=0\n"+pkg+"/.MainActivity\n",pkg).equals(pkg+"/.MainActivity");
        assert TvAppInfo.launcher("another.app/.MainActivity",pkg).isEmpty();
        assert TvAppInfo.launcher(pkg+"/.Main; rm -rf",pkg).isEmpty();
        assert TvAppInfo.apkPaths("package:/data/app/~~Ab/+app==/base.apk\npackage:/data/app/~~Ab/+app==/split.apk\n").size()==2;
        assert TvAppInfo.apkPaths("package:/data/app/../../private/base.apk").isEmpty();
        assert TvAppInfo.apkPaths("package:/data/app/evil;touch/base.apk").isEmpty();
        assert TvAppInfo.apkBytes("123\n456\n",2)==579;
        assert TvAppInfo.apkBytes("123\n",2)==-1;
        assert TvAppInfo.apkBytes("9223372036854775807\n1\n",2)==-1;
        String dump="Package Names: [\"other.app\",\""+pkg+"\"]\nApp Data Sizes: [10,42]\nCache Sizes: [2,3]\n";
        Map<String,Object> stats=TvAppInfo.cachedStorage(dump,pkg);
        assert stats.get("dataBytes").equals(42L)&&stats.get("cacheBytes").equals(3L)&&stats.get("storageSource").equals("cached_diskstats");
        assert TvAppInfo.cachedStorage(dump.replace("other.app",pkg),pkg).isEmpty();
        assert TvAppInfo.cachedStorage(dump.replace("[2,3]","[2]"),pkg).isEmpty();
        assert TvAppInfo.cachedStorage(dump.replace("[2,3]","[2,-1]"),pkg).isEmpty();
        System.out.println("TV app detail: exact package/launcher, bounded APK sizes, cached aligned counters OK");
    }
}
