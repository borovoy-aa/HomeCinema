package dev.hck.tv;
import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class CallerTest extends Instrumentation {
    private Bundle args;
    public static class VisibleActivity extends Activity {
        static final CountDownLatch returned=new CountDownLatch(1);
        static volatile int code;
        @Override protected void onActivityResult(int request,int result,Intent data){
            if(request==73){code=result;returned.countDown();}
            super.onActivityResult(request,result,data);
        }
    }
    @Override public void onCreate(Bundle b){args=b;start();}
    private static void require(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private void test()throws Exception{
        Context c=getTargetContext();
        String mode=args.getString("mode");
        AirplayControl.Availability checked=AirplayControl.check(c);
        if(!"good".equals(mode)){
            require(checked!=AirplayControl.Availability.READY,"untrusted/missing check");
            require(AirplayControl.status(c).availability!=AirplayControl.Availability.READY,"untrusted/missing status");
            require(AirplayControl.stop(c).availability!=AirplayControl.Availability.READY,"untrusted/missing stop");
            if(!"missing".equals(mode)){
                boolean denied=false;
                try{c.getContentResolver().call(Uri.parse("content://dev.hck.airplay.control.v1"),"status","1",null);}
                catch(SecurityException ex){denied=true;}
                require(denied,"raw provider rejects");
            }
            return;
        }
        require(checked==AirplayControl.Availability.READY,"signed check");
        require(AirplayControl.status(c).state==AirplayControl.STOPPED,"initial status");
        require(AirplayControl.stop(c).ack==1,"already stopped");
        Bundle invalid=new Bundle();invalid.putString("v","1");
        require(AirplayControl.decode(invalid,false).availability==AirplayControl.Availability.INVALID,"malformed bundle");
        boolean denied=false;
        try{c.getContentResolver().call(Uri.parse("content://dev.hck.airplay.control.v1"),"start","1",null);}
        catch(IllegalArgumentException e){denied=true;}
        require(denied,"no remote start method");
        denied=false;
        try{c.getContentResolver().call(Uri.parse("content://dev.hck.airplay.control.v1"),"status","1",new Bundle());}
        catch(IllegalArgumentException e){denied=true;}
        require(denied,"no arguments");
        Intent launch=new Intent().setComponent(new ComponentName(c.getPackageName(),VisibleActivity.class.getName()))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        VisibleActivity a=(VisibleActivity)startActivitySync(launch);
        runOnMainSync(()->require(AirplayControl.open(a,73)==AirplayControl.Availability.READY,"explicit open"));
        require(VisibleActivity.returned.await(12,TimeUnit.SECONDS),"result timeout");
        require(VisibleActivity.code==Activity.RESULT_OK,"OS authenticated caller on explicit open");
        runOnMainSync(a::finish);
        require(AirplayControl.status(c).state==AirplayControl.STOPPED,"open does not start");
    }
    @Override public void onStart(){
        Bundle out=new Bundle();
        try{test();out.putString("stream","\nAIRPLAY_IPC_PASS\n");finish(Activity.RESULT_OK,out);}
        catch(Throwable e){out.putString("stream","\nAIRPLAY_IPC_FAIL "+e+"\n");finish(Activity.RESULT_CANCELED,out);}
    }
}
