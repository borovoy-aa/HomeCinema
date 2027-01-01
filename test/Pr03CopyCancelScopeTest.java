package dev.hck.homecinema;

import java.io.*;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;

/** Deleting the received phone file is not a command to cancel a different,
 * still-authorized personal-media transfer. Explicit cancel remains global. */
public final class Pr03CopyCancelScopeTest {
    static final String ID="1".repeat(32),KEY="a".repeat(64);
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static void cancelReceipt(TvFileShare share)throws Exception{
        Method method;
        try{method=TvFileShare.class.getDeclaredMethod("cancelReceipt");}
        catch(NoSuchMethodException missing){throw new AssertionError("Receipt deletion has no scoped cancel; unrelated SAF offer can be cancelled",missing);}
        method.setAccessible(true);method.invoke(share);
    }
    static String ticket(TvFileShare share){return (String)share.offer(ID,KEY).get("ticket");}
    public static void main(String[] args)throws Exception{
        TvFileShare share=new TvFileShare();
        Pr03SafCopySourceTest.Content source=new Pr03SafCopySourceTest.Content();
        File folder=Files.createTempDirectory("pr03-saf-cancel").toFile(),receipt=new File(folder,"receipt.mp4");
        try{
            Files.write(receipt.toPath(),Pr03SafCopySourceTest.BYTES);
            check(share.issueCopy(ID,KEY,"fixture.mp4",source,()->true,()->true),"personal offer");
            String personalTicket=ticket(share);check(personalTicket!=null,"personal ticket");
            cancelReceipt(share);check(personalTicket.equals(ticket(share)),"receipt delete cancelled personal offer");
            AtomicBoolean aborted=new AtomicBoolean(false);
            TvFileShare.Open personal=share.open(ID,KEY,personalTicket,()->aborted.set(true));check(personal!=null,"personal active");
            check(personal.body.read(new byte[32768])>0,"initial bytes");
            cancelReceipt(share);check(!aborted.get()&&personal.body.read(new byte[32768])>0,"receipt delete interrupted personal stream");
            share.cancel();check(aborted.get(),"explicit cancel must close personal stream");

            check(share.issue(ID,KEY,receipt,()->true),"receipt offer");
            String receiptTicket=ticket(share);check(receiptTicket!=null,"receipt ticket");
            share.cancelPersonal();check(receiptTicket.equals(ticket(share)),"folder revoke cancelled receipt");
            aborted.set(false);
            TvFileShare.Open legacy=share.open(ID,KEY,receiptTicket,()->aborted.set(true));check(legacy!=null,"receipt active");
            check(legacy.body.read(new byte[32768])>0,"receipt bytes");
            share.cancelPersonal();check(!aborted.get()&&legacy.body.read(new byte[32768])>0,"folder revoke interrupted receipt");
            cancelReceipt(share);check(aborted.get(),"receipt delete must close active receipt transfer");
            check(share.offer(ID,KEY).isEmpty(),"no stale ticket after source-specific cancel");
            check(share.issue(ID,KEY,receipt,()->true),"receipt reoffer");
            cancelReceipt(share);check(share.offer(ID,KEY).isEmpty(),"receipt offer cancelled");
            System.out.println("PR03_CANCEL_SCOPE_PASS receipt and SAF offers/active streams isolated; explicit cancel retained");
        }finally{share.cancel();Files.deleteIfExists(receipt.toPath());Files.deleteIfExists(folder.toPath());}
    }
}
