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
        if(a.length!=5)throw new IOException("Fixture arguments");
        int profile=Integer.parseInt(a[0]),source=Integer.parseInt(a[1]),other=Integer.parseInt(a[2]),port=Integer.parseInt(a[3]);
        boolean embedded=profile>=0;
        Path journal=Path.of(a[4]),pidFile=Path.of(System.getenv("NODE01_NATIVE_PID"));
        String key=System.getenv("NODE01_TEST_KEY"),username=System.getenv("NODE01_TEST_USER"),password=System.getenv("NODE01_TEST_PASS");
        Engine engine=embedded?new Engine(Path.of(System.getenv("NODE01_NATIVE_EXECUTABLE")),pidFile,username,password):null;
        ScopedProxyRoute.HttpApi api=new ScopedProxyRoute.HttpApi("http://127.0.0.1:9696",key);
        ScopedProxyRoute route=new ScopedProxyRoute(api,new ScopedProxyRoute.Store(){
            public String read()throws Exception{return Files.exists(journal)?Files.readString(journal):"";}
            public void write(String text)throws Exception{Files.writeString(journal,text);}
        },key,engine);
        try{
            Map<String,Object> off=route.status();
            if(!"off".equals(off.get("status")))throw new IOException("Route not off");
            String selection=token(off,source,embedded);
            Map<String,Object> applied=embedded?route.applyEmbedded(source,profile,selection,true):route.apply(source,port,selection,true);
            if(!"active".equals(applied.get("status"))||!Objects.equals(applied.get("mode"),embedded?"embedded":"external")||
                embedded&&!Objects.equals(applied.get("profile"),profile))
                throw new IOException("Fixture apply failed: "+applied.get("status")+" / "+applied.get("message"));
            Map<String,Object> found=route.checkSearch(source,embedded?"embedded":"external",String.valueOf(applied.get("searchSelection")),"NODE01 synthetic",true);
            if(!"ok".equals(found.get("status"))||!Objects.equals(found.get("count"),1)||embedded&&!Objects.equals(found.get("profile"),profile))
                throw new IOException("Fixture search failed: "+found.get("status")+" / "+found.get("detail"));
            JSONArray otherResults=new JSONArray(api.request("GET","/api/v1/search?query=NODE01+synthetic&type=search&indexerIds="+other,null));
            if(otherResults.length()!=1||otherResults.getJSONObject(0).optInt("indexerId")!=other)throw new IOException("Unrelated source changed");
            System.out.println((embedded?"Native profile "+profile:"External SOCKS5")+": actual Prowlarr scoped count=1, independent count=1");
        }finally{
            try{
                Map<String,Object> reverted=route.revert(true);
                if(!"off".equals(reverted.get("status")))throw new IOException("Fixture rollback failed: "+reverted.get("status"));
            }finally{if(engine!=null)engine.stop();}
        }
        if(Files.exists(journal)&&!Files.readString(journal).isEmpty()||Files.exists(pidFile))throw new IOException("Residual fixture state");
    }
}
