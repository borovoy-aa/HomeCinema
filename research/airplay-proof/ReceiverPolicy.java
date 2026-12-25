package io.github.seancheung.airplayer.service;

import java.security.SecureRandom;

/** Research receiver: visible, explicit start; media-only inactivity lease. */
public final class ReceiverPolicy {
    public static final long IDLE_MS = 300_000L;
    private long last = -1;
    public synchronized void begin(long now) {
        if (now < 0) throw new IllegalArgumentException("monotonic time");
        last = now;
    }
    public synchronized boolean media(long now) {
        if (last < 0 || now < last || now - last >= IDLE_MS) return false;
        last = now;
        return true;
    }
    public synchronized boolean expired(long now) {
        return last < 0 || now < last || now-last >= IDLE_MS;
    }
    public synchronized void stop() { last = -1; }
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
