package dev.hck.homecinema;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

// The candidate registry, not a fake result. No DNS, tracker or TorrServer calls.
public final class OwnerMagnetImportTest {
    static Object field(Object o,String name)throws Exception{return o.getClass().getDeclaredField(name).get(o);}
    static PhoneCandidateFormat.Magnet parse(String raw)throws Exception{
        try{return (PhoneCandidateFormat.Magnet)PhoneCandidateFormat.class.getDeclaredMethod("parseImportedMagnet",String.class).invoke(null,raw);}
        catch(NoSuchMethodException absent){return PhoneCandidateFormat.parseMagnet(raw);}
    }
    static Object add(TorrentCandidates registry,PlaybackCommandStore.Scope scope,String client,String raw,BooleanSupplier live)throws Exception{
        try{return TorrentCandidates.class.getDeclaredMethod("importMagnet",PlaybackCommandStore.Scope.class,String.class,String.class,BooleanSupplier.class).invoke(registry,scope,client,raw,live);}
        catch(NoSuchMethodException absent){throw new AssertionError("Owner import purpose is missing",absent);}
    }
    static TorrentCandidates.Lease importCurrent(TorrentCandidates r,String search,String client,PlaybackCommandStore.Scope scope)throws Exception{
        return (TorrentCandidates.Lease)TorrentCandidates.class.getDeclaredMethod("importCurrent",String.class,String.class,PlaybackCommandStore.Scope.class).invoke(r,search,client,scope);
    }
    static TorrentCandidates.Candidate selected(TorrentCandidates r,String search,String item,String client,PlaybackCommandStore.Scope scope)throws Exception{
        return (TorrentCandidates.Candidate)TorrentCandidates.class.getDeclaredMethod("selectedForOwner",String.class,String.class,String.class,PlaybackCommandStore.Scope.class).invoke(r,search,item,client,scope);
    }
    @SuppressWarnings("unchecked") static List<Map<String,Object>> items(Object result)throws Exception{return (List<Map<String,Object>>)field(result,"items");}
    static String status(Object result)throws Exception{return (String)field(result,"status");}
    public static void main(String[] args)throws Exception{
        String hash="1234567890abcdef".repeat(2)+"12345678";
        String link="magnet:?xt=urn:btih:"+hash+"&tr=https%3A%2F%2Ftracker-a.example.invalid%2Fannounce&tr=udp%3A%2F%2Ftracker-b.example.invalid%3A5432%2Fannounce";
        // Current generic parser silently de-duplicates: an explicitly imported
        // target must either preserve the complete ordered set or reject it.
        assert parse(link+"&tr=https%3A%2F%2Ftracker-a.example.invalid%2Fannounce")==null:
            "Import silently discarded a supplied tracker";
        assert parse(link)!=null&&parse(link).value.equals(link)&&parse(link).hash.equals(hash);
        assert parse(link+"&dn=one&dn=two")==null;
        for(String invalid:List.of(link+"&ws=https%3A%2F%2Ffixture.invalid%2Fvideo",link+"&unknown=1",
            "magnet:?xt=urn:btih:"+hash+"&xt=urn:btih:"+hash,
            "magnet:?xt=urn:btih:"+hash+"&tr=http%3A%2F%2F127.0.0.1%2Fannounce",
            "magnet:?xt=urn:btih:"+hash+"&tr=https%3A%2F%2Ftracker.example.invalid%2Fa%3Fpasskey%3Dfake",
            link+"&dn=%C3%28",link+"&dn="+"x".repeat(8192),"https://fixture.invalid/download"))
            assert parse(invalid)==null:"unsafe import accepted";
        String twelve="magnet:?xt=urn:btih:"+hash;
        for(int i=0;i<12;i++)twelve+="&tr=https%3A%2F%2Ftracker"+i+".example.invalid%2Fa";
        assert parse(twelve)!=null&&parse(twelve+"&tr=https%3A%2F%2Fextra.example.invalid%2Fa")==null;
        assert PhoneCandidateFormat.parseMagnet(link+"&tr=https%3A%2F%2Ftracker-a.example.invalid%2Fannounce")!=null:"Ordinary parser behavior changed";
        AtomicLong clock=new AtomicLong(100);AtomicBoolean alive=new AtomicBoolean(true);
        TorrentCandidates registry=new TorrentCandidates(clock::get);
        var scope=new PlaybackCommandStore.Scope("a".repeat(32),"b".repeat(64),1,2,3);
        var changedNetwork=new PlaybackCommandStore.Scope("a".repeat(32),"b".repeat(64),1,4,3);
        var changedTV=new PlaybackCommandStore.Scope("c".repeat(32),"b".repeat(64),1,2,3);
        String client="d".repeat(32),other="e".repeat(32),third="f".repeat(32);
        var ordinary=registry.begin(scope,other);
        assert registry.commit(ordinary,scope,List.of(new TorrentCandidates.Raw(link,"Fixture","Fixture",-1,-1))).size()==1;
        assert !status(add(registry,scope,client,"not a magnet",alive::get)).equals("ready");
        assert registry.current(ordinary.id,other,scope)!=null:"Rejected import destroyed ordinary results";
        assert !status(add(registry,scope,"bad",link,alive::get)).equals("ready");
        assert !status(add(registry,scope,client,link,()->false)).equals("ready");
        assert registry.current(ordinary.id,other,scope)!=null;
        Object imp=add(registry,scope,client,link,alive::get);assert status(imp).equals("ready");
        var lease=(TorrentCandidates.Lease)field(imp,"lease");var list=items(imp);
        assert list.size()==1&&!list.toString().contains(hash)&&!list.toString().contains("magnet:?")&&!list.toString().contains("tracker-a");
        String id=(String)list.get(0).get("id");
        assert registry.current(lease.id,client,scope)==null:"Import gained ordinary search authority";
        assert importCurrent(registry,lease.id,client,scope)==lease;
        assert importCurrent(registry,lease.id,other,scope)==null;
        assert importCurrent(registry,lease.id,client,changedNetwork)==null;
        assert importCurrent(registry,lease.id,client,changedTV)==null;
        assert registry.selected(lease.id,id,scope)==null:"Legacy unowned selection gained import authority";
        assert selected(registry,lease.id,id,other,scope)==null&&selected(registry,lease.id,id,client,changedNetwork)==null;
        var item=selected(registry,lease.id,id,client,scope);assert item!=null&&item.magnet.equals(link)&&item.hash.equals(hash);
        clock.addAndGet(1000);
        Object duplicate=add(registry,scope,client,link,alive::get);
        assert field(duplicate,"lease")==lease&&items(duplicate).get(0).get("id").equals(id)&&registry.remaining(lease,scope)==119000;
        assert !status(add(registry,scope,client,"magnet:?xt=urn:btih:"+"1".repeat(40),alive::get)).equals("ready");
        alive.set(false);assert importCurrent(registry,lease.id,client,scope)==null&&selected(registry,lease.id,id,client,scope)==null;
        alive.set(true);assert !status(add(registry,scope,client,link,alive::get)).equals("ready"):"Late replay after lifecycle revocation";
        Object next=add(registry,scope,other,link,alive::get);assert status(next).equals("ready");
        var newer=(TorrentCandidates.Lease)field(next,"lease");
        clock.addAndGet(120000);
        assert importCurrent(registry,newer.id,other,scope)==null;
        assert !status(add(registry,scope,other,link,alive::get)).equals("ready"):"Expired client replay";
        Object fresh=add(registry,scope,third,link,alive::get);assert status(fresh).equals("ready");
        var thirdLease=(TorrentCandidates.Lease)field(fresh,"lease");
        registry.begin(scope,client);
        assert importCurrent(registry,thirdLease.id,third,scope)==null:"Ordinary generation failed to revoke import";
        System.out.println("Owner import contract PASS: strict tracker preservation/rejection; opaque only; exact client/scope/purpose; invalid no mutation; idempotent same-client; lifecycle/TTL/replacement revoke; no network");
    }
}
