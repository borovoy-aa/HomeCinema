package dev.hck.homecinema;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.json.*;

/** Host-only fixture adapter. Real production ScopedProxyRoute, real pinned
 * Prowlarr and production-form native host executable; not Android execution. */
public final class NativeProwlarrFixture {
    static final String SOURCE="authorized.example.org";
    static final class Engine implements ScopedProxyRoute.EmbeddedEngine {
        final Path binary,pidFile; final String username,password;
        Process process; ScopedProxyRoute.Lease lease;
        Engine(Path binary,Path pidFile,String username,String password){
            this.binary=binary;this.pidFile=pidFile;this.username=username;this.password=password;
        }
        @Override public ScopedProxyRoute.Lease start(int profile,String host)throws Exception{
            if(process!=null||!SOURCE.equals(host)||!EmbeddedByeDpi.validProfile(profile))throw new IOException("Fixture scope");
            process=new ProcessBuilder(binary.toString(),Integer.toString(profile))
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try{
                try(OutputStream in=process.getOutputStream()){
                    in.write((password+"\n"+host+"\n"+username+"\n").getBytes(StandardCharsets.UTF_8));
                }
                BufferedReader output=new BufferedReader(new InputStreamReader(process.getInputStream(),StandardCharsets.US_ASCII));
                String ready=output.readLine();
                if(ready==null||!ready.matches("READY [1-9][0-9]{0,4}")||!process.isAlive())throw new IOException("Native engine did not start");
                int port=Integer.parseInt(ready.substring(6));
                if(port>65535)throw new IOException("Native port");
                lease=new ScopedProxyRoute.Lease(port,profile,username,password,host);
                Files.writeString(pidFile,Long.toString(process.pid()));
                return lease;
            }catch(Exception failed){stop();throw failed;}
        }
        @Override public ScopedProxyRoute.Lease current(){return process!=null&&process.isAlive()?lease:null;}
        @Override public void stop()throws Exception{
            if(process==null)return;
            int port=lease==null?0:lease.port;
            process.destroy();
            if(!process.waitFor(2,TimeUnit.SECONDS)){process.destroyForcibly();if(!process.waitFor(2,TimeUnit.SECONDS))throw new IOException("Native process did not stop");}
            if(port>0){
                try(Socket socket=new Socket()){
                    try{socket.connect(new InetSocketAddress("127.0.0.1",port),500);}
                    catch(IOException expected){port=0;}
                }
                if(port!=0)throw new IOException("Native listener still active");
            }
            process=null;lease=null;Files.deleteIfExists(pidFile);
        }
    }
    /** Same relay/pool production components with a host-native process adapter.
     * Artificial time advances only after the first query drains. */
    static final class ManagedEngine implements ScopedProxyRoute.EmbeddedEngine {
        final Path binary,pid;final String user,password;
        final java.util.concurrent.atomic.AtomicLong clock=new java.util.concurrent.atomic.AtomicLong(0);
        ScopedRelay relay;ScopedChildPool pool;ScopedProxyRoute.Lease front;
        ManagedEngine(Path binary,Path pid,String user,String password){
            this.binary=binary;this.pid=pid;this.user=user;this.password=password;
        }
        @Override public ScopedProxyRoute.Lease start(int profile,String host)throws Exception{
            pool=new ScopedChildPool(()->{
                Engine child=new Engine(binary,pid,user,password);
                ScopedProxyRoute.Lease lease;
                try{lease=child.start(profile,host);}catch(Exception e){throw new IOException("Fixture child start",e);}
                long until=clock.get()+600_000;
                return new ScopedChildPool.Child(){
                    public boolean alive(){return child.current()!=null;}
                    public long deadline(){return until;}
                    public Socket open(String target,int port)throws IOException{
                        Socket socket=new Socket();
                        try{
                            socket.setSoTimeout(3000);
                            socket.connect(new InetSocketAddress("127.0.0.1",lease.port),1500);
                            DataInputStream in=new DataInputStream(socket.getInputStream());OutputStream out=socket.getOutputStream();
                            out.write(new byte[]{5,1,2});out.flush();
                            if(in.readUnsignedByte()!=5||in.readUnsignedByte()!=2)throw new IOException("Method");
                            out.write(1);out.write(user.length());out.write(user.getBytes(StandardCharsets.US_ASCII));
                            out.write(password.length());out.write(password.getBytes(StandardCharsets.US_ASCII));out.flush();
                            if(in.readUnsignedByte()!=1||in.readUnsignedByte()!=0)throw new IOException("Auth");
                            byte[] domain=target.getBytes(StandardCharsets.US_ASCII);
                            out.write(new byte[]{5,1,0,3,(byte)domain.length});out.write(domain);out.write(port>>8);out.write(port&255);out.flush();
                            if(in.readUnsignedByte()!=5||in.readUnsignedByte()!=0||in.readUnsignedByte()!=0)throw new IOException("Connect");
                            int type=in.readUnsignedByte();int rest=type==1?6:type==4?18:type==3?in.readUnsignedByte()+2:0;
                            if(rest==0)throw new IOException("Address");
                            byte[] tail=new byte[rest];in.readFully(tail);return socket;
                        }catch(IOException|RuntimeException e){try{socket.close();}catch(IOException ignored){}throw e;}
                    }
                    public void stop()throws IOException{try{child.stop();}catch(Exception e){throw new IOException("Fixture child stop",e);}}
                };
            },clock::get,()->true,30_000);
            relay=new ScopedRelay(host,user,password,pool);
            front=new ScopedProxyRoute.Lease(relay.port(),profile,user,password,host);
            return front;
        }
        @Override public ScopedProxyRoute.Lease current(){return relay!=null&&relay.running()?front:null;}
        @Override public void stop()throws Exception{
            if(relay!=null)relay.close();if(pool!=null)pool.close();relay=null;pool=null;front=null;
        }
        void advance()throws Exception{
            long begin=System.nanoTime(),deadline=begin+TimeUnit.SECONDS.toNanos(30);
            // The transport has a 25s idle budget; a pooled HTTP connection
            // may outlive a completed search. Wait for the actual drain, not
            // an arbitrary two-second fixture timeout, and record the latency.
            while(!pool.idle()&&System.nanoTime()<deadline)Thread.sleep(20);
            if(!pool.idle())throw new IOException("Fixture connection did not drain within idle budget");
            System.out.println("Managed relay drain after search: "+TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-begin)+" ms");
            clock.set(580_000);
        }
    }
    /** Two synthetic DNS answers, no external resolver traffic. A real client
     * socket is opened by production openDnsRoute to the exact numeric address
     * under an isolated network namespace. Python observes ownership. */
    static final class DnsEngine implements ScopedProxyRoute.EmbeddedEngine {
        final Path pid;final String user,password;
        final java.util.concurrent.atomic.AtomicInteger sourceLookups=new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger validatorLookups=new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger dials=new java.util.concurrent.atomic.AtomicInteger();
        ScopedRelay relay;ScopedProxyRoute.Lease front;
        DnsEngine(Path pid,String user,String password){this.pid=pid;this.user=user;this.password=password;}
        @Override public ScopedProxyRoute.Lease start(int profile,String host)throws Exception{
            if(!EmbeddedByeDpi.dohProfile(profile)||!SOURCE.equals(host)||relay!=null)throw new IOException("DNS fixture scope");
            Files.writeString(pid,Long.toString(ProcessHandle.current().pid()));
            relay=new ScopedRelay(host,user,password,(target,port)->EmbeddedByeDpi.openDnsRoute(
                host,target,port,()->true,
                name->{
                    if(!SOURCE.equals(name))throw new IOException("Unexpected DNS name");
                    sourceLookups.incrementAndGet();
                    byte[] query=DohProbe.query(name);
                    byte[] rr={(byte)0xc0,12,0,1,0,1,0,0,0,60,0,4,11,(byte)255,(byte)255,(byte)254};
                    byte[] reply=Arrays.copyOf(query,query.length+rr.length);
                    reply[2]=(byte)0x81;reply[3]=(byte)0x80;reply[7]=1;
                    System.arraycopy(rr,0,reply,query.length,rr.length);
                    DohProbe.Result result=DohProbe.parse(reply,name);
                    if(result.kind!=DohProbe.ANSWER||result.addresses.size()!=1)throw new IOException("Synthetic DNS answer");
                    return result.addresses.get(0);
                },
                name->{
                    if(!"prowlarr.servarr.com".equals(name))throw new IOException("Validator DNS scope");
                    validatorLookups.incrementAndGet();return InetAddress.getByName(name);
                },
                (address,number)->{
                    if(!address.getHostAddress().equals("11.255.255.254")||number!=443)throw new IOException("Numeric destination");
                    dials.incrementAndGet();Socket socket=new Socket();
                    try{socket.connect(new InetSocketAddress(address,number),2000);return socket;}
                    catch(IOException e){socket.close();throw e;}
                }));
            front=new ScopedProxyRoute.Lease(relay.port(),profile,user,password,host);
            return front;
        }
        @Override public ScopedProxyRoute.Lease current(){return relay!=null&&relay.running()?front:null;}
        @Override public void stop()throws Exception{if(relay!=null)relay.close();relay=null;front=null;Files.deleteIfExists(pid);}
        void verify()throws IOException{
            if(sourceLookups.get()<1||validatorLookups.get()<1||dials.get()<2)throw new IOException("Scoped DNS resolver and numeric socket not observed");
            System.out.println("Scoped DNS: synthetic exact-name answer, ordinary validator, numeric real sockets");
        }
    }
    static String token(Map<String,Object> report,int source,boolean embedded)throws IOException{
        Object rows=report.get("sources");
        if(rows instanceof List<?>)for(Object raw:(List<?>)rows)if(raw instanceof Map<?,?>){
            Map<?,?> row=(Map<?,?>)raw;
            if(Objects.equals(source,row.get("id"))&&Boolean.TRUE.equals(row.get(embedded?"embeddedEligible":"eligible"))){
                String token=String.valueOf(row.get(embedded?"embeddedSelection":"selection"));
                if(token.matches("[0-9a-f]{64}"))return token;
            }
        }
        throw new IOException("No eligible synthetic source");
    }
    public static void main(String[] a)throws Exception{
        if(a.length<5||a.length>7)throw new IOException("Fixture arguments");
        boolean preadd=a.length==7&&"preadd".equals(a[5]);
        boolean managed=preadd||a.length==6&&"managed".equals(a[5]);
        int profile=Integer.parseInt(a[0]),source=Integer.parseInt(a[1]),other=Integer.parseInt(a[2]),port=Integer.parseInt(a[3]);
        boolean embedded=profile>=0;
        Path journal=Path.of(a[4]),pidFile=Path.of(System.getenv("NODE01_NATIVE_PID"));
        String key=System.getenv("NODE01_TEST_KEY"),username=System.getenv("NODE01_TEST_USER"),password=System.getenv("NODE01_TEST_PASS");
        Path binary=Path.of(System.getenv("NODE01_NATIVE_EXECUTABLE"));
        ScopedProxyRoute.EmbeddedEngine engine=managed?new ManagedEngine(binary,pidFile,username,password):EmbeddedByeDpi.dohProfile(profile)?new DnsEngine(pidFile,username,password):embedded?new Engine(binary,pidFile,username,password):null;
        ScopedProxyRoute.HttpApi api=new ScopedProxyRoute.HttpApi("http://127.0.0.1:9696",key);
        ScopedProxyRoute route=new ScopedProxyRoute(api,new ScopedProxyRoute.Store(){
            public String read()throws Exception{return Files.exists(journal)?Files.readString(journal):"";}
            public void write(String text)throws Exception{Files.writeString(journal,text);}
        },key,engine);
        try{
            Map<String,Object> off=route.status();
            if(!"off".equals(off.get("status")))throw new IOException("Route not off");
            Map<String,Object> applied;
            if(preadd){
                JSONObject candidate=new JSONObject(Files.readString(Path.of(a[6])));
                String selection=ScopedProxyRoute.candidateToken(candidate);
                applied=route.addEmbedded(candidate,profile,selection,true);
                Object assigned=applied.get("sourceId");
                if(!(assigned instanceof Integer)||(Integer)assigned<=0)throw new IOException("Pre-add did not return saved ID: "+applied.get("status"));
                source=(Integer)assigned;
            }else{
                String selection=token(off,source,embedded);
                applied=embedded?route.applyEmbedded(source,profile,selection,true):route.apply(source,port,selection,true);
            }
            if(!"active".equals(applied.get("status"))||!Objects.equals(applied.get("mode"),embedded?"embedded":"external")||
                embedded&&!Objects.equals(applied.get("profile"),profile))
                throw new IOException("Fixture apply failed: "+applied.get("status")+" / "+applied.get("message"));
            Map<String,Object> found=route.checkSearch(source,embedded?"embedded":"external",String.valueOf(applied.get("searchSelection")),"NODE01 synthetic",true);
            if(!"ok".equals(found.get("status"))||!Objects.equals(found.get("count"),1)||embedded&&!Objects.equals(found.get("profile"),profile))
                throw new IOException("Fixture search failed: "+found.get("status")+" / "+found.get("detail"));
            if(managed){
                ManagedEngine stable=(ManagedEngine)engine;
                String oldPid=Files.readString(pidFile),journalBefore=Files.readString(journal);
                int oldPort=stable.current().port;
                stable.advance();
                Map<String,Object> renewed=route.checkSearch(source,"embedded",String.valueOf(applied.get("searchSelection")),"NODE01 synthetic next",true);
                if(!"ok".equals(renewed.get("status"))||!Objects.equals(renewed.get("count"),1))throw new IOException("Renewal search failed "+renewed.get("status"));
                if(oldPid.equals(Files.readString(pidFile))||oldPort!=stable.current().port||!journalBefore.equals(Files.readString(journal)))
                    throw new IOException("Child was not rotated under stable scoped route");
                System.out.println("Managed relay: actual Prowlarr search after child renewal, same front port and journal");
            }
            if(engine instanceof DnsEngine)((DnsEngine)engine).verify();
            JSONArray otherResults=new JSONArray(api.request("GET","/api/v1/search?query=NODE01+synthetic&type=search&indexerIds="+other,null));
            if(otherResults.length()!=1||otherResults.getJSONObject(0).optInt("indexerId")!=other)throw new IOException("Unrelated source changed");
            System.out.println((engine instanceof DnsEngine?"Scoped DNS profile "+profile:embedded?"Native profile "+profile:"External SOCKS5")+": actual Prowlarr scoped count=1, independent count=1");
        }finally{
            try{
                Map<String,Object> reverted=route.revert(true);
                if(!"off".equals(reverted.get("status")))throw new IOException("Fixture rollback failed: "+reverted.get("status"));
            }finally{if(engine!=null)engine.stop();}
        }
        if(Files.exists(journal)&&!Files.readString(journal).isEmpty()||Files.exists(pidFile))throw new IOException("Residual fixture state");
    }
}
