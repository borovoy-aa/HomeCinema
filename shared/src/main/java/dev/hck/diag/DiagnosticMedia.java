package dev.hck.diag;
import java.io.*;

// Exactly 21 build-generated, silent HLS files. Never a generic file or URL proxy.
public final class DiagnosticMedia {
    private DiagnosticMedia(){}
    public static final int MAX_BYTES=262144;
    public interface Source { InputStream open(String name)throws IOException; }
    public static boolean allowed(String name){
        return name!=null&&name.matches("(360|1080|2160)(\\.m3u8|_[0-5]\\.ts)");
    }
    public static String mime(String name){
        if(!allowed(name))throw new IllegalArgumentException();
        return name.endsWith(".m3u8")?"application/vnd.apple.mpegurl":"video/mp2t";
    }
    public static int kind(String name){
        if(!allowed(name))return 0;
        return name.startsWith("360")?360:name.startsWith("1080")?1080:2160;
    }
    public static byte[] read(InputStream in,int limit)throws IOException{
        try(InputStream input=in;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[8192];int n;
            while((n=input.read(buf))!=-1){
                if(out.size()+n>limit)throw new IOException("Response too large");
                out.write(buf,0,n);
            }
            return out.toByteArray();
        }
    }
}
