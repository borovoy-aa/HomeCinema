package dev.hck.homecinema;

import org.json.*;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.regex.*;

final class UpdateRelease {
    static final String REPO="borovoy-aa/HomeCinema";
    static final String API="https://api.github.com/repos/"+REPO+"/releases?per_page=20";
    // Public certificate fingerprint from docs/BUILD.md; not a signing key.
    static final String OWNER_CERT="283e593b81c7411c881c38ef08f328adb341f2d603dc5e9bf56d9863aa731537";
    static final long LIMIT=512L*1024*1024;
    static final Pattern NAME=Pattern.compile("NODE01-([1-9][0-9]{0,9})-arm64\\.apk");
    final long code,size;
    final String tag,sha,url;
    UpdateRelease(long code,long size,String tag,String sha,String url){
        this.code=code;this.size=size;this.tag=tag;this.sha=sha;this.url=url;
    }
    static UpdateRelease choose(String rows,long installed)throws JSONException{
        JSONArray releases=new JSONArray(rows);UpdateRelease best=null;
        for(int i=0;i<releases.length();i++){
            JSONObject r=releases.optJSONObject(i);if(r==null||r.optBoolean("draft",true))continue;
            String tag=r.optString("tag_name");
            if(!tag.matches("v[0-9][0-9A-Za-z._-]{0,63}"))continue;
            JSONArray assets=r.optJSONArray("assets");if(assets==null)continue;
            for(int j=0;j<assets.length();j++){
                JSONObject a=assets.optJSONObject(j);if(a==null||!"uploaded".equals(a.optString("state")))continue;
                Matcher m=NAME.matcher(a.optString("name"));if(!m.matches())continue;
                long code=Long.parseLong(m.group(1)),size=a.optLong("size",-1);
                String digest=a.optString("digest"),url=a.optString("browser_download_url");
                String expected="https://github.com/"+REPO+"/releases/download/"+tag+"/"+a.optString("name");
                if(code<=installed||code>Integer.MAX_VALUE||size<=0||size>LIMIT||!digest.matches("sha256:[0-9a-f]{64}")||!expected.equals(url))continue;
                if(best==null||code>best.code)best=new UpdateRelease(code,size,tag,digest.substring(7),url);
            }
        }
        return best;
    }
    static boolean redirectAllowed(URL u){
        return "https".equals(u.getProtocol())&&(u.getPort()==-1||u.getPort()==443)&&u.getUserInfo()==null&&
            ("release-assets.githubusercontent.com".equals(u.getHost())||"objects.githubusercontent.com".equals(u.getHost()));
    }
    static String hex(byte[] bytes){
        StringBuilder b=new StringBuilder(bytes.length*2);
        for(byte v:bytes)b.append(String.format(Locale.US,"%02x",v&255));
        return b.toString();
    }
    static void transfer(InputStream in,OutputStream out,long size,String sha,long deadline)throws Exception{
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        byte[] chunk=new byte[65536];long total=0;int n;
        while(true){
            if(Thread.currentThread().isInterrupted()||deadline-System.nanoTime()<=0)throw new IOException("Загрузка прервана");
            n=in.read(chunk);
            if(Thread.currentThread().isInterrupted()||deadline-System.nanoTime()<=0)throw new IOException("Загрузка прервана");
            if(n==-1)break;
            total+=n;if(total>size||total>LIMIT)throw new IOException("Размер обновления не совпадает");
            out.write(chunk,0,n);md.update(chunk,0,n);
        }
        if(total!=size||!sha.equals(hex(md.digest())))throw new IOException("Контрольная сумма обновления не совпадает");
    }
}
