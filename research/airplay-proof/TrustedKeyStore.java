package io.github.seancheung.airplayer.service;

import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Bounded private public-key allowlist. Backing storage must commit atomically.
 * Does not prove a key owns a signature; the native verified protocol does that.
 */
public final class TrustedKeyStore {
    public static final int LIMIT=16;
    private static final int KEY_LENGTH=44;
    public interface Backend {
        String load() throws Exception;
        boolean save(String record) throws Exception;
    }
    private final Backend backend;
    private Set<String> keys=new LinkedHashSet<>();
    private boolean healthy;
    public TrustedKeyStore(Backend backend) {
        if(backend==null)throw new IllegalArgumentException("backend");
        this.backend=backend;
        try {
            String raw=backend.load();
            if(raw==null||raw.isEmpty()){healthy=true;return;}
            if(raw.length()>LIMIT*(KEY_LENGTH+1))return;
            String[] rows=raw.split("\n",-1);
            if(rows.length>LIMIT)return;
            Set<String> parsed=new LinkedHashSet<>();
            for(String key:rows)if(!valid(key)||!parsed.add(key))return;
            keys=parsed;healthy=true;
        }catch(Exception ignored){healthy=false;}
    }
    public static boolean valid(String key) {
        if(key==null||key.length()!=KEY_LENGTH||!key.endsWith("="))return false;
        try {
            byte[] raw=Base64.getDecoder().decode(key);
            if(raw.length!=32||!Base64.getEncoder().encodeToString(raw).equals(key))return false;
            int bits=0;for(byte b:raw)bits|=b&255;
            return bits!=0;
        }catch(IllegalArgumentException ex){return false;}
    }
    public synchronized boolean healthy(){return healthy;}
    public synchronized int count(){return healthy?keys.size():-1;}
    public synchronized boolean trusted(String key){return healthy&&valid(key)&&keys.contains(key);}
    /** Only call after native PIN pairing and successful key verification. */
    public synchronized boolean remember(String key){
        if(!healthy||!valid(key))return false;
        if(keys.contains(key))return true;
        if(keys.size()>=LIMIT)return false;
        Set<String> next=new LinkedHashSet<>(keys);next.add(key);
        if(!write(next)){healthy=false;return false;}
        keys=next;return true;
    }
    /** Caller first ends active receiver. On failure no key is accepted in this process. */
    public synchronized boolean forgetAll(){
        Set<String> empty=new LinkedHashSet<>();
        if(!write(empty)){healthy=false;keys=empty;return false;}
        keys=empty;healthy=true;return true;
    }
    private boolean write(Set<String> record){
        try{return backend.save(String.join("\n",record));}
        catch(Exception ignored){return false;}
    }
}
