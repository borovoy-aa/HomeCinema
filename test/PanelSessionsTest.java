package dev.hck.homecinema;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public final class PanelSessionsTest {
    static final class Memory implements PanelSessions.Store {
        String value="";boolean writable=true;
        public String load(){return value;}
        public boolean save(String next){if(!writable)return false;value=next;return true;}
    }
    public static void main(String[] args){
        Memory memory=new Memory();AtomicLong wall=new AtomicLong(1_700_000_000_000L),mono=new AtomicLong();
        PanelSessions s=new PanelSessions(memory,wall::get,mono::get);
        String code=s.issue(false).code;
        String wrong=code.equals("00000000")?"11111111":"00000000";
        for(int i=0;i<5;i++)assert s.redeem(wrong)==null;
        assert s.redeem(code)==null;
        code=s.issue(false).code;mono.addAndGet(TimeUnit.MINUTES.toNanos(2));
        assert s.redeem(code)==null;
        code=s.issue(false).code;PanelSessions.Login reader=s.redeem(code);
        assert reader!=null&&!reader.session.admin&&s.redeem(code)==null;
        assert !memory.value.contains(reader.token)&&!memory.value.contains(code);
        assert s.authenticate(reader.token)!=null&&s.authenticate("bad")==null;
        assert reader.session.allows(reader.session.csrf)&&!reader.session.allows("bad");
        PanelSessions.Login admin=s.redeem(s.issue(true).code);assert admin!=null&&admin.session.admin;
        s=new PanelSessions(memory,wall::get,mono::get);
        assert !s.authenticate(reader.token).admin&&s.authenticate(admin.token).admin;
        assert s.logout(reader.token)&&s.authenticate(reader.token)==null;
        assert new PanelSessions(memory,wall::get,mono::get).authenticate(reader.token)==null;
        for(int i=0;i<3;i++)assert s.redeem(s.issue(false).code)!=null;
        assert s.count()==4&&s.redeem(s.issue(true).code)==null;
        assert s.revokeAll()&&s.count()==0&&new PanelSessions(memory,wall::get,mono::get).authenticate(admin.token)==null;
        memory.writable=false;assert s.redeem(s.issue(true).code)==null&&s.count()==0;
        memory.writable=true;PanelSessions.Login expires=s.redeem(s.issue(true).code);
        // A disable/enable transaction must clear durable credentials together
        // with the enabled flag; failed writes are reported and old credentials
        // are denied in the current process.
        PanelSessions.Login old=expires;
        memory.writable=false;
        assert !s.resetForToggle(()->memory.save(""))&&s.authenticate(old.token)==null;
        memory.writable=true;assert s.resetForToggle(()->memory.save(""));
        assert new PanelSessions(memory,wall::get,mono::get).authenticate(old.token)==null;
        expires=s.redeem(s.issue(true).code);
        wall.addAndGet(PanelSessions.SESSION_MS);assert s.authenticate(expires.token)==null;
        System.out.println("Panel auth: rate-limited one-time pairing, expiry, separated roles, hashed persistence, CSRF, logout/revoke, max sessions");
    }
}
