package io.github.seancheung.airplayer.service;
import java.util.Base64;
public final class TrustedKeyStoreTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static String key(int n){byte[] bytes=new byte[32];bytes[0]=(byte)n;bytes[31]=(byte)(n+1);return Base64.getEncoder().encodeToString(bytes);}
    static final class Disk implements TrustedKeyStore.Backend {
        String data; boolean fail; boolean throwRead;
        public String load(){if(throwRead)throw new IllegalStateException();return data;}
        public boolean save(String s){if(fail)return false;data=s;return true;}
    }
    public static void main(String[] args){
        Disk d=new Disk();TrustedKeyStore s=new TrustedKeyStore(d);
        check(s.healthy()&&s.count()==0);check(!s.trusted(key(1)));
        check(s.remember(key(1)));check(s.trusted(key(1))&&s.count()==1);
        check(s.remember(key(1))&&s.count()==1);
        TrustedKeyStore receiving=new TrustedKeyStore(d);
        check(receiving.trusted(key(1))&&!receiving.trusted(key(2))); // new process
        check(!receiving.remember("not a key"));check(!receiving.trusted("not a key"));
        for(int i=2;i<=16;i++)check(receiving.remember(key(i)));
        check(!receiving.remember(key(17))&&receiving.count()==16);
        check(receiving.forgetAll());check(new TrustedKeyStore(d).count()==0);
        check(!new TrustedKeyStore(d).trusted(key(1))); // revocation survives restart
        check(receiving.remember(key(7)));d.fail=true;
        check(!receiving.remember(key(8))&&!receiving.healthy()&&!receiving.trusted(key(7)));
        check(!receiving.forgetAll());check(receiving.count()==-1);d.fail=false;
        check(receiving.forgetAll()&&receiving.healthy());
        d.data=key(3)+"\n"+key(3);TrustedKeyStore corrupt=new TrustedKeyStore(d);
        check(!corrupt.healthy()&&!corrupt.trusted(key(3)));check(corrupt.forgetAll());
        d.data="invalid";check(!new TrustedKeyStore(d).healthy());
        d.throwRead=true;check(!new TrustedKeyStore(d).healthy());d.throwRead=false;
        check(!TrustedKeyStore.valid(Base64.getEncoder().encodeToString(new byte[32])));
        System.out.println("TrustedKeyStore: canonical keys, persistence, duplicate/cap, revoke/reload, failed/corrupt storage fail closed OK");
    }
}
