package dev.hck.homecinema;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.DocumentsContract;
import java.io.IOException;
import java.util.*;

/** User-selected local Android external-storage tree only. No raw path access,
 * no writes, background indexing, upload, or network API. Explicit video
 * inspection may read bounded local container metadata only. */
final class PersonalMediaLibrary {
    private static final String LOCAL="com.android.externalstorage.documents", KEY="folder";
    private final ContentResolver resolver;
    private final SharedPreferences prefs;
    private Uri indexedTree;
    private String revision="";
    private List<PersonalMediaIndex.Entry> entries=Collections.emptyList();
    PersonalMediaLibrary(Context context){
        resolver=context.getContentResolver();
        prefs=context.getSharedPreferences("personal_media",Context.MODE_PRIVATE);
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
        result.put("selected",tree!=null);result.put("permission",granted(tree));return result;
    }
    synchronized void select(Uri tree,int resultFlags)throws IOException{
        if(!localTree(tree)||(resultFlags&Intent.FLAG_GRANT_READ_URI_PERMISSION)==0)throw new IOException();
        Uri before=selected();boolean wasGranted=granted(tree);
        resolver.takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{
            if(!granted(tree))throw new IOException();
            invalidate();
            if(before!=null&&!before.equals(tree)&&granted(before)){
                // Revoke previous grant before committing a different folder.
                // A failed switch cannot knowingly retain an untracked old grant.
                resolver.releasePersistableUriPermission(before,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            if(!prefs.edit().putString(KEY,tree.toString()).commit())throw new IOException();
        }catch(RuntimeException|IOException failed){
            if(!wasGranted)try{resolver.releasePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(RuntimeException ignored){}
            throw new IOException("Folder grant not saved");
        }
    }
    synchronized void forget()throws IOException{
        invalidate();Uri tree=selected();
        if(granted(tree))resolver.releasePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if(!prefs.edit().remove(KEY).commit())throw new IOException();
    }
    synchronized Map<String,Object> scan(CancellationSignal signal)throws IOException{
        invalidate();
        Uri tree=selected();
        if(!granted(tree)){Map<String,Object> r=status();r.put("files",Collections.emptyList());return r;}
        String root=DocumentsContract.getTreeDocumentId(tree);
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,root);
        String[] columns={DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_SIZE};
        PersonalMediaIndex index=new PersonalMediaIndex();
        try(Cursor cursor=resolver.query(children,columns,null,null,null,signal)){
            if(cursor==null)throw new IOException();
            int id=cursor.getColumnIndexOrThrow(columns[0]),name=cursor.getColumnIndexOrThrow(columns[1]),
                mime=cursor.getColumnIndexOrThrow(columns[2]),size=cursor.getColumnIndex(columns[3]);
            while(index.hasCapacity()){
                signal.throwIfCanceled();
                if(!cursor.moveToNext())break;
                index.accept(root,cursor.getString(id),cursor.getString(name),cursor.getString(mime),
                    size<0||cursor.isNull(size)?-1:cursor.getLong(size));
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
    synchronized Intent viewer(String expected,int id)throws IOException{
        Uri uri=indexedFile(expected,id);
        String type=entries.get(id).mime;
        Intent view=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        view.setClipData(ClipData.newRawUri("NODE01 personal media",uri));
        return Intent.createChooser(view,"Открыть файл");
    }
}
