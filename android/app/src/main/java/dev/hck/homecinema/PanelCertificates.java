package dev.hck.homecinema;

import org.bouncycastle.x509.X509V3CertificateGenerator;
import org.bouncycastle.asn1.x509.*;
import java.math.BigInteger;
import java.net.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.Date;
import javax.security.auth.x500.X500Principal;

/** The browser CA is separate from the existing TV identity. Only private IPv4
 * server certificates can be issued through this class. No generic signing API. */
final class PanelCertificates {
    private static final long DAY=86400000L;
    private static final SecureRandom RANDOM=new SecureRandom();
    private static X509V3CertificateGenerator base(PublicKey key,X500Principal subject,X500Principal issuer,Date before,Date after){
        X509V3CertificateGenerator g=new X509V3CertificateGenerator();
        g.setSerialNumber(new BigInteger(128,RANDOM).add(BigInteger.ONE));g.setSubjectDN(subject);g.setIssuerDN(issuer);
        g.setNotBefore(before);g.setNotAfter(after);g.setPublicKey(key);g.setSignatureAlgorithm("SHA256withRSA");
        return g;
    }
    static X509Certificate root(KeyPair key,long now)throws Exception{
        X500Principal name=new X500Principal("CN=NODE01 Panel local CA");
        X509V3CertificateGenerator g=base(key.getPublic(),name,name,new Date(now-DAY),new Date(now+1825*DAY));
        g.addExtension(Extension.basicConstraints,true,new BasicConstraints(0));
        g.addExtension(Extension.keyUsage,true,new KeyUsage(KeyUsage.keyCertSign|KeyUsage.cRLSign));
        GeneralSubtree[] allowed={
            new GeneralSubtree(new GeneralName(GeneralName.iPAddress,"10.0.0.0/8")),
            new GeneralSubtree(new GeneralName(GeneralName.iPAddress,"172.16.0.0/12")),
            new GeneralSubtree(new GeneralName(GeneralName.iPAddress,"192.168.0.0/16"))
        };
        g.addExtension(Extension.nameConstraints,true,new NameConstraints(allowed,null));
        X509Certificate result=g.generate(key.getPrivate());result.verify(key.getPublic());return result;
    }
    static X509Certificate leaf(KeyPair leaf,X509Certificate root,PrivateKey rootKey,String address,long now)throws Exception{
        if(address==null||!address.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))throw new IllegalArgumentException("Not IPv4");
        InetAddress ip=InetAddress.getByName(address);
        if(!(ip instanceof Inet4Address)||!ip.isSiteLocalAddress()||!address.equals(ip.getHostAddress()))throw new IllegalArgumentException("Not private IPv4");
        root.checkValidity(new Date(now));
        long expiry=Math.min(now+180*DAY,root.getNotAfter().getTime()-DAY);
        if(expiry<=now)throw new GeneralSecurityException("Local CA expired");
        X509V3CertificateGenerator g=base(leaf.getPublic(),new X500Principal("CN=NODE01 Panel"),root.getSubjectX500Principal(),new Date(now-DAY),new Date(expiry));
        g.addExtension(Extension.basicConstraints,true,new BasicConstraints(false));
        g.addExtension(Extension.keyUsage,true,new KeyUsage(KeyUsage.digitalSignature|KeyUsage.keyEncipherment));
        g.addExtension(Extension.extendedKeyUsage,false,new ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth));
        g.addExtension(Extension.subjectAlternativeName,false,new GeneralNames(new GeneralName(GeneralName.iPAddress,address)));
        X509Certificate certificate=g.generate(rootKey);certificate.verify(root.getPublicKey());return certificate;
    }
}
