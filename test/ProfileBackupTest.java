package dev.hck.homecinema;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class ProfileBackupTest {
    static char[] password(){return "длинный-test-password-42".toCharArray();}
    static String fixture(){
        return new JSONObject().put("rev",4).put("managedParser",true).put("apiKey","SECRET-KEY")
            .put("key.tv","TV-KEY").put("tvOverrides",new JSONObject().put("tv-private-id",true))
            .put("plugins",new JSONArray().put(new JSONObject().put("name","Тест")
                .put("url","https://example.test/a.js").put("source","test source").put("enabled",false).put("extra","UNRELATED")))
            .toString();
    }
    static void rejected(byte[] file,char[] pass)throws Exception{
        try{ProfileBackup.open(file,pass);throw new AssertionError("Accepted damaged/wrong-password copy");}
        catch(AssertionError failure){throw failure;}catch(Exception expected){}
    }
    public static void main(String[] args)throws Exception{
        long t=System.nanoTime();
        byte[] a=ProfileBackup.seal(fixture(),password()),b=ProfileBackup.seal(fixture(),password());
        assert !Arrays.equals(a,b);
        assert !new String(a,StandardCharsets.ISO_8859_1).contains("test source");
        String decoded=ProfileBackup.open(a,password());
        assert !decoded.contains("SECRET-KEY")&&!decoded.contains("TV-KEY")&&!decoded.contains("tv-private-id")&&!decoded.contains("UNRELATED");
        JSONObject obj=new JSONObject(decoded);
        assert obj.getBoolean("managedParser")&&obj.getJSONArray("plugins").getJSONObject(0).getString("source").equals("test source");
        assert !obj.getJSONArray("plugins").getJSONObject(0).getBoolean("enabled");
        rejected(a,"incorrect-password".toCharArray());
        for(int offset:new int[]{0,8,10,30,a.length-1}){
            byte[] damaged=a.clone();damaged[offset]^=1;rejected(damaged,password());
        }
        rejected(Arrays.copyOf(a,a.length-1),password());
        rejected(new byte[ProfileBackup.MAX_FILE+1],password());
        try{ProfileBackup.readBounded(new ByteArrayInputStream(new byte[ProfileBackup.MAX_FILE+1]));throw new AssertionError();}
        catch(IOException expected){}
        assert Arrays.equals(a,ProfileBackup.readBounded(new ByteArrayInputStream(a)));
        try{ProfileBackup.seal(fixture(),"short".toCharArray());throw new AssertionError();}
        catch(IllegalArgumentException expected){}
        System.out.printf(Locale.ROOT,"Encrypted profile: authentication, distinct salt/IV, no pairing/keys, bounded file, malformed/wrong password rejected (%.2fs total host)%n",(System.nanoTime()-t)/1e9);
    }
}
