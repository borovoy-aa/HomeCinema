package dev.hck.homecinema;

import java.util.*;

public final class RootCompatibilityTest {
    public static void main(String[] args){
        List<String> calls=new ArrayList<>();
        Map<String,Object> report=RootCompatibility.inspect(34,new String[]{"arm64-v8a"},path->{
            calls.add(path);
            if(path.equals(RootCompatibility.CONTROLLER))return RootCompatibility.Visibility.VISIBLE;
            if(path.equals("/system/bin/su"))return RootCompatibility.Visibility.UNKNOWN;
            return RootCompatibility.Visibility.NOT_VISIBLE;
        });
        assert calls.equals(Arrays.asList("/system/bin/nfqws2-ctl","/system/bin/su","/system/xbin/su","/sbin/su","/proc/net/netfilter/nfnetlink_queue"));
        assert report.keySet().equals(new LinkedHashSet<>(Arrays.asList("sdk","abi","controller","su","queue")));
        assert report.get("controller").equals("visible")&&report.get("su").equals("unknown")&&report.get("queue").equals("not_visible");
        assert report.get("abi").equals("arm64-v8a")&&report.get("sdk").equals(34);
        calls.clear();
        report=RootCompatibility.inspect(30,new String[]{"x86"},path->{
            calls.add(path);
            return path.equals("/system/bin/su")?RootCompatibility.Visibility.VISIBLE:RootCompatibility.Visibility.UNKNOWN;
        });
        assert report.get("su").equals("visible")&&calls.size()==3;
        assert report.get("controller").equals("unknown");
        report=RootCompatibility.inspect(-1,new String[]{"injected\nsecret",null},path->{throw new SecurityException("do not return this");});
        assert report.get("sdk").equals(0)&&report.get("abi").equals("unknown");
        assert report.get("su").equals("unknown")&&report.get("queue").equals("unknown");
        assert !report.toString().contains("secret");
        report=RootCompatibility.inspect(22,null,path->null);
        assert report.get("abi").equals("unknown")&&report.get("controller").equals("unknown");
        report=RootCompatibility.inspect(33,new String[]{"other","armeabi-v7a"},path->RootCompatibility.Visibility.NOT_VISIBLE);
        assert report.get("su").equals("not_visible")&&report.get("abi").equals("armeabi-v7a");
        System.out.println("Root compatibility visibility only: fixed 5 local marker paths, no su or execution, unknown/hidden fail closed");
    }
}
