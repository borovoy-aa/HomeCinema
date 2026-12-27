package dev.hck.homecinema;

import android.content.Context;
import android.os.SystemClock;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;

/** Process-owned, bounded rootless session. No persisted password, global
 * proxy, system setting or external binary download. Native gate owns bind,
 * authentication, exact allowlist and parent-death cleanup. */
final class EmbeddedByeDpi {
    static final String HOST=LocalProxyProbe.CONTROL_HOST;
    static final int MAX_PROFILE=4, DOH_CLOUD=6, DOH_GOOGLE=7, MAX_SCOPED_PROFILE=7;
    private static final long SESSION=600_000L;
    private static final SecureRandom RANDOM=new SecureRandom();
    private static final ThreadPoolExecutor CHECKS=new ThreadPoolExecutor(1,1,10,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1),r->{Thread t=new Thread(r,"node01-bye-probe");t.setDaemon(true);return t;});
    static {CHECKS.allowCoreThreadTimeOut(true);}
    // Linux PR_SET_PDEATHSIG follows the thread that created the child, not
    // merely the application's process. Activity/relay workers time out at
    // idle; never let them own the native gate. One lazy, sleeping daemon
    // thread owns all child starts and lives with this app process.
    private static final ExecutorService PROCESS_OWNER=Executors.newSingleThreadExecutor(
        r->{Thread t=new Thread(r,"node01-bye-owner");t.setDaemon(true);return t;});
    static Process startOwnedProcess(ProcessBuilder builder)throws IOException,InterruptedException{
        if(Thread.currentThread().isInterrupted())throw new InterruptedException("Cancelled before start");
        Future<Process> task=PROCESS_OWNER.submit(()->builder.start());
        boolean interrupted=false;
        try{
            // Don't abandon a start on cancellation: transfer the handle to
            // spawnLocked so its existing finally block can terminate it.
            for(;;){
                try{return task.get();}
                catch(InterruptedException e){interrupted=true;}
                catch(ExecutionException e){throw new IOException("Engine process start",e.getCause());}
            }
        }finally{if(interrupted)Thread.currentThread().interrupt();}
    }
    static final class Lease {
        final int port,profile;
        final String username,password,host;
        final long deadline;
        private final Process process;
        Lease(Process process,int port,int profile,String username,String password,String host,long deadline){
            this.process=process;this.port=port;this.profile=profile;this.username=username;
            this.password=password;this.host=host;this.deadline=deadline;
        }
    }
    private static volatile Lease current;
    private static volatile Process unconfirmed;
    private static final Object SPAWN_LOCK=new Object();
    private static volatile ScopedState scoped;
    private static final ScopedEnginePool<ScopedState> managed=new ScopedEnginePool<>();
    private static final class ScopedState implements ScopedEnginePool.Session {
        final ScopedRelay relay;final ScopedChildPool pool;final Lease front;
        ScopedState(Context app,int profile,String approved,int epoch,Semaphore budget)throws IOException{
            pool=new ScopedChildPool(()->{
                if(dohProfile(profile))return new ScopedChildPool.Child(){
                    private boolean alive=true;
                    public boolean alive(){return alive;}
                    public long deadline(){return Long.MAX_VALUE;}
                    public Socket open(String target,int port)throws IOException{
                        return openDnsRoute(approved,target,port,profile,()->NetworkDoctor.stamp(app)==epoch);
                    }
                    public void stop(){alive=false;}
                };
                Lease child=spawn(app,profile,approved);
                return new ScopedChildPool.Child(){
                    public boolean alive(){return child.process.isAlive();}
                    public long deadline(){return child.deadline;}
                    public Socket open(String target,int port)throws IOException{
                        if(port!=443)throw new IOException("Scoped port");
                        Socket socket=new Socket();
                        try{
                            socket.setSoTimeout(2500);
                            socket.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127,0,0,1}),child.port),1800);
                            authenticate(socket,child);connect(socket,target);
                            return socket;
                        }catch(IOException|RuntimeException e){try{socket.close();}catch(IOException ignored){}throw e;}
                    }
                    public void stop()throws IOException{
                        if(!terminate(child.process))throw new IOException("Child cleanup pending");
                    }
                };
            },SystemClock::elapsedRealtime,()->NetworkDoctor.stamp(app)==epoch,30_000L);
            String user="node01-"+hex(16),password=hex(32);
            relay=new ScopedRelay(approved,user,password,pool,budget);
            front=new Lease(null,relay.port(),profile,user,password,approved,Long.MAX_VALUE);
        }
        public boolean live(){return relay.running()&&pool.available();}
        public boolean peekLive(){return relay.running()&&pool.passiveAvailable();}
        public void stop()throws IOException{relay.close();pool.close();}
    }
    private EmbeddedByeDpi(){}
    static boolean validProfile(Object value){
        if(!(value instanceof Number))return false;
        double n=((Number)value).doubleValue();
        return n>=0&&n<=MAX_PROFILE&&n==(int)n;
    }
    static boolean dohProfile(int profile){return profile==DOH_CLOUD||profile==DOH_GOOGLE;}
    static boolean validScopedProfile(int profile){return validProfile(profile)||dohProfile(profile);}
    static InetAddress resolveDnsRoute(String target,int profile)throws IOException{
        if(!dohProfile(profile))throw new IOException("Invalid DNS profile");
        DohProbe.Result result=DohProbe.request(profile==DOH_CLOUD?DohProbe.CLOUD:DohProbe.GOOGLE,target);
        if(result.kind==DohProbe.NO_ANSWER)throw new UnknownHostException("No verified DNS answer");
        if(result.kind!=DohProbe.ANSWER)throw new IOException("Resolver response is not confirmed");
        for(InetAddress address:result.addresses)if(SourceConnectionCheck.publicV4(address))return address;
        throw new UnknownHostException("No public IPv4 address");
    }
    interface AddressLookup {InetAddress lookup(String host)throws IOException;}
    interface AddressDialer {Socket open(InetAddress address,int port)throws IOException;}
    private static InetAddress systemPublicV4(String target)throws IOException{
        for(InetAddress a:InetAddress.getAllByName(target))if(SourceConnectionCheck.publicV4(a))return a;
        throw new UnknownHostException("No public IPv4");
    }
    static Socket openDnsRoute(String approved,String target,int port,int profile,java.util.function.BooleanSupplier current)throws IOException{
        if(!dohProfile(profile))throw new IOException("Invalid DNS route profile");
        return openDnsRoute(approved,target,port,current,
            host->resolveDnsRoute(host,profile),EmbeddedByeDpi::systemPublicV4,(address,number)->{
                Socket socket=new Socket();
                try{socket.connect(new InetSocketAddress(address,number),2000);return socket;}
                catch(IOException|RuntimeException e){try{socket.close();}catch(IOException ignored){}throw e;}
            });
    }
    static Socket openDnsRoute(String approved,String target,int port,java.util.function.BooleanSupplier current,
                               AddressLookup secure,AddressLookup system,AddressDialer dialer)throws IOException{
        if(port!=443||!DohProbe.validHost(approved)||!(approved.equals(target)||"prowlarr.servarr.com".equals(target))||!current.getAsBoolean())
            throw new IOException("DNS route scope");
        // Validator stays on ordinary DNS. Never send unrelated names to DoH.
        InetAddress address=approved.equals(target)?secure.lookup(target):system.lookup(target);
        // Recheck at point of dial; the numeric address is used without further
        // resolution. The remote application's original TLS name is untouched.
        if(!SourceConnectionCheck.publicV4(address)||!current.getAsBoolean())throw new IOException("DNS route changed");
        Socket socket=dialer.open(address,port);
        if(socket==null)throw new IOException("DNS route dial");
        try{
            if(!current.getAsBoolean())throw new IOException("DNS route changed");
            return socket;
        }catch(IOException|RuntimeException e){try{socket.close();}catch(IOException ignored){}throw e;}
    }
    static String approvedHost(String in)throws IOException {
        if(in==null||in.isEmpty())return "";
        if(in.length()>253||!in.equals(in.toLowerCase(Locale.ROOT))||
                !in.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+")||
                in.matches("[0-9.]+"))throw new IOException("Invalid approved host");
        return in;
    }
    private static String hex(int count){
        byte[] v=new byte[count];RANDOM.nextBytes(v);StringBuilder s=new StringBuilder(count*2);
        for(byte b:v)s.append(String.format(Locale.ROOT,"%02x",b&255));
        Arrays.fill(v,(byte)0);return s.toString();
    }
    private static File binary(Context context){return new File(context.getApplicationInfo().nativeLibraryDir,"libnode_byedpi.so");}
    private static String line(InputStream in,int cap)throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        for(int i=0;i<cap;i++){
            int n=in.read();if(n<0)throw new EOFException();
            if(n=='\n')return b.toString(StandardCharsets.US_ASCII.name());
            if(n!='\r')b.write(n);
        }
        throw new IOException("Line limit");
    }
    // Temporary diagnostics are never allowed to select an arbitrary managed
    // route. This method is used only by the legacy neutral UI and preflight.
    private static synchronized Lease transientLease(){
        ScopedState state=scoped;
        if(state!=null){
            if(state.relay.running()&&state.pool.available())return state.front;
            try{state.stop();scoped=null;}catch(IOException e){throw new IllegalStateException("Scoped cleanup pending",e);}
        }
        if(current!=null&&(!current.process.isAlive()||SystemClock.elapsedRealtime()>=current.deadline)){
            if(!terminate(current.process))throw new IllegalStateException("Engine cleanup pending");
            current=null;
        }
        return current;
    }
    static synchronized Lease lease(){
        Lease temporary=transientLease();
        if(temporary!=null)return temporary;
        List<ScopedEnginePool.Entry<ScopedState>> entries=managed.snapshot();
        if(entries.isEmpty())return null;
        // The compatibility UI still supports one assignment. Do not choose
        // any one of several sessions on behalf of a caller without a marker.
        if(entries.size()!=1)throw new IllegalStateException("Managed source marker required");
        try{return managedLease(entries.get(0).marker);}
        catch(IOException e){throw new IllegalStateException("Managed cleanup pending",e);}
    }
    static synchronized Lease startManaged(Context context,String marker,int profile,String host)throws IOException{
        String approved=approvedHost(host);
        if(approved.isEmpty()||!validScopedProfile(profile)||transientLease()!=null)
            throw new IOException("Managed route unavailable");
        File exe=binary(context);
        if(!dohProfile(profile)&&(!exe.isFile()||!exe.canExecute()))
            throw new IOException("Engine not packaged");
        clearUnconfirmed();
        Context app=context.getApplicationContext();int epoch=NetworkDoctor.stamp(app);
        ScopedState state=managed.start(marker,epoch,()->NetworkDoctor.stamp(app),
            budget->new ScopedState(app,profile,approved,epoch,budget));
        return state.front;
    }
    static synchronized Lease managedLease(String marker)throws IOException{
        ScopedState state=managed.current(marker);return state==null?null:state.front;
    }
    static Lease managedPeek(String marker)throws IOException{
        ScopedState state=managed.peek(marker);return state==null?null:state.front;
    }
    static synchronized void stopManaged(String marker)throws IOException{managed.stop(marker);}
    /** Search can take up to ~25 seconds including local checks. Never
     * start a new bounded search on a listener about to reach its hard TTL. */
    static synchronized Lease usableForSearch(){
        Lease l=lease();
        return l!=null&&l.deadline-SystemClock.elapsedRealtime()>=30_000L?l:null;
    }
    static synchronized Lease startExclusive(Context context,int profile,String host)throws IOException{
        if(transientLease()!=null||!managed.snapshot().isEmpty())throw new IOException("Existing session");
        return start(context,profile,host);
    }
    /** A temporary, exact-host preflight may coexist with already managed
     * routes. It owns no journal and uses the same aggregate relay budget.
     * It never returns or retires another marker's listener. */
    static synchronized Lease startIndependentCheck(Context context,int profile,String host)throws IOException{
        String approved=approvedHost(host);
        if(approved.isEmpty()||!validScopedProfile(profile)||transientLease()!=null||
            managed.snapshot().size()>=ScopedEnginePool.MAX_SESSIONS)throw new IOException("Check unavailable");
        clearUnconfirmed();
        Context app=context.getApplicationContext();int epoch=NetworkDoctor.stamp(app);
        if(epoch<=0)throw new IOException("Network not confirmed");
        if(!dohProfile(profile)&&(!binary(app).isFile()||!binary(app).canExecute()))throw new IOException("Engine not packaged");
        for(ScopedEnginePool.Entry<ScopedState> entry:managed.snapshot())
            if(entry.stopping||entry.epoch!=epoch||!entry.session.live())throw new IOException("Managed cleanup pending");
        ScopedState state=new ScopedState(app,profile,approved,epoch,managed.connectionBudget());
        scoped=state;return state.front;
    }
    static synchronized boolean temporaryActive(){return transientLease()!=null;}
    static synchronized void stopIfSame(Lease expected){
        if(transientLease()==expected)stopTransient();
    }
    static Socket connectForCheck(Lease l,String host,int timeout)throws IOException{
        if(l==null||!l.host.equals(host)||transientLease()!=l||timeout<=0)throw new IOException("Check session");
        Socket socket=new Socket();
        try{
            socket.setSoTimeout(timeout);
            socket.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127,0,0,1}),l.port),timeout);
            authenticate(socket,l);connect(socket,host);return socket;
        }catch(IOException|RuntimeException e){try{socket.close();}catch(IOException ignored){}throw e;}
    }
    static synchronized Lease start(Context context,int profile,String host)throws IOException {
        String approved=approvedHost(host);
        if(!validScopedProfile(profile)||dohProfile(profile)&&approved.isEmpty())throw new IOException("Invalid profile");
        clearUnconfirmed();
        if(!managed.snapshot().isEmpty())throw new IOException("Managed session exists");
        Lease existing=transientLease();
        if(existing!=null){
            if(existing.profile==profile&&existing.host.equals(approved))return existing;
            throw new IOException("Existing session");
        }
        File exe=binary(context);
        if(!dohProfile(profile)&&(!exe.isFile()||!exe.canExecute()))throw new IOException("Engine not packaged");
        if(!approved.isEmpty()){
            Context app=context.getApplicationContext();
            int epoch=NetworkDoctor.stamp(app);
            if(epoch<=0)throw new IOException("Network not confirmed");
            ScopedState state=new ScopedState(app,profile,approved,epoch,managed.connectionBudget());
            scoped=state;
            return state.front;
        }
        current=spawn(context,profile,approved);
        return current;
    }
    private static void clearUnconfirmed()throws IOException{
        synchronized(SPAWN_LOCK){
            if(unconfirmed!=null){
                if(!terminate(unconfirmed))throw new IOException("Engine cleanup pending");
                unconfirmed=null;
            }
        }
    }
    private static Lease spawn(Context context,int profile,String approved)throws IOException{
        synchronized(SPAWN_LOCK){
            clearUnconfirmed();
            return spawnLocked(context,profile,approved);
        }
    }
    private static Lease spawnLocked(Context context,int profile,String approved)throws IOException{
        File exe=binary(context);
        if(!exe.isFile()||!exe.canExecute())throw new IOException("Engine not packaged");
        Process process=null;FutureTask<String> ready=null;boolean success=false;
        try{
            String user="node01-"+hex(16),password=hex(32);
            ProcessBuilder builder=new ProcessBuilder(exe.getAbsolutePath(),Integer.toString(profile));
            builder.redirectError(new File("/dev/null"));
            builder.environment().remove("SS_PLUGIN_OPTIONS");builder.environment().remove("SS_LOCAL_PORT");
            process=startOwnedProcess(builder);
            if(Thread.currentThread().isInterrupted())throw new InterruptedException("Cancelled after start");
            try(OutputStream out=process.getOutputStream()){
                out.write((password+"\n"+approved+"\n"+user+"\n").getBytes(StandardCharsets.US_ASCII));out.flush();
            }
            final Process child=process;
            ready=new FutureTask<>(()->line(child.getInputStream(),32));
            Thread t=new Thread(ready,"node01-bye-start");t.setDaemon(true);t.start();
            String response=ready.get(3500,TimeUnit.MILLISECONDS);
            if(!response.matches("READY [1-9][0-9]{0,4}")||!child.isAlive())throw new IOException("Engine startup");
            int port=Integer.parseInt(response.substring(6));
            if(port>65535)throw new IOException("Engine port");
            Lease result=new Lease(child,port,profile,user,password,approved,SystemClock.elapsedRealtime()+SESSION-1000);
            success=true;return result;
        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("Cancelled");}
        catch(ExecutionException|TimeoutException|RuntimeException e){throw new IOException("Engine startup");}
        finally{
            if(!success&&process!=null){
                if(ready!=null)ready.cancel(true);
                if(!terminate(process))unconfirmed=process;
            }
        }
    }
    private static boolean terminate(Process p){
        if(p==null)return true;
        try{
            if(p.isAlive()){
                p.destroy();
                if(!p.waitFor(300,TimeUnit.MILLISECONDS)){
                    p.destroyForcibly();
                    p.waitFor(300,TimeUnit.MILLISECONDS);
                }
            }
        }catch(InterruptedException e){
            try{p.destroyForcibly();}catch(RuntimeException ignored){}
            Thread.currentThread().interrupt();
        }catch(RuntimeException ignored){try{p.destroyForcibly();}catch(RuntimeException denied){}}
        finally{try{p.getInputStream().close();}catch(IOException ignored){}}
        return !p.isAlive();
    }
    private static synchronized void stopTransient(){
        ScopedState state=scoped;
        if(state!=null){
            try{state.stop();scoped=null;}catch(IOException e){throw new IllegalStateException("Scoped cleanup pending",e);}
        }
        if(current!=null){
            if(!terminate(current.process))throw new IllegalStateException("Engine stop pending");
            current=null;
        }
        if(unconfirmed!=null){
            if(!terminate(unconfirmed))throw new IllegalStateException("Engine cleanup pending");
            unconfirmed=null;
        }
    }
    /** Explicit global stop: attempt every managed cleanup even if one fails. */
    static synchronized void stop(){
        RuntimeException failure=null;
        try{stopTransient();}catch(RuntimeException e){failure=e;}
        try{managed.stopAll();}catch(IOException e){
            if(failure==null)failure=new IllegalStateException("Managed cleanup pending",e);
            else failure.addSuppressed(e);
        }
        if(failure!=null)throw failure;
    }
    /** Read-only, monitor-free snapshot: never waits for start/stop or closes
     * a process on the Flutter platform thread. Cleanup stays on worker paths. */
    static Map<String,Object> snapshot(boolean available,long now){
        ScopedState state=scoped;
        List<ScopedEnginePool.Entry<ScopedState>> entries=managed.snapshot();
        if(state==null&&entries.size()==1)state=entries.get(0).session;
        Lease l=state==null?current:state.front;Process pending=unconfirmed;
        boolean running=state==null?l!=null&&l.process.isAlive()&&now<l.deadline:state.relay.running();
        boolean managedRunning=false,managedPending=false;
        for(ScopedEnginePool.Entry<ScopedState> item:entries){
            managedRunning|=!item.stopping&&item.session.relay.running();
            managedPending|=item.stopping||!item.session.relay.running();
        }
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("available",available);out.put("running",running||managedRunning);
        out.put("profile",running&&l!=null?l.profile:1);out.put("scoped",managedRunning||running&&l!=null&&!l.host.isEmpty());
        out.put("cleanupPending",managedPending||state!=null&&!running||pending!=null&&pending.isAlive());
        out.put("managed",state!=null||!entries.isEmpty());
        out.put("managedCount",entries.size());
        out.put("remainingSeconds",running&&state==null?Math.max(1,(l.deadline-now+999)/1000):0);
        return out;
    }
    static Map<String,Object> status(Context context){
        File f=binary(context);
        return snapshot(f.isFile()&&f.canExecute(),SystemClock.elapsedRealtime());
    }
    static final class Check {
        final String stage;final int code;final long ms;
        Check(String stage,int code,long ms){this.stage=stage;this.code=code;this.ms=ms;}
        boolean ok(){return code>=200&&code<300;}
        Map<String,Object> row(String name){
            Map<String,Object> m=new LinkedHashMap<>();m.put("name",name);
            m.put("detail",stage+(code>0?" · HTTP "+code:""));m.put("elapsedMs",ms);
            m.put("level",ok()?"ok":"error");m.put("stage",stage);m.put("httpCode",code);return m;
        }
    }
    private static int read(InputStream in)throws IOException {int n=in.read();if(n<0)throw new EOFException();return n;}
    private static void exact(InputStream in,int n)throws IOException {for(int i=0;i<n;i++)read(in);}
    private static void authenticate(Socket s,Lease l)throws IOException {
        InputStream in=s.getInputStream();OutputStream out=s.getOutputStream();
        out.write(new byte[]{5,1,2});out.flush();
        if(read(in)!=5||read(in)!=2)throw new IOException("SOCKS method");
        byte[] u=l.username.getBytes(StandardCharsets.US_ASCII),p=l.password.getBytes(StandardCharsets.US_ASCII);
        out.write(1);out.write(u.length);out.write(u);out.write(p.length);out.write(p);out.flush();
        Arrays.fill(p,(byte)0);
        if(read(in)!=1||read(in)!=0)throw new IOException("SOCKS auth");
    }
    private static void connect(Socket s)throws IOException {connect(s,HOST);}
    private static void connect(Socket s,String target)throws IOException {
        InputStream in=s.getInputStream();OutputStream out=s.getOutputStream();
        byte[] host=target.getBytes(StandardCharsets.US_ASCII);
        out.write(new byte[]{5,1,0,3,(byte)host.length});out.write(host);out.write(new byte[]{1,(byte)187});out.flush();
        if(read(in)!=5||read(in)!=0||read(in)!=0)throw new IOException("SOCKS connect");
        int type=read(in);exact(in,type==1?6:type==4?18:type==3?read(in)+2:0);
        if(type!=1&&type!=3&&type!=4)throw new IOException("SOCKS address");
    }
    private static Check probe(Lease l){
        long started=System.nanoTime();String stage="TCP";
        try(Socket socket=new Socket()){
            socket.setSoTimeout(2500);
            if(l!=null){
                if(lease()!=l)throw new IOException("Expired session");
                socket.connect(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),l.port),1800);
                stage="SOCKS5: аутентификация";authenticate(socket,l);
                stage="SOCKS5: DNS/доступ к узлу";connect(socket);
            }else {
                stage="DNS IPv4";
                InetAddress address=null;
                for(InetAddress a:InetAddress.getAllByName(HOST))if(a instanceof Inet4Address){address=a;break;}
                if(address==null)throw new UnknownHostException();
                stage="TCP";socket.connect(new InetSocketAddress(address,443),2200);
            }
            stage="TLS";
            SSLSocketFactory factory=(SSLSocketFactory)SSLSocketFactory.getDefault();
            try(SSLSocket tls=(SSLSocket)factory.createSocket(socket,HOST,443,true)){
                SSLParameters params=tls.getSSLParameters();params.setEndpointIdentificationAlgorithm("HTTPS");
                params.setServerNames(Collections.singletonList(new SNIHostName(HOST)));tls.setSSLParameters(params);
                tls.setSoTimeout(2500);tls.startHandshake();
                stage="HTTP";
                String head="HEAD /alpine/v3.25/main/aarch64/APKINDEX.tar.gz HTTP/1.1\r\nHost: "+HOST+"\r\nConnection: close\r\n\r\n";
                tls.getOutputStream().write(head.getBytes(StandardCharsets.US_ASCII));tls.getOutputStream().flush();
                String status=line(tls.getInputStream(),256);
                if(!status.matches("HTTP/1\\.[01] [1-5][0-9][0-9](?: .*|)"))throw new IOException("HTTP response");
                int code=Integer.parseInt(status.substring(9,12));return new Check(stage,code,elapsed(started));
            }
        }catch(Exception e){return new Check(stage,0,elapsed(started));}
    }
    private static long elapsed(long start){return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);}
    private static Check bounded(Lease l){
        Future<Check> f=null;long started=System.nanoTime();
        try{f=CHECKS.submit(()->probe(l));return f.get(6500,TimeUnit.MILLISECONDS);}
        catch(InterruptedException e){Thread.currentThread().interrupt();}
        catch(ExecutionException|TimeoutException|RejectedExecutionException ignored){}
        finally{if(f!=null&&!f.isDone()){f.cancel(true);CHECKS.remove((Runnable)f);}}
        return new Check("Проверка прервана или истекло время",0,elapsed(started));
    }
    static Map<String,Object> test(Context context){
        Map<String,Object> report=new LinkedHashMap<>();List<Map<String,Object>> rows=new ArrayList<>();report.put("rows",rows);
        Lease l=lease();int before=NetworkDoctor.stamp(context);
        if(l==null){report.put("comparisonValid",false);report.put("summary","Контрольная сессия завершилась до проверки. Запустите её заново.");return report;}
        if(before==0){report.put("comparisonValid",false);report.put("summary","Сеть не подтверждена. Проверьте активное Wi-Fi-подключение и повторите тест.");return report;}
        if(!l.host.isEmpty()){report.put("summary","Для назначенного источника используйте проверку поиска.");return report;}
        Check direct=bounded(null),via=bounded(l);
        rows.add(direct.row("Android · напрямую IPv4"));rows.add(via.row("Android · ByeDPI"));
        boolean valid=lease()==l&&NetworkDoctor.stamp(context)==before;
        report.put("comparisonValid",valid);report.put("profile",l.profile);report.put("scoped",!l.host.isEmpty());
        if(valid)report.put("networkEpoch",before);
        if(!valid)report.put("summary","Сеть или сессия изменилась. Повторите проверку.");
        else if(via.ok()&&!direct.ok())report.put("summary","Контроль ответил через выбранный профиль, напрямую — нет. Это результат только этого узла.");
        else if(via.ok())report.put("summary","Контроль ответил по обоим маршрутам; необходимость ByeDPI не подтверждена.");
        else report.put("summary","Выбранный профиль не подтвердил доступ к контрольному HTTPS.");
        report.put("note","Только нейтральный Alpine HTTPS HEAD по IPv4, штатный TLS. Ошибка SOCKS5 DNS/доступ может означать DNS, отказ ограничения адресов или соединения. Prowlarr, источники и P2P отдельно.");
        return report;
    }
}
