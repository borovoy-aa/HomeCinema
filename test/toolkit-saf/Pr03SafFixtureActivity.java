package dev.hck.homecinema;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.widget.TextView;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.function.BooleanSupplier;
import javax.net.ssl.*;
import org.json.*;
import dev.hck.diag.TvFileFormat;

/** Laboratory only, on a disposable emulator. The workflow copies this file
 * into the target APK only in its private checkout. Real DocumentsUI/grants,
 * production source/offer/gateway; the fixture never runs a media server. */
public final class Pr03SafFixtureActivity extends Activity {
    static final String ID="a".repeat(32),KEY="b".repeat(64),NAME="fixture.mp4";
    private PersonalMediaLibrary library;
    private Hub.API api;
    private int pass;
    private final JSONArray comparisons=new JSONArray();
    private static void must(boolean v,String message){if(!v)throw new AssertionError(message);}
    private static String ticket(TvFileShare share){return (String)share.offer(ID,KEY).get("ticket");}
    private void state(String phase,JSONObject fields)throws Exception{
        fields.put("phase",phase).put("pickerPass",pass);
        File dest=new File(getFilesDir(),"lab-status.json"),tmp=new File(getFilesDir(),"lab-status.tmp");
        try(FileOutputStream out=new FileOutputStream(tmp)){out.write(fields.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));}
        if(!tmp.renameTo(dest))throw new IOException("status rename");
    }
    private void fail(Throwable err){
        android.util.Log.e("PR03SafFixture","fixture error",err);
        try{state("failed",new JSONObject().put("error",err.getClass().getSimpleName()+": "+err.getMessage()));}catch(Exception ignored){}
        if(api!=null){api.tvFiles.cancel();api.stop();}
    }
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        TextView text=new TextView(this);text.setText("NODE01 isolated SAF fixture");setContentView(text);
        library=PersonalMediaLibrary.get(this);pick();
    }
    private void pick(){
        try{
            state("picker",new JSONObject());
            Uri initial=DocumentsContract.buildDocumentUri("com.android.externalstorage.documents","primary:Movies/NODE01Fixture");
            Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                .putExtra(DocumentsContract.EXTRA_INITIAL_URI,initial);
            startActivityForResult(picker,47);
        }catch(Throwable e){fail(e);}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=47)return;
        if(result!=RESULT_OK||data==null||data.getData()==null){fail(new IOException("DocumentsUI denied"));return;}
        Uri tree=data.getData();int flags=data.getFlags();
        new Thread(()->{try{exercise(tree,flags);}catch(Throwable e){fail(e);}},"lab-saf").start();
    }
    @SuppressWarnings("unchecked")
    private void exercise(Uri tree,int flags)throws Exception{
        must("primary:Movies/NODE01Fixture".equals(DocumentsContract.getTreeDocumentId(tree)),"unexpected tree");
        library.select(tree,flags);
        must(Boolean.TRUE.equals(library.status().get("permission")),"real persisted read grant missing");
        Map<String,Object> snapshot=library.scan(new CancellationSignal());
        String revision=(String)snapshot.get("revision");
        List<Map<String,Object>> rows=(List<Map<String,Object>>)snapshot.get("files");
        must(rows!=null&&rows.size()==1&&NAME.equals(rows.get(0).get("name")),"scope must contain only fixture");
        int index=((Number)rows.get(0).get("id")).intValue();
        try{library.copyFile("stale-index",index);throw new AssertionError("stale revision accepted");}catch(IOException expected){}
        // The previous rejection clears the stale index; scan once explicitly.
        snapshot=library.scan(new CancellationSignal());revision=(String)snapshot.get("revision");
        try{library.copyFile(revision,index+1);throw new AssertionError("foreign ID accepted");}catch(IOException expected){}
        snapshot=library.scan(new CancellationSignal());revision=(String)snapshot.get("revision");
        index=((Number)((List<Map<String,Object>>)snapshot.get("files")).get(0).get("id")).intValue();
        PersonalMediaLibrary.PlaybackFile stream=library.playbackFile(revision,index);
        try(InputStream in=stream.open(MediaRange.parse(null,stream.size()),()->true)){
            byte[] header=new byte[16];new DataInputStream(in).readFully(header);
            must(TvFileFormat.header(NAME,header),"existing phone stream");
        }
        PersonalMediaLibrary.CopyFile copy=library.copyFile(revision,index);
        must(copy.permitted()&&copy.currentGrant()&&copy.size()>512*1024,"copy capability");
        if(pass==0){
            TvFileShare share=new TvFileShare();must(share.issueCopy(ID,KEY,copy.name,copy,copy::currentGrant,()->true),"pre-revoke offer");
            TvFileShare.Open body=share.open(ID,KEY,ticket(share),()->{});
            must(body!=null&&body.body.read(new byte[32768])>0,"pre-revoke bytes");
            getContentResolver().releasePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            must(!copy.permitted(),"actual OS revoke ignored");
            SystemClock.sleep(300);
            try{body.body.read(new byte[32768]);throw new AssertionError("revoked SAF stream still readable");}catch(IOException expected){}
            body.body.close();share.cancel();library.forget();
            pass=1;runOnUiThread(this::pick);return;
        }
        File cmp=new File(getFilesDir(),"pr03-lab-copy.mp4");
        try(InputStream in=copy.open(MediaRange.parse(null,copy.size()),()->true);OutputStream out=new FileOutputStream(cmp)){
            byte[] block=new byte[32768];int n;while((n=in.read(block))!=-1)out.write(block,0,n);
        }
        String expected=fileHash(cmp);
        try{
            // Bounded paired path timings on one emulator; not physical device
            // performance or a tail-latency claim.
            for(int i=0;i<6;i++){
                boolean saf=i%4==1||i%4==2;
                TvFileShare share=new TvFileShare();
                long start=SystemClock.elapsedRealtimeNanos();
                boolean offered=saf?share.issueCopy(ID,KEY,copy.name,copy,copy::currentGrant,()->true):
                    share.issue(ID,KEY,cmp,()->true);
                must(offered,"benchmark offer");
                String token=ticket(share);
                TvFileShare.Open opened=share.open(ID,KEY,token,()->{});
                must(opened!=null,"benchmark open");
                String digest=bodyHash(opened.body);must(digest.equals(expected)&&share.verify(ID,KEY,token,digest),"benchmark bytes/hash");
                comparisons.put(new JSONObject().put("variant",saf?"saf":"receipt").put("elapsedNs",SystemClock.elapsedRealtimeNanos()-start).put("pssKiB",Debug.getPss()).put("bytes",copy.size()));
            }
        }finally{must(cmp.delete(),"lab copy cleanup");}
        SharedPreferences binding=getSharedPreferences("lab-pr03-binding",MODE_PRIVATE);
        must(binding.edit().putString("key."+ID,KEY).commit(),"local test binding");
        Identity identity=Identity.load(this,"lab-pr03-saf");
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(identity.store,identity.password);
        SSLContext tls=SSLContext.getInstance("TLS");tls.init(km.getKeyManagers(),null,null);
        api=new Hub.API("127.0.0.1",binding,"http://127.0.0.1:9",()->false,()->false);
        api.makeSecure(tls.getServerSocketFactory(),new String[]{"TLSv1.2"});
        must(api.tvFiles.issueCopy(ID,KEY,copy.name,copy,copy::currentGrant,()->true),"actual phone gateway offer");
        api.start(3000,true);
        JSONObject proof=new JSONObject().put("pin",identity.pin()).put("bytes",copy.size()).put("sha256",expected)
            .put("realGrantRevoke",true).put("existingStream",true).put("comparisons",comparisons);
        state("offer_ready",proof);
        waitUntil(()->"verified".equals(api.tvFiles.info().get("tvFileState")),120000,"actual TV did not verify");
        // Let the real TV finish its atomic receiver commit before host removes
        // the source. Then prove a second open descriptor cannot outlive deletion.
        TvFileShare deletion=new TvFileShare();
        must(deletion.issueCopy(ID,KEY,copy.name,copy,copy::currentGrant,()->true),"deletion offer");
        TvFileShare.Open opened=deletion.open(ID,KEY,ticket(deletion),()->{});
        must(opened!=null&&opened.body.read(new byte[32768])>0,"deletion initial bytes");
        state("delete_ready",proof);
        File signal=new File(getFilesDir(),"delete-go");
        waitUntil(signal::isFile,30000,"source deletion signal");
        SystemClock.sleep(400);
        must(!copy.permitted(),"deleted source still permitted");
        try{opened.body.read(new byte[32768]);throw new AssertionError("deleted source still readable");}catch(IOException expected){}
        opened.body.close();deletion.cancel();library.forget();
        must(!copy.currentGrant()&&!copy.permitted(),"forgotten folder retains capability");
        api.tvFiles.cancel();api.stop();api=null;
        state("phone_done",proof.put("actualTvVerified",true).put("sourceDeleteRevoked",true).put("folderForgetRevoked",true));
    }
    static void waitUntil(BooleanSupplier check,long millis,String error)throws Exception{
        long end=SystemClock.elapsedRealtime()+millis;
        while(SystemClock.elapsedRealtime()<end){if(check.getAsBoolean())return;SystemClock.sleep(100);}
        throw new IOException(error);
    }
    static String fileHash(File f)throws IOException{try(InputStream in=new FileInputStream(f)){return bodyHash(in);}}
    static String bodyHash(InputStream stream)throws IOException{
        java.security.MessageDigest md=TvFileFormat.sha256();
        try(InputStream in=stream){byte[] b=new byte[32768];int n;while((n=in.read(b))!=-1)md.update(b,0,n);}
        return TvFileFormat.hex(md.digest());
    }
}
