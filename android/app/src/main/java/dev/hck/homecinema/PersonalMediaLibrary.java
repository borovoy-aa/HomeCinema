package dev.hck.homecinema;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.DocumentsContract;
import java.io.*;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import java.util.function.BooleanSupplier;
import java.util.*;

/** User-selected local Android external-storage tree only. No raw path access,
 * no writes, background indexing, upload, or network API. Explicit video
 * inspection may read bounded local container metadata only. */
final class PersonalMediaLibrary {
    private static final String LOCAL="com.android.externalstorage.documents", KEY="folder";
    private static PersonalMediaLibrary shared;
    static synchronized PersonalMediaLibrary get(Context context){
        if(shared==null)shared=new PersonalMediaLibrary(context.getApplicationContext());
        return shared;
    }
    private final ContentResolver resolver;
    private volatile long grantGeneration;
    private final SharedPreferences prefs;
    private final PlaybackHistoryStore history;
    private Uri indexedTree;
    private String revision="";
    private List<PersonalMediaIndex.Entry> entries=Collections.emptyList();
    PersonalMediaLibrary(Context context){
        resolver=context.getContentResolver();
        prefs=context.getSharedPreferences("personal_media",Context.MODE_PRIVATE);
        history=PlaybackHistoryStore.get(context);
    }
    static boolean localTree(Uri uri){
        return uri!=null&&"content".equals(uri.getScheme())&&LOCAL.equals(uri.getAuthority())
            &&DocumentsContract.isTreeUri(uri)&&uri.getPathSegments().size()==2&&"tree".equals(uri.getPathSegments().get(0))
            &&uri.getQuery()==null&&uri.getFragment()==null;
    }
    private Uri selected(){
        String value=prefs.getString(KEY,"");
        if(value.isEmpty())return null;
        Uri uri=Uri.parse(value);return localTree(uri)?uri:null;
    }
    private boolean granted(Uri uri){
        if(uri==null)return false;
        for(UriPermission p:resolver.getPersistedUriPermissions())if(uri.equals(p.getUri())&&p.isReadPermission())return true;
        return false;
    }
    private void invalidate(){entries=Collections.emptyList();indexedTree=null;revision="";}
    synchronized Map<String,Object> status(){
        Uri tree=selected();Map<String,Object> result=new HashMap<>();
        result.put("selected",tree!=null);result.put("permission",granted(tree));result.put("historyEnabled",history.enabled());result.put("historyCount",history.count());return result;
    }
    synchronized void select(Uri tree,int resultFlags)throws IOException{
        if(!localTree(tree)||(resultFlags&Intent.FLAG_GRANT_READ_URI_PERMISSION)==0)throw new IOException();
        Uri before=selected();boolean wasGranted=granted(tree);
        resolver.takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{
            if(!granted(tree))throw new IOException();
            grantGeneration++;invalidate();
            if(before!=null&&!before.equals(tree)&&granted(before)){
                // Revoke previous grant before committing a different folder.
                // A failed switch cannot knowingly retain an untracked old grant.
                resolver.releasePersistableUriPermission(before,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            if(!prefs.edit().putString(KEY,tree.toString()).commit())throw new IOException();
            if(before!=null&&!before.equals(tree))history.clear();
        }catch(RuntimeException|IOException failed){
            if(!wasGranted)try{resolver.releasePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(RuntimeException ignored){}
            throw new IOException("Folder grant not saved");
        }
    }
    synchronized void forget()throws IOException{
        grantGeneration++;invalidate();Uri tree=selected();
        if(granted(tree))resolver.releasePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if(!prefs.edit().remove(KEY).commit())throw new IOException();
        history.clear();
    }
    synchronized Map<String,Object> scan(CancellationSignal signal)throws IOException{
        invalidate();
        Uri tree=selected();
        if(!granted(tree)){Map<String,Object> r=status();r.put("files",Collections.emptyList());return r;}
        String root=DocumentsContract.getTreeDocumentId(tree);
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,root);
        String[] columns={DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_SIZE,DocumentsContract.Document.COLUMN_LAST_MODIFIED};
        PersonalMediaIndex index=new PersonalMediaIndex();
        try(Cursor cursor=resolver.query(children,columns,null,null,null,signal)){
            if(cursor==null)throw new IOException();
            int id=cursor.getColumnIndexOrThrow(columns[0]),name=cursor.getColumnIndexOrThrow(columns[1]),
                mime=cursor.getColumnIndexOrThrow(columns[2]),size=cursor.getColumnIndex(columns[3]),modified=cursor.getColumnIndex(columns[4]);
            while(index.hasCapacity()){
                signal.throwIfCanceled();
                if(!cursor.moveToNext())break;
                index.accept(root,cursor.getString(id),cursor.getString(name),cursor.getString(mime),
                    size<0||cursor.isNull(size)?-1:cursor.getLong(size),modified<0||cursor.isNull(modified)?-1:cursor.getLong(modified));
            }
            if(!index.hasCapacity()&&cursor.moveToNext())index.truncated=true;
            signal.throwIfCanceled();
        }catch(SecurityException revoked){
            Map<String,Object> r=new HashMap<>();r.put("selected",true);r.put("permission",false);r.put("files",Collections.emptyList());return r;
        }
        if(!granted(tree)){Map<String,Object> r=status();r.put("files",Collections.emptyList());return r;}
        indexedTree=tree;entries=index.sorted();revision=UUID.randomUUID().toString();
        List<Map<String,Object>> projected=new ArrayList<>();
        for(int i=0;i<entries.size();i++){
            PersonalMediaIndex.Entry entry=entries.get(i);Map<String,Object> row=new HashMap<>();
            row.put("id",i);row.put("name",entry.name);row.put("mime",entry.mime);row.put("bytes",entry.bytes);
            if(history.enabled()&&entry.mime.startsWith("video/")){
                String key=history.keyFor(DocumentsContract.buildDocumentUriUsingTree(tree,entry.document).toString(),entry.bytes,entry.modified,entry.mime);
                PlaybackHistory.Position resume=history.find(key);
                if(resume!=null){row.put("resumePositionMs",resume.position);row.put("resumeDurationMs",resume.duration);}
            }
            projected.add(row);
        }
        Map<String,Object> result=status();result.put("files",projected);result.put("revision",revision);
        result.put("folders",index.folders);result.put("scanned",index.scanned);result.put("truncated",index.truncated);
        return result;
    }
    private Uri indexedFile(String expected,int id)throws IOException{
        Uri tree=selected();
        if(expected==null||!expected.equals(revision)||id<0||id>=entries.size()||!Objects.equals(tree,indexedTree)||!granted(tree)){
            invalidate();throw new IOException();
        }
        PersonalMediaIndex.Entry entry=entries.get(id);
        if(!PersonalMediaIndex.directChild(DocumentsContract.getTreeDocumentId(tree),entry.document))throw new IOException();
        Uri uri=DocumentsContract.buildDocumentUriUsingTree(tree,entry.document);
        String type=resolver.getType(uri);
        if(!PersonalMediaIndex.allowed(type)||!type.equals(entry.mime))throw new IOException();
        return uri;
    }
    synchronized Map<String,Object> inspect(String expected,int id,CancellationSignal cancel)throws IOException{
        Uri uri=indexedFile(expected,id);
        if(!entries.get(id).mime.startsWith("video/"))throw new IOException();
        Map<String,Object> result=LocalMediaProbe.inspect(resolver,uri,cancel);
        if(!Objects.equals(selected(),indexedTree)||!granted(indexedTree)){
            invalidate();throw new IOException();
        }
        return result;
    }
    /** Native-only immutable capability for a single chosen video. Index
     * refresh does not retire a currently authorized stream; changing or
     * forgetting the folder always does. Never serialize a URI or document ID. */
    final class PlaybackFile implements PlaybackContent {
        final String name,mime;
        final long size;
        private final Uri tree,uri;
        private final long generation,modified;
        PlaybackFile(Uri tree,Uri uri,PersonalMediaIndex.Entry entry,long size){
            this.tree=tree;this.uri=uri;this.name=entry.name;this.mime=entry.mime;this.size=size;
            generation=grantGeneration;modified=entry.modified;
        }
        public long size(){return size;}
        public String mime(){return mime;}
        public String historyKey(){return permitted()?history.keyFor(uri.toString(),size,modified,mime):"";}
        public boolean permitted(){
            try{return grantGeneration==generation&&tree.equals(selected())&&granted(tree)&&
                mime.equals(resolver.getType(uri));}
            catch(RuntimeException revoked){return false;}
        }
        /** Only seekable, fixed-length Android SAF files; no provider URLs or
         * path traversal. The guard rechecks the session on every chunk and
         * revocation on every chunk for application actions / 250ms for OS
         * grants (the latter is an Android binder call, not a tight loop). */
        public InputStream open(MediaRange range,BooleanSupplier sessionAllowed)throws IOException{
            if(range==null||range.total!=size||!sessionAllowed.getAsBoolean()||!permitted())throw new IOException();
            ParcelFileDescriptor fd=null;
            ParcelFileDescriptor.AutoCloseInputStream stream=null;
            try{
                fd=resolver.openFileDescriptor(uri,"r");
                if(fd==null||fd.getStatSize()!=size)throw new IOException();
                stream=new ParcelFileDescriptor.AutoCloseInputStream(fd);
                fd=null; // AutoCloseInputStream now owns the descriptor
                stream.getChannel().position(range.start);
                if(!sessionAllowed.getAsBoolean()||!permitted())throw new IOException();
                final long[] checked={SystemClock.elapsedRealtime()};
                BooleanSupplier alive=()->{
                    if(grantGeneration!=generation||!sessionAllowed.getAsBoolean())return false;
                    long now=SystemClock.elapsedRealtime();
                    if(now<checked[0]||now-checked[0]>=250){
                        if(!permitted())return false;
                        checked[0]=now;
                    }
                    return true;
                };
                InputStream body=range.guard(stream,alive);
                stream=null;
                return body;
            }catch(RuntimeException problem){throw new IOException("Local media unavailable",problem);}
            finally{
                if(stream!=null)try{stream.close();}catch(IOException ignored){}
                if(fd!=null)try{fd.close();}catch(IOException ignored){}
            }
        }
    }
    synchronized PlaybackFile playbackFile(String expected,int id)throws IOException{
        Uri uri=indexedFile(expected,id);
        PersonalMediaIndex.Entry entry=entries.get(id);
        if(!entry.mime.startsWith("video/")||entry.bytes<=0)throw new IOException("Unsupported local media");
        try(ParcelFileDescriptor check=resolver.openFileDescriptor(uri,"r")){
            if(check==null||check.getStatSize()!=entry.bytes||!granted(indexedTree))throw new IOException("Media changed");
            long modified=-1;
            if(history.enabled())try(Cursor stamp=resolver.query(uri,new String[]{DocumentsContract.Document.COLUMN_LAST_MODIFIED},null,null,null)){
                if(stamp!=null&&stamp.moveToFirst()&&!stamp.isNull(0))modified=stamp.getLong(0);
            }catch(RuntimeException ignored){}
            PersonalMediaIndex.Entry exact=new PersonalMediaIndex.Entry(entry.document,entry.name,entry.mime,entry.bytes,modified);
            return new PlaybackFile(indexedTree,uri,exact,entry.bytes);
        }catch(SecurityException revoked){throw new IOException("Folder access revoked",revoked);}
    }
    /** Explicit local copy capability. Only the already authorized direct child
     * from this scan can be used; no URI, provider, disk path or index revision
     * supplied by the paired TV. Existing playback behavior is unchanged. */
    final class CopyFile implements PlaybackContent {
        final String name;
        private final PlaybackFile playback;
        private final long expectedModified;
        CopyFile(PlaybackFile playback,long modified){
            this.playback=playback;name=playback.name;expectedModified=modified;
        }
        public long size(){return playback.size();}
        public String mime(){return playback.mime();}
        boolean currentGrant(){
            return playback.generation==grantGeneration&&playback.tree.equals(selected());
        }
        public boolean permitted(){
            if(!currentGrant()||!playback.permitted())return false;
            // A still-open descriptor can survive an unlink. Query the selected
            // document itself, not only the persisted tree permission.
            try(Cursor cursor=resolver.query(playback.uri,new String[]{
                    DocumentsContract.Document.COLUMN_SIZE,DocumentsContract.Document.COLUMN_LAST_MODIFIED},null,null,null)){
                return cursor!=null&&cursor.moveToFirst()&&!cursor.isNull(0)&&cursor.getLong(0)==size()
                    &&(expectedModified<0||!cursor.isNull(1)&&cursor.getLong(1)==expectedModified)
                    &&currentGrant();
            }catch(RuntimeException unavailable){return false;}
        }
        public InputStream open(MediaRange range,BooleanSupplier sessionAllowed)throws IOException{
            return playback.open(range,()->currentGrant()&&sessionAllowed.getAsBoolean());
        }
    }
    synchronized CopyFile copyFile(String expected,int id)throws IOException{
        PlaybackFile file=playbackFile(expected,id);
        CopyFile copy=new CopyFile(file,entries.get(id).modified);
        if(!copy.permitted())throw new IOException("Local media unavailable");
        return copy;
    }
    synchronized boolean enableHistory(boolean enabled,boolean confirmed){
        return confirmed&&history.setEnabled(enabled);
    }
    synchronized boolean clearHistory(String expected,Integer id)throws IOException{
        if(id==null)return history.clear();
        Uri uri=indexedFile(expected,id);PersonalMediaIndex.Entry entry=entries.get(id);
        return history.remove(history.keyFor(uri.toString(),entry.bytes,entry.modified,entry.mime));
    }
    synchronized PlaybackHistory.Position resume(String expected,int id)throws IOException{
        Uri uri=indexedFile(expected,id);PersonalMediaIndex.Entry entry=entries.get(id);
        return history.find(history.keyFor(uri.toString(),entry.bytes,entry.modified,entry.mime));
    }
    synchronized Intent viewer(String expected,int id)throws IOException{
        Uri uri=indexedFile(expected,id);
        String type=entries.get(id).mime;
        Intent view=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        view.setClipData(ClipData.newRawUri("NODE01 personal media",uri));
        return Intent.createChooser(view,"Открыть файл");
    }
}
