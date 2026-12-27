package dev.hck.homecinema;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONObject;
import java.util.concurrent.atomic.AtomicInteger;

/** Real pinned Prowlarr HTTP/API transactions through two production relays.
 * The connector is fixture-only: both permitted synthetic TLS hosts terminate
 * at a loopback HTTP server in the isolated network namespace. */
public final class MultiProwlarrFixture {
    // Test-only map of actual connected socket endpoints to authenticated relay
    // session identities. A reused Prowlarr connection needs no new CONNECT.
    static final Map<Integer,Integer> socketOwners=new ConcurrentHashMap<>();
    static final Set<String> seenConnections=new HashSet<>();
    static Path evidence;
    static int newConnections,reusedConnections;
    static final class Session implements ScopedEnginePool.Session{
        final ScopedRelay relay;
        final ScopedProxyRoute.Lease lease;
        final AtomicInteger sourceHits=new AtomicInteger();
        final int session;
        final String host;
        Session(int n,int profile,String host,Semaphore budget)throws IOException{
            this.session=n;this.host=host;
            String user="node01-"+String.format("%032x",n),password=String.format("%064x",n+100);
            relay=new ScopedRelay(host,user,password,(target,port)->{
                if(port!=443||!(host.equals(target)||"prowlarr.servarr.com".equals(target)))throw new IOException("Unexpected target");
                if(host.equals(target))sourceHits.incrementAndGet();
                Socket socket=new Socket();
                try{socket.connect(new InetSocketAddress("127.0.0.1",4443),2000);socketOwners.put(socket.getLocalPort(),n);return socket;}
                catch(IOException failure){socket.close();throw failure;}
            },budget);
            lease=new ScopedProxyRoute.Lease(relay.port(),profile,user,password,host);
        }
        public boolean live(){return relay.running();}
        public void stop(){relay.close();}
    }
    static final class Engine implements ScopedProxyRoute.EmbeddedEngine{
        final ScopedEnginePool<Session> pool=new ScopedEnginePool<>();
        int starts;
        public ScopedProxyRoute.Lease start(int profile,String host)throws IOException{throw new IOException("Marker required");}
        public ScopedProxyRoute.Lease current(){throw new IllegalStateException("Marker required");}
        public void stop()throws IOException{pool.stopAll();}
        public ScopedProxyRoute.Lease start(String marker,int profile,String host)throws Exception{
            if(!(host.equals("authorized.example.org")||host.equals("independent.example.org")))throw new IOException("Fixture scope");
            int n=++starts;
            return pool.start(marker,1,()->1,budget->new Session(n,profile,host,budget)).lease;
        }
        public ScopedProxyRoute.Lease current(String marker)throws Exception{
            Session state=pool.current(marker);return state==null?null:state.lease;
        }
        public ScopedProxyRoute.Lease usableForSearch(String marker)throws Exception{return current(marker);}
        public ScopedProxyRoute.Lease peek(String marker)throws Exception{Session state=pool.peek(marker);return state==null?null:state.lease;}
        public void stop(String marker)throws Exception{pool.stop(marker);}
    }
    static void require(boolean ok,String message)throws IOException{if(!ok)throw new IOException(message);}
    static void state(Map<String,Object> report,String expected)throws IOException{
        require(expected.equals(report.get("status")),"Expected "+expected+"; observed "+report.get("status")+" / "+report.get("message"));
    }
    static String selection(ScopedProxyRoute view,int id,String field)throws IOException{
        Object sources=view.status().get("sources");
        if(sources instanceof List<?>)for(Object item:(List<?>)sources)if(item instanceof Map<?,?>){
            Map<?,?> row=(Map<?,?>)item;
            if(Objects.equals(row.get("id"),id)&&Boolean.TRUE.equals(row.get("eligible"))&&row.get(field) instanceof String)return (String)row.get(field);
        }
        throw new IOException("Source selection unavailable");
    }
    /** Evidence is collected by the actual synthetic TLS HTTP handler; result
     * counts alone and connection-opening counts cannot establish a route. */
    static void search(ScopedProxyRoute route,int id,String mode,String token,String host,Session expected,boolean fresh)throws IOException{
        String marker="node01probe"+(fresh?"f":"r")+UUID.randomUUID().toString().replace("-","");
        Map<String,Object> result=route.checkSearch(id,mode,token,marker,true);
        List<String> observed=new ArrayList<>();
        if(Files.exists(evidence))for(String line:Files.readAllLines(evidence)){
            String[] v=line.split("\\t",-1);
            if(v.length!=9||!marker.equals(v[0]))continue;
            observed.add(line);
            int port=Integer.parseInt(v[2]),peer=Integer.parseInt(v[3]);
            Integer owner=socketOwners.get(peer);
            boolean correct=host.equals(v[1])&&(expected==null?port==443:
                port==4443&&Objects.equals(expected.session,owner));
            require(correct,"Wrong synthetic route marker="+marker+" event="+line+
                " owner="+owner+" expected="+(expected==null?"direct":expected.session));
            if(seenConnections.add(v[5]))newConnections++;else reusedConnections++;
        }
        require(!observed.isEmpty(),"No server request for marker="+marker+" mode="+mode+" status="+result.get("status")+"; not proof of route");
        require("ok".equals(result.get("status"))&&Objects.equals(1,result.get("count")),
            "Real search failed: "+result.get("status")+" / "+result.get("detail")+" marker="+marker+" observed="+observed);
        System.out.println("Marked request "+mode+" expected="+(expected==null?"direct":expected.session)+" "+observed);
    }
    static String active(ScopedProxyRoute route)throws IOException{
        Map<String,Object> state=route.status();state(state,"active");return String.valueOf(state.get("searchSelection"));
    }
    static ScopedRouteSlots.Entry entry(ScopedRouteSlots slots,int source)throws Exception{
        for(ScopedRouteSlots.Entry entry:slots.read())if(entry.identity.source==source)return entry;
        throw new IOException("Missing slot");
    }
    private static void independentPreflight()throws Exception{
        // This fixture uses test-only Android platform adapters. Start two
        // host-scoped listeners without traffic; check that cleanup cannot
        // select or stop the managed marker. No DNS or remote request.
        android.content.Context context=new android.content.Context();
        String marker="node01-socks5-"+"0".repeat(31)+"1";
        try{
            EmbeddedByeDpi.Lease first=EmbeddedByeDpi.startManaged(context,marker,6,"authorized.example.org");
            EmbeddedByeDpi.Lease transientCheck=EmbeddedByeDpi.startIndependentCheck(context,6,"independent.example.org");
            assert first.port!=transientCheck.port&&EmbeddedByeDpi.temporaryActive();
            assert EmbeddedByeDpi.managedLease(marker)==first;
            try{EmbeddedByeDpi.startIndependentCheck(context,6,"independent.example.org");throw new AssertionError();}
            catch(IOException expected){}
            EmbeddedByeDpi.stopIfSame(transientCheck);
            assert !EmbeddedByeDpi.temporaryActive()&&EmbeddedByeDpi.managedLease(marker)==first;
            EmbeddedByeDpi.stopManaged(marker);
            assert EmbeddedByeDpi.managedLease(marker)==null;
            System.out.println("Independent scoped preflight listener cleanup preserved managed route PASS");
        }finally{EmbeddedByeDpi.stop();}
    }
    public static void main(String[] args)throws Exception{
        independentPreflight();
        if(args.length!=3&&args.length!=4)throw new IOException("Args");
        int a=Integer.parseInt(args[0]),b=Integer.parseInt(args[1]);
        Path path=Path.of(args[2]);String key=System.getenv("NODE01_TEST_KEY");
        evidence=Path.of(Objects.requireNonNull(System.getenv("NODE01_ROUTE_EVIDENCE")));
        ScopedRouteSlots.Store store=new ScopedRouteSlots.Store(){
            public String read()throws IOException{return Files.exists(path)?Files.readString(path):"";}
            public void write(String value)throws IOException{
                Path tmp=path.resolveSibling(path.getFileName()+".tmp");Files.writeString(tmp,value);
                Files.move(tmp,path,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
            }
        };
        ScopedProxyRoute.Api api=new ScopedProxyRoute.HttpApi("http://127.0.0.1:9696",key);
        Engine engine=new Engine();ScopedMultiRoute multi=new ScopedMultiRoute(api,store,key,engine);
        ScopedRouteSlots slots=new ScopedRouteSlots(store,ScopedProxyRoute::slotIdentity,ScopedProxyRoute.parserBinding(key));
        try{
            require(store.read().isEmpty(),"Unexpected journal");
            if(args.length==4&&"alternate".equals(args[3])){
                ScopedProxyRoute other=multi.source(b);
                state(other.applyEmbedded(b,1,selection(other,b,"embeddedSelection"),true),"active");
                ScopedRouteSlots.Entry kept=entry(slots,b);
                Session session=engine.pool.current(kept.identity.marker);
                SourceSetup setup=new SourceSetup("http://127.0.0.1:9696",key);
                org.json.JSONArray catalog=setup.catalog();String token=null;
                for(int n=0;n<catalog.length();n++){
                    JSONObject row=catalog.getJSONObject(n);
                    if(row.optInt("reserveSourceId")==a)token=row.getString("reserveSelection");
                }
                require(token!=null,"Saved alternate token not offered");
                ScopedProxyRoute direct=multi.source(a);int before=session.sourceHits.get();
                Map<String,Object> result=setup.diagnoseSavedAlternate(a,token,true,()->true,
                    host->new SourceRouteChoice.Result(host.equals("authorized.example.org")?SourceRouteChoice.State.TCP:
                        host.equals("independent.example.org")?SourceRouteChoice.State.OK:SourceRouteChoice.State.UNKNOWN,-1),
                    ()->direct.verifySavedAlternate(a));
                require(Boolean.TRUE.equals(result.get("tested"))&&Boolean.FALSE.equals(result.get("saved"))&&
                    "https://independent.example.org/".equals(result.get("address")),"Saved alternate not verified: "+result.get("message"));
                require(store.read().equals(kept.journal)&&session.live()&&session.sourceHits.get()==before,"Alternate inherited existing proxy");
                search(multi.source(b),b,"embedded",active(multi.source(b)),session.host,session,false);
                state(multi.revert(b,String.valueOf(multi.source(b).status().get("revertSelection")),true),"off");
                require(store.read().isEmpty()&&engine.pool.snapshot().isEmpty(),"Alternate cleanup");
                System.out.println("Real saved alternate: direct unsaved Test with disjoint managed route preserved PASS");
                return;
            }
            if(args.length==4){
                // First keep another source's persistent route live. Add a
                // fresh catalog definition through an exact provisional slot.
                ScopedProxyRoute other=multi.source(b);
                state(other.applyEmbedded(b,1,selection(other,b,"embeddedSelection"),true),"active");
                ScopedRouteSlots.Entry kept=entry(slots,b);
                Session session=engine.pool.current(kept.identity.marker);
                JSONObject candidate=new JSONObject(Files.readString(Path.of(args[3])));
                String token=ScopedProxyRoute.candidateToken(candidate);
                ScopedProxyRoute fresh=multi.candidate();
                require(fresh.candidateCapacity(candidate,token),"Candidate capacity");
                int before=session.sourceHits.get();
                Map<String,Object> added=fresh.addEmbedded(candidate,3,token,true);
                state(added,"active");
                int created=ScopedProxyRoute.positive(added.get("sourceId"),Integer.MAX_VALUE);
                require(created>0&&created!=b,"Provisional slot acquired saved ID");
                require(entry(slots,b).journal.equals(kept.journal)&&session.live()&&session.sourceHits.get()==before,
                    "Pre-add interfered with ordinary source");
                Session addedSession=engine.pool.current(entry(slots,created).identity.marker);
                search(multi.source(created),created,"embedded",active(multi.source(created)),addedSession.host,addedSession,false);
                require(session.sourceHits.get()==before,"New source leaked to existing relay");
                state(multi.revert(created,String.valueOf(multi.source(created).status().get("revertSelection")),true),"off");
                require(store.read().equals(kept.journal)&&session.live(),"New-source rollback interfered");
                search(multi.source(b),b,"embedded",active(multi.source(b)),session.host,session,false);
                state(multi.revert(b,String.valueOf(multi.source(b).status().get("revertSelection")),true),"off");
                require(store.read().isEmpty()&&engine.pool.snapshot().isEmpty(),"Candidate cleanup");
                System.out.println("Real multi-source catalog addition: Test/Save, isolated new source, exact rollback and existing route preserved PASS");
                return;
            }
            ScopedProxyRoute first=multi.source(a);state(first.applyEmbedded(a,1,selection(first,a,"embeddedSelection"),true),"active");
            String original=entry(slots,a).journal;
            ScopedProxyRoute second=multi.source(b);state(second.applyEmbedded(b,3,selection(second,b,"embeddedSelection"),true),"active");
            ScopedRouteSlots.Entry one=entry(slots,a),two=entry(slots,b);
            require(one.journal.equals(original)&&slots.read().size()==2&&engine.starts==2,"Independent persisted slots");
            require(one.identity.port!=two.identity.port&&!one.identity.username.equals(two.identity.username),"Lease isolation");
            Session sessionA=engine.pool.current(one.identity.marker),sessionB=engine.pool.current(two.identity.marker);
            require(multi.beforeSearch()==ScopedProxyRoute.SearchGuard.READY,"All-slot gate");
            // Re-create the coordinator from its persisted registry, without
            // recreating listeners, then prove each real search reaches only
            // the matching source relay.
            multi=new ScopedMultiRoute(api,store,key,engine);
            int countA=sessionA.sourceHits.get(),countB=sessionB.sourceHits.get();
            String durable=store.read();
            ScopedMultiRoute proofObserver=new ScopedMultiRoute(new ScopedProxyRoute.HttpApi("http://127.0.0.1:9696",key,
                dev.hck.diag.ReadBudget.deadline(1500)),store,key,engine);
            String proof=proofObserver.continuationProof();
            require(proof.matches("[a-f0-9]{64}")&&multi.continuationListenersLive()&&store.read().equals(durable)&&
                sessionA.sourceHits.get()==countA&&sessionB.sourceHits.get()==countB,"Managed read-only proof");

            search(multi.source(a),a,"embedded",active(multi.source(a)),sessionA.host,sessionA,false);
            search(multi.source(b),b,"embedded",active(multi.source(b)),sessionB.host,sessionB,false);
            // Rollback A only; B still has same durable bytes and same live port.
            String revertA=String.valueOf(multi.source(a).status().get("revertSelection"));
            state(multi.revert(a,revertA,true),"off");
            require(!sessionA.live()&&sessionB.live()&&store.read().equals(two.journal)&&engine.starts==2,"Rollback crossed slots");
            require(!proof.equals(multi.continuationProof()),"Changed managed ownership must invalidate continuation");
            System.out.println("Real Prowlarr read-only exact managed inventory and rollback fingerprint PASS");
            ScopedProxyRoute direct=multi.source(a);
            // Fifteen remaining-source proofs per rollback order; every
            // direct/embedded query has its own token and observed socket.
            for(int n=0;n<15;n++){
                boolean fresh=n%3==2;
                search(direct,a,"direct",selection(direct,a,"selection"),sessionA.host,null,fresh);
                search(multi.source(b),b,"embedded",active(multi.source(b)),sessionB.host,sessionB,fresh);
            }
            String revertB=String.valueOf(multi.source(b).status().get("revertSelection"));
            state(multi.revert(b,revertB,true),"off");
            require(store.read().isEmpty()&&engine.pool.snapshot().isEmpty()&&!sessionB.live(),"Cleanup");
            ScopedProxyRoute directB=multi.source(b);search(directB,b,"direct",selection(directB,b,"selection"),sessionB.host,null,true);
            System.out.println("Marked rollback observations: new connections="+newConnections+" reused connections="+reusedConnections+"; 15 remaining-source checks");
            require(newConnections>0,"No observed synthetic HTTP connections");
            if(reusedConnections==0)System.out.println("Prowlarr reused-connection coverage UNVERIFIED: client did not reuse any marked HTTP connection; fresh marked request proofs remain valid");
            System.out.println("Real Prowlarr two assigned sources: separate credentials/listeners, isolated searches, independent rollback, legacy journal recovery PASS");
        }finally{
            try{if(!store.read().isEmpty())multi.stopManaged();}
            finally{engine.pool.stopAll();}
        }
    }
}
