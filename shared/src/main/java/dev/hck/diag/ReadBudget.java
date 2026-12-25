package dev.hck.diag;

import java.io.*;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Bounded response body, including peers sending data below the socket idle
 * timeout. The caller still sets a socket connect/read timeout: a single
 * blocking read or HTTP header parse may exceed the monotonic body deadline.
 * No extra worker or timer, and no partial body on timeout. */
public final class ReadBudget {
    private ReadBudget(){}
    public static long deadline(int millis){
        if(millis<=0)throw new IllegalArgumentException("Invalid deadline");
        return System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(millis);
    }
    public static byte[] read(InputStream in,int limit,long deadline)throws IOException{
        return read(in,limit,deadline,System::nanoTime);
    }
    public static String text(InputStream in,int limit,long deadline)throws IOException{
        return new String(read(in,limit,deadline),StandardCharsets.UTF_8);
    }
    private static void check(long deadline,LongSupplier now)throws IOException{
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Response read cancelled");
        if(deadline-now.getAsLong()<=0)throw new SocketTimeoutException("Response body deadline");
    }
    static byte[] read(InputStream in,int limit,long deadline,LongSupplier now)throws IOException{
        if(in==null||limit<0)throw new IOException("Invalid response");
        try(InputStream input=in;ByteArrayOutputStream out=new ByteArrayOutputStream(Math.min(limit,8192))){
            byte[] buffer=new byte[8192];
            for(;;){
                check(deadline,now);
                int n=input.read(buffer);
                check(deadline,now);
                if(n==-1)return out.toByteArray();
                if(n<0||n>limit-out.size())throw new IOException("Response too large");
                out.write(buffer,0,n);
            }
        }
    }
}
