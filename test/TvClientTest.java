package dev.hck.tv;

import javax.net.ssl.SSLSocketFactory;
import java.security.cert.CertificateException;
import java.util.*;

public final class TvClientTest {
    public static void main(String[] args)throws Exception{
        String home="a".repeat(64),other="b".repeat(64);
        SSLSocketFactory a=PinnedTls.factory(home);
        assert a==PinnedTls.factory(home);
        assert a!=PinnedTls.factory(other);
        try{PinnedTls.factory("invalid");throw new AssertionError();}catch(CertificateException expected){}
        assert LocalResourcePolicy.localIndex("http://localhost/index.html");
        assert LocalResourcePolicy.localIndex("http://localhost/index.html#settings");
        assert LocalResourcePolicy.localIndex("http://localhost/index.html?mode=test#settings");
        assert !LocalResourcePolicy.localIndex("http://localhost.evil.test/index.html");
        assert !LocalResourcePolicy.localIndex("http://localhost:8888/index.html");
        assert !LocalResourcePolicy.localIndex("http://user@localhost/index.html");
        assert !LocalResourcePolicy.localIndex("https://localhost/index.html");
        assert !LocalResourcePolicy.localIndex("http://localhost/other.html");
        assert LocalResourcePolicy.allowed(Collections.emptyMap());
        assert LocalResourcePolicy.allowed(Map.of("origin","http://localhost","Referer","http://localhost/index.html","Sec-Fetch-Site","same-origin"));
        assert !LocalResourcePolicy.allowed(Map.of("ORIGIN","https://example.test"));
        assert !LocalResourcePolicy.allowed(Map.of("Referer","http://localhost.evil.test/index.html"));
        assert !LocalResourcePolicy.allowed(Map.of("sec-fetch-site","cross-site"));
        System.out.println("TV: reusable pin-scoped TLS factory, new context on home change, cross-origin metadata denial");
    }
}
