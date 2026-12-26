package dev.hck.homecinema;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/**
 * Stable loopback endpoint for one explicitly approved source. The connector
 * owns the upstream native child and returns an already-connected opaque stream.
 * No DNS resolution, TLS termination, content parsing or credential logging here.
 * A client must authenticate AND request the exact permitted DNS name before the
 * connector is invoked. This is a candidate component; the process supervisor
 * must enforce the upstream lifetime and address restrictions independently.
 */
final class ScopedRelay implements AutoCloseable {
    static final int MAX_CONNECTIONS=4;
    private static final int HANDSHAKE_MS=3000,STREAM_IDLE_MS=25000,BUFFER=16384;
    interface Connector {Socket connect(String host,int port)throws IOException; default void finished(Socket socket){}}
    private final ServerSocket listener;
    private final byte[] user,password;
    private final String host;
    private final Connector connector;
    private final Semaphore slots=new Semaphore(MAX_CONNECTIONS);
    private final Semaphore aggregate;
    private final Set<Socket> clients=ConcurrentHashMap.newKeySet();
    private final Set<Socket> sockets=ConcurrentHashMap.newKeySet();
    private final ExecutorService workers=pool("node01-relay");
    private final ExecutorService returns=pool("node01-relay-return");
    private final Thread acceptor;
    private volatile boolean closed;
    ScopedRelay(String approvedHost,String username,String secret,Connector connector)throws IOException{
        this(approvedHost,username,secret,connector,null);
    }
    ScopedRelay(String approvedHost,String username,String secret,Connector connector,Semaphore aggregate)throws IOException{
        // approvedHost comes only from the selected, verified definition.
        if(approvedHost==null||!approvedHost.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+")||
            approvedHost.length()>253||approvedHost.matches("[0-9.]+")||
            username==null||!username.matches("node01-[a-f0-9]{32}")||
            secret==null||!secret.matches("[a-f0-9]{64}")||connector==null)throw new IOException("Relay configuration");
        host=approvedHost;user=username.getBytes(StandardCharsets.US_ASCII);password=secret.getBytes(StandardCharsets.US_ASCII);
        this.connector=connector;this.aggregate=aggregate;
        listener=new ServerSocket();listener.bind(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127,0,0,1}),0),MAX_CONNECTIONS);
        acceptor=daemon(this::accept,"node01-relay-listen");acceptor.start();
    }
    int port(){return listener.getLocalPort();}
    boolean running(){return !closed&&!listener.isClosed()&&acceptor.isAlive();}
    private static ExecutorService pool(String name){
        ThreadPoolExecutor pool=new ThreadPoolExecutor(MAX_CONNECTIONS,MAX_CONNECTIONS,15,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(MAX_CONNECTIONS),r->daemon(r,name));
        pool.allowCoreThreadTimeOut(true);return pool;
    }
    private static Thread daemon(Runnable job,String name){Thread t=new Thread(job,name);t.setDaemon(true);return t;}
    private void accept(){
        try{
            while(!closed){
                Socket client=listener.accept();
                if(closed||!slots.tryAcquire()){closeSocket(client);continue;}
                if(aggregate!=null&&!aggregate.tryAcquire()){slots.release();closeSocket(client);continue;}
                clients.add(client);sockets.add(client);
                if(closed){done(client);continue;}
                try{workers.execute(new ClientTask(client));}
                catch(RejectedExecutionException e){done(client);}
            }
        }catch(IOException ignored){}
        finally{close();}
    }
    private final class ClientTask implements Runnable {
        final Socket client;
        ClientTask(Socket client){this.client=client;}
        public void run(){serve(client);}
        void cancel(){done(client);}
    }
    private void done(Socket c){
        sockets.remove(c);closeSocket(c);
        if(clients.remove(c)){
            slots.release();
            if(aggregate!=null)aggregate.release();
        }
    }
    private static void closeSocket(Socket s){if(s!=null)try{s.close();}catch(IOException ignored){}}
    private static int read(InputStream in)throws IOException{int n=in.read();if(n<0)throw new EOFException();return n;}
    private static byte[] bytes(InputStream in,int n)throws IOException{
        byte[] b=new byte[n];new DataInputStream(in).readFully(b);return b;
    }
    private static void reply(OutputStream out,int status)throws IOException{
        out.write(new byte[]{5,(byte)status,0,1,0,0,0,0,0,0});out.flush();
    }
    private static InputStream handshake(Socket socket)throws IOException{
        final long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(HANDSHAKE_MS);
        return new FilterInputStream(socket.getInputStream()){
            private void limit()throws IOException{
                long left=deadline-System.nanoTime();
                if(left<=0)throw new SocketTimeoutException("Handshake deadline");
                socket.setSoTimeout((int)Math.max(1,TimeUnit.NANOSECONDS.toMillis(left)));
            }
            @Override public int read()throws IOException{limit();return in.read();}
            @Override public int read(byte[] bytes,int offset,int count)throws IOException{limit();return in.read(bytes,offset,count);}
        };
    }
    private boolean authenticate(InputStream in,OutputStream out)throws IOException{
        if(read(in)!=5)return false;
        int count=read(in);boolean offered=false;
        for(int i=0;i<count;i++)offered|=read(in)==2;
        out.write(new byte[]{5,(byte)(offered?2:255)});out.flush();
        if(!offered||read(in)!=1)return false;
        byte[] u=bytes(in,read(in)),p=bytes(in,read(in));
        boolean valid=MessageDigest.isEqual(u,user)&MessageDigest.isEqual(p,password);
        Arrays.fill(u,(byte)0);Arrays.fill(p,(byte)0);
        out.write(new byte[]{1,(byte)(valid?0:1)});out.flush();return valid;
    }
    private void serve(Socket client){
        Socket upstream=null;
        try{
            client.setSoTimeout(HANDSHAKE_MS);
            InputStream in=handshake(client);OutputStream out=client.getOutputStream();
            if(!authenticate(in,out))return;
            if(read(in)!=5)return;
            int cmd=read(in),reserved=read(in),type=read(in);
            if(cmd!=1||reserved!=0){reply(out,7);return;}
            if(type!=3){reply(out,8);return;}
            String target=new String(bytes(in,read(in)),StandardCharsets.US_ASCII);
            int port=(read(in)<<8)|read(in);
            // Prowlarr's fixed validator, and the exact configured source only.
            if(port!=443||!(host.equals(target)||"prowlarr.servarr.com".equals(target))||closed){reply(out,2);return;}
            try{upstream=connector.connect(target,port);}
            catch(IOException e){reply(out,5);return;}
            if(upstream==null||closed){reply(out,5);return;}
            sockets.add(upstream);
            if(closed)return;
            client.setSoTimeout(STREAM_IDLE_MS);upstream.setSoTimeout(STREAM_IDLE_MS);
            reply(out,0);
            final Socket peer=upstream;
            Future<?> back=returns.submit(()->pump(peer,client,true));
            try{pump(client,peer,false);}
            finally{
                // The reverse direction may still contain buffered response bytes
                // after a clean half-close. Never keep a failed session alive.
                try{back.get(STREAM_IDLE_MS,TimeUnit.MILLISECONDS);}
                catch(Exception e){back.cancel(true);}
            }
        }catch(IOException|RejectedExecutionException ignored){}
        finally{try{if(upstream!=null){sockets.remove(upstream);closeSocket(upstream);connector.finished(upstream);}}finally{done(client);}}
    }
    private static void pump(Socket source,Socket target,boolean responseSide){
        byte[] buffer=new byte[BUFFER];
        try{
            InputStream in=source.getInputStream();OutputStream out=target.getOutputStream();
            for(int n;(n=in.read(buffer))>=0;)if(n>0)out.write(buffer,0,n);
            target.shutdownOutput();
            // A clean upstream EOF means no further response bytes can arrive.
            // Close both ends after forwarding the final bytes to unblock the
            // other pump and release the child immediately. A client half-close
            // alone must still permit the response to drain.
            if(responseSide){closeSocket(source);closeSocket(target);}
        }catch(IOException e){closeSocket(source);closeSocket(target);}
    }
    @Override public synchronized void close(){
        if(closed)return;
        closed=true;
        try{listener.close();}catch(IOException ignored){}
        for(Socket socket:sockets)closeSocket(socket);
        // A queued task discarded before execution has no worker finally.
        // Active workers release their shared permit only after upstream closes.
        for(Runnable pending:workers.shutdownNow())if(pending instanceof ClientTask)((ClientTask)pending).cancel();
        returns.shutdownNow();
        Arrays.fill(user,(byte)0);Arrays.fill(password,(byte)0);
    }
}
