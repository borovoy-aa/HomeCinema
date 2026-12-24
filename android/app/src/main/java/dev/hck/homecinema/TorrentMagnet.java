package dev.hck.homecinema;

import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

// Decode bounded public v1 torrent metadata, hashing the original info bytes.
// Never turn private torrents into incomplete magnets or relay indexer credentials.
final class TorrentMagnet {
    private final byte[] b;
    private int pos, nodes, start=-1, end=-1;
    private boolean privateTorrent;
    private final Set<String> trackers=new LinkedHashSet<>();
    private TorrentMagnet(byte[] bytes){b=bytes;}
    static String from(byte[] bytes)throws Exception{
        if(bytes.length==0||bytes.length>1024*1024)return "";
        // Very small payloads don't need JNI. Large binary pieces benefit from zero-copy scanning.
        if(bytes.length>=16384){
            String nativeResult=fromNative(bytes);
            if(nativeResult!=null)return nativeResult;
        }
        return fromJava(bytes);
    }
    static String fromNative(byte[] bytes)throws Exception{
        int[] ranges=NativeTorrent.scan(bytes);
        if(ranges==null)return null;
        if(ranges.length==0)return "";
        if(ranges.length<2||ranges.length>514||ranges.length%2!=0)return null;
        int start=ranges[0],end=ranges[1];
        if(start<0||end<=start||end>bytes.length||bytes[start]!='d'||bytes[end-1]!='e')return null;
        TorrentMagnet t=new TorrentMagnet(bytes);t.start=start;t.end=end;
        for(int i=2;i<ranges.length;i+=2){
            int offset=ranges[i],length=ranges[i+1];
            if(offset<0||length<0||offset>bytes.length||length>bytes.length-offset)return null;
            t.addTracker(new String(bytes,offset,length,StandardCharsets.UTF_8));
        }
        return t.magnet();
    }
    static String fromJava(byte[] bytes)throws Exception{
        if(bytes.length==0||bytes.length>1024*1024)return "";
        TorrentMagnet t=new TorrentMagnet(bytes);
        if(t.peek()!='d')return "";
        t.pos++;
        while(t.peek()!='e'){
            String key=t.string();
            if("info".equals(key)){
                if(t.start>=0||t.peek()!='d')return "";
                t.start=t.pos;t.pos++;
                while(t.peek()!='e'){
                    String k=t.string();
                    if("private".equals(k)){
                        if(t.peek()!='i')return "";
                        t.pos++;t.privateTorrent|=!"0".equals(t.integer());
                    }else t.skip(2);
                }
                t.pos++;t.end=t.pos;
            }else if("announce".equals(key))t.addTracker(t.string());
            else if("announce-list".equals(key))t.announceList();
            else t.skip(1);
        }
        t.pos++;
        if(t.pos!=bytes.length||t.start<0||t.privateTorrent)return "";
        return t.magnet();
    }
    private String magnet()throws Exception{
        MessageDigest sha=MessageDigest.getInstance("SHA-1");
        sha.update(b,start,end-start);
        final String hex="0123456789abcdef";
        StringBuilder out=new StringBuilder("magnet:?xt=urn:btih:");
        for(byte v:sha.digest()){out.append(hex.charAt((v&255)>>>4));out.append(hex.charAt(v&15));}
        for(String tr:trackers)out.append("&tr=").append(URLEncoder.encode(tr,"UTF-8"));
        return out.toString();
    }
    private int peek()throws IOException{if(pos>=b.length)throw new IOException();return b[pos]&255;}
    private String string()throws IOException{
        int len=0,digits=0;
        while(peek()!=':'){
            int c=peek()-'0';if(c<0||c>9||++digits>7)throw new IOException();
            len=len*10+c;pos++;if(len>b.length)throw new IOException();
        }
        if(digits==0||++pos+len>b.length)throw new IOException();
        String value=new String(b,pos,len,StandardCharsets.UTF_8);pos+=len;return value;
    }
    private String integer()throws IOException{
        int s=pos;
        if(peek()=='-')pos++;
        int digits=0;
        while(peek()!='e'){
            int c=peek();if(c<'0'||c>'9'||++digits>20)throw new IOException();pos++;
        }
        if(digits==0)throw new IOException();
        return new String(b,s,pos++-s,StandardCharsets.US_ASCII);
    }
    private void skip(int depth)throws IOException{
        if(depth>32||++nodes>50000)throw new IOException();
        int c=peek();
        if(c=='i'){pos++;integer();}
        else if(c=='d'||c=='l'){
            pos++;
            while(peek()!='e'){if(c=='d')string();skip(depth+1);}
            pos++;
        }else string();
    }
    private void announceList()throws IOException{
        if(peek()!='l'){skip(1);return;}
        pos++;
        while(peek()!='e'){
            if(peek()!='l'){skip(2);continue;}
            pos++;
            while(peek()!='e')addTracker(string());
            pos++;
        }
        pos++;
    }
    private void addTracker(String value){
        if(trackers.size()>=12||value.length()>1024)return;
        try{
            URI u=new URI(value);
            // Do not export passkeys, credentials, or query-bearing private announces.
            if(Arrays.asList("http","https","udp").contains(u.getScheme())&&u.getHost()!=null&&
                u.getUserInfo()==null&&u.getQuery()==null&&u.getFragment()==null)trackers.add(value);
        }catch(Exception ignored){}
    }
}
