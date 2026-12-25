package dev.hck.homecinema;

import java.util.*;

public final class LocalProxyProbeTest {
    public static void main(String[] args){
        if(args.length==3&&args[0].equals("command")){
            for(String part:LocalProxyProbe.command(Integer.parseInt(args[1]),Integer.parseInt(args[2])))System.out.println(part);
            return;
        }
        if(args.length==6&&args[0].equals("check")){
            NetworkCheck r=NetworkCheck.curl(Integer.parseInt(args[1]),Integer.parseInt(args[2]),args[3]);
            if(r.result!=Integer.parseInt(args[4])||r.detail!=Integer.parseInt(args[5]))throw new AssertionError(r.description());
            System.out.println(r.description());return;
        }
        assert LocalProxyProbe.port(1)==1&&LocalProxyProbe.port(65535)==65535;
        for(Object invalid:new Object[]{null,"1080","127.0.0.1:1080",0,-1,65536,1080.2,Double.NaN,Double.POSITIVE_INFINITY})
            assert LocalProxyProbe.port(invalid)==0;
        List<String> direct=LocalProxyProbe.command(NetworkCheck.PROXY_DIRECT,1080);
        List<String> local=LocalProxyProbe.command(NetworkCheck.PROXY_LOCAL,1080);
        assert direct.get(direct.indexOf("--proxy")+1).isEmpty();
        assert local.get(local.indexOf("--proxy")+1).equals("socks5h://127.0.0.1:1080");
        assert local.get(1).equals("--disable")&&local.get(local.size()-1).equals(LocalProxyProbe.CONTROL_URL);
        assert direct.get(direct.size()-1).equals(local.get(local.size()-1));
        assert local.get(local.indexOf("--noproxy")+1).isEmpty();
        assert !local.contains("--insecure")&&!local.contains("--location")&&!local.contains("--proxy-user");
        try{LocalProxyProbe.command(NetworkCheck.PROXY_LOCAL,0);throw new AssertionError();}catch(IllegalArgumentException expected){}
        try{LocalProxyProbe.command(8,1080);throw new AssertionError();}catch(IllegalArgumentException expected){}
        NetworkCheck refusal=NetworkCheck.curl(NetworkCheck.PROXY_LOCAL,97,"000 0.001000 0.002000 0.000000 0.000000");
        assert refusal.result==NetworkCheck.PROXY_ERROR&&refusal.detail==0;
        assert NetworkCheck.curl(NetworkCheck.PROXY_DIRECT,97,"000").result!=NetworkCheck.PROXY_ERROR;
        NetworkCheck wait=NetworkCheck.curl(NetworkCheck.PROXY_LOCAL,28,"000 0.001000 0.002000 0.000000 0.000000");
        assert wait.detail==2&&wait.description().contains("TCP до локального SOCKS5");
        assert NetworkCheck.curl(NetworkCheck.PROXY_LOCAL,28,"000 0.001000 0.000000 0.000000 0.000000").detail==0;
        assert NetworkCheck.curl(NetworkCheck.PROXY_LOCAL,60,"000").result==NetworkCheck.TLS;
        NetworkCheck good=NetworkCheck.http(10,204);
        assert LocalProxyProbe.compare(NetworkCheck.http(9,403),good).contains("только этот маршрут");
        assert LocalProxyProbe.compare(NetworkCheck.http(9,204),good).contains("Необходимость прокси не подтверждена");
        assert LocalProxyProbe.compare(NetworkCheck.http(9,204),refusal).contains("Не подключайте");
        assert LocalProxyProbe.compare(NetworkCheck.http(9,403),refusal).contains("не подтверждена");
        System.out.println("Local SOCKS5 comparison: explicit loopback port and neutral HTTPS only, fixed timeouts, distinct local proxy and TLS evidence");
    }
}
