package dev.hck.homecinema;

// SPDX-License-Identifier: GPL-3.0-or-later
// Adapted to Java from HomeDroid Tar.kt (v2.0.0, ba756391), copyright its contributors.
// Only the verified Alpine minirootfs is extracted here; no OCI whiteouts or host mounts.
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class GuestTar {
    private static final LinkOption NOFOLLOW = LinkOption.NOFOLLOW_LINKS;
    private static final long LIMIT = 128L * 1024 * 1024;
    private final Path root;
    private final byte[] copyBuffer=new byte[32768];
    GuestTar(Path root) throws IOException {
        Files.createDirectories(root);
        this.root = root.toRealPath();
    }
    void extract(InputStream in) throws IOException {
        byte[] header = new byte[512];
        long total=0;
        String longName=null,longLink=null;
        Map<String,String> pax=Collections.emptyMap();
        for(int entries=0;entries<30000;entries++){
            exact(in,header);
            boolean end=true;
            for(byte b:header)if(b!=0){end=false;break;}
            if(end)return;
            long size=number(header,124,12);
            if(size<0 || size>LIMIT || (total+=size)>LIMIT)throw new IOException("Rootfs too large");
            char type=(char)header[156];
            if(type=='L'||type=='K'||type=='x'||type=='g'){
                if(size>1048576)throw new IOException("Tar metadata too large");
                byte[] data=new byte[(int)size];exact(in,data);padding(in,size);
                if(type=='L')longName=str(data,0,data.length);
                if(type=='K')longLink=str(data,0,data.length);
                if(type=='x')pax=pax(data);
                continue;
            }
            String prefix=str(header,345,155);
            String name=pax.getOrDefault("path",longName!=null?longName:(prefix.isEmpty()?"":prefix+"/")+str(header,0,100));
            String link=pax.getOrDefault("linkpath",longLink!=null?longLink:str(header,157,100));
            longName=longLink=null;pax=Collections.emptyMap();
            int mode=(int)number(header,100,8)&0777;
            Path relative=Paths.get(name).normalize();
            if(relative.isAbsolute()||relative.startsWith(".."))throw new IOException("Unsafe tar path");
            if(relative.toString().isEmpty()||relative.toString().equals(".")){copy(in,null,size);padding(in,size);continue;}
            Path target=resolve(relative,false);
            if(type=='5'){
                if(!Files.isDirectory(target,NOFOLLOW)){remove(target);Files.createDirectories(target);}
                chmod(target,mode|0700);
            }else if(type=='2'){
                remove(target);Files.createDirectories(target.getParent());
                Files.createSymbolicLink(target,Paths.get(link));
            }else if(type=='1'){
                Path from=resolve(Paths.get(link),true);
                if(!Files.isRegularFile(from,NOFOLLOW))throw new IOException("Missing hardlink target");
                remove(target);Files.createDirectories(target.getParent());Files.copy(from,target);chmod(target,mode|0600);
            }else if(type=='0'||type==0||type=='7'){
                remove(target);Files.createDirectories(target.getParent());
                try(OutputStream out=Files.newOutputStream(target,StandardOpenOption.CREATE_NEW)){copy(in,out,size);}
                padding(in,size);chmod(target,mode|0600);continue;
            }
            copy(in,null,size);padding(in,size);
        }
        throw new IOException("Too many rootfs entries");
    }
    // Like HomeDroid, follow archive symlinks in the guest namespace only.
    private Path resolve(Path guest,boolean lastLink)throws IOException{
        ArrayDeque<String> remaining=new ArrayDeque<>();
        for(Path p:guest)remaining.add(p.toString());
        Path current=root;int hops=0;
        while(!remaining.isEmpty()){
            String segment=remaining.removeFirst();
            if(segment.equals(".")||segment.isEmpty())continue;
            if(segment.equals("..")){if(!current.equals(root))current=current.getParent();continue;}
            Path candidate=current.resolve(segment);
            if(Files.isSymbolicLink(candidate)&&(!remaining.isEmpty()||lastLink)){
                if(++hops>40)throw new IOException("Rootfs symlink loop");
                Path link=Files.readSymbolicLink(candidate);
                if(link.isAbsolute())current=root;
                ArrayList<String> parts=new ArrayList<>();for(Path p:link)parts.add(p.toString());
                for(int i=parts.size()-1;i>=0;i--)remaining.addFirst(parts.get(i));
            }else current=candidate;
        }
        if(!current.startsWith(root))throw new IOException("Unsafe rootfs path");
        return current;
    }
    static void remove(Path p)throws IOException{
        if(Files.isDirectory(p,NOFOLLOW)){
            chmod(p,0700);
            try(DirectoryStream<Path> children=Files.newDirectoryStream(p)){for(Path child:children)remove(child);}
        }
        Files.deleteIfExists(p);
    }
    private static void chmod(Path p,int mode)throws IOException{
        PosixFilePermission[] bits=PosixFilePermission.values();
        Set<PosixFilePermission> perms=EnumSet.noneOf(PosixFilePermission.class);
        for(int i=0;i<9;i++)if((mode&(1<<(8-i)))!=0)perms.add(bits[i]);
        Files.setPosixFilePermissions(p,perms);
    }
    private static String str(byte[] b,int at,int len){
        int end=at;while(end<at+len&&b[end]!=0)end++;
        return new String(b,at,end-at,StandardCharsets.UTF_8);
    }
    private static long number(byte[] b,int at,int len)throws IOException{
        if((b[at]&128)!=0)throw new IOException("Unsupported large tar field");
        String v=str(b,at,len).trim();
        try{return v.isEmpty()?0:Long.parseLong(v,8);}catch(NumberFormatException e){throw new IOException("Bad tar field");}
    }
    private static Map<String,String> pax(byte[] b)throws IOException{
        Map<String,String> fields=new HashMap<>();
        for(int i=0;i<b.length;){
            int sp=i;while(sp<b.length&&b[sp]!=' ')sp++;
            if(sp==b.length)throw new IOException("Bad PAX");
            int n;try{n=Integer.parseInt(new String(b,i,sp-i,StandardCharsets.US_ASCII));}catch(Exception e){throw new IOException("Bad PAX");}
            if(n<=sp-i+2||n>b.length-i)throw new IOException("Bad PAX length");
            String v=new String(b,sp+1,i+n-sp-2,StandardCharsets.UTF_8);
            int eq=v.indexOf('=');if(eq>0)fields.put(v.substring(0,eq),v.substring(eq+1));i+=n;
        }
        return fields;
    }
    private static void checkCancelled()throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Rootfs extraction interrupted");
    }
    private static void exact(InputStream in,byte[] b)throws IOException{
        int off=0;
        while(off<b.length){
            checkCancelled();
            int n=in.read(b,off,b.length-off);
            if(n<0)throw new EOFException("Incomplete rootfs");
            off+=n;
        }
    }
    private void copy(InputStream in,OutputStream out,long size)throws IOException{
        while(size>0){
            checkCancelled();
            int n=in.read(copyBuffer,0,(int)Math.min(size,copyBuffer.length));
            if(n<0)throw new EOFException("Incomplete rootfs");
            if(out!=null)out.write(copyBuffer,0,n);
            size-=n;
        }
    }
    private void padding(InputStream in,long size)throws IOException{copy(in,null,(512-size%512)%512);}
}
