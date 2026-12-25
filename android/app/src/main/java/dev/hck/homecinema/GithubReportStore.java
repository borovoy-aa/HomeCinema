package dev.hck.homecinema;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** Separate no-backup storage; Android Keystore key never exported. */
final class GithubReportStore {
    private static final String ALIAS="node01-github-report-v1";
    private static final byte[] AAD=GithubReport.ISSUE.getBytes(StandardCharsets.UTF_8);
    private final File file;
    GithubReportStore(Context c){file=new File(c.getNoBackupFilesDir(),"github-report.v1");}
    boolean configured(){return file.isFile();}
    private KeyStore store()throws Exception{KeyStore s=KeyStore.getInstance("AndroidKeyStore");s.load(null);return s;}
    synchronized void save(String token)throws Exception{
        if(!GithubReport.tokenFormat(token))throw new IOException("Invalid token");
        KeyStore s=store();
        if(!s.containsAlias(ALIAS)){
            KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setRandomizedEncryptionRequired(true).build());g.generateKey();
        }
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,s.getKey(ALIAS,null));cipher.updateAAD(AAD);
        byte[] bytes=token.getBytes(StandardCharsets.UTF_8);
        File tmp=new File(file.getParentFile(),file.getName()+".tmp");
        try{
            byte[] encrypted=cipher.doFinal(bytes),iv=cipher.getIV();
            if(iv.length!=12)throw new IOException();
            try(FileOutputStream out=new FileOutputStream(tmp)){out.write(iv);out.write(encrypted);out.getFD().sync();}
            Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING);
        }finally{Arrays.fill(bytes,(byte)0);tmp.delete();}
    }
    synchronized String read()throws Exception{
        if(!file.isFile()||file.length()<29||file.length()>1024)throw new IOException();
        byte[] input=Files.readAllBytes(file.toPath());
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,store().getKey(ALIAS,null),new GCMParameterSpec(128,Arrays.copyOf(input,12)));cipher.updateAAD(AAD);
        byte[] decoded=cipher.doFinal(input,12,input.length-12);
        try{String token=new String(decoded,StandardCharsets.UTF_8);if(!GithubReport.tokenFormat(token))throw new IOException();return token;}
        finally{Arrays.fill(decoded,(byte)0);}
    }
    synchronized void clear()throws Exception{
        KeyStore s=store();if(s.containsAlias(ALIAS))s.deleteEntry(ALIAS);
        Files.deleteIfExists(file.toPath());Files.deleteIfExists(new File(file.getParentFile(),file.getName()+".tmp").toPath());
    }
}
