package dev.hck.homecinema;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import org.json.JSONObject;

/** One browser lease, an opaque selected-TV revision and ordered, non-replayed keys.
 * No TV keys, host, port, ADB shell text or identity are ever returned to the browser. */
final class PanelRemote {
    static final long LEASE_MS=120000;
    static final class Target {
        final String id,host,key,name;final int port;final long gatewayGeneration;
        Target(String id,String host,int port,String key,String name){this(id,host,port,key,name,0);}
        Target(String id,String host,int port,String key,String name,long gatewayGeneration){
            this.id=id;this.host=host;this.port=port;this.key=key;this.name=name;this.gatewayGeneration=gatewayGeneration;
        }
        boolean same(Target other){return other!=null&&id.equals(other.id)&&host.equals(other.host)&&port==other.port&&key.equals(other.key)&&name.equals(other.name)&&gatewayGeneration==other.gatewayGeneration;}
    }
    interface Provider {
        Target current();
        TvRemoteSession.Link<TvToolbox.Key> link(Target target)throws Exception;
    }
    static final class Reply{
        final int status;final JSONObject data;
        Reply(int status,JSONObject data){this.status=status;this.data=data;}
    }
    private static final class Lease{
        final Target target;final Object owner;final String token;final BooleanSupplier authorized;
        long last;int next=1;boolean busy;
        Lease(Target target,Object owner,BooleanSupplier authorized,long at){
            this.target=target;this.owner=owner;this.authorized=authorized;last=at;token=UUID.randomUUID().toString();
        }
    }
    private final Provider provider;private final LongSupplier clock;
    // No thread while unused; a bounded deadline is armed only for explicit keys.
    private final ScheduledThreadPoolExecutor timer=new ScheduledThreadPoolExecutor(1,r->{Thread t=new Thread(r,"node01-remote-deadline");t.setDaemon(true);return t;});
    private final ThreadPoolExecutor cleanup=new ThreadPoolExecutor(0,1,10,TimeUnit.SECONDS,new ArrayBlockingQueue<>(4),r->{Thread t=new Thread(r,"node01-remote-close");t.setDaemon(true);return t;});
    private final TvRemoteSession<Target,TvToolbox.Key> wire;
    private volatile Lease active;
    private Target offered;private String revision="";
    PanelRemote(Provider provider,LongSupplier clock){
        this.provider=provider;this.clock=clock;
        timer.setRemoveOnCancelPolicy(true);timer.setKeepAliveTime(10,TimeUnit.SECONDS);timer.allowCoreThreadTimeOut(true);
        wire=new TvRemoteSession<>(Target::same,clock,link->{
            Runnable close=()->TvRemoteSession.closeQuietly(link);
            try{cleanup.execute(close);}catch(RejectedExecutionException full){close.run();}
        });
    }
    private static Reply fail(int status,String reason)throws Exception{return new Reply(status,new JSONObject().put("reason",reason));}
    private Target offered(){
        Target current=provider.current();
        if(current==null){offered=null;revision="";}
        else if(!current.same(offered)){offered=current;revision=UUID.randomUUID().toString();}
        return current;
    }
    private void cancel(Lease lease){
        if(active!=lease)return;
        active=null;wire.end(lease.token);
    }
    synchronized JSONObject snapshot()throws Exception{
        Target target=offered();
        return target==null?new JSONObject().put("ready",false):
            new JSONObject().put("ready",true).put("revision",revision).put("name",target.name);
    }
    synchronized Reply open(Object owner,String expected,BooleanSupplier authorized)throws Exception{
        Target target=offered();
        if(target==null||revision.isEmpty()||!revision.equals(expected)||!authorized.getAsBoolean())
            return fail(409,"Телевизор или связь изменились. Обновите состояние.");
        Lease previous=active;
        if(previous!=null&&(clock.getAsLong()-previous.last>=LEASE_MS||!previous.authorized.getAsBoolean()||!previous.target.same(target)))cancel(previous);
        previous=active;
        if(previous!=null&&(previous.busy||previous.owner!=owner))
            return fail(503,"Пульт уже открыт в другом сеансе. Закройте его или подождите.");
        if(previous!=null)cancel(previous);
        Lease lease=new Lease(target,owner,authorized,clock.getAsLong());active=lease;
        wire.begin(lease.token,lease.target);
        return new Reply(200,new JSONObject().put("session",lease.token).put("name",target.name).put("next",1));
    }
    private boolean valid(Lease lease){
        return active==lease&&lease.authorized.getAsBoolean()&&lease.target.same(provider.current());
    }
    Reply press(Object owner,String token,int sequence,TvToolbox.Key key)throws Exception{
        Lease lease;long at=clock.getAsLong();
        synchronized(this){
            lease=active;
            if(key==null||lease==null||lease.owner!=owner||!lease.token.equals(token)||sequence!=lease.next||sequence<1||sequence>1000000)
                return fail(409,"Команда устарела. Откройте пульт заново.");
            if(!valid(lease)||at-lease.last>=LEASE_MS){cancel(lease);return fail(409,"Телевизор или связь изменились. Откройте пульт заново.");}
            if(lease.busy)return fail(503,"Предыдущая команда ещё выполняется.");
            lease.busy=true;lease.next++;lease.last=at;
        }
        ScheduledFuture<?> deadline=null;
        final Thread caller=Thread.currentThread();final AtomicBoolean finished=new AtomicBoolean();
        try(AdbOperationGate.Lease access=AdbOperationGate.enter()){
            deadline=timer.schedule(()->{
                if(finished.compareAndSet(false,true)){
                    synchronized(this){cancel(lease);}
                    caller.interrupt();
                }
            },8,TimeUnit.SECONDS);
            Map<String,Object> result=wire.send(lease.token,lease.target,key,()->provider.link(lease.target),()->!finished.get()&&valid(lease));
            // A late/ambiguous dispatch cannot be replayed automatically.
            if(!finished.compareAndSet(false,true)||!valid(lease))throw new IllegalStateException();
            return new Reply(200,new JSONObject().put("sent",true).put("next",lease.next)
                .put("warm",Boolean.TRUE.equals(result.get("warm"))).put("elapsedMs",result.get("elapsedMs")));
        }catch(Exception e){
            synchronized(this){cancel(lease);}
            return fail(503,"Команда не подтверждена. Повтор не отправлен. Проверьте ТВ и откройте пульт снова.");
        }finally{
            finished.set(true);if(deadline!=null)deadline.cancel(false);
            synchronized(this){lease.busy=false;lease.last=clock.getAsLong();}
            // The deadline interrupt is local to this HTTP handler.
            Thread.interrupted();
        }
    }
    synchronized Reply close(Object owner,String token)throws Exception{
        Lease lease=active;
        if(lease!=null&&lease.owner==owner&&lease.token.equals(token))cancel(lease);
        return new Reply(200,new JSONObject().put("closed",true));
    }
    synchronized void closeFor(Object owner){Lease lease=active;if(lease!=null&&lease.owner==owner)cancel(lease);}
    synchronized void cancelAll(){Lease lease=active;if(lease!=null)cancel(lease);offered=null;revision="";}
    synchronized void expire(){
        Lease lease=active;
        if(lease!=null){
            if(!valid(lease)||!lease.busy&&clock.getAsLong()-lease.last>=LEASE_MS)cancel(lease);
            else wire.expire(lease.token);
        }
    }
}
