package dev.hck.homecinema;
import java.io.*;
import java.nio.file.*;
import java.util.*;
/** Runs production ScopedProxyRoute against real pinned local Prowlarr.
 * Only the test engine adapter is fake; real HTTP/API transactions are not mocked. */
public final class RealProwlarrFixture {
    public static void main(String[] a)throws Exception{
        if(a.length!=4)throw new IOException("Args");
        String action=a[0],key=System.getenv("NODE01_TEST_KEY");
        int source=Integer.parseInt(a[1]),port=Integer.parseInt(a[2]);
        Path journal=Path.of(a[3]);
        ScopedProxyRoute.Lease lease=new ScopedProxyRoute.Lease(port,1,System.getenv("NODE01_TEST_USER"),System.getenv("NODE01_TEST_PASS"),"authorized.example.org");
        ScopedProxyRoute.EmbeddedEngine engine=new ScopedProxyRoute.EmbeddedEngine(){
            ScopedProxyRoute.Lease live=action.equals("apply")?null:lease;
            public ScopedProxyRoute.Lease start(int profile,String host)throws Exception{
                if(profile!=1||!host.equals(lease.host))throw new IOException("Unexpected scope");
                live=lease;return live;
            }
            public ScopedProxyRoute.Lease current(){return live;}
            public void stop(){live=null;}
        };
        ScopedProxyRoute route=new ScopedProxyRoute(new ScopedProxyRoute.HttpApi("http://127.0.0.1:9696",key),
            new ScopedProxyRoute.Store(){
                public String read()throws Exception{return Files.exists(journal)?Files.readString(journal):"";}
                public void write(String text)throws Exception{Files.writeString(journal,text);}
            },key,engine);
        Map<String,Object> result;
        if(action.equals("apply")){
            Map<String,Object> status=route.status();
            String selection="";
            Object choices=status.get("sources");
            if(choices instanceof List<?>)for(Object value:(List<?>)choices)if(value instanceof Map<?,?>){
                Map<?,?> row=(Map<?,?>)value;
                if(Objects.equals(row.get("id"),source)&&Boolean.TRUE.equals(row.get("embeddedEligible")))
                    selection=String.valueOf(row.get("embeddedSelection"));
            }
            if(selection.isEmpty())throw new IOException("Real source not eligible: "+status.get("status")+" / "+status.get("message"));
            result=route.applyEmbedded(source,1,selection,true);
            if(!"active".equals(result.get("status")))throw new IOException("Actual apply failed: "+result.get("status")+" / "+result.get("message"));
        }else if(action.equals("revert")){
            result=route.revert(true);
            if(!"off".equals(result.get("status")))throw new IOException("Actual rollback failed: "+result.get("status")+" / "+result.get("message"));
        }else throw new IOException("Operation");
        System.out.println("Production ScopedProxyRoute real API: "+action+" -> "+result.get("status"));
    }
}
