package dev.hck.homecinema;

import dev.hck.diag.EnrollProbe;
import java.io.IOException;
import java.util.Map;
public class LinkDiagnosticsTest {
    static void denied(String x)throws Exception{
        try{EnrollProbe.parse(x);throw new AssertionError("accepted invalid broadcast");}
        catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        assert RouteAssessment.hint("192.168.1.6",23,"192.168.0.8","192.168.1.6").equals("same_prefix");
        assert RouteAssessment.hint("192.168.1.6",24,"192.168.0.8","192.168.1.6").equals("different_prefix");
        assert RouteAssessment.hint("192.168.1.6",24,"192.168.1.8","10.8.0.2").equals("different_interface");
        assert RouteAssessment.hint("192.168.1.6",-1,"192.168.1.8","").equals("unknown");
        assert EnrollProbe.parse("Broadcasting: Intent\nBroadcast completed: result=43\n")==EnrollProbe.PINNED;
        denied("Broadcast completed: result=420");denied("Broadcast completed: result=0");denied("result=42");
        assert EnrollProbe.launch(42)&&EnrollProbe.launch(43)&&!EnrollProbe.launch(44)&&!EnrollProbe.launch(45)&&!EnrollProbe.launch(46)&&!EnrollProbe.launch(47);
        assert EnrollProbe.state(43).equals("tls_ready")&&EnrollProbe.state(45).equals("tcp_failed")&&EnrollProbe.state(46).equals("tls_failed");
        Presence p=new Presence();
        p.record("id","key","192.168.1.2");
        assert p.linkEvidence("id","key",6,0).isEmpty(); // ordinary search/ADB is not profile proof
        p.profile("id","key","192.168.1.2");
        assert "profile_pending".equals(p.linkEvidence("id","key",6,0).get("linkState"));
        p.ack("id","key",5,"ok");assert "profile_pending".equals(p.linkEvidence("id","key",6,0).get("linkState"));
        p.ack("id","key",6,"error");assert "profile_error".equals(p.linkEvidence("id","key",6,0).get("linkState"));
        p.ack("id","key",6,"ok");assert "confirmed".equals(p.linkEvidence("id","key",6,0).get("linkState"));
        assert p.linkEvidence("id","other",6,0).isEmpty()&&p.linkEvidence("id","key",6,Presence.now()+1000).isEmpty();
        p.forget("id");assert p.linkEvidence("id","key",6,0).isEmpty();
        assert new Presence().linkEvidence("id","key",6,0).isEmpty();
        System.out.println("Link diagnostics: routed prefix, probe stages, fresh profile ACK, stale/other gateway rejection OK");
    }
}
