package dev.hck.homecinema;

/** Pure monotonic throttle. A CA near its expiry can only issue a short-lived
 * leaf; check it at most daily while valid rather than regenerate RSA keys and
 * restart the LAN socket on every supervisor tick. */
final class PanelRenewal {
    static final long DAY=86400000L;
    private PanelRenewal(){}
    static boolean needsRenewal(boolean ready,long expiry,long wall,long issued,long now){
        if(!ready||expiry<=wall)return true;
        if(expiry-wall>7*DAY)return false;
        return issued<0||now<issued||now-issued>=DAY;
    }
}
