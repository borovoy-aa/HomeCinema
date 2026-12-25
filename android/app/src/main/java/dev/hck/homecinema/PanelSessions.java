package dev.hck.homecinema;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.BooleanSupplier;

/** Independent browser credentials; never accepts TV pairing/access keys. */
final class PanelSessions {
    interface Store { String load(); boolean save(String value); }
    static final long SESSION_MS=TimeUnit.DAYS.toMillis(7);
    private static final long PAIR_NS=TimeUnit.MINUTES.toNanos(2);
    private static final int MAX_SESSIONS=4, MAX_ATTEMPTS=5;
    static final class Session {
        final String hash,csrf;
        final boolean admin;
        final long expires;
        Session(String hash,String csrf,boolean admin,long expires){this.hash=hash;this.csrf=csrf;this.admin=admin;this.expires=expires;}
        boolean allows(String candidate){return secureEquals(csrf,candidate);}
    }
    static final class Pairing {
        final String code;final boolean admin;
        Pairing(String code,boolean admin){this.code=code;this.admin=admin;}
    }
    static final class Login {
        final String token;
        final Session session;
        Login(String token,Session session){this.token=token;this.session=session;}
    }
    private final Store store;
    private final LongSupplier wall,mono;
    private final SecureRandom random=new SecureRandom();
    private final LinkedHashMap<String,Session> sessions=new LinkedHashMap<>();
    private String pairHash;
    private long pairDeadline;
    private int attempts;
    private boolean pairAdmin;
    PanelSessions(Store store){this(store,System::currentTimeMillis,System::nanoTime);}
    PanelSessions(Store store,LongSupplier wall,LongSupplier mono){
        this.store=store;this.wall=wall;this.mono=mono;
        String stored=store.load();
        if(stored==null||stored.length()>4096)return;
        for(String row:stored.split("\n")){
            String[] f=row.split("\t",-1);
            try{
                if(f.length!=4||!f[0].matches("[0-9a-f]{64}")||!f[1].matches("[A-Za-z0-9_-]{43}")||
                    !("1".equals(f[2])||"0".equals(f[2])))continue;
                long expiry=Long.parseLong(f[3]);
                if(expiry<=wall.getAsLong()||expiry-wall.getAsLong()>SESSION_MS)continue;
                sessions.put(f[0],new Session(f[0],f[1],"1".equals(f[2]),expiry));
                if(sessions.size()>=MAX_SESSIONS)break;
            }catch(RuntimeException ignored){}
        }
    }
    synchronized Pairing issue(boolean admin){
        String code=String.format(Locale.ROOT,"%08d",random.nextInt(100000000));
        pairHash=hash(code);pairDeadline=mono.getAsLong()+PAIR_NS;pairAdmin=admin;attempts=0;
        return new Pairing(code,admin);
    }
    synchronized Login redeem(String code){
        if(pairHash==null||pairDeadline-mono.getAsLong()<=0||attempts>=MAX_ATTEMPTS){clearPair();return null;}
        attempts++;
        if(code==null||!code.matches("[0-9]{8}")||!secureEquals(pairHash,hash(code))){
            if(attempts>=MAX_ATTEMPTS)clearPair();
            return null;
        }
        boolean admin=pairAdmin;clearPair();prune();
        // Do not silently revoke an existing browser when the limit is reached.
        if(sessions.size()>=MAX_SESSIONS)return null;
        String token=randomToken(),hash=hash(token);
        Session s=new Session(hash,randomToken(),admin,wall.getAsLong()+SESSION_MS);
        sessions.put(hash,s);
        if(!persist()){sessions.remove(hash);return null;}
        return new Login(token,s);
    }
    synchronized Session authenticate(String token){
        if(token==null||!token.matches("[A-Za-z0-9_-]{43}"))return null;
        prune();return sessions.get(hash(token));
    }
    synchronized boolean stillActive(Session expected){
        prune();return expected!=null&&sessions.get(expected.hash)==expected;
    }
    synchronized boolean logout(String token){
        Session session=authenticate(token);
        if(session==null)return true;
        sessions.remove(session.hash);
        return persist();
    }
    synchronized boolean revokeAll(){
        clearPair();sessions.clear();return persist();
    }
    /** Keep credential invalidation and the durable enabled flag in one store
     * transaction. The caller writes both fields atomically to SharedPreferences.
     * If it fails, deny the old credentials in this process and report failure. */
    synchronized boolean resetForToggle(BooleanSupplier persistToggle){
        clearPair();sessions.clear();return persistToggle.getAsBoolean();
    }
    synchronized int count(){prune();return sessions.size();}
    synchronized void clearPair(){pairHash=null;pairDeadline=0;attempts=0;pairAdmin=false;}
    private void prune(){
        long now=wall.getAsLong();
        sessions.values().removeIf(s->s.expires<=now||s.expires-now>SESSION_MS);
    }
    private boolean persist(){
        StringBuilder out=new StringBuilder();
        for(Session s:sessions.values())out.append(s.hash).append('\t').append(s.csrf).append('\t')
            .append(s.admin?'1':'0').append('\t').append(s.expires).append('\n');
        return store.save(out.toString());
    }
    private String randomToken(){
        byte[] bytes=new byte[32];random.nextBytes(bytes);return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    private static String hash(String value){
        try{
            byte[] bytes=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII));
            char[] result=new char[64];String hex="0123456789abcdef";
            for(int i=0;i<bytes.length;i++){int b=bytes[i]&255;result[2*i]=hex.charAt(b>>>4);result[2*i+1]=hex.charAt(b&15);}
            return new String(result);
        }catch(Exception impossible){throw new IllegalStateException(impossible);}
    }
    private static boolean secureEquals(String a,String b){
        return a!=null&&b!=null&&MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII),b.getBytes(StandardCharsets.US_ASCII));
    }
}
