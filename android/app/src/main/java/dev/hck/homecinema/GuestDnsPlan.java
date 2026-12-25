package dev.hck.homecinema;

import java.net.InetAddress;
import java.util.*;

/** Pure policy: no system settings, network selection, public resolver or proxy mutation. */
final class GuestDnsPlan {
    static final int PLAIN=1,NO_NETWORK=2,VPN=3,PRIVATE_DNS=4,PROXY=5,NO_DNS=6,UNKNOWN=7,CHANGED=8;
    final int reason;
    final List<String> names;
    private GuestDnsPlan(int reason,List<String> names){
        this.reason=reason;this.names=Collections.unmodifiableList(new ArrayList<>(names));
    }
    static GuestDnsPlan blocked(int reason){return new GuestDnsPlan(reason,Collections.emptyList());}
    static GuestDnsPlan select(boolean vpn,boolean privateDns,boolean proxy,List<InetAddress> addresses){
        if(privateDns)return blocked(PRIVATE_DNS);
        if(vpn)return blocked(VPN);
        if(proxy)return blocked(PROXY);
        List<String> names=new ArrayList<>();
        for(InetAddress addr:addresses){
            if(addr==null||addr.isAnyLocalAddress()||addr.isLoopbackAddress()||addr.isLinkLocalAddress()||addr.isMulticastAddress())continue;
            String name=addr.getHostAddress();
            if(name.indexOf('%')>=0||!name.matches("[0-9A-Fa-f:.]+"))continue;
            if(!names.contains(name)&&names.size()<3)names.add(name);
        }
        return names.isEmpty()?blocked(NO_DNS):new GuestDnsPlan(PLAIN,names);
    }
    boolean allowed(){return reason==PLAIN;}
    String resolv(){
        if(!allowed())throw new IllegalStateException("Resolver policy not supported");
        StringBuilder out=new StringBuilder();
        for(String name:names)out.append("nameserver ").append(name).append('\n');
        return out.append("options timeout:2 attempts:3\n").toString();
    }
    boolean same(GuestDnsPlan other){return other!=null&&reason==other.reason&&names.equals(other.names);}
    String label(){
        switch(reason){
            case PLAIN:return "DNS текущей сети Android";
            case NO_NETWORK:return "Нет активной сети Android";
            case VPN:return "VPN: совместимость DNS Linux не подтверждена";
            case PRIVATE_DNS:return "Private DNS: Linux не умеет гарантировать защищённый DNS";
            case PROXY:return "Системный прокси: соответствие маршрута Linux не подтверждено";
            case NO_DNS:return "Активная сеть не предоставила подходящий DNS";
            case CHANGED:return "Активная сеть изменилась";
            default:return "Политика DNS Android не определена";
        }
    }
}
