package dev.hck.homecinema;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;

/** Only exact app-owned incomplete update and stale network probe output.
 * No traversal, directory removal, user data, buffer, journal, DB or key. */
final class OwnedTempCleanup {
    static final ReentrantLock UPDATE_LOCK=new ReentrantLock(),PROBE_LOCK=new ReentrantLock();
    static final long AGE=24L*60*60*1000;
    private static final int LIMIT=128;
    static final class Entry {
        final Path file,parent;final boolean update;final long bytes,modified;final Object key;
        Entry(Path file,Path parent,boolean update,BasicFileAttributes a){
            this.file=file;this.parent=parent;this.update=update;bytes=a.size();modified=a.lastModifiedTime().toMillis();key=a.fileKey();
        }
    }
    static final class Plan {
        final String token=UUID.randomUUID().toString();
        final long created;final List<Entry> entries;final boolean busy;
        Plan(long created,List<Entry> entries,boolean busy){this.created=created;this.entries=entries;this.busy=busy;}
        long bytes(){long n=0;for(Entry e:entries)n=Math.addExact(n,e.bytes);return n;}
        Map<String,Object> summary(){
            Map<String,Object> m=new LinkedHashMap<>();m.put("token",token);m.put("bytes",bytes());
            m.put("files",entries.size());m.put("busy",busy);return m;
        }
    }
    private static boolean exactName(Path file,boolean update){
        String name=file.getFileName().toString();
        return update?"node01.partial".equals(name):name.matches("net-doctor-[0-9]{1,24}\\.tmp");
    }
    private static BasicFileAttributes attributes(Path parent,Path file,boolean update,long now)throws IOException{
        if(!file.getParent().equals(parent)||!exactName(file,update)||Files.isSymbolicLink(parent)||Files.isSymbolicLink(file))return null;
        BasicFileAttributes a=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        long modified=a.lastModifiedTime().toMillis();
        return a.isRegularFile()&&a.fileKey()!=null&&modified>0&&now>=modified&&now-modified>=AGE&&a.size()>=0?a:null;
    }
    private static void scan(Path root,String leaf,boolean update,long now,List<Entry> output)throws IOException{
        Path canonical=root.toRealPath(),parent=canonical.resolve(leaf).normalize();
        if(!parent.startsWith(canonical)||!Files.isDirectory(parent,LinkOption.NOFOLLOW_LINKS)||!parent.equals(parent.toRealPath()))return;
        try(DirectoryStream<Path> files=Files.newDirectoryStream(parent)){
            int checked=0;
            for(Path file:files){
                if(++checked>LIMIT||output.size()>=LIMIT)break;
                try{BasicFileAttributes a=attributes(parent,file,update,now);if(a!=null)output.add(new Entry(file,parent,update,a));}
                catch(NoSuchFileException gone){}
            }
        }
    }
    static Plan preview(Path cache,Path files,long now)throws IOException{
        List<Entry> result=new ArrayList<>();boolean busy=false;
        if(UPDATE_LOCK.tryLock())try{scan(cache,"updates",true,now,result);}finally{UPDATE_LOCK.unlock();}
        else busy=true;
        if(PROBE_LOCK.tryLock())try{scan(files,"runtime/tmp",false,now,result);}finally{PROBE_LOCK.unlock();}
        else busy=true;
        return new Plan(now,result,busy);
    }
    static Map<String,Object> clean(Plan plan,String selected,long now)throws IOException{
        if(plan==null||!plan.token.equals(selected)||now<plan.created||now-plan.created>120000)throw new IOException("Preview expired");
        long removed=0;int count=0,skipped=0;
        for(Entry e:plan.entries){
            ReentrantLock lock=e.update?UPDATE_LOCK:PROBE_LOCK;
            if(!lock.tryLock()){skipped++;continue;}
            try{
                if(!e.parent.equals(e.parent.toRealPath())){skipped++;continue;}
                BasicFileAttributes a=attributes(e.parent,e.file,e.update,now);
                if(a==null||a.size()!=e.bytes||a.lastModifiedTime().toMillis()!=e.modified||!Objects.equals(a.fileKey(),e.key)){skipped++;continue;}
                if(Files.deleteIfExists(e.file)){removed=Math.addExact(removed,e.bytes);count++;}else skipped++;
            }catch(IOException changed){skipped++;}
            finally{lock.unlock();}
        }
        Map<String,Object> result=new LinkedHashMap<>();result.put("bytes",removed);result.put("files",count);result.put("skipped",skipped);return result;
    }
}
