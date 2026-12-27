package dev.hck.homecinema;
import java.io.*;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.*;
final class EmbeddedByeDpiTest {
    public static void main(String[] args)throws Exception{
        for(int i=0;i<=4;i++)assert EmbeddedByeDpi.validProfile(i);
        assert !EmbeddedByeDpi.validProfile(5);
        assert !EmbeddedByeDpi.validProfile(6)&&!EmbeddedByeDpi.validProfile(7);
        assert EmbeddedByeDpi.validScopedProfile(6)&&EmbeddedByeDpi.validScopedProfile(7)&&!EmbeddedByeDpi.validScopedProfile(5);
        assert !EmbeddedByeDpi.validProfile(-1);
        assert !EmbeddedByeDpi.validProfile(Double.NaN);
        assert !EmbeddedByeDpi.validProfile(Double.POSITIVE_INFINITY);
        assert !EmbeddedByeDpi.validProfile("1");
        assert !EmbeddedByeDpi.validProfile(1.1);
        assert EmbeddedByeDpi.approvedHost("").isEmpty();
        assert EmbeddedByeDpi.approvedHost("a.example.org").equals("a.example.org");
        for(String host:new String[]{"127.0.0.1","localhost","EXAMPLE.org","foo..org","bad-.org","-bad.org","https://example.org","a.org:443","a.org/","a@b.org","a.org\n","a.org."}){
            try{EmbeddedByeDpi.approvedHost(host);throw new AssertionError(host);}catch(IOException expected){}
        }
        lifecycle();dnsRoute();
        if(args.length==1)processOwnership(args[0]);
        System.out.println("Embedded ByeDPI profile, host, nonblocking state and verified stop gates PASS");
    }
    static void processOwnership(String executable)throws Exception{
        // The real Linux parent-death guard should kill the child when its
        // creating thread disappears, but our production owner survives the
        // short-lived Activity/relay command worker.
        ExecutorService idle=new ThreadPoolExecutor(0,1,100,TimeUnit.MILLISECONDS,new SynchronousQueue<>());
        Process old=null,owned=null;
        try{
            old=idle.submit(()->new ProcessBuilder(executable).start()).get(3,TimeUnit.SECONDS);
            assert old.getInputStream().read()=='R';
            idle.shutdown();
            assert idle.awaitTermination(2,TimeUnit.SECONDS);
            assert old.waitFor(2,TimeUnit.SECONDS):"Linux guard did not terminate the old worker's child";
            ExecutorService shortLived=Executors.newSingleThreadExecutor();
            try{owned=shortLived.submit(()->EmbeddedByeDpi.startOwnedProcess(new ProcessBuilder(executable))).get(3,TimeUnit.SECONDS);}
            finally{shortLived.shutdownNow();assert shortLived.awaitTermination(2,TimeUnit.SECONDS);}
            assert owned.getInputStream().read()=='R';
            assert owned.isAlive():"Native child died when command worker stopped";
            Thread.sleep(250);
            assert owned.isAlive():"Native child died during idle";
            owned.destroyForcibly();assert owned.waitFor(2,TimeUnit.SECONDS):"Explicit stop failed";
            System.out.println("Real Linux parent-death guard and stable process owner PASS");
        }finally{
            idle.shutdownNow();
            if(old!=null&&old.isAlive())old.destroyForcibly();
            if(owned!=null&&owned.isAlive())owned.destroyForcibly();
        }
    }
    static void dnsRoute()throws Exception{
        String source="authorized.example.org";
        java.net.InetAddress address=java.net.InetAddress.getByName("11.255.255.254");
        java.net.InetAddress denied=java.net.InetAddress.getByName("127.0.0.1");
        java.util.List<String> names=new java.util.ArrayList<>();
        java.util.concurrent.atomic.AtomicBoolean current=new java.util.concurrent.atomic.AtomicBoolean(true);
        EmbeddedByeDpi.AddressLookup secure=host->{names.add("doh:"+host);return address;};
        EmbeddedByeDpi.AddressLookup ordinary=host->{names.add("system:"+host);return address;};
        EmbeddedByeDpi.AddressDialer dial=(ip,port)->{assert ip.equals(address)&&port==443;names.add("dial");return new java.net.Socket();};
        EmbeddedByeDpi.openDnsRoute(source,source,443,current::get,secure,ordinary,dial).close();
        assert names.equals(java.util.Arrays.asList("doh:"+source,"dial"));names.clear();
        EmbeddedByeDpi.openDnsRoute(source,"prowlarr.servarr.com",443,current::get,secure,ordinary,dial).close();
        assert names.equals(java.util.Arrays.asList("system:prowlarr.servarr.com","dial"));names.clear();
        try{EmbeddedByeDpi.openDnsRoute(source,"other.example.org",443,current::get,secure,ordinary,dial);throw new AssertionError();}catch(IOException expected){}
        assert names.isEmpty();
        try{EmbeddedByeDpi.openDnsRoute(source,source,443,current::get,h->denied,ordinary,dial);throw new AssertionError();}catch(IOException expected){}
        assert names.isEmpty();
        try{EmbeddedByeDpi.openDnsRoute(source,source,443,current::get,h->{current.set(false);return address;},ordinary,dial);throw new AssertionError();}catch(IOException expected){}
        assert names.isEmpty();
    }
    static final class FakeProcess extends Process {
        boolean alive=true,forceWorks=true;int waits,forced;
        public OutputStream getOutputStream(){return new ByteArrayOutputStream();}
        public InputStream getInputStream(){return new ByteArrayInputStream(new byte[0]);}
        public InputStream getErrorStream(){return getInputStream();}
        public int waitFor(){return 0;}
        public int exitValue(){if(alive)throw new IllegalThreadStateException();return 0;}
        public void destroy(){}
        public boolean isAlive(){return alive;}
        public boolean waitFor(long timeout,TimeUnit unit){waits++;assert timeout==300&&unit==TimeUnit.MILLISECONDS;return !alive;}
        public Process destroyForcibly(){forced++;if(forceWorks)alive=false;return this;}
    }
    static void lifecycle()throws Exception{
        // The actual platform status path uses snapshot; test it while a native
        // start/stop worker holds the engine monitor, without Android stubs.
        ExecutorService worker=Executors.newSingleThreadExecutor();
        try{
            synchronized(EmbeddedByeDpi.class){
                Future<Map<String,Object>> state=worker.submit(()->EmbeddedByeDpi.snapshot(true,0));
                assert state.get(1,TimeUnit.SECONDS).get("running").equals(false);
            }
        }finally{worker.shutdownNow();}
        Field current=EmbeddedByeDpi.class.getDeclaredField("current");current.setAccessible(true);
        FakeProcess p=new FakeProcess();
        current.set(null,new EmbeddedByeDpi.Lease(p,12345,1,"node01-test","fake","",600000));
        assert EmbeddedByeDpi.snapshot(true,1).get("running").equals(true);
        EmbeddedByeDpi.stop();assert p.forced==1&&p.waits==2&&!p.alive&&current.get(null)==null;
        FakeProcess stuck=new FakeProcess();stuck.forceWorks=false;
        current.set(null,new EmbeddedByeDpi.Lease(stuck,12345,1,"node01-test","fake","",600000));
        try{EmbeddedByeDpi.stop();throw new AssertionError("unverified stop accepted");}
        catch(IllegalStateException expected){}
        assert stuck.forced==1&&stuck.waits==2&&current.get(null)!=null;
        assert EmbeddedByeDpi.snapshot(true,1).get("running").equals(true);
        stuck.alive=false;EmbeddedByeDpi.stop();assert current.get(null)==null;
    }
}
