package dev.hck.homecinema;

import org.json.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;

/** Local, finite profile snapshots. No network, credentials export, or idle polling. */
final class ProfileHistory {
    static final int MAX_ENTRIES=6, MAX_PROFILE=3000000;
    static final long MAX_TOTAL=6L*1024*1024;
    private static final Pattern FILE=Pattern.compile("([0-9]{1,14})-([0-9]{1,10})-([0-9]{1,6})-([0-9a-f]{16})\\.json");
    // Instances may overlap briefly across Activity recreation. Serialize the
    // shared snapshot files, including temporary-file cleanup and retention.
    private static final Object STORAGE_LOCK = new Object();
    private final File dir;
    ProfileHistory(File dir){this.dir=dir;}
    private static JSONObject profile(String raw)throws JSONException{
        if(raw==null||raw.isEmpty()||raw.getBytes(StandardCharsets.UTF_8).length>MAX_PROFILE)throw new JSONException("profile size");
        JSONObject obj=new JSONObject(raw);
        // Preserve only the owned profile; no pairing keys, legacy server credentials or unrelated prefs.
        int rev=obj.getInt("rev");if(rev<1)throw new JSONException("revision");
        JSONArray plugins=obj.getJSONArray("plugins");
        for(int i=0;i<plugins.length();i++){
            JSONObject p=plugins.optJSONObject(i);if(p==null||p.optString("url").isEmpty())throw new JSONException("plugin");
        }
        return new JSONObject().put("rev",rev).put("embedded",true).put("managedParser",obj.optBoolean("managedParser"))
            .put("plugins",plugins);
    }
    private static String hash(byte[] data)throws Exception{
        byte[] raw=MessageDigest.getInstance("SHA-256").digest(data);StringBuilder result=new StringBuilder();
        for(int i=0;i<8;i++)result.append(String.format(Locale.US,"%02x",raw[i]&255));
        return result.toString();
    }
    private List<File> entries(){
        File[] files=dir.listFiles(f->f.isFile()&&FILE.matcher(f.getName()).matches());
        ArrayList<File> list=new ArrayList<>(files==null?Collections.emptyList():Arrays.asList(files));
        list.sort(Comparator.comparingLong((File f)->timestamp(f.getName())).reversed().thenComparing(File::getName,Comparator.reverseOrder()));
        return list;
    }
    private static long timestamp(String n){
        Matcher m=FILE.matcher(n);return m.matches()?Long.parseLong(m.group(1)):0;
    }
    JSONArray list(){
        synchronized(STORAGE_LOCK){return listLocked();}
    }
    private JSONArray listLocked(){
        JSONArray result=new JSONArray();
        for(File f:entries()){
            Matcher m=FILE.matcher(f.getName());if(!m.matches()||f.length()>MAX_PROFILE)continue;
            try{result.put(new JSONObject().put("id",f.getName()).put("time",Long.parseLong(m.group(1)))
                .put("rev",Integer.parseInt(m.group(2))).put("plugins",Integer.parseInt(m.group(3))));}
            catch(Exception ignored){}
            if(result.length()>=MAX_ENTRIES)break;
        }
        return result;
    }
    private static JSONObject findPlugin(JSONObject profile,String url){
        JSONArray plugins=profile.optJSONArray("plugins");
        if(plugins!=null)for(int i=0;i<plugins.length();i++){
            JSONObject p=plugins.optJSONObject(i);
            if(p!=null&&url.equals(p.optString("url")))return p;
        }
        return null;
    }
    /** On-demand, bounded scan on the existing worker. Only metadata leaves this method. */
    JSONArray versions(String current,String url)throws Exception{
        synchronized(STORAGE_LOCK){return versionsLocked(current,url);}
    }
    private JSONArray versionsLocked(String current,String url)throws Exception{
        JSONObject live=findPlugin(profile(current),url);
        if(live==null)throw new JSONException("extension not installed");
        Set<String> hashes=new HashSet<>();
        hashes.add(hash(live.optString("source").getBytes(StandardCharsets.UTF_8)));
        JSONArray result=new JSONArray(),rows=list();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.getJSONObject(i);
            try{
                JSONObject plugin=findPlugin(new JSONObject(read(row.getString("id"))),url);
                if(plugin==null||!(plugin.opt("source") instanceof String))continue;
                String source=plugin.getString("source");
                if(source.trim().isEmpty())continue;
                byte[] bytes=source.getBytes(StandardCharsets.UTF_8);
                String digest=hash(bytes);
                if(hashes.add(digest))result.put(new JSONObject().put("id",row.getString("id"))
                    .put("rev",row.getInt("rev")).put("time",row.getLong("time"))
                    .put("hash",digest).put("bytes",bytes.length));
            }catch(Exception ignored){/* Corrupt snapshots are never offered. */}
        }
        return result;
    }
    String pluginSource(String current,String snapshot,String url)throws Exception{
        synchronized(STORAGE_LOCK){return pluginSourceLocked(current,snapshot,url);}
    }
    private String pluginSourceLocked(String current,String snapshot,String url)throws Exception{
        JSONObject live=findPlugin(profile(current),url);
        JSONObject old=findPlugin(new JSONObject(read(snapshot)),url);
        if(live==null||old==null||!(old.opt("source") instanceof String))throw new IOException("extension not found");
        String source=old.getString("source");
        if(source.trim().isEmpty())throw new IOException("empty extension");
        return source;
    }
    void record(String raw,long now)throws Exception{
        synchronized(STORAGE_LOCK){recordLocked(raw,now);}
    }
    private void recordLocked(String raw,long now)throws Exception{
        JSONObject p=profile(raw);byte[] data=p.toString().getBytes(StandardCharsets.UTF_8);
        if(data.length>MAX_PROFILE)throw new IOException("profile too large");
        String suffix="-"+p.getInt("rev")+"-"+p.getJSONArray("plugins").length()+"-"+hash(data)+".json";
        for(File f:entries())if(f.getName().endsWith(suffix)&&f.length()==data.length)return;
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("profile history directory");
        File[] interrupted=dir.listFiles(f->f.isFile()&&f.getName().startsWith("snapshot-")&&f.getName().endsWith(".tmp"));
        if(interrupted!=null)for(File f:interrupted)Files.deleteIfExists(f.toPath());
        File target=new File(dir,now+suffix),tmp=File.createTempFile("snapshot-", ".tmp", dir);
        try{
            try(FileOutputStream out=new FileOutputStream(tmp)){out.write(data);out.getFD().sync();}
            try{Files.move(tmp.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE);}
            catch(AtomicMoveNotSupportedException e){Files.move(tmp.toPath(),target.toPath());}
            long total=0;int count=0;
            // Keep the newest record first even if the system clock moved backwards.
            List<File> all=entries();all.remove(target);all.add(0,target);
            for(File f:all){
                if(count>=MAX_ENTRIES||total+f.length()>MAX_TOTAL){Files.deleteIfExists(f.toPath());continue;}
                total+=f.length();count++;
            }
        }finally{Files.deleteIfExists(tmp.toPath());}
    }
    String read(String id)throws Exception{
        synchronized(STORAGE_LOCK){return readLocked(id);}
    }
    private String readLocked(String id)throws Exception{
        if(id==null||!FILE.matcher(id).matches())throw new IOException("invalid snapshot");
        File file=new File(dir,id);
        if(!file.isFile()||file.length()>MAX_PROFILE)throw new IOException("invalid snapshot");
        byte[] bytes=Files.readAllBytes(file.toPath());
        Matcher m=FILE.matcher(id);m.matches();
        if(!hash(bytes).equals(m.group(4)))throw new IOException("snapshot integrity");
        JSONObject obj=profile(new String(bytes,StandardCharsets.UTF_8));
        if(obj.getInt("rev")!=Integer.parseInt(m.group(2))||obj.getJSONArray("plugins").length()!=Integer.parseInt(m.group(3)))
            throw new IOException("snapshot metadata mismatch");
        return obj.toString();
    }
}
