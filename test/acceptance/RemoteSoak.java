package dev.hck.homecinema;
import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Real TV input via ADB CLI adapter; exercises actual TvRemoteSession.
 * This is not a measurement of Android TCP ADB or browser PanelRemote. */
public class RemoteSoak {
    static long now(){return System.nanoTime()/1000000;}
    static int adb(String... args)throws Exception{
        List<String> cmd=new ArrayList<>(List.of("adb"));cmd.addAll(List.of(args));
        Process p=new ProcessBuilder(cmd).redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        if(!p.waitFor(7,TimeUnit.SECONDS)){p.destroyForcibly();throw new IOException("ADB timed out");}
        if(p.exitValue()!=0)throw new IOException("ADB failed");
        return 0;
    }
    static class Link implements TvRemoteSession.Link<Integer>{
        boolean live;
        public void connect()throws Exception{adb("get-state");live=true;}
        public boolean ready(){return live;}
        public void press(Integer k)throws Exception{adb("shell","input","keyevent",k.toString());}
        public void close(){live=false;}
    }
    public static void main(String[] args)throws Exception{
        var s=new TvRemoteSession<String,Integer>(Objects::equals,RemoteSoak::now,TvRemoteSession::closeQuietly);
        String token="first",route="route1";s.begin(token,route);
        BufferedReader in=new BufferedReader(new InputStreamReader(System.in));String line;
        int n=0,epoch=1;
        while((line=in.readLine())!=null){
            if(line.equals("quit"))break;
            if(line.equals("reconnect")){
                String old=token,oldRoute=route; s.end(token);
                token="epoch"+(++epoch);route="route"+epoch;s.begin(token,route);
                try {s.send(old,oldRoute,20,()->{throw new AssertionError("old route opened");},()->true);
                    throw new AssertionError("stale dispatch allowed");}
                catch(IOException expected){}
                System.out.println("reconnected "+epoch);System.out.flush();continue;
            }
            int k=Integer.parseInt(line);if(k!=19&&k!=20&&k!=21&&k!=22)throw new IllegalArgumentException("Only local DPAD");
            var r=s.send(token,route,k,Link::new,()->true);
            if(!Boolean.TRUE.equals(r.get("sent")))throw new AssertionError("no dispatch ACK");
            System.out.printf("ack %d %d %s %s %s%n",++n,k,r.get("elapsedMs"),r.get("connectMs"),r.get("warm"));System.out.flush();
        }
        s.endAll();
    }
}
