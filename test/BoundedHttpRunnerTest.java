package dev.hck.homecinema;

import fi.iki.elonen.NanoHTTPD;
import java.io.IOException;
import java.net.Socket;
import java.util.concurrent.TimeUnit;

public final class BoundedHttpRunnerTest {
    private static void awaitCount(BoundedHttpRunner runner,int target)throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        while(runner.activeCount()!=target && System.nanoTime()<deadline) Thread.sleep(10);
        assert runner.activeCount()==target : runner.activeCount();
    }

    public static void main(String[] args)throws Exception {
        NanoHTTPD server=new NanoHTTPD("127.0.0.1",0) {
            @Override public Response serve(IHTTPSession request){return newFixedLengthResponse("fixture");}
        };
        BoundedHttpRunner runner=new BoundedHttpRunner(2);
        server.setAsyncRunner(runner);
        server.start(5000,true);
        int port=server.getListeningPort();
        try(Socket a=new Socket("127.0.0.1",port);Socket b=new Socket("127.0.0.1",port)){
            awaitCount(runner,2);
            try(Socket rejected=new Socket("127.0.0.1",port)){
                rejected.setSoTimeout(1500);
                try{assert rejected.getInputStream().read()==-1:"overload was not closed";}
                catch(java.net.SocketException expected){}
                assert runner.activeCount()==2;
            }
            a.close();awaitCount(runner,1);
            try(Socket recovered=new Socket("127.0.0.1",port)){
                awaitCount(runner,2);
                recovered.setSoTimeout(1500);
                recovered.getOutputStream().write("GET / HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                assert new String(recovered.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).contains("fixture");
            }
        }finally{server.stop();}
        awaitCount(runner,0);
        System.out.println("LAN connections bounded, overloaded socket closed, recovery and shutdown verified");
    }
}
