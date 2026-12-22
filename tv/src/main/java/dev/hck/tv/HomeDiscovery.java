package dev.hck.tv;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

final class HomeDiscovery {
    private static final String TYPE="_homecinema._tcp.";
    static boolean matchesName(String name,String pin){
        if(name==null||pin==null||!pin.matches("[0-9a-f]{64}"))return false;
        String expected="hc-"+pin.substring(0,16);
        return name.equals(expected)||name.startsWith(expected+" (");
    }
    @SuppressWarnings("deprecation") static List<String> find(Context ctx,String pin,String oldHost){
        if(!pin.matches("[0-9a-f]{64}"))return Collections.emptyList();
        NsdManager nsd=ctx.getSystemService(NsdManager.class);
        if(nsd==null)return Collections.emptyList();
        BlockingQueue<NsdServiceInfo> queue=new LinkedBlockingQueue<>(8);
        Set<String> seen=new HashSet<>(),hosts=new LinkedHashSet<>();
        final NsdManager.DiscoveryListener discovery=new NsdManager.DiscoveryListener(){
            public void onDiscoveryStarted(String s){}
            public void onDiscoveryStopped(String s){}
            public void onStartDiscoveryFailed(String s,int err){}
            public void onStopDiscoveryFailed(String s,int err){}
            public void onServiceLost(NsdServiceInfo s){}
            public void onServiceFound(NsdServiceInfo s){
                String name=s.getServiceName();
                if(matchesName(name,pin))queue.offer(s);
            }
        };
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        try{
            nsd.discoverServices(TYPE,NsdManager.PROTOCOL_DNS_SD,discovery);
            while(hosts.size()<3&&seen.size()<4){
                long left=deadline-System.nanoTime();if(left<=0)break;
                NsdServiceInfo s=queue.poll(left,TimeUnit.NANOSECONDS);if(s==null)break;
                if(!seen.add(s.getServiceName()))continue;
                CompletableFuture<NsdServiceInfo> resolved=new CompletableFuture<>();
                nsd.resolveService(s,new NsdManager.ResolveListener(){
                    public void onResolveFailed(NsdServiceInfo i,int e){resolved.complete(null);}
                    public void onServiceResolved(NsdServiceInfo i){resolved.complete(i);}
                });
                left=deadline-System.nanoTime();if(left<=0)break;
                NsdServiceInfo info=resolved.get(left,TimeUnit.NANOSECONDS);
                if(info==null||info.getPort()!=18761)continue;
                InetAddress addr=info.getHost();
                if(addr instanceof Inet4Address&&addr.isSiteLocalAddress()&&!addr.getHostAddress().equals(oldHost))hosts.add(addr.getHostAddress());
            }
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
        catch(Exception ignored){}
        finally{try{nsd.stopServiceDiscovery(discovery);}catch(Exception ignored){}}
        return new ArrayList<>(hosts);
    }
}
