package dev.hck.homecinema;

import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

/** Observe the app's default network for the Hub lifetime. No new probe or worker. */
final class DefaultNetworkWatch implements AutoCloseable {
    private final ConnectivityManager manager;
    private final NetworkChangeSignal signal=new NetworkChangeSignal();
    private final ConnectivityManager.NetworkCallback callback=new ConnectivityManager.NetworkCallback(){
        @Override public void onAvailable(Network network){changed();}
        @Override public void onLost(Network network){changed();}
        @Override public void onLinkPropertiesChanged(Network network,LinkProperties properties){changed();}
        @Override public void onCapabilitiesChanged(Network network,NetworkCapabilities capabilities){changed();}
        @Override public void onBlockedStatusChanged(Network network,boolean blocked){changed();}
    };
    private final boolean registered;
    DefaultNetworkWatch(ConnectivityManager manager){
        this.manager=manager;
        boolean ok=false;
        if(manager!=null){
            try{manager.registerDefaultNetworkCallback(callback);ok=true;}
            catch(RuntimeException ignored){}
        }
        registered=ok;
    }
    private void changed(){signal.changed();}
    // Consume outside the callback so ConnectivityManager queries occur on the
    // existing serialized supervisor. A concurrent event remains pending.
    boolean consume(){return signal.consume();}
    @Override public void close(){
        if(signal.close()&&registered){
            try{manager.unregisterNetworkCallback(callback);}catch(RuntimeException ignored){}
        }
    }
}
