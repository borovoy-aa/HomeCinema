package dev.hck.homecinema;

// SPDX-License-Identifier: GPL-3.0-or-later
// Android setsid handling based on HomeDroid Setsid.kt / Supervisor.kt v2.0.0.
import android.system.Os;
import java.io.*;
import java.util.*;
import java.util.regex.*;
import java.util.concurrent.TimeUnit;

final class OwnedProcess {
    private static volatile Boolean waitSupported;
    final java.lang.Process process;
    final int group;
    private final java.util.concurrent.atomic.AtomicBoolean cleaned=new java.util.concurrent.atomic.AtomicBoolean();
    private static synchronized boolean waitFlag(){
        if(waitSupported!=null)return waitSupported;
        try{
            java.lang.Process p=new ProcessBuilder("/system/bin/setsid","-w","/system/bin/true").redirectErrorStream(true).start();
            waitSupported=p.waitFor(2,TimeUnit.SECONDS)&&p.exitValue()==0;
            if(p.isAlive())p.destroyForcibly();
        }catch(Exception e){waitSupported=false;}
        return waitSupported;
    }
    OwnedProcess(List<String> cmd, Map<String,String> env,File dir,File output)throws IOException {
        List<String> args=new ArrayList<>(Arrays.asList("/system/bin/setsid"));
        if(waitFlag())args.add("-w");
        args.addAll(cmd);
        ProcessBuilder pb=new ProcessBuilder(args).directory(dir).redirectErrorStream(true);
        // A null output is a bounded diagnostic pipe; existing service callers
        // continue to redirect to their private log/file. Caller owns the pipe.
        if(output!=null)pb.redirectOutput(output);
        pb.environment().putAll(env);
        process=pb.start();
        try{process.getOutputStream().close();}catch(IOException ignored){}
        group=groupOf(process);
    }
    private static int[] stat(int pid){
        try{
            String s=new String(java.nio.file.Files.readAllBytes(new File("/proc/"+pid+"/stat").toPath()),java.nio.charset.StandardCharsets.UTF_8);
            String[] f=s.substring(s.lastIndexOf(')')+1).trim().split("\\s+");
            return new int[]{Integer.parseInt(f[1]),Integer.parseInt(f[2]),Integer.parseInt(f[3])};
        }catch(Exception e){return null;}
    }
    private static int groupOf(java.lang.Process p){
        Matcher m=Pattern.compile("pid=(\\d+)").matcher(p.toString());
        if(!m.find())return 0;
        int pid=Integer.parseInt(m.group(1));long until=System.nanoTime()+1000000000L;
        do{
            int[] s=stat(pid);if(s!=null&&s[1]==pid&&s[2]==pid)return pid;
            File[] files=new File("/proc").listFiles();
            if(files!=null)for(File f:files)try{
                int child=Integer.parseInt(f.getName());int[] cs=stat(child);
                if(cs!=null&&cs[0]==pid&&cs[1]==child&&cs[2]==child)return child;
            }catch(NumberFormatException ignored){}
            if(!p.isAlive())break;
            try{Thread.sleep(20);}catch(InterruptedException e){Thread.currentThread().interrupt();break;}
        }while(System.nanoTime()<until);
        return 0; // never signal an unverified process group
    }
    private void signal(int sig){
        if(group>0)try{Os.kill(-group,sig);}catch(Exception ignored){}
    }
    boolean alive(){return process.isAlive();}
    void stop(){
        if(!cleaned.compareAndSet(false,true))return;
        signal(15);process.destroy();
        try{process.waitFor(600,TimeUnit.MILLISECONDS);}catch(InterruptedException ignored){}
        signal(9);
        if(process.isAlive())process.destroyForcibly();
    }
}
