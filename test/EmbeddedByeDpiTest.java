package dev.hck.homecinema;
import java.io.*;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.*;
final class EmbeddedByeDpiTest {
    public static void main(String[] args)throws Exception{
        for(int i=0;i<=4;i++)assert EmbeddedByeDpi.validProfile(i);
        assert !EmbeddedByeDpi.validProfile(5);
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
        lifecycle();
        System.out.println("Embedded ByeDPI profile, host, nonblocking state and verified stop gates PASS");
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
