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
        TvToolboxCache cache=new TvToolboxCache();
        cache.put("one","a",m,1000);
        assert !cache.get("one","a",1001).containsKey("apps");
        assert cache.get("one","bad",1001).isEmpty()&&cache.get("one","a",601000).isEmpty();
        for(int i=0;i<16;i++)cache.put("other"+i,"x",m,1100);
        assert cache.get("one","a",1200).isEmpty();
        cache.remove("other0");assert cache.get("other0","x",1200).isEmpty();
        System.out.println("TV toolbox: missing counters, bounded package inventory, native parity, allowlisted keys, redacted cache");
    }
}
