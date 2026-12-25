package dev.hck.homecinema;
import java.io.IOException;
final class EmbeddedByeDpiTest {
    public static void main(String[] args)throws Exception{
        assert EmbeddedByeDpi.validProfile(0);
        assert EmbeddedByeDpi.validProfile(1);
        assert !EmbeddedByeDpi.validProfile(2);
        assert !EmbeddedByeDpi.validProfile("1");
        assert !EmbeddedByeDpi.validProfile(1.1);
        assert EmbeddedByeDpi.approvedHost("").isEmpty();
        assert EmbeddedByeDpi.approvedHost("a.example.org").equals("a.example.org");
        for(String host:new String[]{"127.0.0.1","localhost","EXAMPLE.org","foo..org","bad-.org","-bad.org","https://example.org","a.org:443","a.org/","a@b.org","a.org\n","a.org."}){
            try{EmbeddedByeDpi.approvedHost(host);throw new AssertionError(host);}catch(IOException expected){}
        }
        System.out.println("Embedded ByeDPI profile and approved-host gates PASS");
    }
}
