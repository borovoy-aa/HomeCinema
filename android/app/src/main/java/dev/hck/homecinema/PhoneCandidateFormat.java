package dev.hck.homecinema;

import java.net.*;
import java.util.*;

/** Shared pure phone contract. No I/O, mutation, token issuance or DNS. */
final class PhoneCandidateFormat {
    private PhoneCandidateFormat(){}
    static final class Magnet{
        final String value,hash;
        Magnet(String value,String hash){this.value=value;this.hash=hash;}
    }
    static String safeLabel(String s,int max){
        if(s==null)return null;s=s.trim();
        if(s.isEmpty()||s.length()>max||s.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT))return null;
        String lower=s.toLowerCase(Locale.ROOT);
        if(lower.contains("://")||lower.contains("magnet:")||lower.contains("apikey=")||lower.contains("passkey="))return null;
        return s;
    }
    /** Accept canonical v1 infohash only and ordinary tracker parameters.
     * Do not pass web seeds, file/HTTP download URLs, credentials or arbitrary
     * magnet extensions into the local daemon. Never silently replace a rejected
     * source with an unrelated hash or tracker. */
    static Magnet parseMagnet(String value){
        if(value==null||!value.startsWith("magnet:?")||value.length()>8192)return null;
        try{
            String hash=null;LinkedHashSet<String> trackers=new LinkedHashSet<>();
            for(String field:value.substring(8).split("&",-1)){
                int split=field.indexOf('=');if(split<=0)return null;
                String key=field.substring(0,split),v=URLDecoder.decode(field.substring(split+1),"UTF-8");
                if(key.equals("xt")){
                    if(hash!=null||!v.matches("(?i)urn:btih:[0-9a-f]{40}"))return null;
                    hash=v.substring(9).toLowerCase(Locale.ROOT);
                }else if(key.equals("dn")){if(v.length()>512||v.codePoints().anyMatch(Character::isISOControl))return null;}
                else if(key.equals("tr")){
                    if(trackers.size()>=12||v.length()>1024)return null;
                    URI u=new URI(v);String h=u.getHost(),scheme=u.getScheme();
                    if(!Arrays.asList("http","https","udp").contains(scheme)||h==null||u.getUserInfo()!=null||u.getQuery()!=null||u.getFragment()!=null||
                        h.indexOf('.')<0||h.matches("[0-9.]+")||h.contains(":")||h.toLowerCase(Locale.ROOT).endsWith(".local")||
                        h.toLowerCase(Locale.ROOT).endsWith(".localhost")||h.toLowerCase(Locale.ROOT).endsWith(".internal"))return null;
                    trackers.add(v);
                }else return null;
            }
            if(hash==null)return null;StringBuilder out=new StringBuilder("magnet:?xt=urn:btih:").append(hash);
            for(String t:trackers)out.append("&tr=").append(URLEncoder.encode(t,"UTF-8"));
            return new Magnet(out.toString(),hash);
        }catch(Exception invalid){return null;}
    }
}
