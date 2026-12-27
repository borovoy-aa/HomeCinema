package dev.hck.homecinema;

import java.net.*;
import java.util.*;
import javax.net.ssl.SSLHandshakeException;

public final class GuestDnsPlanTest {
    static void filter(String raw,String expected)throws Exception{
        // Exercise the exact awk expression used by the Linux subprocess, with
        // documentation-only addresses and no external network request.
        Process p=new ProcessBuilder("awk",NetworkCheck.DNS_FILTER).start();
        try(java.io.OutputStream out=p.getOutputStream()){
            out.write(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        String result=new String(p.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).trim();
        assert p.waitFor()==0&&result.equals(expected):result;
    }
    static GuestDnsPlan.Observation sourceFilter(String raw)throws Exception{
        Process p=new ProcessBuilder("awk",GuestDnsPlan.SOURCE_FILTER).start();
        try(java.io.OutputStream out=p.getOutputStream()){
            out.write(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        String filtered=new String(p.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).trim();
        assert p.waitFor()==0:filtered;
        assert !filtered.contains("control.invalid")&&!filtered.contains("192.0.2.53")&&!filtered.contains("PRIVATE_SECRET");
        return GuestDnsPlan.Observation.guest(0,filtered);
    }
    static void sourceDnsTests(GuestDnsPlan plan)throws Exception{
        // Bounded exact resolver-file match; no network calls.
        java.nio.file.Path file=java.nio.file.Files.createTempFile("dns-plan-test-",".conf");
        try{
            java.nio.file.Files.writeString(file,plan.resolv());assert plan.matches(file.toFile());
            java.nio.file.Files.writeString(file,plan.resolv()+"\n");assert !plan.matches(file.toFile());
            java.nio.file.Files.writeString(file,"nameserver 10.1.1.1\n");assert !plan.matches(file.toFile());
            java.nio.file.Files.write(file,new byte[65_536]);assert !plan.matches(file.toFile());
        }finally{java.nio.file.Files.delete(file);}
        assert !plan.matches(file.toFile());
        assert GuestDnsPlan.sourceHost("archive.org")&&GuestDnsPlan.sourceHost("cdn.example.org");
        for(String invalid:new String[]{"127.0.0.1","::1","localhost","test.local","test.invalid","a.example","example.org;id","https://archive.org","-test.org","test.org.","Test.org","test.org/path","example.org\n"})assert !GuestDnsPlan.sourceHost(invalid):invalid;
        String base="Server: 192.0.2.53\nAddress: 192.0.2.53:53\n";
        String both=base+"Name: control.invalid\nAddress: 192.0.2.10\nAddress: 192.0.2.10\nName: control.invalid\nAddress: 2001:0db8:0:0:0:0:0:1\nHC_EXIT:0\n";
        GuestDnsPlan.Observation linux=sourceFilter(both),android=GuestDnsPlan.Observation.android(new InetAddress[]{
            InetAddress.getByAddress(new byte[]{(byte)192,0,2,10}),InetAddress.getByName("2001:db8::1")});
        assert linux.ipv4()==1&&linux.ipv6()==1&&"answer".equals(linux.state);
        assert "same".equals(GuestDnsPlan.Observation.comparison(android,linux));
        GuestDnsPlan.Observation other=sourceFilter(base+"Name: control.invalid\nAddress: 2001:db8::1\nHC_EXIT:0\n");
        assert other.ipv4()==0&&other.ipv6()==1&&"answer".equals(other.state);
        assert "different".equals(GuestDnsPlan.Observation.comparison(android,other));
        GuestDnsPlan.Observation empty=GuestDnsPlan.Observation.android(new InetAddress[0]);
        assert "unresolved".equals(empty.state)&&"unknown".equals(GuestDnsPlan.Observation.comparison(empty,linux));
        for(String[] pair:new String[][]{{"NXDOMAIN","nxdomain"},{"SERVFAIL","servfail"},{"REFUSED","refused"},{"No answer","nodata"}}){
            GuestDnsPlan.Observation bad=sourceFilter(base+"** server can't find control.invalid: "+pair[0]+"\nHC_EXIT:1\n");
            assert pair[1].equals(bad.state):bad.state;
            assert "unknown".equals(GuestDnsPlan.Observation.comparison(android,bad));
        }
        assert "timeout".equals(sourceFilter(base+";; connection timed out; no servers could be reached\nHC_EXIT:1\n").state);
        assert "unknown".equals(sourceFilter(base+"HC_EXIT:0\n").state);
        assert "unknown".equals(sourceFilter(base+"** server can't find control.invalid: NXDOMAIN\n** server can't find control.invalid: SERVFAIL\nHC_EXIT:1\n").state);
        GuestDnsPlan.Observation partial=sourceFilter(base+"Name: control.invalid\nAddress: 192.0.2.10\n** server can't find control.invalid: SERVFAIL\nHC_EXIT:1\n");
        assert "answer".equals(partial.state)&&"unknown".equals(GuestDnsPlan.Observation.comparison(android,partial));
        assert "unknown".equals(GuestDnsPlan.Observation.guest(0,"A:PRIVATE_SECRET\nRESULT:0:0:0").state);
        assert "unknown".equals(GuestDnsPlan.Observation.guest(0,"A:999.2.3.4\nRESULT:0:0:0").state);
        assert "unknown".equals(GuestDnsPlan.Observation.guest(0,"A:192.0.2.10\nRESULT:0:0:1").state);
        assert "unknown".equals(sourceFilter(base+"Name: control.invalid\nAddress: 192.0.2.10\n").state);
        StringBuilder many=new StringBuilder(base+"Name: control.invalid\n");for(int i=1;i<=33;i++)many.append("Address: 192.0.2.").append(i).append('\n');
        many.append("HC_EXIT:0\n");assert "unknown".equals(sourceFilter(many.toString()).state);
        String report=linux.row("Linux",17).toString();
        assert !report.contains("192.0.2.10")&&!report.contains("2001:")&&!report.contains("control.invalid")&&!report.contains("PRIVATE_SECRET");
        assert linux.row("Linux",17).get("publicIpv4").equals(0);
        assert "unknown".equals(GuestDnsPlan.Observation.unavailable("PRIVATE_SECRET").state);
    }
    public static void main(String[] args)throws Exception{
        // Literal addresses only. No network calls, no public indexers.
        InetAddress v4=InetAddress.getByAddress(new byte[]{10,0,0,1});
        InetAddress v6=InetAddress.getByAddress(new byte[]{(byte)0xfd,0,0,0,0,0,0,0,0,0,0,0,0,0,0,1});
        List<InetAddress> candidates=Arrays.asList(InetAddress.getLoopbackAddress(),v4,v4,v6,
            InetAddress.getByAddress(new byte[]{(byte)169,(byte)254,0,1}));
        GuestDnsPlan plan=GuestDnsPlan.select(false,false,false,candidates);
        assert plan.allowed()&&plan.names.size()==2;
        assert plan.resolv().startsWith("nameserver 10.0.0.1\n");
        assert !plan.resolv().contains("169.254")&&!plan.resolv().contains("127.");
        assert plan.same(GuestDnsPlan.select(false,false,false,candidates));
        assert !plan.same(GuestDnsPlan.select(false,false,false,Collections.singletonList(v6)));
        assert GuestDnsPlan.select(true,false,false,candidates).reason==GuestDnsPlan.VPN;
        assert GuestDnsPlan.select(false,true,false,candidates).reason==GuestDnsPlan.PRIVATE_DNS;
        assert GuestDnsPlan.select(true,true,true,candidates).reason==GuestDnsPlan.PRIVATE_DNS;
        assert GuestDnsPlan.select(false,false,true,candidates).reason==GuestDnsPlan.PROXY;
        GuestDnsPlan noDns=GuestDnsPlan.select(false,false,false,Collections.emptyList());
        assert noDns.reason==GuestDnsPlan.NO_DNS&&!noDns.allowed()&&noDns.names.isEmpty();
        try{noDns.resolv();throw new AssertionError("Unexpected DNS config");}catch(IllegalStateException expected){}
        assert NetworkCheck.addressFamilies(new InetAddress[]{v4,v6})==3;
        assert NetworkCheck.guestDns(0,"2").result==NetworkCheck.OK;
        assert NetworkCheck.guestDns(0,"0").result==NetworkCheck.DNS;
        assert NetworkCheck.guestDns(1,"2").result!=NetworkCheck.OK;
        assert NetworkCheck.guestDns(0,"resolver 10.0.0.1").result!=NetworkCheck.OK;
        assert NetworkCheck.curl(4,0,"204").result==NetworkCheck.OK;
        assert NetworkCheck.curl(4,0,"302").result==NetworkCheck.HTTP;
        assert NetworkCheck.curl(4,0,"403").result==NetworkCheck.HTTP;
        assert NetworkCheck.curl(5,6,"000").result==NetworkCheck.DNS;
        assert NetworkCheck.curl(5,7,"000").result==NetworkCheck.CONNECT;
        assert NetworkCheck.curl(6,28,"000").result==NetworkCheck.TIMEOUT;
        assert NetworkCheck.curl(6,60,"000").result==NetworkCheck.TLS;
        assert NetworkCheck.curl(6,0,"private 200").result!=NetworkCheck.OK;
        // Checkpoints are completed milestones, never guessed missing phases.
        assert NetworkCheck.curl(4,28,"000 0.010000 0.000000 0.000000 0.000000").detail==NetworkCheck.CHECKPOINT_DNS;
        assert NetworkCheck.curl(4,28,"000 0.010000 0.030000 0.000000 0.000000").detail==NetworkCheck.CHECKPOINT_TCP;
        NetworkCheck handshake=NetworkCheck.curl(4,28,"000 0.010000 0.030000 0.050000 0.000000");
        assert handshake.result==NetworkCheck.TIMEOUT && handshake.detail==NetworkCheck.CHECKPOINT_TLS && handshake.description().endsWith("TLS");
        assert NetworkCheck.curl(8,56,"200 0.010000 0.030000 0.050000 0.070000").detail==NetworkCheck.CHECKPOINT_HTTP;
        assert NetworkCheck.curl(4,28,"000 0.000000 0.000000 0.000000 0.000000").detail==0;
        assert NetworkCheck.curl(4,28,"000 0.010000 0.009000 0.000000 0.000000").detail==0;
        assert NetworkCheck.curl(4,28,"000 0.010000 0.030000 SECRET 0.070000").detail==0;
        assert NetworkCheck.curl(4,0,"204 0.010000 0.030000 0.050000 0.070000").result==NetworkCheck.OK;
        assert NetworkCheck.curl(8,0,"403 0.010000 0.030000 0.050000 0.070000").result==NetworkCheck.HTTP;
        assert NetworkCheck.curl(4,6,"").result==NetworkCheck.DNS;
        assert NetworkCheck.curl(4,28,"").result==NetworkCheck.TIMEOUT;
        assert NetworkCheck.guestDns(0,"0:3").result==NetworkCheck.OK;
        assert NetworkCheck.guestDns(0,"1:2").result==NetworkCheck.OK;
        assert NetworkCheck.guestDns(0,"1:0").result==NetworkCheck.DNS;
        assert NetworkCheck.guestDns(0,"127:0").result==NetworkCheck.OTHER;
        assert NetworkCheck.guestDns(0,"255:3").result==NetworkCheck.OTHER;
        assert NetworkCheck.guestDns(1,"0:3").result==NetworkCheck.OTHER;
        filter("Server: 192.0.2.53\nAddress: 192.0.2.53:53\nName: control.invalid\nAddress: 192.0.2.10\nName: control.invalid\nAddress: 2001:db8::1\nHC_STATUS:0\n","0:3");
        filter("Server: 192.0.2.53\nAddress: 192.0.2.53\nName: control.invalid\nAddress: 2001:db8::1\nHC_STATUS:1\n","1:2");
        filter("Server: 192.0.2.53\nAddress: 192.0.2.53\nHC_STATUS:1\n","1:0");
        filter("Name: control.invalid\nAddress: 192.0.2.10\n","255:1");
        NetworkCheck good=NetworkCheck.http(2,200),fail=new NetworkCheck(4,NetworkCheck.TLS,0),secondary=NetworkCheck.http(8,204);
        assert !NetworkCheck.needsControl(good,NetworkCheck.http(4,204));
        assert NetworkCheck.needsControl(good,fail);
        assert !NetworkCheck.needsControl(good,new NetworkCheck(4,NetworkCheck.UNAVAILABLE,3));
        assert NetworkCheck.comparison(good,fail,null,secondary).contains("конкретного узла");
        assert NetworkCheck.comparison(good,fail,null,null).contains("причина не установлена");
        assert NetworkCheck.comparison(fail,fail,fail,fail).contains("не доказывает блокировку");
        assert NetworkCheck.failure(2,new java.io.IOException(new UnknownHostException("PRIVATE_HOST"))).result==NetworkCheck.DNS;
        assert !new NetworkCheck(5,NetworkCheck.UNAVAILABLE,NetworkCheck.NO_FAMILY).description().contains("недоступ");
        assert !NetworkCheck.failure(2,new SSLHandshakeException("PRIVATE_SECRET")).description().contains("PRIVATE_SECRET");
        assert NetworkCheck.failure(2,new SSLHandshakeException("PRIVATE_SECRET")).result==NetworkCheck.TLS;
        sourceDnsTests(plan);
        System.out.println("Guest DNS policy and bounded probe result categories: safe defaults, protected-network refusal, DNS families, TLS/HTTP distinctions");
    }
}
