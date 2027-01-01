package dev.hck.homecinema;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Production lease and reply parser + real ADB CLI on one disposable AVD.
 * No claim that adb CLI timings equal the phone's libadb handshake/Flutter latency. */
public final class RemoteTrials {
    final String avd;
    int sequence;
    RemoteTrials(String avd){if(!avd.matches("emulator-[0-9]+"))throw new IllegalArgumentException();this.avd=avd;}
    static long now(){return System.nanoTime()/1000000;}
    AdbWire.Reply shell(String cmd)throws Exception{
        String mark="__NODE01_TRIAL_"+(++sequence);
        Process p=new ProcessBuilder("adb","-s",avd,"shell",AdbWire.command(cmd,mark)).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try{
            if(!p.waitFor(8,TimeUnit.SECONDS)){throw new IOException("bounded ADB command timeout; will not repeat");}
            if(p.exitValue()!=0)throw new IOException("ADB exit "+p.exitValue());
            try(InputStream in=p.getInputStream()){return AdbWire.shell(in,mark,65536);}
        }finally{p.destroyForcibly();}
    }
    final class Link implements TvRemoteSession.Link<Integer>{
        boolean live,fast;
        public void connect()throws Exception{AdbWire.Reply p=shell("cmd input help");fast=RemoteInput.supports(p.status,p.text);live=true;}
        public boolean ready(){return live;}
        public void close(){live=false;}
        public void press(Integer k)throws Exception{
            if(k!=19&&k!=20)throw new IllegalArgumentException();
            AdbWire.Reply r=shell(RemoteInput.command("input keyevent "+k,fast));
            if(!RemoteInput.accepted(r.status,r.text))throw new IOException("key outcome unknown; no replay");
        }
    }
    void run()throws Exception{
        TvRemoteSession<String,Integer> s=new TvRemoteSession<>(Objects::equals,RemoteTrials::now,TvRemoteSession::closeQuietly);
        int epoch=0;String token="lease0";
        s.begin(token,avd);
        try(BufferedReader in=new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8))){
            String ln;while((ln=in.readLine())!=null){
                if(ln.equals("quit"))break;
                if(ln.equals("reconnect")){
                    String old=token;s.end(old);token="lease"+(++epoch);s.begin(token,avd);
                    try{s.send(old,avd,19,()->{throw new AssertionError("stale lease connected");},()->true);throw new AssertionError("stale lease accepted");}
                    catch(IOException expected){}
                    System.out.println("reconnected "+epoch);System.out.flush();continue;
                }
                int key=Integer.parseInt(ln);
                Map<String,Object> r=s.send(token,avd,key,Link::new,()->true);
                if(!Boolean.TRUE.equals(r.get("sent")))throw new AssertionError("missing ACK");
                System.out.printf("ack %d %s %s %s %s%n",key,r.get("warm"),r.get("connectMs"),r.get("commandMs"),r.get("elapsedMs"));System.out.flush();
            }
        }finally{s.endAll();}
    }
    public static void main(String[] args)throws Exception{new RemoteTrials(args[0]).run();}
}
