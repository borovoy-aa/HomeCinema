package dev.hck.homecinema;

import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.math.BigInteger;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.*;
import javax.security.auth.x500.X500Principal;
import org.bouncycastle.x509.X509V3CertificateGenerator;
import org.bouncycastle.asn1.x509.*;
import org.json.JSONObject;
import dev.hck.diag.LanProbe;

/** Real HTTPS on loopback with an explicit fixture trust store; no disabled verification. */
public final class PanelCastBrowserFixture {
    public static void main(String[] args)throws Exception{
        System.setProperty("sun.net.http.allowRestrictedHeaders","true");
        KeyPairGenerator gen=KeyPairGenerator.getInstance("RSA");gen.initialize(2048);KeyPair keys=gen.generateKeyPair();
        X509V3CertificateGenerator certGen=new X509V3CertificateGenerator();X500Principal name=new X500Principal("CN=Panel test fixture");
        certGen.setSerialNumber(BigInteger.ONE);certGen.setIssuerDN(name);certGen.setSubjectDN(name);
        certGen.setNotBefore(new Date(System.currentTimeMillis()-60000));certGen.setNotAfter(new Date(System.currentTimeMillis()+3600000));
        certGen.setPublicKey(keys.getPublic());certGen.setSignatureAlgorithm("SHA256withRSA");
        certGen.addExtension(Extension.subjectAlternativeName,false,new GeneralNames(new GeneralName(GeneralName.iPAddress,"127.0.0.1")));
        X509Certificate cert=certGen.generate(keys.getPrivate());
        KeyStore serverKeys=KeyStore.getInstance("PKCS12");serverKeys.load(null,null);
        char[] password="synthetic-test".toCharArray();serverKeys.setKeyEntry("fixture",keys.getPrivate(),password,new java.security.cert.Certificate[]{cert});
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(serverKeys,password);
        SSLContext serverTls=SSLContext.getInstance("TLS");serverTls.init(km.getKeyManagers(),null,null);
        KeyStore trust=KeyStore.getInstance("PKCS12");trust.load(null,null);trust.setCertificateEntry("fixture",cert);
        TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(trust);
        SSLContext clientTls=SSLContext.getInstance("TLS");clientTls.init(null,tm.getTrustManagers(),null);
        PanelSessions sessions=new PanelSessions(new PanelSessions.Store(){String value="";public String load(){return value;}public boolean save(String s){value=s;return true;}});
        AtomicInteger commands=new AtomicInteger();java.util.concurrent.atomic.AtomicBoolean enabled=new java.util.concurrent.atomic.AtomicBoolean(true);
        File inbox=java.nio.file.Files.createTempDirectory("node-drop-https").toFile();NodeDrop drop=new NodeDrop(inbox);
        PanelRemoteTest.Fixture remoteFixture=new PanelRemoteTest.Fixture();
        PanelHttp http=new PanelHttp("127.0.0.1",0,sessions,new PanelHttp.Backend(){
            public PanelRemote remote(){return remoteFixture.remote;}
            public PanelStatus status(){return new PanelStatus(true,true,false,false,false,false,true,1,2,10,1000,700,4000,300,80,3.0,31.0,Arrays.asList(new PanelStatus.Tv("Гостиная",true,true,45.5,Map.of("host","192.168.1.22","key","fixture-secret"),new Presence.TvEvidence(true,10,15,8,8,"ok",20)),new PanelStatus.Tv("Other",false,false,-1)),new org.json.JSONArray(),"ready","off","off",true,true,true,Collections.singletonMap("severity","ok"));}
            public boolean command(PanelHttp.Command cmd){commands.incrementAndGet();return cmd==PanelHttp.Command.START_ONLINE;}
            public boolean available(){return enabled.get();}
            public byte[] logs(){return "redacted fixture".getBytes(java.nio.charset.StandardCharsets.UTF_8);}
            public Map<String,Object> pulse(){return Map.of("available",true,"events",List.of(Map.of("title","Fixture","level",1)));}
        },n->new FileInputStream(new File("android/app/src/main/assets/panel",n)),drop);
        http.makeSecure(serverTls.getServerSocketFactory(),new String[]{"TLSv1.2"});http.start(3000,true);
        try{
            String pc=sessions.redeem(sessions.issue(true).code).token;
            String phone=sessions.redeem(sessions.issue(true).code).token;
            String reader=sessions.redeem(sessions.issue(false).code).token;
            System.out.println(new JSONObject().put("origin",http.origin()).put("pc",pc).put("phone",phone).put("reader",reader));
            System.out.flush();
            // Parent Python holds stdin open; EOF shuts down fixture.
            System.in.read();
        }finally{http.cancelCast();http.stop();drop.cancel();inbox.delete();}
    }
}
