package dev.hck.homecinema;
import org.json.*;

public final class SearchResultsTest {
    static JSONObject row(String target,String title,long size,int seeds,String indexer){
        return new JSONObject().put("downloadUrl",target).put("title",title).put("size",size)
            .put("seeders",seeds).put("indexer",indexer);
    }
    public static void main(String[] args)throws Exception{
        SearchResults results=new SearchResults();
        String target="magnet:?xt=urn:btih:synthetic";
        results.add(row(target,"Sample 1080p",1000,2,"first"));
        results.add(row(target,"Sample 1080p",1000,20,"second"));
        results.add(row(target,"Sample 1080p",1000,1,"third"));
        results.add(row(target+"&tr=udp%3A%2F%2Fexample.invalid","Sample 1080p",1000,1,"tracker"));
        results.add(row(target,"Sample 2160p",1000,3,"title"));
        results.add(row(target,"Sample 1080p",500,4,"size"));
        results.add(row(target+"2","Sample 1080p",1000,8,"other"));
        JSONArray rows=results.rows();
        assert rows.length()==5:rows;
        assert results.duplicates()==2;
        assert rows.getJSONObject(0).getString("indexer").equals("second");
        assert rows.getJSONObject(0).getInt("seeders")==20;
        assert rows.getJSONObject(1).getString("indexer").equals("tracker");
        JSONArray metadata=new JSONArray()
            .put(row(target,"Sample",1000,1,"first").put("protocol","torrent"))
            .put(row(target,"Sample",1000,2,"second").put("protocol","torrent"))
            .put(row("https://never-fetch.example.org/","Remote",2000,5,"other").put("protocol","torrent"))
            .put(new JSONObject().put("protocol","torrent").put("infoHash","a".repeat(40)).put("private",true))
            .put(new JSONObject().put("protocol","torrent").put("infoHash","b".repeat(40)))
            .put(new JSONObject().put("protocol","torrent").put("magnetUrl",target+"&apikey=secret"));
        assert SearchResults.inlineCount(metadata)==0; // synthetic hash and untitled row are not phone choices
        metadata.put(row("magnet:?xt=urn:btih:"+"a".repeat(40),"Valid",100,1,"known").put("protocol","torrent"));
        assert SearchResults.inlineCount(metadata)==1;
        SearchResults many=new SearchResults();
        JSONArray raw=new JSONArray();
        for(int i=0;i<5000;i++){
            JSONObject r=row(target+(i%500),"Sample",1000,i,"fixture");
            raw.put(r);many.add(r);
        }
        assert many.rows().length()==500&&many.duplicates()==4500;
        System.out.printf("Exact duplicates: %d -> %d rows; %d -> %d JSON chars (synthetic fixture)%n",
            raw.length(),many.rows().length(),raw.toString().length(),many.rows().toString().length());
    }
}
