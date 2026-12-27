package io.github.seancheung.airplayer.service;

import java.security.SecureRandom;

/** Research receiver: visible, explicit start; media-only inactivity lease. */
public final class ReceiverPolicy {
    public static final long WAIT_MS=120_000L, IDLE_MS=300_000L, PIN_MS=60_000L, RECENT_MEDIA_MS=3_000L;
    private long last=-1,mediaAt=-1,pinAt=-1;
    private boolean pinUsed;
    public synchronized void begin(long now) {
        if(now<0)throw new IllegalArgumentException("monotonic time");
        last=now;mediaAt=-1;pinAt=-1;pinUsed=false;
    }
    /** Repeated callbacks cannot extend a challenge. Native gate independently
     * restricts the challenge to the issuing connection and its exact deadline. */
    public synchronized boolean pin(long now){
        if(expired(now)||pinUsed||mediaAt>=0)return false;
        if(pinAt<0)pinAt=now;
        return now>=pinAt&&now-pinAt<PIN_MS;
    }
    public synchronized boolean canRegister(long now){return !expired(now)&&pinAt>=0&&!pinUsed;}
    /** Claim at the verified SETUP authorization instant before durable write.
     * A slow disk commit cannot extend/reissue a PIN or authorize after expiry. */
    public synchronized boolean claimRegistration(long now){
        if(!canRegister(now))return false;
        pinAt=-1;pinUsed=true;return true;
    }
    public synchronized boolean completePin(long now){
        if(expired(now))return false;
        if(pinAt>=0){pinAt=-1;pinUsed=true;}
        return true;
    }
    public synchronized boolean media(long now){
        if(!completePin(now))return false;
        last=now;mediaAt=now;
        return true;
    }
    public synchronized boolean recentMedia(long now){
        return !expired(now)&&mediaAt>=0&&now>=mediaAt&&now-mediaAt<RECENT_MEDIA_MS;
    }
    public synchronized boolean expired(long now){
        return last<0||now<last||now-last>=(mediaAt<0?WAIT_MS:IDLE_MS)||
            pinAt>=0&&(now<pinAt||now-pinAt>=PIN_MS);
    }
    public synchronized void stop(){last=-1;mediaAt=-1;pinAt=-1;pinUsed=false;}
    public static byte[] newIdentity(SecureRandom random) {
        byte[] bytes = new byte[6];
        random.nextBytes(bytes);
        bytes[0] = (byte)((bytes[0] & 0xfc) | 2); // locally administered unicast
        return bytes;
    }
    public static String encodeIdentity(byte[] bytes) {
        if (bytes == null || bytes.length != 6 || (bytes[0] & 3) != 2) throw new IllegalArgumentException("identity");
        StringBuilder result = new StringBuilder(12);
        for (byte b : bytes) {
            int n = b & 255;
            result.append(Character.forDigit(n >>> 4,16));
            result.append(Character.forDigit(n & 15,16));
        }
        return result.toString();
    }
    public static byte[] decodeIdentity(String s) {
        if (s == null || !s.matches("[0-9a-f]{12}")) return null;
        byte[] bytes = new byte[6];
        for(int i=0;i<6;i++) bytes[i]=(byte)Integer.parseInt(s.substring(2*i,2*i+2),16);
        return (bytes[0]&3)==2 ? bytes : null;
    }
}
