package dev.hck.homecinema;
import java.io.*;
import java.net.URL;
import java.security.MessageDigest;
import org.json.*;

public class UpdateReleaseTest {
    static String sha(byte[] bytes)throws Exception{return UpdateRelease.hex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    static JSONObject asset(int code,String tag,long size,String digest)throws Exception{
        String name="NODE01-"+code+"-arm64.apk";
        return new JSONObject().put("name",name).put("size",size).put("state","uploaded").put("digest","sha256:"+digest)
            .put("browser_download_url","https://github.com/"+UpdateRelease.REPO+"/releases/download/"+tag+"/"+name);
    }
    static JSONObject release(String tag,JSONObject asset,boolean draft)throws Exception{
        return new JSONObject().put("tag_name",tag).put("draft",draft).put("prerelease",true).put("assets",new JSONArray().put(asset));
    }
    static void reject(byte[] bytes,long size,String hash)throws Exception{
        try{UpdateRelease.transfer(new ByteArrayInputStream(bytes),new ByteArrayOutputStream(),size,hash,Long.MAX_VALUE);throw new AssertionError();}
        catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        byte[] bytes={1,2,3,4};String hash=sha(bytes), tag="v0.2.0-beta.2";
        JSONArray releases=new JSONArray()
            .put(release(tag,asset(40,tag,4,hash),true))
            .put(release(tag,asset(12,tag,4,hash),false))
            .put(release(tag,asset(14,tag,4,hash).put("browser_download_url","https://evil.example/NODE01-14-arm64.apk"),false))
            .put(release(tag,asset(15,tag,UpdateRelease.LIMIT+1,hash),false))
            .put(release(tag,asset(16,tag,4,"bad"),false))
            .put(release(tag,asset(11,tag,4,hash),false))
            .put(release(tag,asset(19,tag,4,hash).put("state","new"),false));
        UpdateRelease r=UpdateRelease.choose(releases.toString(),10);
        assert r!=null&&r.code==12&&r.tag.equals(tag)&&r.sha.equals(hash)&&r.size==4;
        assert UpdateRelease.choose(releases.toString(),12)==null;
        assert UpdateRelease.redirectAllowed(new URL("https://release-assets.githubusercontent.com/a?signature=x"));
        assert !UpdateRelease.redirectAllowed(new URL("https://release-assets.githubusercontent.com.evil.test/a"));
        assert !UpdateRelease.redirectAllowed(new URL("http://release-assets.githubusercontent.com/a"));
        assert !UpdateRelease.redirectAllowed(new URL("https://user@release-assets.githubusercontent.com/a"));
        assert !UpdateRelease.redirectAllowed(new URL("https://release-assets.githubusercontent.com:8443/a"));
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        UpdateRelease.transfer(new ByteArrayInputStream(bytes),out,4,hash,Long.MAX_VALUE);
        assert java.util.Arrays.equals(out.toByteArray(),bytes);
        try{
            UpdateRelease.transfer(new ByteArrayInputStream(bytes),new ByteArrayOutputStream(),4,hash,System.nanoTime()-1);
            throw new AssertionError("expired download accepted");
        }catch(IOException expected){}
        InputStream cancelledAtEof=new ByteArrayInputStream(bytes){
            @Override public synchronized int read(byte[] b,int off,int len){
                int n=super.read(b,off,len);
                if(n==-1)Thread.currentThread().interrupt();
                return n;
            }
        };
        try{
            UpdateRelease.transfer(cancelledAtEof,new ByteArrayOutputStream(),4,hash,Long.MAX_VALUE);
            throw new AssertionError("cancelled download accepted");
        }catch(IOException expected){}finally{Thread.interrupted();}
        reject(bytes,3,hash);reject(bytes,5,hash);reject(bytes,4,"0".repeat(64));
        System.out.println("Update release selection: official URL, SHA256, monotonic version, draft/invalid/oversize rejection, redirect and streaming integrity passed");
    }
}
