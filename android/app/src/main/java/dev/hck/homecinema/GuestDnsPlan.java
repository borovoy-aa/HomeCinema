package dev.hck.homecinema;

import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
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
    /** Exact, bounded read: an old or partially rewritten resolver file never
     * certifies the current guest environment. No file content is exported. */
    boolean matches(File file)throws IOException {
        if(!allowed()||!file.isFile())return false;
        byte[] expected=resolv().getBytes(StandardCharsets.UTF_8);
        try(InputStream input=new FileInputStream(file)){
            for(byte value:expected)if(input.read()!=(value&255))return false;
            return input.read()==-1;
        }
    }

    /** Defence in depth, NOT authorization. The caller must bind the hostname
     * to the user's confirmed, fresh public catalog origin. Only DNS is sent;
     * reject shell syntax, numeric hosts and local/special-use suffixes. */
    static boolean sourceHost(String host){
        if(host==null||host.length()>253||!host.equals(host.toLowerCase(Locale.ROOT)))return false;
        String[] parts=host.split("\\.",-1);
        if(parts.length<2||!parts[parts.length-1].matches("[a-z][a-z0-9-]*[a-z0-9]|[a-z]{2,}"))return false;
        for(String part:parts)if(!part.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"))return false;
        return !(host.endsWith(".localhost")||host.endsWith(".local")||host.endsWith(".lan")||
            host.endsWith(".internal")||host.endsWith(".home")||host.endsWith(".onion")||
            host.endsWith(".invalid")||host.endsWith(".test")||host.endsWith(".example")||host.endsWith(".arpa"));
    }

    /** Address records stay in volatile Java memory only. The bounded pipe
     * carries numeric records, never query names or server/exception text.
     * BusyBox is an auxiliary probe, not evidence of .NET resolution. */
    static final String SOURCE_FILTER="/^HC_EXIT:[0-9]+$/{status=substr($0,9);next} " +
        "/^Server:[[:space:]]/{answer=0;next} /^Name:[[:space:]]/{answer=1;next} " +
        "/^\\*\\* server can.t find .*: NXDOMAIN[[:space:]]*$/{nx=1;next} " +
        "/^\\*\\* server can.t find .*: SERVFAIL[[:space:]]*$/{sf=1;next} " +
        "/^\\*\\* server can.t find .*: REFUSED[[:space:]]*$/{rf=1;next} " +
        "/^\\*\\* server can.t find .*: No answer[[:space:]]*$/{nd=1;next} " +
        "/^;; (connection timed out|no servers could be reached)/{to=1;next} " +
        "answer && /^Address(:| [0-9]+:)/{if(length($NF)<=45 && ($NF ~ /^[0-9]+[.][0-9]+[.][0-9]+[.][0-9]+$/ || ($NF ~ /^[0-9A-Fa-f:.]+$/ && $NF ~ /:/))) {if(!($NF in seen) && count<32) {seen[$NF]=1;count++;print \"A:\" $NF}else if(!($NF in seen))limit=1}} " +
        "END{print \"RESULT:\" (status==\"\"?255:status) \":\" (nx+2*sf+4*rf+8*nd+16*to) \":\" (limit?1:0)}";
    static final class Observation {
        private final Set<InetAddress> addresses;
        final String state;
        private final boolean complete;
        private Observation(String state,Set<InetAddress> addresses,boolean complete){
            this.state=state;this.addresses=addresses;this.complete=complete;
        }
        static Observation unavailable(String state){
            // Caller-provided exception strings never reach the report.
            switch(state){case "unavailable":case "changed":case "timeout":case "busy":case "unresolved":case "unknown":break;default:state="unknown";}
            return new Observation(state,Collections.emptySet(),false);
        }
        static Observation android(InetAddress[] values){
            if(values==null||values.length==0)return unavailable("unresolved");
            Set<InetAddress> out=new HashSet<>();
            for(InetAddress addr:values){
                if(addr instanceof Inet4Address||addr instanceof Inet6Address)out.add(addr);
                if(out.size()>32)return unavailable("unknown");
            }
            return out.isEmpty()?unavailable("unresolved"):new Observation("answer",out,true);
        }
        private static InetAddress literal(String value)throws UnknownHostException {
            if(value.contains(":")){
                if(!value.matches("[0-9A-Fa-f:.]{2,45}"))throw new UnknownHostException();
                // A string containing ':' cannot be resolved as a DNS name.
                return InetAddress.getByName(value);
            }
            String[] parts=value.split("\\.",-1);
            if(parts.length!=4)throw new UnknownHostException();
            byte[] out=new byte[4];
            for(int i=0;i<4;i++){
                if(!parts[i].matches("[0-9]{1,3}"))throw new UnknownHostException();
                int p=Integer.parseInt(parts[i]);if(p>255)throw new UnknownHostException();out[i]=(byte)p;
            }
            return InetAddress.getByAddress(out);
        }
        static Observation guest(int exit,String filtered){
            if(exit!=0||filtered==null||filtered.length()>4096)return unavailable("unknown");
            Set<InetAddress> out=new HashSet<>();
            String[] lines=filtered.trim().split("\\r?\\n",-1);
            if(lines.length>33)return unavailable("unknown");
            String result=lines[lines.length-1];
            if(!result.matches("RESULT:[0-9]{1,3}:[0-9]{1,2}:[01]"))return unavailable("unknown");
            String[] fields=result.split(":");int status=Integer.parseInt(fields[1]),mask=Integer.parseInt(fields[2]);
            if(status>2||mask>31||!"0".equals(fields[3]))return unavailable("unknown");
            for(int i=0;i<lines.length-1;i++){
                if(!lines[i].startsWith("A:"))return unavailable("unknown");
                try{out.add(literal(lines[i].substring(2)));}catch(UnknownHostException e){return unavailable("unknown");}
            }
            if(!out.isEmpty())return new Observation("answer",out,status==0&&mask==0);
            // Only explicit BusyBox observations are categorical. Mixed or
            // absent evidence is unknown, not invented NXDOMAIN/NODATA.
            String state=mask==1?"nxdomain":mask==2?"servfail":mask==4?"refused":mask==8?"nodata":mask==16?"timeout":"unknown";
            return new Observation(state,out,false);
        }
        private int count(boolean ipv6){int n=0;for(InetAddress addr:addresses)if(ipv6?addr instanceof Inet6Address:addr instanceof Inet4Address)n++;return n;}
        int ipv4(){return count(false);}
        int ipv6(){return count(true);}
        private int publicV4(){int n=0;for(InetAddress addr:addresses)if(addr instanceof Inet4Address){
            byte[] b=addr.getAddress();int x=b[0]&255,y=b[1]&255,z=b[2]&255;
            if(!(x==0||x==10||x==127||x>=224||x==169&&y==254||x==172&&y>=16&&y<=31||x==192&&(y==168||y==0||y==88)||x==100&&y>=64&&y<=127||x==198&&(y==18||y==19||y==51&&z==100)||x==203&&y==0&&z==113))n++;
        }return n;}
        static String comparison(Observation a,Observation b){
            if(a==null||b==null||!a.complete||!b.complete)return "unknown";
            return a.addresses.equals(b.addresses)?"same":"different";
        }
        Map<String,Object> row(String name,long elapsedMs){
            Map<String,Object> m=new LinkedHashMap<>();m.put("name",name);m.put("code",state);
            m.put("level","answer".equals(state)?"ok":"unavailable".equals(state)||"busy".equals(state)||"changed".equals(state)||"unknown".equals(state)?"warn":"error");
            String detail;
            switch(state){
                case "answer":detail="Наблюдались IPv4: "+ipv4()+" · IPv6: "+ipv6()+" · пригодных публичных IPv4: "+publicV4()+(complete?"":" · ответ частичный");break;
                case "unresolved":detail="Системный резолвер не вернул адрес; код DNS неизвестен";break;
                case "nxdomain":detail="BusyBox сообщил NXDOMAIN";break;
                case "servfail":detail="BusyBox сообщил SERVFAIL";break;
                case "refused":detail="BusyBox сообщил REFUSED";break;
                case "nodata":detail="Адресные записи не наблюдались";break;
                case "timeout":detail="Истекло время ожидания";break;
                case "changed":detail="Сеть или состояние изменились";break;
                case "busy":detail="Проверка занята";break;
                case "unavailable":detail="Среда или DNS-политика не подтверждена";break;
                default:detail="Причина не подтверждена";
            }
            m.put("detail",detail);m.put("ipv4",ipv4());m.put("ipv6",ipv6());m.put("publicIpv4",publicV4());m.put("complete",complete);
            if(elapsedMs>=0)m.put("elapsedMs",elapsedMs);
            return m;
        }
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
