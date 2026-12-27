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
        // A multihomed origin may have a stale first address. These fake
        // sockets exercise ordinary resolver ordering without external I/O.
        List<InetAddress> candidates=SourceConnectionCheck.publicCandidates(new InetAddress[]{
            InetAddress.getByName("127.0.0.1"),InetAddress.getByName("11.0.0.1"),InetAddress.getByName("11.0.0.1"),
            InetAddress.getByName("11.0.0.2"),InetAddress.getByName("11.0.0.3"),InetAddress.getByName("11.0.0.4")});
        assert candidates.size()==3;
        ArrayList<InetAddress> contacted=new ArrayList<>();
        try(java.net.Socket expected=new java.net.Socket()){
            java.net.Socket chosen=SourceConnectionCheck.connectCandidates(candidates,()->true,address->{
                contacted.add(address);if(contacted.size()==1)throw new java.net.SocketTimeoutException("fixture");return expected;});
            assert chosen==expected&&contacted.equals(candidates.subList(0,2));
        }
        contacted.clear();
        try{SourceConnectionCheck.connectCandidates(candidates,()->contacted.isEmpty(),address->{
            contacted.add(address);throw new java.net.ConnectException("fixture");});throw new AssertionError("cancel must stop");}
        catch(java.io.InterruptedIOException expected){assert contacted.size()==1;}
        contacted.clear();
        try{SourceConnectionCheck.connectCandidates(candidates,()->true,address->{
            contacted.add(address);throw new java.net.ConnectException("fixture");});throw new AssertionError("must fail");}
        catch(java.net.ConnectException expected){assert contacted.equals(candidates);}
        javax.net.ssl.SSLHandshakeException end=new javax.net.ssl.SSLHandshakeException("fixture");
        end.initCause(new java.io.EOFException());
        assert SourceConnectionCheck.classifyTls(end)==SourceRouteChoice.State.TLS_TRANSPORT;
        javax.net.ssl.SSLHandshakeException cert=new javax.net.ssl.SSLHandshakeException("fixture");
        cert.initCause(new java.security.cert.CertificateException());
        assert SourceConnectionCheck.classifyTls(cert)==SourceRouteChoice.State.CERTIFICATE;
        assert SourceConnectionCheck.classifyTls(new javax.net.ssl.SSLHandshakeException("unclassified"))==SourceRouteChoice.State.UNKNOWN;
        // Remote TCP is only confirmed after a usable numeric address was
        // obtained. A resolver or local relay socket error must not be labelled
        // as failure connecting to the source's TCP port.
        java.net.SocketException transport=new java.net.SocketException("fixture");
        assert SourceConnectionCheck.classifyFailure(SourceRouteChoice.Phase.DNS,transport)==SourceRouteChoice.State.UNKNOWN;
        assert SourceConnectionCheck.classifyFailure(SourceRouteChoice.Phase.RELAY,transport)==SourceRouteChoice.State.UNKNOWN;
        assert SourceConnectionCheck.classifyFailure(SourceRouteChoice.Phase.TCP,transport)==SourceRouteChoice.State.TCP;
        assert SourceConnectionCheck.classifyFailure(SourceRouteChoice.Phase.TLS,transport)==SourceRouteChoice.State.TLS_TRANSPORT;
        assert SourceConnectionCheck.classifyFailure(SourceRouteChoice.Phase.DNS,new java.net.UnknownHostException())==SourceRouteChoice.State.DNS;
        assert SourceConnectionCheck.classifyFailure(SourceRouteChoice.Phase.RELAY,new java.net.UnknownHostException())==SourceRouteChoice.State.UNKNOWN;
        assert SourceConnectionCheck.classifyFailure(SourceRouteChoice.Phase.DNS,new java.net.SocketTimeoutException())==SourceRouteChoice.State.TIMEOUT;
        assert SourceConnectionCheck.classifyFailure(SourceRouteChoice.Phase.TLS,cert)==SourceRouteChoice.State.CERTIFICATE;
        // Only synthetic connector exceptions. No DNS, sockets or addresses in the result.
        List<String> failures=new ArrayList<>();
        try{
            SourceConnectionCheck.connectCandidates(candidates,()->true,address->{
                if(failures.isEmpty())throw new java.net.SocketTimeoutException("private fixture");
                if(failures.size()==1)throw new java.net.NoRouteToHostException("private fixture");
                throw new java.net.ConnectException("private fixture");
            },failures);
            throw new AssertionError();
        }catch(java.net.ConnectException expected){assert failures.equals(Arrays.asList("timeout","no_route","connect"));}
        Map<String,Object> response=new HashMap<>();
        new SourceRouteChoice.Result(SourceRouteChoice.State.TCP,-2).withAttempts(Arrays.asList(
            new SourceRouteChoice.Attempt(-1,SourceRouteChoice.Phase.TCP,SourceRouteChoice.State.TCP,30,failures))).putPreflight(response);
        assert failures.equals(response.get("tcpFailures"))&&!response.toString().contains("private fixture");
        assert response.get("failureCategory").equals("connect")&&response.get("failureEvidence").equals("connection_probe");
        assert response.get("connectionState").equals("TCP")&&response.get("connectionPhase").equals("TCP")&&response.get("connectionAttempts").equals(1);
        assert Boolean.TRUE.equals(response.get("directTcpFailed"));
        response.clear();
        new SourceRouteChoice.Result(SourceRouteChoice.State.TCP,-2).withAttempts(Arrays.asList(
            new SourceRouteChoice.Attempt(-1,SourceRouteChoice.Phase.DNS,SourceRouteChoice.State.DNS,10),
            new SourceRouteChoice.Attempt(6,SourceRouteChoice.Phase.TCP,SourceRouteChoice.State.TCP,30,failures))).putPreflight(response);
        assert !response.containsKey("directTcpFailed");
        response.clear();
        new SourceRouteChoice.Result(SourceRouteChoice.State.TIMEOUT,-2).withAttempts(Arrays.asList(
            new SourceRouteChoice.Attempt(-1,SourceRouteChoice.Phase.TLS,SourceRouteChoice.State.TLS_TRANSPORT,100))).putPreflight(response);
        assert response.get("failureCategory").equals("unknown")&&response.get("failureEvidence").equals("unknown")&&!response.containsKey("connectionPhase");
        response.clear();
        new SourceRouteChoice.Result(SourceRouteChoice.State.UNKNOWN,-2).withAttempts(Arrays.asList(
            new SourceRouteChoice.Attempt(6,SourceRouteChoice.Phase.DNS,SourceRouteChoice.State.UNKNOWN,100))).putPreflight(response);
        assert response.get("failureCategory").equals("unknown")&&response.get("connectionPhase").equals("DNS");

        System.out.println("Connection choice: direct first, bounded TLS transport comparison, DNS-only fallback, certificate/TCP stop, network epoch and reserved address gates PASS");
    }
}
