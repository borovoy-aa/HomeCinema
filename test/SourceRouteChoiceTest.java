package dev.hck.homecinema;

import java.net.InetAddress;
import java.util.*;
import java.util.concurrent.atomic.*;

final class SourceRouteChoiceTest {
    public static void main(String[] args)throws Exception{
        for(SourceRouteChoice.State state:SourceRouteChoice.State.values()){
            boolean allowed=state==SourceRouteChoice.State.DNS||state==SourceRouteChoice.State.TCP||state==SourceRouteChoice.State.TLS_TRANSPORT;
            assert new SourceRouteChoice.Result(state,-2).canCheckDeclaredAlternate()==allowed;
        }
        List<Integer> calls=new ArrayList<>();
        SourceRouteChoice.Result r=SourceRouteChoice.select((p,t)->{calls.add(p);return SourceRouteChoice.State.OK;},()->true,()->0,18000);
        assert r.ready()&&r.profile==-1&&calls.equals(Arrays.asList(-1));
        calls.clear();
        r=SourceRouteChoice.select((p,t)->{
            calls.add(p);return p==3?SourceRouteChoice.State.OK:SourceRouteChoice.State.TLS_TRANSPORT;
        },()->true,()->0,18000);
        assert r.ready()&&r.profile==3&&calls.equals(Arrays.asList(-1,0,3));
        for(SourceRouteChoice.State stop:Arrays.asList(SourceRouteChoice.State.TCP,SourceRouteChoice.State.CERTIFICATE,SourceRouteChoice.State.UNKNOWN)){
            calls.clear();
            r=SourceRouteChoice.select((p,t)->{calls.add(p);return stop;},()->true,()->0,18000);
            assert !r.ready()&&r.state==stop&&calls.equals(Arrays.asList(-1));
        }
        calls.clear();
        r=SourceRouteChoice.select((p,t)->{calls.add(p);return p==7?SourceRouteChoice.State.OK:SourceRouteChoice.State.DNS;},()->true,()->0,18000);
        assert r.ready()&&r.profile==7&&calls.equals(Arrays.asList(-1,6,7));
        calls.clear();
        r=SourceRouteChoice.select((p,t)->{calls.add(p);return p==-1?SourceRouteChoice.State.DNS:SourceRouteChoice.State.CERTIFICATE;},()->true,()->0,18000);
        assert r.state==SourceRouteChoice.State.CERTIFICATE&&calls.equals(Arrays.asList(-1,6));
        calls.clear();
        r=SourceRouteChoice.select((p,t)->{calls.add(p);return SourceRouteChoice.State.DNS;},()->true,()->0,18000);
        assert r.state==SourceRouteChoice.State.DNS&&calls.equals(Arrays.asList(-1,6,7));
        calls.clear();AtomicLong now=new AtomicLong(0);
        r=SourceRouteChoice.select((p,t)->{calls.add(p);now.addAndGet(8000);return SourceRouteChoice.State.TLS_TRANSPORT;},()->true,now::get,18000);
        assert r.state==SourceRouteChoice.State.TIMEOUT&&calls.equals(Arrays.asList(-1,0,3));
        AtomicBoolean same=new AtomicBoolean(true);
        r=SourceRouteChoice.select((p,t)->{same.set(false);return SourceRouteChoice.State.OK;},same::get,()->0,18000);
        assert r.state==SourceRouteChoice.State.CHANGED&&!r.ready();
        calls.clear();
        r=SourceRouteChoice.select((p,t)->{calls.add(p);return SourceRouteChoice.State.TLS_TRANSPORT;},()->true,()->0,18000);
        assert r.state==SourceRouteChoice.State.TLS_TRANSPORT&&calls.equals(Arrays.asList(-1,0,3,2,4,1));
        for(String address:Arrays.asList("127.0.0.1","192.168.1.1","10.0.0.1","100.64.0.1","169.254.0.1","224.0.0.1","192.0.2.1","198.51.100.2","203.0.113.3","::1"))
            assert !SourceConnectionCheck.publicV4(InetAddress.getByName(address));
        assert SourceConnectionCheck.publicV4(InetAddress.getByName("11.255.255.254"));
        javax.net.ssl.SSLHandshakeException end=new javax.net.ssl.SSLHandshakeException("fixture");
        end.initCause(new java.io.EOFException());
        assert SourceConnectionCheck.classifyTls(end)==SourceRouteChoice.State.TLS_TRANSPORT;
        javax.net.ssl.SSLHandshakeException cert=new javax.net.ssl.SSLHandshakeException("fixture");
        cert.initCause(new java.security.cert.CertificateException());
        assert SourceConnectionCheck.classifyTls(cert)==SourceRouteChoice.State.CERTIFICATE;
        assert SourceConnectionCheck.classifyTls(new javax.net.ssl.SSLHandshakeException("unclassified"))==SourceRouteChoice.State.UNKNOWN;
        System.out.println("Connection choice: direct first, bounded TLS transport comparison, DNS-only fallback, certificate/TCP stop, network epoch and reserved address gates PASS");
    }
}
