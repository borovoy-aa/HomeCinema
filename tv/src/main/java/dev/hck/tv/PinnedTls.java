package dev.hck.tv;

import javax.net.ssl.*;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

/** One immutable trust context for the current home pin, not one per HTTP request. */
final class PinnedTls {
    private static final char[] HEX="0123456789abcdef".toCharArray();
    private static String cachedPin;
    private static SSLSocketFactory cachedFactory;

    static String fingerprint(X509Certificate cert)throws Exception {
        byte[] raw=MessageDigest.getInstance("SHA-256").digest(cert.getEncoded());
        char[] hex=new char[raw.length*2];
        for(int i=0;i<raw.length;i++){
            int b=raw[i]&255;hex[2*i]=HEX[b>>>4];hex[2*i+1]=HEX[b&15];
        }
        return new String(hex);
    }

    static synchronized SSLSocketFactory factory(String pin)throws Exception {
        if(pin==null||!pin.matches("[0-9a-f]{64}"))throw new CertificateException("Invalid home pin");
        if(pin.equals(cachedPin)&&cachedFactory!=null)return cachedFactory;
        X509TrustManager trust=new X509TrustManager(){
            @Override public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
            @Override public void checkClientTrusted(X509Certificate[] chain,String a)throws CertificateException{throw new CertificateException();}
            @Override public void checkServerTrusted(X509Certificate[] chain,String a)throws CertificateException{
                try{
                    chain[0].checkValidity();
                    if(pin.equals(fingerprint(chain[0])))return;
                }catch(Exception ignored){}
                throw new CertificateException("Unknown home");
            }
        };
        SSLContext context=SSLContext.getInstance("TLS");
        context.init(null,new TrustManager[]{trust},null);
        cachedFactory=context.getSocketFactory();
        cachedPin=pin;
        return cachedFactory;
    }
}
