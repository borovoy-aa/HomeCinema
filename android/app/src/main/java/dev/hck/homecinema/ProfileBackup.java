package dev.hck.homecinema;

import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

/** User-triggered encrypted profile transfer. No network, keys from prefs or pairing export. */
final class ProfileBackup {
    static final int MAX_PLAIN=3_000_000, MAX_FILE=MAX_PLAIN+64;
    private static final byte[] MAGIC="NODE01BK".getBytes(StandardCharsets.US_ASCII);
    private static final int VERSION=1, SALT=16, IV=12, HEADER=8+1+SALT+IV, TAG=16, ROUNDS=600_000;
    static boolean validPass(char[] pass){return pass!=null&&pass.length>=12&&pass.length<=256;}
    private static String sanitize(JSONObject profile,boolean imported)throws JSONException{
        if(imported&&!"node01-encrypted-profile-1".equals(profile.optString("format")))
            throw new JSONException("format");
        Object flag=profile.opt("managedParser");
        if(!(flag instanceof Boolean))throw new JSONException("parser flag");
        JSONArray raw=profile.getJSONArray("plugins"),plugins=new JSONArray();
        if(raw.length()>512)throw new JSONException("plugin count");
        Set<String> urls=new HashSet<>();
        for(int i=0;i<raw.length();i++){
            JSONObject p=raw.getJSONObject(i);
            Object n=p.opt("name"),u=p.opt("url"),s=p.opt("source"),e=p.opt("enabled");
            if(!(n instanceof String)||!(u instanceof String)||!(s instanceof String)||
                ((String)n).length()>512||((String)u).isEmpty()||((String)u).length()>4096||
                ((String)s).trim().isEmpty()||!urls.add((String)u)||
                (e!=null&&!(e instanceof Boolean)))throw new JSONException("plugin");
            plugins.put(new JSONObject().put("name",n).put("url",u).put("source",s).put("enabled",!Boolean.FALSE.equals(e)));
        }
        String result=new JSONObject().put("format","node01-encrypted-profile-1")
            .put("managedParser",flag).put("plugins",plugins).toString();
        if(result.getBytes(StandardCharsets.UTF_8).length>MAX_PLAIN)throw new JSONException("size");
        return result;
    }
    private static byte[] crypt(int mode,byte[] header,byte[] data,char[] pass)throws Exception{
        if(!validPass(pass))throw new IllegalArgumentException("passphrase");
        byte[] salt=Arrays.copyOfRange(header,9,9+SALT),iv=Arrays.copyOfRange(header,9+SALT,HEADER);
        PBEKeySpec spec=new PBEKeySpec(pass,salt,ROUNDS,256);
        byte[] key=null;
        try{
            key=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,iv));
            cipher.updateAAD(header);
            return cipher.doFinal(data);
        }finally{spec.clearPassword();if(key!=null)Arrays.fill(key,(byte)0);}
    }
    static byte[] seal(String current,char[] pass)throws Exception{
        byte[] plain=sanitize(new JSONObject(current),false).getBytes(StandardCharsets.UTF_8);
        try{
            byte[] header=new byte[HEADER],random=new byte[SALT+IV];
            new SecureRandom().nextBytes(random);
            System.arraycopy(MAGIC,0,header,0,MAGIC.length);
            header[8]=VERSION;
            System.arraycopy(random,0,header,9,random.length);
            byte[] sealed=crypt(Cipher.ENCRYPT_MODE,header,plain,pass);
            byte[] result=Arrays.copyOf(header,HEADER+sealed.length);
            System.arraycopy(sealed,0,result,HEADER,sealed.length);
            return result;
        }finally{Arrays.fill(plain,(byte)0);}
    }
    static String open(byte[] file,char[] pass)throws Exception{
        if(file==null||file.length<HEADER+TAG||file.length>MAX_FILE||
            !Arrays.equals(MAGIC,Arrays.copyOf(file,8))||file[8]!=VERSION)
            throw new IOException("unsupported backup");
        byte[] plain=crypt(Cipher.DECRYPT_MODE,Arrays.copyOf(file,HEADER),
            Arrays.copyOfRange(file,HEADER,file.length),pass);
        try{
            if(plain.length>MAX_PLAIN)throw new IOException("size");
            return sanitize(new JSONObject(new String(plain,StandardCharsets.UTF_8)),true);
        }finally{Arrays.fill(plain,(byte)0);}
    }
    static byte[] readBounded(InputStream in)throws IOException{
        if(in==null)throw new IOException("file");
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] block=new byte[8192];int n;
        while((n=in.read(block))!=-1){
            if(out.size()+n>MAX_FILE)throw new IOException("backup too large");
            out.write(block,0,n);
        }
        return out.toByteArray();
    }
}
