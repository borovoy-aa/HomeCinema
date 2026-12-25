package dev.hck.homecinema;

import java.net.*;
import java.util.*;
import javax.net.ssl.SSLHandshakeException;

public final class GuestDnsPlanTest {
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
        assert !NetworkCheck.failure(2,new SSLHandshakeException("PRIVATE_SECRET")).description().contains("PRIVATE_SECRET");
        assert NetworkCheck.failure(2,new SSLHandshakeException("PRIVATE_SECRET")).result==NetworkCheck.TLS;
        System.out.println("Guest DNS policy and bounded probe result categories: safe defaults, protected-network refusal, DNS families, TLS/HTTP distinctions");
    }
}
