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
        if(action.equals("alternate-saved-check")){
            SourceSetup setup=new SourceSetup("http://127.0.0.1:9696",key);
            org.json.JSONArray rows=setup.catalog();String token=null;int source=Integer.parseInt(a[1]);
            for(int i=0;i<rows.length();i++){
                org.json.JSONObject row=rows.getJSONObject(i);
                if(row.optInt("reserveSourceId")==source)token=row.getString("reserveSelection");
            }
            if(token==null)throw new IOException("Expected saved default-only fixture eligibility");
            java.util.concurrent.atomic.AtomicInteger calls=new java.util.concurrent.atomic.AtomicInteger();
            Map<String,Object> checked=setup.diagnoseSavedAlternate(source,token,true,()->true,host->{
                calls.incrementAndGet();
                // Local synthetic connection classifications only; actual
                // Prowlarr Test below must use real pinned HTTP API and fixture.
                return new SourceRouteChoice.Result(host.equals("authorized.example.org")?SourceRouteChoice.State.TCP:
                    host.equals("independent.example.org")?SourceRouteChoice.State.OK:SourceRouteChoice.State.UNKNOWN,-1);
            });
            if(calls.get()!=2||!Boolean.TRUE.equals(checked.get("tested"))||!Boolean.FALSE.equals(checked.get("saved"))||
                !"https://independent.example.org/".equals(checked.get("address")))
                throw new IOException("Read-only saved alternate test failed: "+checked.get("message"));
            System.out.println("Production SourceSetup saved-source alternate recommendation, real unsaved Test");return;
        }
        if(action.equals("alternate-add")){
            SourceSetup setup=new SourceSetup("http://127.0.0.1:9696",key);
            org.json.JSONObject primary=setup.prepareCandidate("Cardigann|node01alternate");
            String token=ScopedProxyRoute.candidateToken(primary);
            org.json.JSONObject alternative=SourceSetup.alternateCandidate(primary,token);
            if(alternative==null||!"https://independent.example.org/".equals(SourceSetup.candidateAddress(alternative)))
                throw new IOException("Expected declared alternate from real schema");
            setup.addPrepared(alternative,ScopedProxyRoute.candidateToken(alternative));
            System.out.println("Production SourceSetup ordinary Test/Save with declared alternate address");return;
        }
        int source=Integer.parseInt(a[1]),port=Integer.parseInt(a[2]);
        Path journal=Path.of(a[3]);
        ScopedProxyRoute.Lease lease=new ScopedProxyRoute.Lease(port,1,System.getenv("NODE01_TEST_USER"),System.getenv("NODE01_TEST_PASS"),"authorized.example.org");
        ScopedProxyRoute.EmbeddedEngine engine=new ScopedProxyRoute.EmbeddedEngine(){
            ScopedProxyRoute.Lease live=action.equals("apply")||action.equals("check-direct")||action.equals("check-backoff")||action.equals("check-no-sources")?null:lease;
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
        if(action.equals("check-no-sources")){
            Map<String,Object> status=route.status();
            if(!"no_sources".equals(status.get("searchState"))||!Objects.equals(0,status.get("sourcesTotal")))throw new IOException("Expected no configured sources");
            result=route.checkSearch(source,"direct","0".repeat(64),"NODE01 synthetic",true);
            if(!"no_sources".equals(result.get("status"))||result.containsKey("count"))throw new IOException("Unexpected no-source response");
        }else if(action.startsWith("check-")){
            Map<String,Object> status=route.status();
            boolean scoped=action.startsWith("check-embedded");
            String token="";
            if(scoped)token=String.valueOf(status.get("searchSelection"));
            else if(status.get("sources") instanceof List<?>)for(Object v:(List<?>)status.get("sources")){
                if(v instanceof Map<?,?>){Map<?,?> row=(Map<?,?>)v;
                    if(Objects.equals(row.get("id"),source)&&Boolean.TRUE.equals(row.get("eligible")))token=String.valueOf(row.get("selection"));
                }
            }
            result=route.checkSearch(source,scoped?"embedded":"direct",token,"NODE01 synthetic",true);
            String expected=action.endsWith("backoff")?"backoff":"ok";
            if("backoff".equals(expected)){
                if(!(result.get("retryAfterSeconds") instanceof Number)||!Boolean.FALSE.equals(result.get("searchDispatched")))
                    throw new IOException("Missing cooldown duration or unexpected local search");
                if(!"upstream".equals(result.get("failureCategory"))||!"local_log".equals(result.get("failureEvidence")))
                    throw new IOException("Expected correlated synthetic HTTP 503 warning, observed: "+result.get("failureCategory"));
                System.out.println("Pinned Prowlarr HTTP 503 warning classified as upstream; no search dispatched.");
            }
            if(!expected.equals(result.get("status"))||"ok".equals(expected)&&!Objects.equals(1,result.get("count")))
                throw new IOException("Real count-only probe: "+result.get("status")+" / "+result.get("detail")+" / "+result.get("count"));
        }else if(action.equals("apply")){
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
