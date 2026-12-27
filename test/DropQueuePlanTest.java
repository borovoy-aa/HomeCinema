package dev.hck.homecinema;
import java.util.*;
final class DropQueuePlanTest {
    static DropQueuePlan.Entry entry(String s,long n){return new DropQueuePlan.Entry(s,NodeDrop.mime(s),n);}
    public static void main(String[] args){
        long[] t={0},free={DropQueuePlan.MAX_BYTES+DropQueuePlan.RESERVE};
        long big=3L*1024*1024*1024;
        String hash="a".repeat(64);
        DropQueuePlan plan=new DropQueuePlan("browser-a",List.of(entry("photo.png",128),entry("video.mp4",big)),()->t[0],()->free[0]);
        assert plan.bytes==big+128;
        assert plan.prepare("browser-a",0,"photo.png","image/png",128,hash)==null;
        assert !plan.approve("other",true)&&!plan.approve(plan.id,false);
        assert plan.approve(plan.id,true)&&!plan.approve(plan.id,true);
        assert plan.prepare("browser-b",0,"photo.png","image/png",128,hash)==null;
        assert plan.prepare("browser-a",0,"photo.png","image/png",129,hash)==null;
        assert plan.prepare("browser-a",1,"video.mp4","video/mp4",big,hash)==null;
        var first=plan.prepare("browser-a",0,"photo.png","image/png",128,hash);
        assert first!=null&&plan.claim("browser-b",first.token,128)==null;
        assert plan.claim("browser-a",first.token,129)==null;
        assert plan.claim("browser-a",first.token,128)==first;
        assert plan.claim("browser-a",first.token,128)==null;
        assert plan.commit(first,()->true);
        free[0]=DropQueuePlan.RESERVE+1024;
        assert plan.prepare("browser-a",1,"video.mp4","video/mp4",big,hash)==null;
        free[0]=DropQueuePlan.MAX_BYTES+DropQueuePlan.RESERVE;
        var second=plan.prepare("browser-a",1,"video.mp4","video/mp4",big,hash);
        assert second!=null&&plan.claim("browser-a",second.token,big)==second;
        assert plan.failed(second);
        assert plan.prepare("browser-a",1,"video.mp4","video/mp4",big,hash)==null;
        assert plan.retry("browser-a",1);
        var retry=plan.prepare("browser-a",1,"video.mp4","video/mp4",big,hash);
        assert retry!=null&&!retry.token.equals(second.token);
        assert plan.claim("browser-a",retry.token,big)==retry;
        assert !plan.commit(second,()->true);
        plan.cancelAll();assert !plan.commit(retry,()->true);assert plan.failed(retry);
        assert plan.snapshot().equals(List.of(DropQueuePlan.Status.DONE,DropQueuePlan.Status.CANCELLED));
        try{new DropQueuePlan("a",List.of(entry("A.mp4",128),entry("a.mp4",128)),()->0,()->free[0]);assert false;}catch(IllegalArgumentException ok){}
        try{new DropQueuePlan("a",List.of(entry("a.mp4",DropQueuePlan.MAX_BYTES),entry("b.mp4",128)),()->0,()->free[0]);assert false;}catch(IllegalArgumentException ok){}
        var expiry=new DropQueuePlan("a",List.of(entry("a.mp4",128)),()->t[0],()->free[0]);
        t[0]+=DropQueuePlan.APPROVAL_MS;assert !expiry.approve(expiry.id,true);
        System.out.println("DropQueuePlan: 3GiB metadata, exact consent and session, ordering, replay, space, retry and completed receipt preservation");
    }
}
