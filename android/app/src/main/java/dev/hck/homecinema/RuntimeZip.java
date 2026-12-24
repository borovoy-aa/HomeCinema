package dev.hck.homecinema;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

// Extract bundled, pinned runtime data only; zip entries may never leave a fresh stage.
final class RuntimeZip {
    static final long LIMIT=256L*1024*1024;
    static void extract(InputStream input,Path stage,String sha)throws Exception{
        if(!sha.matches("[0-9a-f]{64}"))throw new IOException("Invalid digest");
        if(!Files.isDirectory(stage)||Files.isSymbolicLink(stage))throw new IOException("Invalid stage");
        Path archive=stage.resolve(".runtime.zip");
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        byte[] buf=new byte[32768];long total=0;
        try{
            try(InputStream in=input;OutputStream out=Files.newOutputStream(archive,StandardOpenOption.CREATE_NEW)){
                for(int n;(n=in.read(buf))!=-1;){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                    total+=n;if(total>LIMIT)throw new IOException("Archive too large");
                    digest.update(buf,0,n);out.write(buf,0,n);
                }
            }
            StringBuilder hex=new StringBuilder();
            for(byte b:digest.digest())hex.append(String.format(Locale.US,"%02x",b&255));
            if(!sha.equals(hex.toString()))throw new IOException("Checksum mismatch");
            Set<Path> seen=new HashSet<>();total=0;
            try(ZipInputStream zip=new ZipInputStream(Files.newInputStream(archive))){
                for(ZipEntry e;(e=zip.getNextEntry())!=null;){
                    String name=e.getName();
                    if(name.isEmpty()||name.startsWith("/")||name.contains("\\")||name.contains(":")||Arrays.asList(name.split("/")).contains(".."))throw new IOException("Invalid path");
                    Path path=stage.resolve(name).normalize();
                    if(!path.startsWith(stage)||path.equals(stage)||path.equals(archive)||!seen.add(path)||seen.size()>12000)throw new IOException("Invalid entry");
                    if(e.isDirectory())Files.createDirectories(path);
                    else{
                        Files.createDirectories(path.getParent());
                        try(OutputStream out=Files.newOutputStream(path,StandardOpenOption.CREATE_NEW)){
                            for(int n;(n=zip.read(buf))!=-1;){
                                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                                total+=n;if(total>LIMIT)throw new IOException("Expanded archive too large");
                                out.write(buf,0,n);
                            }
                        }
                    }
                    zip.closeEntry();
                }
            }
            for(String name:new String[]{"Core.dll","Core.deps.json","Core.runtimeconfig.json","Shared.dll","base.conf","init.conf","LICENSE","SOURCE.txt"})
                if(!Files.isRegularFile(stage.resolve(name)))throw new IOException("Missing runtime file");
        }finally{Files.deleteIfExists(archive);}
    }
}
