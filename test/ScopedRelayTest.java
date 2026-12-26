package dev.hck.homecinema;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Host fixture only. All actual sockets use loopback; target names are
 * synthetic and are never resolved or contacted. */
final class ScopedRelayTest {
    private static final String HOST="authorized.example.org",USER="node01-"+"a".repeat(32),PASS="b".repeat(64);
    static Socket client(int port)throws IOException{
        Socket s=new Socket("127.0.0.1",port);s.setSoTimeout(4000);return s;
    }
    static byte[] bytes(String s){return s.getBytes(StandardCharsets.US_ASCII);}
    static void exact(InputStream in,byte[] expected)throws Exception{assert Arrays.equals(in.readNBytes(expected.length),expected);}
    static void auth(Socket s,String password,boolean expect)throws Exception{
        InputStream in=s.getInputStream();OutputStream out=s.getOutputStream();
        out.write(new byte[]{5,1,2});out.flush();exact(in,new byte[]{5,2});
        out.write(1);out.write(USER.length());out.write(bytes(USER));out.write(password.length());out.write(bytes(password));out.flush();
        exact(in,new byte[]{1,(byte)(expect?0:1)});
    }
    static int request(Socket s,String host,int port)throws Exception{
        OutputStream out=s.getOutputStream();InputStream in=s.getInputStream();
        out.write(new byte[]{5,1,0,3,(byte)host.length()});out.write(bytes(host));out.write(port>>8);out.write(port&255);out.flush();
        byte[] response=in.readNBytes(10);assert response.length==10&&response[0]==5;return response[1]&255;
    }
    static final class Echo implements AutoCloseable{
        final ServerSocket listener;final ExecutorService worker=Executors.newCachedThreadPool();
        final AtomicBoolean closed=new AtomicBoolean();
        Echo(int ordinal)throws Exception{
            listener=new ServerSocket(0,4,InetAddress.getByName("127.0.0.1"));
            worker.submit(()->{while(!closed.get())try{Socket socket=listener.accept();worker.submit(()->{
                try(Socket s=socket){s.getOutputStream().write(ordinal);s.getOutputStream().flush();
                    s.getInputStream().transferTo(s.getOutputStream());
                }catch(IOException ignored){}
            });}catch(IOException ignored){}});
        }
        Socket connect()throws IOException{return client(listener.getLocalPort());}
        public void close()throws IOException{closed.set(true);listener.close();worker.shutdownNow();}
    }
    public static void main(String[] args)throws Exception{
        AtomicInteger attempts=new AtomicInteger();AtomicReference<Echo> endpoint=new AtomicReference<>();
        try(Echo first=new Echo(1);Echo second=new Echo(2);
            ScopedRelay gate=new ScopedRelay(HOST,USER,PASS,(h,p)->{
                assert (HOST.equals(h)||"prowlarr.servarr.com".equals(h))&&p==443;
                attempts.incrementAndGet();return endpoint.get().connect();
            })){
            endpoint.set(first);
            int port=gate.port();
            try(Socket c=client(port)){auth(c,"c".repeat(64),false);assert c.getInputStream().read()==-1;}
            try(Socket c=client(port)){auth(c,PASS,true);assert request(c,"unrelated.example.org",443)==2;}
            try(Socket c=client(port)){auth(c,PASS,true);assert request(c,HOST,80)==2;}
            try(Socket c=client(port)){auth(c,PASS,true);assert request(c,"127.0.0.1",443)==2;}
            assert attempts.get()==0;
            List<Socket> held=new ArrayList<>();
            try{
                for(int n=0;n<ScopedRelay.MAX_CONNECTIONS;n++){
                    Socket c=client(port);held.add(c);auth(c,PASS,true);
                }
                try(Socket extra=client(port)){
                    extra.getOutputStream().write(new byte[]{5,1,2});extra.getOutputStream().flush();
                    try{assert extra.getInputStream().read()==-1;}catch(SocketException expected){}
                }
                assert attempts.get()==0;
            }finally{for(Socket c:held)c.close();}
            // Give the closed fixture connections time to return their worker slots.
            for(int i=0;i<100;i++){
                try(Socket c=client(port)){
                    c.getOutputStream().write(new byte[]{5,1,2});c.getOutputStream().flush();
                    if(c.getInputStream().read()==5){assert c.getInputStream().read()==2;break;}
                }catch(SocketException e){Thread.sleep(5);}
            }
            try(Socket c=client(port)){
                auth(c,PASS,true);assert request(c,HOST,443)==0;
                assert c.getInputStream().read()==1;
                c.getOutputStream().write(bytes("fixture"));c.getOutputStream().flush();exact(c.getInputStream(),bytes("fixture"));
                endpoint.set(second);
                // Existing connection remains unchanged while the next connection
                // uses the new injected backend, all on the same client endpoint.
                try(Socket newer=client(port)){
                    auth(newer,PASS,true);assert request(newer,HOST,443)==0;assert newer.getInputStream().read()==2;
                    newer.getOutputStream().write(bytes("next"));newer.shutdownOutput();exact(newer.getInputStream(),bytes("next"));
                }
                c.getOutputStream().write(bytes("old"));c.shutdownOutput();exact(c.getInputStream(),bytes("old"));
            }
            assert gate.port()==port&&attempts.get()==2;
            try(Socket validator=client(port)){auth(validator,PASS,true);assert request(validator,"prowlarr.servarr.com",443)==0;assert validator.getInputStream().read()==2;gate.close();assert validator.getInputStream().read()==-1;}
            assert !gate.running()&&attempts.get()==3;
            // A TCP handshake can race the kernel closing its backlog. It
            // must not receive a SOCKS negotiation response or reach connector.
            try(Socket refused=client(port)){
                refused.getOutputStream().write(new byte[]{5,1,2});refused.getOutputStream().flush();
                assert refused.getInputStream().read()==-1:"Closed endpoint negotiated SOCKS";
            }catch(SocketException expected){}
            assert attempts.get()==3;
        }
        // Upstream ends its response independently of a client FIN. The
        // relay must forward all bytes and release the lease without waiting
        // for the 25-second idle timer, even if the client remains open.
        CountDownLatch finished=new CountDownLatch(1);
        try(ServerSocket server=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"));
            ScopedRelay gate=new ScopedRelay(HOST,USER,PASS,new ScopedRelay.Connector(){
                public Socket connect(String h,int p)throws IOException{return client(server.getLocalPort());}
                public void finished(Socket ignored){finished.countDown();}
            })){
            Thread endingPeer=new Thread(()->{
                try(Socket socket=server.accept()){
                    socket.getOutputStream().write(bytes("end"));socket.getOutputStream().flush();
                }catch(IOException ignored){}
            });endingPeer.setDaemon(true);endingPeer.start();
            try(Socket c=client(gate.port())){
                auth(c,PASS,true);assert request(c,HOST,443)==0;
                exact(c.getInputStream(),bytes("end"));
                assert c.getInputStream().read()==-1;
                assert finished.await(2,TimeUnit.SECONDS):"upstream EOF did not release the lease";
            }
        }
        System.out.println("Stable loopback relay: auth and exact scope, no connector before consent, opaque streams, same endpoint during backend rotation, clean stop PASS");
    }
}
