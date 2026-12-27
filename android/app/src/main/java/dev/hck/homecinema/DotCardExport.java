package dev.hck.homecinema;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Temporary local FileProvider attachment. Each share has a unique URI; a
 * previous recipient never gets a new card by re-opening the old URI. */
final class DotCardExport {
    private static final String AUTH_SUFFIX=".diagnostics";
    private static final Handler cleanup=new Handler(Looper.getMainLooper());
    private static File folder(Context c){return new File(c.getCacheDir(),"diagnostics/dot-card");}
    static synchronized void clear(Context c)throws IOException{
        File dir=folder(c);
        if(!dir.exists())return;
        File[] files=dir.listFiles();
        if(files==null)throw new IOException("card cleanup");
        for(File file:files)if(!remove(c,file))throw new IOException("card cleanup");
    }
    private static synchronized boolean remove(Context c,File file){
        // Only files generated in our private subdirectory may be revoked.
        if(!file.getParentFile().equals(folder(c))||!file.getName().matches("NODE01-[a-f0-9-]{36}\\.txt"))return false;
        if(!file.exists())return true;
        try{c.revokeUriPermission(FileProvider.getUriForFile(c,c.getPackageName()+AUTH_SUFFIX,file),Intent.FLAG_GRANT_READ_URI_PERMISSION);}
        catch(Exception ignored){}
        return file.delete();
    }
    static synchronized Intent prepare(Context c,String text)throws IOException{
        Context app=c.getApplicationContext();
        byte[] bytes=text.getBytes(StandardCharsets.UTF_8);
        if(bytes.length==0||bytes.length>DotFailureCard.MAX_OUTPUT)throw new IOException("invalid card");
        clear(app);
        File dir=folder(app);
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("card folder");
        File file=new File(dir,"NODE01-"+UUID.randomUUID()+".txt");
        try{
            if(!file.createNewFile())throw new IOException("card file exists");
            try(FileOutputStream out=new FileOutputStream(file)){out.write(bytes);}
            Uri uri=FileProvider.getUriForFile(app,app.getPackageName()+AUTH_SUFFIX,file);
            cleanup.postDelayed(()->remove(app,file),DotFailureCard.PREVIEW_MS);
            Intent send=new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM,uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            send.setClipData(android.content.ClipData.newRawUri("NODE01 TXT",uri));
            return send;
        }catch(IOException|RuntimeException failed){remove(app,file);throw failed;}
    }
}
