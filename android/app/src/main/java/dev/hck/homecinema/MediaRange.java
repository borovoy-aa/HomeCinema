package dev.hck.homecinema;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Single HTTP byte range for an explicitly authorized local media descriptor.
 * No URLs, file names, IO allocation or public-access policy in this parser. */
final class MediaRange {
    final long start,length,total;
    final boolean partial;
    private MediaRange(long start,long length,long total,boolean partial){
        this.start=start;this.length=length;this.total=total;this.partial=partial;
    }
    static MediaRange parse(String header,long total){
        if(total<1)return null;
        if(header==null)return new MediaRange(0,total,total,false);
        if(header.length()>70||!header.startsWith("bytes="))return null;
        String raw=header.substring(6);
        if(!raw.matches("[0-9]{0,19}-[0-9]{0,19}")||raw.equals("-"))return null;
        int split=raw.indexOf('-');
        try{
            if(split==0){
                long suffix=Long.parseLong(raw.substring(1));
                if(suffix<=0)return null;
                long size=Math.min(suffix,total);
                return new MediaRange(total-size,size,total,true);
            }
            long start=Long.parseLong(raw.substring(0,split));
            if(start>=total)return null;
            long end=split==raw.length()-1?total-1:Math.min(Long.parseLong(raw.substring(split+1)),total-1);
            if(end<start)return null;
            return new MediaRange(start,end-start+1,total,true);
        }catch(NumberFormatException invalid){return null;}
    }
    String contentRange(){return partial?"bytes "+start+"-"+(start+length-1)+"/"+total:null;}

    /** Underlying descriptor must already be positioned at start. The caller
     * owns the descriptor; revoke/EOF/close retire it. Read at most 32 KiB
     * and re-check permission before and after every read. No whole-file copy. */
    InputStream guard(InputStream source,BooleanSupplier allowed){
        Objects.requireNonNull(source);Objects.requireNonNull(allowed);
        return new InputStream(){
            private long remaining=length;
            private boolean closed;
            private final byte[] one=new byte[1];
            private void verify()throws IOException{
                if(closed)throw new IOException("stream closed");
                boolean valid;
                try{valid=allowed.getAsBoolean();}catch(RuntimeException denied){valid=false;}
                if(!valid){close();throw new IOException("access revoked");}
            }
            @Override public int read()throws IOException{
                int n=read(one,0,1);return n<0?-1:one[0]&255;
            }
            @Override public int read(byte[] b,int off,int len)throws IOException{
                Objects.requireNonNull(b);
                if(off<0||len<0||off>b.length-len)throw new IndexOutOfBoundsException();
                if(len==0)return 0;
                if(closed&&remaining==0)return -1;
                verify();
                if(remaining==0){close();return -1;}
                int n;
                try{n=source.read(b,off,(int)Math.min(Math.min(remaining,len),32768L));}
                catch(IOException e){close();throw e;}
                if(n<=0){close();throw new IOException("media truncated");}
                try{verify();}catch(IOException revoked){
                    java.util.Arrays.fill(b,off,off+n,(byte)0);throw revoked;
                }
                remaining-=n;
                if(remaining==0)close();
                return n;
            }
            @Override public void close()throws IOException{
                if(!closed){closed=true;source.close();}
            }
        };
    }
}
