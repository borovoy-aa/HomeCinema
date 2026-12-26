package dev.hck.homecinema;

import java.io.*;
import java.net.URL;
import java.net.InetAddress;
import javax.net.ssl.HttpsURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.*;
import dev.hck.diag.ReadBudget;

/** Bounded RFC 8484 A resolver. The neutral diagnostic and an explicitly
 * approved source use the same strict wire parser. No global DNS changes. */
final class DohProbe {
    static final int CLOUD=1,GOOGLE=2;
    static final int ANSWER=1,NO_ANSWER=2,HTTP=3,TRANSPORT=4,MALFORMED=5,UNAVAILABLE=6;
    private static final String HOST=LocalProxyProbe.CONTROL_HOST;
    static int provider(Object value){
        if(!(value instanceof Number))return 0;Number n=(Number)value;
        return n.doubleValue()==n.intValue()&&(n.intValue()==CLOUD||n.intValue()==GOOGLE)?n.intValue():0;
    }
    static String endpoint(int provider){
        if(provider==CLOUD)return "https://cloudflare-dns.com/dns-query";
        if(provider==GOOGLE)return "https://dns.google/dns-query";
        throw new IllegalArgumentException();
    }
    static String name(int provider){return provider==CLOUD?"Cloudflare":provider==GOOGLE?"Google":"Не выбран";}
    static final class Result{
        final int kind,detail;
        final List<InetAddress> addresses;
        Result(int kind,int detail){this(kind,detail,Collections.emptyList());}
        Result(int kind,int detail,List<InetAddress> addresses){this.kind=kind;this.detail=detail;this.addresses=Collections.unmodifiableList(new ArrayList<>(addresses));}
        String description(){
            switch(kind){
                case ANSWER:return "Получен A-ответ (IPv4) через HTTPS";
                case NO_ANSWER:return detail==0?"Нет A-ответа":"DNS ответил кодом "+detail;
                case HTTP:return "DoH HTTPS ответил HTTP "+detail;
                case TRANSPORT:return "Не удалось завершить HTTPS-запрос к резолверу";
                case MALFORMED:return "Некорректный или неполный DNS-ответ";
                default:return "Не проверено: сеть недоступна, изменилась или операция прервана";
            }
        }
        Map<String,Object> row(int provider){
            Map<String,Object> row=new LinkedHashMap<>();row.put("name","DNS через HTTPS · "+name(provider));row.put("detail",description());
            row.put("level",kind==ANSWER?"ok":kind==UNAVAILABLE?"warn":"error");return row;
        }
    }
    static byte[] query(){return query(HOST);}
    static byte[] query(String host){
        if(!validHost(host))throw new IllegalArgumentException("DNS name");
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        // RFC 8484: DNS ID zero; standard recursive A/IN query.
        byte[] header={0,0,1,0,0,1,0,0,0,0,0,0};
        out.write(header,0,header.length);
        for(String label:host.split("\\.")){byte[] bytes=label.getBytes(StandardCharsets.US_ASCII);out.write(bytes.length);out.write(bytes,0,bytes.length);}
        out.write(0);out.write(0);out.write(1);out.write(0);out.write(1);return out.toByteArray();
    }
    private static int u(byte[] wire,int p)throws IOException{if(p<0||p>=wire.length)throw new IOException();return wire[p]&255;}
    private static int u16(byte[] wire,int p)throws IOException{return (u(wire,p)<<8)|u(wire,p+1);}
    private static final class Name{final int next;final String value;Name(int next,String value){this.next=next;this.value=value;}}
    private static Name dnsName(byte[] wire,int pos)throws IOException{
        int p=pos,next=-1,steps=0;StringBuilder text=new StringBuilder();
        while(++steps<=128){
            int n=u(wire,p++);
            if(n==0)return new Name(next<0?p:next,text.toString());
            if((n&0xc0)==0xc0){
                int pointer=((n&63)<<8)|u(wire,p++);
                // DNS pointers reference earlier bytes; reject loops/forward jumps.
                if(pointer>=p-2)throw new IOException();
                if(next<0)next=p;
                p=pointer;continue;
            }
            if(n>63||p+n>wire.length||text.length()+n+1>253)throw new IOException();
            if(text.length()>0)text.append('.');
            for(int i=0;i<n;i++){int c=u(wire,p++);if(c<33||c>126)throw new IOException();text.append((char)c);}
        }
        throw new IOException();
    }
    static boolean validHost(String host){return host!=null&&host.length()<=253&&host.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+")&&!host.matches("[0-9.]+");}
    static Result parse(byte[] wire){return parse(wire,HOST);}
    static Result parse(byte[] wire,String host){
        if(!validHost(host)||wire==null||wire.length<12||wire.length>4096)return new Result(MALFORMED,0);
        try{
            int flags=u16(wire,2),count=u16(wire,6),ns=u16(wire,8),additional=u16(wire,10);
            if(u16(wire,0)!=0||(flags&0x8000)==0||(flags&0x7A00)!=0||u16(wire,4)!=1||
                count>32||ns+additional>64)return new Result(MALFORMED,0);
            Name question=dnsName(wire,12);int p=question.next;
            if(!question.value.equalsIgnoreCase(host)||u16(wire,p)!=1||u16(wire,p+2)!=1)return new Result(MALFORMED,0);
            p+=4;Map<String,List<InetAddress>> records=new HashMap<>();Map<String,String> aliases=new HashMap<>();
            for(int i=0;i<count+ns+additional;i++){
                Name answer=dnsName(wire,p);p=answer.next;
                int type=u16(wire,p),cls=u16(wire,p+2),length=u16(wire,p+8);
                p+=10;if(p+length>wire.length)throw new IOException();
                if(i<count&&cls==1){
                    String owner=answer.value.toLowerCase(Locale.ROOT);
                    if(type==1){
                        if(length!=4||!validHost(owner))throw new IOException();
                        records.computeIfAbsent(owner,k->new ArrayList<>()).add(InetAddress.getByAddress(Arrays.copyOfRange(wire,p,p+4)));
                    }else if(type==5){
                        Name alias=dnsName(wire,p);String target=alias.value.toLowerCase(Locale.ROOT);
                        if(alias.next!=p+length||!validHost(owner)||!validHost(target))throw new IOException();
                        String prior=aliases.put(owner,target);
                        if(prior!=null&&!prior.equals(target))throw new IOException();
                    }
                }
                p+=length;
            }
            if(p!=wire.length)return new Result(MALFORMED,0);
            int rcode=flags&15;
            if(rcode!=0)return new Result(NO_ANSWER,rcode);
            Set<String> visited=new HashSet<>();String owner=host;
            for(int i=0;i<=16;i++){
                if(!visited.add(owner))throw new IOException();
                List<InetAddress> a=records.get(owner);String next=aliases.get(owner);
                if(a!=null&&next!=null)throw new IOException();
                if(a!=null&&!a.isEmpty())return new Result(ANSWER,0,a);
                if(next==null)return new Result(NO_ANSWER,0);
                owner=next;
            }
            throw new IOException();
        }catch(IOException invalid){return new Result(MALFORMED,0);}
    }
    static Result request(int provider){return request(provider,HOST);}
    static Result request(int provider,String host){
        if(!validHost(host))return new Result(MALFORMED,0);
        HttpsURLConnection c=null;
        try{
            c=(HttpsURLConnection)new URL(endpoint(provider)).openConnection();
            c.setRequestMethod("POST");c.setInstanceFollowRedirects(false);c.setUseCaches(false);
            c.setConnectTimeout(2200);c.setReadTimeout(2500);c.setDoOutput(true);
            c.setRequestProperty("Content-Type","application/dns-message");c.setRequestProperty("Accept","application/dns-message");
            byte[] q=query(host);c.setFixedLengthStreamingMode(q.length);
            try(OutputStream out=c.getOutputStream()){out.write(q);}
            int http=c.getResponseCode();
            if(http!=200)return new Result(HTTP,http>=100&&http<=599?http:0);
            String type=c.getHeaderField("Content-Type");
            if(type==null||!type.split(";",2)[0].trim().equalsIgnoreCase("application/dns-message"))return new Result(MALFORMED,0);
            return parse(ReadBudget.read(c.getInputStream(),4096,ReadBudget.deadline(2500)),host);
        }catch(Exception e){return new Result(TRANSPORT,0);}
        finally{if(c!=null)c.disconnect();}
    }
}
