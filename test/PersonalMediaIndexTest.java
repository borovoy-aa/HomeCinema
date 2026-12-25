package dev.hck.homecinema;
import java.util.*;
public final class PersonalMediaIndexTest {
    public static void main(String[] args){
        String root="primary:Movies";
        assert PersonalMediaIndex.directChild(root,"primary:Movies/clip.mp4");
        assert PersonalMediaIndex.directChild("ABCD:","ABCD:movie.mkv");
        for(String bad:Arrays.asList("primary:MoviesOther/clip.mp4","primary:Movies/sub/clip.mp4","primary:Movies/../clip.mp4",
            "primary:Movies/..","primary:Movies/","primary:Movies","foreign:Movies/clip.mp4"))
            assert !PersonalMediaIndex.directChild(root,bad):bad;
        assert PersonalMediaIndex.allowed("video/mp4")&&PersonalMediaIndex.allowed("video/x-matroska");
        assert PersonalMediaIndex.allowed("audio/flac")&&PersonalMediaIndex.allowed("image/jpeg");
        for(String bad:Arrays.asList("audio/x-mpegurl","application/vnd.apple.mpegurl","image/svg+xml","text/html","application/octet-stream","video/anything"))
            assert !PersonalMediaIndex.allowed(bad):bad;
        PersonalMediaIndex index=new PersonalMediaIndex();
        index.accept(root,root+"/z.mp4","z.mp4","video/mp4",100);
        index.accept(root,root+"/A.jpg","A.jpg","image/jpeg",-1);
        index.accept(root,root+"/z.mp4","duplicate","video/mp4",9);
        index.accept(root,root+"/folder","folder","vnd.android.document/directory",0);
        index.accept(root,root+"/sub/file","nested","video/mp4",5);
        index.accept(root,root+"/bad","bad","audio/x-mpegurl",5);
        List<PersonalMediaIndex.Entry> rows=index.sorted();
        assert rows.size()==2&&rows.get(0).name.equals("A.jpg")&&rows.get(0).bytes==-1;
        assert rows.get(1).bytes==100&&index.folders==1&&index.scanned==6;
        assert PersonalMediaIndex.name("a\u202E\nb").equals("a\uFFFD\uFFFDb");
        String emoji=PersonalMediaIndex.name("😀".repeat(200));assert emoji.codePointCount(0,emoji.length())==160;
        while(index.hasCapacity())index.accept(root,root+"/file"+index.scanned,"file","video/mp4",1);
        assert index.scanned==250&&!index.truncated;
        index.accept(root,root+"/over","over","video/mp4",1);
        assert index.scanned==250&&index.truncated&&index.sorted().size()<=250;
        System.out.println("Personal media index: local direct children only, strict MIME, sanitized names, sorted/deduplicated bounded rows");
    }
}
