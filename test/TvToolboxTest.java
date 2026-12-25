package dev.hck.homecinema;

import java.util.*;

/** Host/JNI parser parity; no physical television or remote command is executed. */
public final class TvToolboxTest {
    static final String BASE="NODE01_BRAND\nTCL\nNODE01_MODEL\nfixture\nNODE01_ANDROID\n11\nNODE01_RAM\nMemTotal: 4000000 kB\nMemAvailable: 800000 kB\nNODE01_DISK\n/dev/block 3000000 1000000 2000000 33% /data\nNODE01_USER\npackage:com.example.app\npackage:com.example.app\npackage:bad;rm\nNODE01_USER_OK\nNODE01_SYSTEM\npackage:android\nNODE01_SYSTEM_OK\nNODE01_END\n";
    static void parity(String raw,boolean nativeExpected){
        Map<String,Object> a=TvToolbox.parse(raw,true),b=TvToolbox.parse(raw,false);
        assert a.remove("backend").equals(nativeExpected?"rust":"java");
        b.remove("backend");assert a.equals(b):a+" != "+b;
    }
    public static void main(String[] args){
        boolean rust=args.length>0;
        parity(BASE,rust);
        Map<String,Object> m=TvToolbox.parse(BASE,true);
        assert m.get("ramAvailableKb").equals(800000L)&&m.get("diskAvailableKb").equals(2000000L);
        assert m.get("userCount").equals(1L)&&m.get("systemCount").equals(1L);
        assert m.get("apps").equals(List.of("com.example.app"));
        parity("NODE01_RAM\nMemTotal: 100 kB\nMemAvailable: 120 kB\nNODE01_DISK\nerror\nNODE01_USER\npackage:com.a.b\nNODE01_END\n",rust);
        String[] diskFixtures={
            "Filesystem 1024-blocks Used Available Capacity Mounted on\n/dev/block/dm-0 8000000 3000000 4900000 38% /data\n",
            "Filesystem 1K-blocks Used Available Use% Mounted on\n/dev/block/very-long-device-name\n8000000 3000000 4900000 38% /data\n",
            "/dev/root 8000000 3000000 4900000 38% /\n",
            "df: unsupported option\nNODE01_DISK_STAT\n4096 2000000 1225000\n",
            "/dev/block 8000000 2000000 10000000 10% /data\nNODE01_DISK_STAT\n4096 2000000 1225000\n"
        };
        for(String fixture:diskFixtures){
            String raw="NODE01_DISK\n"+fixture+"NODE01_END\n";
            parity(raw,rust);Map<String,Object> disk=TvToolbox.parse(raw,true);
            assert disk.get("diskTotalKb").equals(8000000L)&&disk.get("diskAvailableKb").equals(4900000L):disk;
        }
        for(String rawDisk:new String[]{
            "NODE01_DISK\n/dev/root 8000000 3000000 4900000 38% /\n/dev/block/sd 999999 1 999998 1% /storage\nNODE01_END\n",
            "NODE01_DISK\n/dev/block/sd 999999 1 999998 1% /storage\nNODE01_END\n",
            "NODE01_DISK_STAT\n4096 9223372036854775807 1\nNODE01_END\n",
            "NODE01_DISK_STAT\n4096 2000000 3000000\nNODE01_END\n"
        }){
            parity(rawDisk,rust);Map<String,Object> disk=TvToolbox.parse(rawDisk,true);
            assert disk.get("diskTotalKb").equals(-1L)&&disk.get("diskAvailableKb").equals(-1L):disk;
        }
        Map<String,Object> missing=TvToolbox.parse("NODE01_USER\npackage:com.a.b\nNODE01_END\n",true);
        assert missing.get("userCount").equals(-1L)&&missing.get("apps").equals(Collections.emptyList());
        StringBuilder many=new StringBuilder("NODE01_USER\n");
        for(int i=0;i<300;i++)many.append("package:com.example.app").append(i).append('\n');
        many.append("NODE01_USER_OK\nNODE01_END\n");parity(many.toString(),rust);
        assert TvToolbox.parse(many.toString(),true).get("truncated").equals(true);
        assert TvToolbox.key("UP; reboot")==null&&TvToolbox.key("POWER")==null&&TvToolbox.key(null)==null;
        for(TvToolbox.Key key:TvToolbox.Key.values())assert TvToolbox.command(key,true).equals(TvToolbox.command(key,false));
        assert TvToolbox.command(TvToolbox.Key.HOME,true).equals("input keyevent 3");
        assert TvToolbox.settingsCommand(TvToolbox.Settings.APP,"com.example.app").endsWith("package:com.example.app");
        assert TvToolbox.setting("CLEAR")==null;
        boolean rejectedCommand=false;try{TvToolbox.settingsCommand(TvToolbox.Settings.APP,"com.foo; pm clear x");}catch(IllegalArgumentException e){rejectedCommand=true;}assert rejectedCommand;
        boolean rejected=false;try{TvToolbox.parse("NODE01_RAM\nMemTotal: 100 kB",true);}catch(IllegalArgumentException e){rejected=true;}assert rejected;
        String inventory="package:com.android.vending\npackage:com.google.android.gms\npackage:com.google.android.apps.tv.launcherx\npackage:com.tcl.bi\npackage:com.tcl.channelplus\npackage:com.google.android.youtube.tvmusic\n";
        String optimization="NODE01_BRAND\nTCL\nNODE01_DEVICE\nBeyondTV4\nNODE01_SDK\n30\nNODE01_ANDROID\n11\nNODE01_CURRENT\n0\n"+
            "NODE01_FINGERPRINT\nTCL/fixture/BeyondTV4:11/ID/123:user/release-keys\nNODE01_DREAM\nnull\nNODE01_DEFAULT_DREAM\nnull\n"+
            "NODE01_SYSTEM\n"+inventory+"NODE01_SYSTEM_OK\nNODE01_ENABLED\n"+inventory+"NODE01_ENABLED_OK\n"+
            "NODE01_HOME\ncom.google.android.apps.tv.launcherx/.Home\nNODE01_HOME_OK\n"+
            "NODE01_DEFAULT_HOME\ncom.google.android.apps.tv.launcherx/.Home\nNODE01_DEFAULT_HOME_OK\nNODE01_END\n";
        Map<String,Object> plan=TvToolbox.parse(optimization,true);
        assert plan.get("optimizationProfile").equals(rust?"tcl_beyondtv4_30":"unavailable");
        assert plan.get("optimizationEvidence").equals(rust?"board":"native_unavailable");
        assert plan.get("optimizationPilot").equals(rust);
        assert ((String)plan.get("firmwareId")).matches("[0-9a-f]{64}")&&!plan.toString().contains("TCL/fixture");
        assert !plan.get("firmwareId").equals(TvToolbox.parse(optimization.replace("ID/123","ID/124"),true).get("firmwareId"));
        assert TvToolbox.parse(optimization,false).get("optimization").equals(Collections.emptyList());
        List<?> entries=(List<?>)plan.get("optimization");
        if(rust){
            assert entries.contains(Map.of("package","com.tcl.bi","reason","telemetry","action","REVIEW"));
            assert entries.contains(Map.of("package","com.tcl.channelplus","reason","inputs","action","KEEP"));
            assert entries.contains(Map.of("package","com.google.android.apps.tv.launcherx","reason","home","action","KEEP"));
            assert !entries.contains(Map.of("package","com.tcl.channelplus","reason","inputs","action","REVIEW"));
            Map<String,Object> unknown=TvToolbox.parse(optimization.replace("BeyondTV4","Other"),true);
            assert unknown.get("optimizationProfile").equals("generic")&&unknown.get("optimizationPilot").equals(false);
            assert ((List<?>)unknown.get("optimization")).contains(Map.of("package","com.google.android.youtube.tvmusic","reason","unused_app","action","REVIEW"));
            for(String bad:List.of(
                optimization.replace("NODE01_HOME_OK","NODE01_UNKNOWN"),
                optimization.replace("NODE01_CURRENT\n0","NODE01_CURRENT\n10"),
                optimization.replace("BeyondTV4:11","Other:11"),
                optimization.replace("NODE01_DEFAULT_HOME\ncom.google.android.apps.tv.launcherx/.Home","NODE01_DEFAULT_HOME\ncom.fake.home/.Home"),
                optimization.replace("NODE01_DEFAULT_DREAM\nnull","NODE01_DEFAULT_DREAM\ninvalid"),
                optimization.replace("NODE01_ENABLED_OK","package:com.fake.active\nNODE01_ENABLED_OK")
            )){
                Map<String,Object> blocked=TvToolbox.parse(bad,true);
                assert blocked.get("optimization").equals(Collections.emptyList())&&!Boolean.TRUE.equals(blocked.get("optimizationPilot")):blocked;
            }
            Map<String,Object> protectedPlan=TvToolbox.parse(optimization.replace("NODE01_DEFAULT_DREAM\nnull","NODE01_DEFAULT_DREAM\ncom.google.android.youtube.tvmusic/.Dream"),true);
            assert ((List<?>)protectedPlan.get("optimization")).contains(Map.of("package","com.google.android.youtube.tvmusic","reason","screensaver","action","KEEP"));
            assert !((List<?>)protectedPlan.get("optimization")).contains(Map.of("package","com.google.android.youtube.tvmusic","reason","unused_app","action","REVIEW"));
        }
        TvToolboxCache cache=new TvToolboxCache();
        cache.put("one","a",plan,1000);
        assert !cache.get("one","a",1001).containsKey("apps")&&!cache.get("one","a",1001).containsKey("optimization")&&!cache.get("one","a",1001).containsKey("firmwareId");
        assert cache.get("one","bad",1001).isEmpty()&&cache.get("one","a",601000).isEmpty();
        for(int i=0;i<16;i++)cache.put("other"+i,"x",m,1100);
        assert cache.get("one","a",1200).isEmpty();
        cache.remove("other0");assert cache.get("other0","x",1200).isEmpty();
        System.out.println("TV toolbox: missing counters, bounded package inventory, native parity, allowlisted keys, redacted cache");
    }
}
