package dev.hck.homecinema;

import java.io.*;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.*;
import dev.hck.diag.ReadBudget;

/** Optional DNS-over-HTTPS standards probe to a fixed, neutral A question.
 * This is NOT a resolver replacement and never changes Android/PRoot settings. */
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
        Result(int kind,int detail){this.kind=kind;this.detail=detail;}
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
    static byte[] query(){
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        // RFC 8484: DNS ID zero; standard recursive A/IN query.
        byte[] header={0,0,1,0,0,1,0,0,0,0,0,0};
        out.write(header,0,header.length);
        for(String label:HOST.split("\\.")){byte[] bytes=label.getBytes(StandardCharsets.US_ASCII);out.write(bytes.length);out.write(bytes,0,bytes.length);}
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
    static Result parse(byte[] wire){
        if(wire==null||wire.length<12||wire.length>4096)return new Result(MALFORMED,0);
        try{
            int flags=u16(wire,2),count=u16(wire,6),ns=u16(wire,8),additional=u16(wire,10);
            if(u16(wire,0)!=0||(flags&0x8000)==0||(flags&0x7A00)!=0||u16(wire,4)!=1||
                count>32||ns+additional>64)return new Result(MALFORMED,0);
            Name question=dnsName(wire,12);int p=question.next;
            if(!question.value.equalsIgnoreCase(HOST)||u16(wire,p)!=1||u16(wire,p+2)!=1)return new Result(MALFORMED,0);
            p+=4;boolean hasA=false;
            for(int i=0;i<count+ns+additional;i++){
                Name answer=dnsName(wire,p);p=answer.next;
                int type=u16(wire,p),cls=u16(wire,p+2),length=u16(wire,p+8);
                p+=10;if(p+length>wire.length)throw new IOException();
                if(i<count&&type==1&&cls==1&&length==4)hasA=true;
                p+=length;
            }
            if(p!=wire.length)return new Result(MALFORMED,0);
            int rcode=flags&15;
            return rcode==0&&hasA?new Result(ANSWER,0):new Result(NO_ANSWER,rcode);
        }catch(IOException invalid){return new Result(MALFORMED,0);}
    }
    static Result request(int provider){
        HttpsURLConnection c=null;
        try{
            c=(HttpsURLConnection)new URL(endpoint(provider)).openConnection();
            c.setRequestMethod("POST");c.setInstanceFollowRedirects(false);c.setUseCaches(false);
            c.setConnectTimeout(2200);c.setReadTimeout(2500);c.setDoOutput(true);
            c.setRequestProperty("Content-Type","application/dns-message");c.setRequestProperty("Accept","application/dns-message");
            byte[] q=query();c.setFixedLengthStreamingMode(q.length);
            try(OutputStream out=c.getOutputStream()){out.write(q);}
            int http=c.getResponseCode();
            if(http!=200)return new Result(HTTP,http>=100&&http<=599?http:0);
            String type=c.getHeaderField("Content-Type");
            if(type==null||!type.split(";",2)[0].trim().equalsIgnoreCase("application/dns-message"))return new Result(MALFORMED,0);
            return parse(ReadBudget.read(c.getInputStream(),4096,ReadBudget.deadline(2500)));
        }catch(Exception e){return new Result(TRANSPORT,0);}
        finally{if(c!=null)c.disconnect();}
    }
}
