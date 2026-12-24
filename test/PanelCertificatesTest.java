package dev.hck.homecinema;

import java.security.*;
import java.security.cert.*;
import java.util.*;

public final class PanelCertificatesTest {
    public static void main(String[] args)throws Exception{
        KeyPairGenerator gen=KeyPairGenerator.getInstance("RSA");gen.initialize(2048);
        KeyPair caKey=gen.generateKeyPair(),leaf=gen.generateKeyPair();long now=System.currentTimeMillis();
        X509Certificate ca=PanelCertificates.root(caKey,now);
        assert ca.getBasicConstraints()==0&&ca.getKeyUsage()[5]&&ca.getExtensionValue("2.5.29.30")!=null;
        X509Certificate cert=PanelCertificates.leaf(leaf,ca,caKey.getPrivate(),"192.168.1.23",now);
        assert cert.getBasicConstraints()==-1&&cert.getExtendedKeyUsage().contains("1.3.6.1.5.5.7.3.1");
        assert cert.getSubjectAlternativeNames().stream().anyMatch(n->n.get(0).equals(7)&&n.get(1).equals("192.168.1.23"));
        CertPath path=CertificateFactory.getInstance("X.509").generateCertPath(Arrays.asList(cert));
        PKIXParameters parameters=new PKIXParameters(Collections.singleton(new TrustAnchor(ca,null)));parameters.setRevocationEnabled(false);
        CertPathValidator.getInstance("PKIX").validate(path,parameters);
        for(String bad:Arrays.asList("127.0.0.1","8.8.8.8","example.com","192.168.1.999","192.168.1.01")){
            try{PanelCertificates.leaf(leaf,ca,caKey.getPrivate(),bad,now);throw new AssertionError("Invalid LAN address accepted");}
            catch(Exception expected){}
        }
        System.out.println("Panel local CA, serverAuth/private IPv4 SAN, chain verification and rejection of public/loopback addresses");
    }
}
