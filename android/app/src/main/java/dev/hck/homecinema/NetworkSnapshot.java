package dev.hck.homecinema;

import android.content.Context;
import android.net.*;
import android.os.Build;

/** Snapshot only the app's default network, not other available Wi-Fi/Ethernet links. */
final class NetworkSnapshot {
    final Network network;
    final GuestDnsPlan dns;
    final int flags;
    private NetworkSnapshot(Network n,GuestDnsPlan d,int flags){this.network=n;this.dns=d;this.flags=flags;}
    static NetworkSnapshot read(Context context){
        try{
            ConnectivityManager cm=context.getSystemService(ConnectivityManager.class);
            if(cm==null)return failed(GuestDnsPlan.UNKNOWN);
            Network n=cm.getActiveNetwork();
            if(n==null)return failed(GuestDnsPlan.NO_NETWORK);
            NetworkCapabilities cap=cm.getNetworkCapabilities(n);
            LinkProperties lp=cm.getLinkProperties(n);
            if(cap==null||lp==null)return failed(GuestDnsPlan.UNKNOWN);
            boolean vpn=cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)||!cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN);
            // Named strict DNS may fail validation; do not treat that as consent to plaintext.
            boolean privateDns=Build.VERSION.SDK_INT>=28&&(lp.isPrivateDnsActive()||lp.getPrivateDnsServerName()!=null);
            boolean proxy=cm.getDefaultProxy()!=null||lp.getHttpProxy()!=null;
            int flags=(vpn?1:0)|(privateDns?2:0)|(proxy?4:0)|(cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)?8:0)|
                (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)?16:0)|(cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)?32:0)|
                (cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)?64:0);
            GuestDnsPlan plan=GuestDnsPlan.select(vpn,privateDns,proxy,lp.getDnsServers());
            if(!n.equals(cm.getActiveNetwork()))return failed(GuestDnsPlan.CHANGED);
            return new NetworkSnapshot(n,plan,flags);
        }catch(Exception e){return failed(GuestDnsPlan.UNKNOWN);}
    }
    private static NetworkSnapshot failed(int reason){return new NetworkSnapshot(null,GuestDnsPlan.blocked(reason),0);}
    boolean same(NetworkSnapshot other){
        return other!=null&&network!=null&&network.equals(other.network)&&dns.same(other.dns)&&flags==other.flags;
    }
}
