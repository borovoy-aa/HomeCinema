package dev.hck.homecinema;
import java.util.*;
import org.json.*;
public final class Boundary{
 public static void main(String[] args)throws Exception{
   int n=0;
   for(int id:new int[]{1,9,99,999,9999,99999}){
     for(String ext:List.of(".ts",".mkv",".webm")){
       int boundary=256-ext.length()-(" · № "+id).length();
       String title="f".repeat(boundary-1)+"🚀"+"f".repeat(256-ext.length()-boundary-1)+ext;
       JSONArray ar=new JSONArray();
       for(int j=id;j<=id+1;j++)
          ar.put(new JSONObject().put("id",j).put("length",512).put("path","Season"+j+"/"+title));
       var files=TorrentLocalApi.project(new JSONObject().put("hash",Audit525.A).put("file_stats",ar),Audit525.A).files;
       assert files.size()==2;
       for(var f:files){
          assert f.title.endsWith(ext+" · № "+f.index)&&f.title.length()<=256;
          assert java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(f.title);
          new PlaybackCommandStore.Media(PlaybackCommandStore.Kind.TORRENT,"selected",f.title,Set.of());
          n++;
       }
     }
   }
   System.out.println("UTF16 and extension preserved, display id and media constructor OK: "+n);
 }
}
