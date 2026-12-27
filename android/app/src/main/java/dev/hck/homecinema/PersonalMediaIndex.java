package dev.hck.homecinema;

import java.util.*;

/** Bounded in-memory projection of one selected local folder. No I/O. */
final class PersonalMediaIndex {
    static final int MAX_SCAN=250,MAX_NAME=160;
    private static final Set<String> TYPES=Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "video/mp4","video/x-matroska","video/webm","video/quicktime","video/x-msvideo","video/mpeg","video/mp2t",
        "audio/mpeg","audio/mp4","audio/aac","audio/flac","audio/ogg","audio/wav","audio/x-wav","audio/x-flac","audio/webm","audio/opus",
        "image/jpeg","image/png","image/webp","image/gif","image/heic","image/heif","image/bmp","image/avif"
    )));
    static boolean allowed(String mime){return mime!=null&&TYPES.contains(mime);}
    /** DocumentsContract IDs remain native-only. Direct child of selected tree;
     * neither an unrelated root nor a nested/path traversal key is accepted. */
    static boolean directChild(String root,String child){
        if(root==null||child==null||root.length()>1024||child.length()>2048)return false;
        String prefix=root.endsWith(":")||root.endsWith("/")?root:root+"/";
        if(!child.startsWith(prefix))return false;
        String tail=child.substring(prefix.length());
        return !tail.isEmpty()&&!tail.equals(".")&&!tail.equals("..")&&tail.indexOf('/')<0&&tail.indexOf('\0')<0;
    }
    static String name(String input){
        if(input==null||input.isEmpty())return "Без имени";
        StringBuilder out=new StringBuilder();
        for(int i=0,count=0;i<input.length()&&count<MAX_NAME;count++){
            int cp=input.codePointAt(i);i+=Character.charCount(cp);
            int type=Character.getType(cp);
            out.appendCodePoint(Character.isISOControl(cp)||type==Character.FORMAT||type==Character.SURROGATE?0xfffd:cp);
        }
        return out.toString();
    }
    static final class Entry {
        final String document,name,mime;
        final long bytes,modified;
        Entry(String document,String name,String mime,long bytes,long modified){this.document=document;this.name=name(name);this.mime=mime;this.bytes=bytes<0?-1:bytes;this.modified=modified;}
        Entry(String document,String name,String mime,long bytes){this(document,name,mime,bytes,-1);}
    }
    private final List<Entry> entries=new ArrayList<>();
    private final Set<String> seen=new HashSet<>();
    int scanned,folders;
    boolean truncated;
    boolean hasCapacity(){return scanned<MAX_SCAN;}
    void accept(String root,String document,String display,String mime,long size){accept(root,document,display,mime,size,-1);}
    void accept(String root,String document,String display,String mime,long size,long modified){
        if(!hasCapacity()){truncated=true;return;}
        scanned++;
        if(!directChild(root,document)||!seen.add(document))return;
        if("vnd.android.document/directory".equals(mime)){folders++;return;}
        if(allowed(mime))entries.add(new Entry(document,display,mime,size,modified));
    }
    List<Entry> sorted(){
        ArrayList<Entry> result=new ArrayList<>(entries);
        result.sort(Comparator.comparing((Entry e)->e.name,String.CASE_INSENSITIVE_ORDER));
        return Collections.unmodifiableList(result);
    }
}
