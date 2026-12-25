package dev.hck.diag;
import java.io.*;
import java.net.SocketTimeoutException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

public final class ReadBudgetTest {
    private static class Slow extends InputStream {
        final AtomicLong clock;final int total,step;int n;boolean closed;
        Slow(AtomicLong c,int total,int step){clock=c;this.total=total;this.step=step;}
        public int read(){clock.addAndGet(step);return n++<total?7:-1;}
        public int read(byte[] b,int off,int len){
            int v=read();if(v<0)return -1;b[off]=(byte)v;return 1;
        }
        public void close(){closed=true;}
    }
    public static void main(String[] args)throws Exception{
        AtomicLong now=new AtomicLong();
        Slow good=new Slow(now,3,1);
        assert Arrays.equals(ReadBudget.read(good,3,100,now::get),new byte[]{7,7,7});
        assert good.closed;
        now.set(0);Slow tooLong=new Slow(now,5,1);
        try{ReadBudget.read(tooLong,3,100,now::get);throw new AssertionError("size bound");}
        catch(IOException e){assert !(e instanceof SocketTimeoutException);}
        assert tooLong.closed;
        now.set(0);Slow trickle=new Slow(now,100,10);
        try{ReadBudget.read(trickle,100,35,now::get);throw new AssertionError("slow body accepted");}
        catch(SocketTimeoutException expected){}
        assert trickle.closed&&trickle.n==4;
        now.set(0);Slow lateEof=new Slow(now,1,10);
        try{ReadBudget.read(lateEof,10,20,now::get);throw new AssertionError("late EOF accepted");}
        catch(SocketTimeoutException expected){}
        assert lateEof.closed;
        now.set(20);Slow expired=new Slow(now,5,1);
        try{ReadBudget.read(expired,10,20,now::get);throw new AssertionError("expired read");}
        catch(SocketTimeoutException expected){}
        assert expired.closed&&expired.n==0;
        now.set(0);Slow canceled=new Slow(now,5,1);
        Thread.currentThread().interrupt();
        try{ReadBudget.read(canceled,10,20,now::get);throw new AssertionError("cancelled request");}
        catch(InterruptedIOException expected){assert Thread.currentThread().isInterrupted();}
        finally{Thread.interrupted();}
        assert canceled.closed&&canceled.n==0;
        Slow cancelAtEof=new Slow(now,1,1){
            @Override public int read(){int value=super.read();if(value==-1)Thread.currentThread().interrupt();return value;}
        };
        try{ReadBudget.read(cancelAtEof,10,20,now::get);throw new AssertionError("cancelled EOF accepted");}
        catch(InterruptedIOException expected){assert Thread.currentThread().isInterrupted();}
        finally{Thread.interrupted();}
        assert cancelAtEof.closed;
        System.out.println("Read budget: exact size, over-limit, slow trickle, late EOF, expired request and close verified");
    }
}
