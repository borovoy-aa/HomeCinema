package dev.hck.homecinema;

import dev.hck.diag.LanProbe;
import fi.iki.elonen.NanoHTTPD;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** A deliberately non-reading local peer must not occupy the shared LAN probe forever. */
public final class LanWatchdogTest {
    static void send(Socket socket,int port,String path)throws Exception{
        socket.getOutputStream().write(("GET "+path+" HTTP/1.1\r\nHost: 127.0.0.1:"+port+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().flush();
    }
    public static void main(String[] args)throws Exception{
        BoundedHttpRunner runner=new BoundedHttpRunner(2);
        NanoHTTPD server=new NanoHTTPD("127.0.0.1",0){
            @Override protected ClientHandler createClientHandler(Socket socket,InputStream input){
                return BoundedHttpRunner.socketHandler(this,socket,input);
            }
            @Override public Response serve(IHTTPSession request){
                Response response;
                if("/test".equals(request.getUri())){
                    InputStream stream=LanProbe.sharedGate().open(BoundedHttpRunner.currentSocketAbort(),()->true);
                    response=stream==null?newFixedLengthResponse(Response.Status.SERVICE_UNAVAILABLE,"text/plain","Busy"):
                        newFixedLengthResponse(Response.Status.OK,"application/octet-stream",stream,LanProbe.BYTES);
                }else response=newFixedLengthResponse("status-ok");
                response.closeConnection(true);return response;
            }
        };
        server.setAsyncRunner(runner);server.start(3000,true);
        int port=server.getListeningPort();
        try(Socket stalled=new Socket()){
            stalled.setReceiveBufferSize(1024);stalled.connect(new InetSocketAddress("127.0.0.1",port));
            send(stalled,port,"/test");
            long wait=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
            while(runner.activeCount()!=1&&System.nanoTime()<wait)Thread.sleep(10);
            assert runner.activeCount()==1;
            Thread.sleep(200);
            assert runner.activeCount()==1:"fixture did not stall";
            assert LanProbe.sharedGate().open()==null:"parallel test gate open";
            try(Socket unrelated=new Socket("127.0.0.1",port)){
                unrelated.setSoTimeout(3000);send(unrelated,port,"/status");
                assert new String(unrelated.getInputStream().readAllBytes(),StandardCharsets.US_ASCII).contains("status-ok");
            }
            wait=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(LanProbe.TIMEOUT_MS+4000);
            while(runner.activeCount()!=0&&System.nanoTime()<wait)Thread.sleep(50);
            assert runner.activeCount()==0:"watchdog did not terminate blocked writer";
            try(InputStream recovered=LanProbe.sharedGate().open()){assert recovered!=null:"gate leaked after timeout";}
        }finally{server.stop();}
        System.out.println("LAN watchdog: stalled client socket closed, unrelated request served, shared gate released");
    }
}
