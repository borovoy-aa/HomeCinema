package dev.hck.homecinema;

import android.content.Context;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import javax.net.ssl.*;

/** Explicit TLS-only check for a verified catalog origin, no search or HTTP
 * request to the target, no credentials except the local scoped relay auth.
 * An actual Prowlarr Test is required separately before Save. */
final class SourceConnectionCheck {
    private static final ExecutorService WORKER=new ThreadPoolExecutor(0,1,15,TimeUnit.SECONDS,
        new SynchronousQueue<>(),r->{Thread t=new Thread(r,"node01-source-check");t.setDaemon(true);return t;});
    private static final long BUDGET_MS=18_000L;
    private SourceConnectionCheck(){}
    static SourceRouteChoice.Result run(Context context,String host,BooleanSupplier allowed){
        return run(context,host,allowed,false,false,BUDGET_MS);
    }
    static SourceRouteChoice.Result runIndependent(Context context,String host,BooleanSupplier allowed){
        return run(context,host,allowed,false,true,BUDGET_MS);
    }
    /** One short, ordinary connection check for a declared alternate origin. */
    static SourceRouteChoice.Result runDirect(Context context,String host,BooleanSupplier allowed){
        return run(context,host,allowed,true,false,4000L);
    }
    private static SourceRouteChoice.Result run(Context context,String host,BooleanSupplier allowed,boolean direct,boolean independent,long budget){
        long start=android.os.SystemClock.elapsedRealtime();
        Context app=context.getApplicationContext();int epoch=NetworkDoctor.stamp(app);
        if(epoch<=0)return new SourceRouteChoice.Result(SourceRouteChoice.State.CHANGED,-2);
        Future<SourceRouteChoice.Result> future=null;
        List<SourceRouteChoice.Attempt> attempts=Collections.synchronizedList(new ArrayList<>());
        try{
            BooleanSupplier current=()->!Thread.currentThread().isInterrupted()&&allowed.getAsBoolean()&&NetworkDoctor.stamp(app)==epoch;
            future=WORKER.submit(()->{
                if(!direct)return SourceRouteChoice.select((profile,remaining)->recordCheck(app,host,profile,remaining,epoch,independent,attempts,current),current,
                    android.os.SystemClock::elapsedRealtime,budget);
                if(!current.getAsBoolean())return new SourceRouteChoice.Result(SourceRouteChoice.State.CHANGED,-2);
                SourceRouteChoice.State state=recordCheck(app,host,-1,budget,epoch,false,attempts,current);
                return current.getAsBoolean()?new SourceRouteChoice.Result(state,state==SourceRouteChoice.State.OK?-1:-2):
                    new SourceRouteChoice.Result(SourceRouteChoice.State.CHANGED,-2);
            });
            return future.get(Math.max(1,budget-(android.os.SystemClock.elapsedRealtime()-start)),TimeUnit.MILLISECONDS).withAttempts(snapshot(attempts));
        }catch(InterruptedException e){Thread.currentThread().interrupt();return new SourceRouteChoice.Result(SourceRouteChoice.State.CHANGED,-2).withAttempts(snapshot(attempts));}
        catch(TimeoutException e){return new SourceRouteChoice.Result(SourceRouteChoice.State.TIMEOUT,-2).withAttempts(snapshot(attempts));}
        catch(ExecutionException|RejectedExecutionException e){return new SourceRouteChoice.Result(SourceRouteChoice.State.UNKNOWN,-2).withAttempts(snapshot(attempts));}
        finally{if(future!=null&&!future.isDone())future.cancel(true);}
    }
    // Do not contact private/link-local/multicast/documentation/shared ranges.
    // Native engine additionally checks every resolved destination itself.
    static boolean publicV4(InetAddress a){
        if(!(a instanceof Inet4Address))return false;
        byte[] b=a.getAddress();int x=b[0]&255,y=b[1]&255,z=b[2]&255;
        return !(x==0||x==10||x==127||x>=224||x==169&&y==254||x==172&&y>=16&&y<=31||
            x==192&&(y==168||y==0||y==88)||x==100&&y>=64&&y<=127||
            x==198&&(y==18||y==19||y==51&&z==100)||x==203&&y==0&&z==113);
    }
    static List<InetAddress> publicCandidates(InetAddress[] resolved){
        LinkedHashSet<InetAddress> candidates=new LinkedHashSet<>();
        for(InetAddress address:resolved){
            if(publicV4(address))candidates.add(address);
            if(candidates.size()>=3)break;
        }
        return new ArrayList<>(candidates);
    }
    interface CandidateConnector { Socket connect(InetAddress address)throws IOException; }
    static Socket connectCandidates(List<InetAddress> candidates,BooleanSupplier current,CandidateConnector connect)throws IOException{
        return connectCandidates(candidates,current,connect,new ArrayList<>());
    }
    static Socket connectCandidates(List<InetAddress> candidates,BooleanSupplier current,CandidateConnector connect,
                                    List<String> failures)throws IOException{
        IOException last=null;
        for(InetAddress address:candidates){
            if(!current.getAsBoolean())throw new InterruptedIOException("Connection check changed");
            try{return connect.connect(address);}
            catch(SocketTimeoutException|SocketException e){
                // Only bounded categories, never addresses or exception text.
                failures.add(e instanceof SocketTimeoutException?"timeout":e instanceof NoRouteToHostException?"no_route":
                    e instanceof ConnectException?"connect":"socket");
                last=e;
            }
        }
        if(last!=null)throw last;
        throw new UnknownHostException("No public addresses");
    }
    private static List<SourceRouteChoice.Attempt> snapshot(List<SourceRouteChoice.Attempt> attempts){
        synchronized(attempts){return new ArrayList<>(attempts);}
    }
    private static SourceRouteChoice.State recordCheck(Context app,String host,int profile,long remaining,int epoch,
            boolean independent,List<SourceRouteChoice.Attempt> attempts,BooleanSupplier current){
        long start=android.os.SystemClock.elapsedRealtime();
        SourceRouteChoice.Phase[] phase={SourceRouteChoice.Phase.UNKNOWN};
        List<String> failures=new ArrayList<>(3);
        SourceRouteChoice.State state=check(app,host,profile,remaining,epoch,independent,phase,current,failures);
        attempts.add(new SourceRouteChoice.Attempt(profile,phase[0],state,android.os.SystemClock.elapsedRealtime()-start,failures));
        return state;
    }
    private static SourceRouteChoice.State check(Context app,String host,int profile,long remaining,int epoch,boolean independent,
            SourceRouteChoice.Phase[] phase,BooleanSupplier current,List<String> failures){
        EmbeddedByeDpi.Lease lease=null;Socket raw=null;SSLSocket tls=null;
        long deadline=android.os.SystemClock.elapsedRealtime()+remaining;
        SourceRouteChoice.State result;
        try{
            if(profile<0||EmbeddedByeDpi.dohProfile(profile)){
                phase[0]=SourceRouteChoice.Phase.DNS;
                InetAddress[] resolved=EmbeddedByeDpi.dohProfile(profile)?
                    new InetAddress[]{EmbeddedByeDpi.resolveDnsRoute(host,profile)}:InetAddress.getAllByName(host);
                List<InetAddress> candidates=publicCandidates(resolved);
                if(candidates.isEmpty())return SourceRouteChoice.State.DNS;
                if(Thread.currentThread().isInterrupted()||NetworkDoctor.stamp(app)!=epoch||android.os.SystemClock.elapsedRealtime()>=deadline)
                    return SourceRouteChoice.State.CHANGED;
                phase[0]=SourceRouteChoice.Phase.TCP;
                // The system resolver may return several A records for one
                // legitimate origin. Do not equate its first address with the
                // whole origin. No alternate DNS, host or route is synthesized.
                raw=connectCandidates(candidates,current,
                    address->{Socket candidate=new Socket();boolean connected=false;
                        try{candidate.connect(new InetSocketAddress(address,443),timeout(deadline,2000));connected=true;return candidate;}
                        finally{if(!connected)try{candidate.close();}catch(IOException ignored){}}},failures);
            }else{
                phase[0]=SourceRouteChoice.Phase.RELAY;
                if(remaining<1500)return SourceRouteChoice.State.TIMEOUT;
                lease=independent?EmbeddedByeDpi.startIndependentCheck(app,profile,host):EmbeddedByeDpi.startExclusive(app,profile,host);
                if(Thread.currentThread().isInterrupted()||NetworkDoctor.stamp(app)!=epoch)return SourceRouteChoice.State.CHANGED;
                raw=EmbeddedByeDpi.connectForCheck(lease,host,timeout(deadline,2500));
            }
            if(Thread.currentThread().isInterrupted()||NetworkDoctor.stamp(app)!=epoch)return SourceRouteChoice.State.CHANGED;
            phase[0]=SourceRouteChoice.Phase.TLS;
            SSLSocketFactory factory=(SSLSocketFactory)SSLSocketFactory.getDefault();
            tls=(SSLSocket)factory.createSocket(raw,host,443,true);
            SSLParameters params=tls.getSSLParameters();params.setEndpointIdentificationAlgorithm("HTTPS");
            params.setServerNames(Collections.singletonList(new SNIHostName(host)));tls.setSSLParameters(params);
            tls.setSoTimeout(timeout(deadline,2500));tls.startHandshake();
            result=SourceRouteChoice.State.OK;
            phase[0]=SourceRouteChoice.Phase.COMPLETE;
        }catch(IOException|RuntimeException e){result=Thread.currentThread().isInterrupted()||NetworkDoctor.stamp(app)!=epoch?
            SourceRouteChoice.State.CHANGED:classifyFailure(phase[0],e);}
        finally{
            if(tls!=null)try{tls.close();}catch(IOException ignored){}
            if(raw!=null)try{raw.close();}catch(IOException ignored){}
            if(lease!=null)try{EmbeddedByeDpi.stopIfSame(lease);}catch(RuntimeException ignored){}
        }
        if(lease!=null)try{if(independent?EmbeddedByeDpi.temporaryActive():EmbeddedByeDpi.lease()!=null)return SourceRouteChoice.State.UNKNOWN;}catch(RuntimeException e){return SourceRouteChoice.State.UNKNOWN;}
        return result;
    }
    static SourceRouteChoice.State classifyFailure(SourceRouteChoice.Phase phase,Throwable error){
        if(error instanceof UnknownHostException)
            return phase==SourceRouteChoice.Phase.DNS?SourceRouteChoice.State.DNS:SourceRouteChoice.State.UNKNOWN;
        if(error instanceof SSLException)
            return phase==SourceRouteChoice.Phase.TLS?classifyTls(error):SourceRouteChoice.State.UNKNOWN;
        if(error instanceof SocketTimeoutException||error instanceof SocketException||error instanceof EOFException){
            // Resolver and local relay exceptions do not prove that a remote
            // TCP socket was attempted. Preserve fail-closed selection policy.
            if(phase==SourceRouteChoice.Phase.TCP)return SourceRouteChoice.State.TCP;
            if(phase==SourceRouteChoice.Phase.TLS)return SourceRouteChoice.State.TLS_TRANSPORT;
            if(error instanceof SocketTimeoutException)return SourceRouteChoice.State.TIMEOUT;
        }
        return SourceRouteChoice.State.UNKNOWN;
    }
    static SourceRouteChoice.State classifyTls(Throwable error){
        boolean transport=false;
        for(int i=0;error!=null&&i<12;i++,error=error.getCause()){
            if(error instanceof java.security.cert.CertificateException||
                error instanceof java.security.cert.CertPathValidatorException||error instanceof SSLPeerUnverifiedException)
                return SourceRouteChoice.State.CERTIFICATE;
            if(error instanceof SocketTimeoutException||error instanceof SocketException||error instanceof EOFException)transport=true;
        }
        return transport?SourceRouteChoice.State.TLS_TRANSPORT:SourceRouteChoice.State.UNKNOWN;
    }
    private static int timeout(long deadline,int max)throws SocketTimeoutException{
        long left=deadline-android.os.SystemClock.elapsedRealtime();
        if(left<=0)throw new SocketTimeoutException("Check deadline");
        return (int)Math.min(left,max);
    }
}
