package dev.hck.homecinema;
public class Expiry525 {
 public static void main(String[] args) throws Exception {
   try(var f=new Audit525.Fixture("download",429)){
    f.fail=false; var q=f.run("before");
    assert q.continuation.remaining()==2;
    f.fail=true; var other=f.run("second");
    assert other.continuation==null && f.waitLeft()>100;
    int count=f.downloads.get();
    Thread.sleep(11000);
    var during=q.continuation.resume(f.base,"fixture-secret",()->true);
    System.out.println("after 11s: pending="+during.accounting.remaining()+" continuation="+(during.continuation!=null)+" server wait above 100s="+(f.waitLeft()>100));
    Thread.sleep(36000);
    try{q.continuation.resume(f.base,"fixture-secret",()->true);throw new AssertionError("expired queue allowed");}
    catch(ParserSearch.ApiError ok){assert q.continuation.remaining()==0&&f.waitLeft()>0&&f.downloads.get()==count;}
    System.out.println("after 47s: expired, 0 pending, no additional GET, active service pause");
   }
 }
}
