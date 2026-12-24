package dev.hck.homecinema;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
class RuntimeZipTest{
    static byte[] zip(boolean bad)throws Exception{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(ZipOutputStream z=new ZipOutputStream(out)){
            for(String name:bad?new String[]{"../escape"}:new String[]{"Core.dll","Core.deps.json","Core.runtimeconfig.json","Shared.dll","base.conf","init.conf","LICENSE","SOURCE.txt","module/Online/plugin.js"}){
                z.putNextEntry(new ZipEntry(name));z.write(new byte[]{1});z.closeEntry();
            }
        }return out.toByteArray();
    }
    static String sha(byte[] b)throws Exception{
        StringBuilder s=new StringBuilder();for(byte v:MessageDigest.getInstance("SHA-256").digest(b))s.append(String.format(Locale.US,"%02x",v&255));return s.toString();
    }
    static void reject(byte[] b,String digest)throws Exception{
        Path dir=Files.createTempDirectory("runtime-zip");
        try{RuntimeZip.extract(new ByteArrayInputStream(b),dir,digest);throw new AssertionError("Accepted bad archive");}
        catch(IOException expected){}finally{GuestTar.remove(dir);}
    }
    public static void main(String[] args)throws Exception{
        byte[] b=zip(false);Path dir=Files.createTempDirectory("runtime-zip");
        try{RuntimeZip.extract(new ByteArrayInputStream(b),dir,sha(b));assert Files.isRegularFile(dir.resolve("module/Online/plugin.js"));}finally{GuestTar.remove(dir);}
        reject(b,"0".repeat(64));byte[] bad=zip(true);reject(bad,sha(bad));
        System.out.println("Online bundle: digest, complete files and traversal rejection verified");
    }
}
