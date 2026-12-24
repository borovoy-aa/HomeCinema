package dev.hck.homecinema;
import java.io.IOException;
import java.util.*;

/** Fake TV transaction: no ADB, no device changes. The Rust parser is real in JNI mode. */
public final class TvChangeTest {
    static final String PKG="com.google.android.youtube.tvmusic", KEY="a".repeat(64);
    static class Mem implements TvChange.Store{
        String value="";boolean fail;
        public String read(){return value;}
        public void write(String v)throws IOException{if(fail)throw new IOException("disk");value=v;}
    }
    static class Tv implements TvChange.Link{
        int state;String serial="TVABC123456";boolean failAfterDisable,bad;
        final Mem journal;final List<String> mutations=new ArrayList<>();
        Tv(Mem journal,int state){this.journal=journal;this.state=state;}
        public String shell(String cmd)throws Exception{
            if(cmd.startsWith("pm ")){
                assert !journal.value.isEmpty();
                mutations.add(cmd);
                if(cmd.equals(TvChange.disableCommand(PKG))){
                    assert journal.value.endsWith("|planned");
                    state=3;if(failAfterDisable)throw new IOException("connection interrupted");
                }else if(cmd.equals(TvChange.restoreCommand(PKG,0)))state=0;
                else if(cmd.equals(TvChange.restoreCommand(PKG,1)))state=1;
                else throw new AssertionError("Unexpected command: "+cmd);
                return "ok";
            }
            assert cmd.equals(TvChange.script(PKG));
            return "NODE01_PACKAGE\n"+PKG+"\nNODE01_CURRENT\n0\nNODE01_BRAND\nTCL\nNODE01_DEVICE\nBeyondTV4\nNODE01_SDK\n30\n"+
                "NODE01_SERIAL\n"+serial+"\nNODE01_FINGERPRINT\nTCL/fixture/device:11/RP1A.200622.001/release-keys\nNODE01_DREAM\nnull\n"+
                "NODE01_CORE\npackage:com.android.vending\npackage:com.google.android.gms\nNODE01_SYSTEM\npackage:"+PKG+"\nNODE01_ENABLED\n"+
                (state==3?"":"package:"+PKG+"\n")+"NODE01_LIST_OK\nNODE01_HOME\ncom.google.android.apps.tv.launcherx/.Home\nNODE01_HOME_OK\nNODE01_DUMP\n"+
                "Package ["+PKG+"] (abc):\nuserId=10015\npkgFlags=[ SYSTEM "+(bad?"PERSISTENT":"HAS_CODE")+" ]\n"+
                "User 0: installed=true hidden=false suspended=false enabled="+state+"\nNODE01_DUMP_OK\nNODE01_END\n";
        }
    }
    static Map<String,Object> call(Tv tv,Mem mem,String action,String proof,long time,boolean nativeEnabled)throws Exception{
        return TvChange.execute(tv,mem,KEY,action,PKG,proof,nativeEnabled,time,s->{});
    }
    interface Attempt{void run()throws Exception;}
    static void blocked(Attempt a)throws Exception{
        try{a.run();throw new AssertionError("must fail closed");}catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        Mem journal=new Mem();Tv tv=new Tv(journal,0);
        assert TvChange.check(tv.shell(TvChange.script(PKG)),false)==-1;
        if(args.length==0){blocked(()->call(tv,journal,TvChange.PREPARE,null,1000,true));assert tv.mutations.isEmpty();return;}
        for(int state: new int[]{0,1}){
            Mem m=new Mem();Tv t=new Tv(m,state);
            String proof=(String)call(t,m,TvChange.PREPARE,null,1000,true).get("permit");
            assert m.value.isEmpty()&&t.mutations.isEmpty();
            blocked(()->call(t,m,TvChange.APPLY,proof,181001,true));
            t.bad=true;blocked(()->call(t,m,TvChange.APPLY,proof,2000,true));t.bad=false;
            t.serial="TVOTHER123";blocked(()->call(t,m,TvChange.APPLY,proof,2000,true));t.serial="TVABC123456";
            m.fail=true;blocked(()->call(t,m,TvChange.APPLY,proof,2000,true));m.fail=false;
            assert t.mutations.isEmpty();
            assert call(t,m,TvChange.APPLY,proof,2000,true).get("phase").equals("disabled");
            assert t.state==3&&t.mutations.size()==1;
            blocked(()->call(t,m,TvChange.PREPARE,null,2200,true));
            t.serial="TVOTHER123";blocked(()->call(t,m,TvChange.RESTORE,null,3000,true));t.serial="TVABC123456";
            assert call(t,m,TvChange.RESTORE,null,3000,true).get("phase").equals("restored");
            assert t.state==state&&t.mutations.get(1).equals(TvChange.restoreCommand(PKG,state));
        }
        String proof=(String)call(tv,journal,TvChange.PREPARE,null,1000,true).get("permit");
        tv.failAfterDisable=true;blocked(()->call(tv,journal,TvChange.APPLY,proof,2000,true));
        assert tv.state==3&&TvChange.history(journal).get("phase").equals("planned");
        assert call(tv,journal,TvChange.RESTORE,null,3000,true).get("phase").equals("restored");
        assert tv.state==0;
        boolean unsafe=false;try{TvChange.disableCommand("com.android.systemui");}catch(IllegalArgumentException expected){unsafe=true;}assert unsafe;
        System.out.println("TV change: Rust gate, confirmation proof, journal before command, interrupted mutation recovery, exact DEFAULT/ENABLED restoration");
    }
}
