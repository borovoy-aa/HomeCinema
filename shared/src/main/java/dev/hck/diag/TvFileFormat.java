package dev.hck.diag;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/** Narrow wire format shared by the paired phone and TV; filenames are never paths. */
public final class TvFileFormat {
    private TvFileFormat(){}
    public static final long MAX=8L*1024*1024*1024, RESERVE=512L*1024*1024;
    public static final int BLOCK=32768;
    public static long capacity(long free){return free<=RESERVE?0:Math.min(MAX,free-RESERVE);}
    public static boolean size(long n){return n>=16&&n<=MAX;}
    public static boolean token(String value){return value!=null&&value.matches("[A-Za-z0-9_-]{43}");}
    public static boolean digest(String value){return value!=null&&value.matches("[0-9a-f]{64}");}
    public static String mime(String name){
        if(name==null||name.length()<3||name.length()>100||name.getBytes(StandardCharsets.UTF_8).length>150
            ||name.startsWith(".")||name.startsWith(" ")||name.endsWith(".")||name.endsWith(" "))return null;
        for(int i=0;i<name.length();i++){char c=name.charAt(i);if(!Character.isLetterOrDigit(c)&&" ._()-".indexOf(c)<0)return null;}
        int dot=name.lastIndexOf('.');if(dot<1)return null;
        switch(name.substring(dot+1).toLowerCase(Locale.ROOT)){
            case "jpg":case "jpeg":return "image/jpeg";case "png":return "image/png";
            case "mp4":return "video/mp4";case "mov":return "video/quicktime";
            case "mkv":return "video/x-matroska";case "webm":return "video/webm";
            default:return null;
        }
    }
    public static boolean header(String name,byte[] bytes){
        if(bytes==null||bytes.length<16||mime(name)==null)return false;
        switch(mime(name)){
            case "image/png":return (bytes[0]&255)==137&&bytes[1]==80&&bytes[2]==78&&bytes[3]==71&&bytes[4]==13&&bytes[5]==10&&bytes[6]==26&&bytes[7]==10;
            case "image/jpeg":return (bytes[0]&255)==255&&(bytes[1]&255)==216&&(bytes[2]&255)==255;
            case "video/mp4":case "video/quicktime":return bytes[4]=='f'&&bytes[5]=='t'&&bytes[6]=='y'&&bytes[7]=='p';
            case "video/webm":case "video/x-matroska":return bytes[0]==0x1a&&bytes[1]==0x45&&(bytes[2]&255)==0xdf&&(bytes[3]&255)==0xa3;
            default:return false;
        }
    }
    public static MessageDigest sha256(){try{return MessageDigest.getInstance("SHA-256");}catch(Exception impossible){throw new IllegalStateException(impossible);}}
    public static String hex(byte[] bytes){
        char[] out=new char[bytes.length*2],alphabet="0123456789abcdef".toCharArray();
        for(int i=0;i<bytes.length;i++){int b=bytes[i]&255;out[2*i]=alphabet[b>>>4];out[2*i+1]=alphabet[b&15];}
        return new String(out);
    }
    public static boolean equal(String a,String b){return a!=null&&b!=null&&MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII),b.getBytes(StandardCharsets.US_ASCII));}
}
