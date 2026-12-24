package dev.hck.homecinema;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import javax.net.ssl.*;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.*;
import java.util.Arrays;
import javax.security.auth.x500.X500Principal;

/** Dedicated local CA private key remains in Android Keystore. Only its public
 * certificate is shareable; TV certificates and tokens are untouched.
 * All creation/signing occurs on the supervisor, never Android UI. */
final class PanelIdentity {
    private static final String ALIAS="node01-panel-ca-v1";
    final X509Certificate ca;
    final SSLContext tls;
    final String fingerprint;
    final long expiresAt;
    private PanelIdentity(X509Certificate ca,SSLContext tls,long expiresAt)throws Exception{
        this.ca=ca;this.tls=tls;this.expiresAt=expiresAt;fingerprint=Identity.hex(MessageDigest.getInstance("SHA-256").digest(ca.getEncoded()));
    }
    static File rootFile(Context context){return new File(context.getNoBackupFilesDir(),"node01-panel-ca.cer");}
    static synchronized PanelIdentity create(Context context,String local)throws Exception{
        KeyStore android=KeyStore.getInstance("AndroidKeyStore");android.load(null);
        File file=rootFile(context);
        if(!android.containsAlias(ALIAS)){
            if(file.exists())throw new GeneralSecurityException("CA key missing; do not replace automatically");
            KeyPairGenerator generator=KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA,"AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_SIGN|KeyProperties.PURPOSE_VERIFY)
                .setKeySize(2048).setDigests(KeyProperties.DIGEST_SHA256)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .setCertificateSubject(new X500Principal("CN=NODE01 Panel local CA")).build());
            generator.generateKeyPair();
        }
        PrivateKey rootKey=(PrivateKey)android.getKey(ALIAS,null);
        PublicKey publicKey=android.getCertificate(ALIAS).getPublicKey();
        if(rootKey==null||rootKey.getEncoded()!=null)throw new GeneralSecurityException("Nonexportable CA key required");
        long now=System.currentTimeMillis();X509Certificate ca;
        if(file.isFile()){
            try(InputStream in=new FileInputStream(file)){ca=(X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(in);}
            if(!Arrays.equals(ca.getPublicKey().getEncoded(),publicKey.getEncoded())||ca.getBasicConstraints()!=0)throw new GeneralSecurityException("CA identity mismatch");
            ca.verify(publicKey);ca.checkValidity();
        }else{
            ca=PanelCertificates.root(new KeyPair(publicKey,rootKey),now);
            File tmp=new File(file.getParentFile(),file.getName()+".tmp");
            try{
                try(FileOutputStream out=new FileOutputStream(tmp)){out.write(ca.getEncoded());out.getFD().sync();}
                Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING);
            }finally{tmp.delete();}
        }
        KeyPairGenerator leafGenerator=KeyPairGenerator.getInstance("RSA");leafGenerator.initialize(2048);
        KeyPair leaf=leafGenerator.generateKeyPair();
        X509Certificate cert=PanelCertificates.leaf(leaf,ca,rootKey,local,now);
        char[] password=Identity.token().toCharArray();
        try{
            KeyStore store=KeyStore.getInstance("PKCS12");store.load(null,password);
            store.setKeyEntry("panel",leaf.getPrivate(),password,new java.security.cert.Certificate[]{cert,ca});
            KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(store,password);
            SSLContext ssl=SSLContext.getInstance("TLS");ssl.init(km.getKeyManagers(),null,null);
            return new PanelIdentity(ca,ssl,cert.getNotAfter().getTime());
        }finally{Arrays.fill(password,'\0');}
    }
}
