package dev.hck.homecinema;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import java.io.IOException;

/** One foreground remote lease on one saved TV + one routing context.
 * An address may stay the same across different home networks. Never store network handles. */
final class RemoteRoute {
    final String id;
    final Hub.ToolboxTarget target;
    private final Path path;

    static final class Path {
        final long primary, lan;
        private Path(long primary, long lan) { this.primary=primary; this.lan=lan; }
        static Path of(long systemDefault, long uniqueLan, boolean ambiguousLan) {
            if(ambiguousLan || systemDefault==0 && uniqueLan==0) return null;
            // Wi-Fi can have no Internet/default route. Gaining validation on the same
            // physical network should not invalidate a perfectly good local-only lease.
            return new Path(systemDefault!=0?systemDefault:uniqueLan, uniqueLan);
        }
        boolean same(Path other){return other!=null && primary==other.primary && lan==other.lan;}
    }
    RemoteRoute(String id, Hub.ToolboxTarget target, Path path) throws IOException {
        if(path==null)throw new IOException("Не удалось определить сеть ТВ. Проверьте подключение и откройте пульт снова.");
        this.id=id;this.target=target;this.path=path;
    }
    static Path networkPath(Context context){
        try{
            ConnectivityManager cm=context.getSystemService(ConnectivityManager.class);
            if(cm==null)return null;
            Network active=cm.getActiveNetwork();
            long primary=active==null?0:active.getNetworkHandle();
            if(active!=null && Hub.physicalLan(cm.getNetworkCapabilities(active)))return Path.of(primary,primary,false);
            // Mobile/VPN default or no default: keep the LAN's identity as well.
            // Wi-Fi without Internet is valid; no DNS lookup or probe is required.
            // A VPN may hide all physical networks. Then we know its handle only,
            // not whether its underlying physical link has changed.
            long local=0;
            for(Network n:cm.getAllNetworks()){
                if(!Hub.physicalLan(cm.getNetworkCapabilities(n)))continue;
                long next=n.getNetworkHandle();
                if(local!=0 && next!=local)return Path.of(primary,local,true);
                local=next;
            }
            return Path.of(primary,local,false);
        }catch(RuntimeException unavailable){return null;}
    }
    boolean matches(Path observed, Hub.ToolboxTarget current){return path.same(observed)&&target.same(current);}
    boolean same(RemoteRoute other){return other!=null&&id.equals(other.id)&&matches(other.path,other.target);}
}
