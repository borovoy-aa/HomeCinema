package dev.hck.homecinema;
import android.content.Context;
import java.math.BigInteger;
import java.util.Date;
import java.security.*;
import java.security.cert.X509Certificate;
import javax.security.auth.x500.X500Principal;
import java.io.*;
import org.bouncycastle.x509.X509V3CertificateGenerator;

final class Identity {
    final PrivateKey key;
    final X509Certificate cert;
    final KeyStore store;
    final char[] password;
    static synchronized Identity load(Context c,String name) throws Exception {
        return new Identity(new File(c.getNoBackupFilesDir(), name+".p12"));
    }
    private Identity(File file) throws Exception {
        File companion=new File(file+".secret");
        if(!companion.exists()){
            if(file.exists())throw new IOException("Missing local secret");
            try(DataOutputStream out=new DataOutputStream(new FileOutputStream(companion))){out.writeUTF(token());}
        }
        try(DataInputStream in=new DataInputStream(new FileInputStream(companion))){password=in.readUTF().toCharArray();}
        store=KeyStore.getInstance("PKCS12");
        if(file.exists()){
            try(InputStream s=new FileInputStream(file)){store.load(s,password);}
        }else{
            store.load(null,password);
            KeyPairGenerator gen=KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            KeyPair pair=gen.generateKeyPair();
            X500Principal name=new X500Principal("CN=HomeCinema");
            X509V3CertificateGenerator x=new X509V3CertificateGenerator();
            x.setSerialNumber(new BigInteger(128,new SecureRandom()).add(BigInteger.ONE));
            x.setSubjectDN(name);x.setIssuerDN(name);
            x.setNotBefore(new Date(System.currentTimeMillis()-86400000L));
            x.setNotAfter(new Date(System.currentTimeMillis()+315576000000L));
            x.setPublicKey(pair.getPublic());x.setSignatureAlgorithm("SHA256withRSA");
            X509Certificate signed=x.generate(pair.getPrivate());
            store.setKeyEntry("identity", pair.getPrivate(),password,new X509Certificate[]{signed});
            File tmp=new File(file+".part");
            try(OutputStream s=new FileOutputStream(tmp)){store.store(s,password);}
            if(!tmp.renameTo(file))throw new IOException();
        }
        key=(PrivateKey)store.getKey("identity",password);
        cert=(X509Certificate)store.getCertificate("identity");
    }
    static String hex(byte[] data){
        StringBuilder s=new StringBuilder();
        for(byte b:data)s.append(String.format(java.util.Locale.US,"%02x",b&255));
        return s.toString();
    }
    static String token(){
        byte[] raw=new byte[32];new SecureRandom().nextBytes(raw);return hex(raw);
    }
    String pin() throws Exception {return hex(MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()));}
}
