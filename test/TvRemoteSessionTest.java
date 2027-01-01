package dev.hck.homecinema;

import java.util.*;
import java.io.IOException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class TvRemoteSessionTest {
    static final class Clock {long now;}
    static final class Fixture{
        final Clock clock=new Clock();
        final List<String> sent=new ArrayList<>();
        int opens,closes;
        boolean dead,failAfterSend,allowed=true;
        final TvRemoteSession<String,String> controller=new TvRemoteSession<>(
            String::equals,()->clock.now,TvRemoteSession::closeQuietly);
        TvRemoteSession.Link<String> link(){
            return new TvRemoteSession.Link<String>(){
                public void connect(){opens++;clock.now+=650;}
                public boolean ready(){return !dead;}
                public void press(String key)throws IOException{
                    clock.now+=70;sent.add(key);
                    if(failAfterSend)throw new IOException("ack lost");
                }
                public void close(){closes++;}
            };
        }
        Map<String,Object> key(String token,String route,String key)throws Exception{
            return controller.send(token,route,key,this::link,()->allowed);
        }
    }
    static void blocked(Throwing action)throws Exception{
        try{action.run();throw new AssertionError("unexpected key");}catch(IOException expected){}
    }
    interface Throwing{void run()throws Exception;}
    static void cancelDial(boolean duringOpen,boolean connectFails)throws Exception{
        CountDownLatch entered=new CountDownLatch(1),resume=new CountDownLatch(1);
        AtomicBoolean socket=new AtomicBoolean();
        AtomicInteger presses=new AtomicInteger(),calls=new AtomicInteger(),closes=new AtomicInteger();
        TvRemoteSession.Dial dial=new TvRemoteSession.Dial(()->{socket.set(false);closes.incrementAndGet();});
        TvRemoteSession<String,String> session=new TvRemoteSession<>(String::equals,System::currentTimeMillis,TvRemoteSession::closeQuietly);
        session.begin("old","tv");
        FutureTask<Void> task=new FutureTask<>(()->{
            blocked(()->session.send("old","tv","DOWN",()->new TvRemoteSession.Link<String>(){
                void waitHere()throws Exception{entered.countDown();if(!resume.await(3,TimeUnit.SECONDS))throw new AssertionError();}
                public void connect()throws Exception{
                    if(!duringOpen)waitHere();
                    dial.open(()->{
                        calls.incrementAndGet();
                        if(duringOpen)waitHere();
                        socket.set(true);
                        if(connectFails)throw new IOException("interrupted handshake");
                        return true;
                    });
                }
                public boolean ready(){return socket.get();}
                public void press(String k){presses.incrementAndGet();}
                public void close()throws Exception{dial.cancel();}
            },()->true));
            return null;
        });
        new Thread(task).start();
        try{
            assert entered.await(3,TimeUnit.SECONDS);
            assert session.end("old");
            session.begin("new","tv");
        }finally{resume.countDown();}
        task.get(4,TimeUnit.SECONDS);dial.cancel();
        assert calls.get()==(duringOpen?1:0)&&!socket.get()&&presses.get()==0&&closes.get()==1;
        assert session.end("new");
    }
    public static void main(String[] args)throws Exception{
        cancelDial(false,false);cancelDial(true,false);cancelDial(true,true);
        Fixture f=new Fixture();
        f.controller.begin("a","TV-A");
        Map<String,Object> first=f.key("a","TV-A","UP"),second=f.key("a","TV-A","RIGHT");
        assert first.get("warm").equals(false)&&first.get("connectMs").equals(650L)&&first.get("commandMs").equals(70L);
        assert second.get("warm").equals(true)&&second.get("connectMs").equals(0L)&&second.get("elapsedMs").equals(70L);
        assert f.opens==1&&f.sent.equals(Arrays.asList("UP","RIGHT"));
        long persistent=f.clock.now;
        Fixture old=new Fixture();old.controller.begin("a","TV-A");old.key("a","TV-A","UP");
        old.controller.end("a");old.controller.begin("b","TV-A");old.key("b","TV-A","RIGHT");
        assert old.opens==2&&old.clock.now==1440&&persistent==790;
        blocked(()->f.key("a","TV-B","DOWN"));assert f.sent.size()==2;
        f.dead=true;f.key("a","TV-A","OK");f.dead=false;assert f.opens==2&&f.closes==1;
        f.failAfterSend=true;blocked(()->f.key("a","TV-A","BACK"));f.failAfterSend=false;
        assert f.sent.equals(Arrays.asList("UP","RIGHT","OK","BACK"))&&f.opens==2&&f.closes==2;
        f.key("a","TV-A","LEFT");assert f.opens==3&&f.sent.size()==5;
        f.clock.now+=TvRemoteSession.IDLE_MS-1;f.controller.expire("a");assert f.closes==2;
        f.clock.now++;f.controller.expire("a");assert f.closes==3;
        f.key("a","TV-A","DOWN");assert f.opens==4;
        f.controller.begin("b","TV-B");assert f.closes==4;
        assert !f.controller.end("a");blocked(()->f.key("a","TV-A","UP"));
        f.allowed=false;blocked(()->f.key("b","TV-B","UP"));assert f.opens==4;
        f.allowed=true;f.key("b","TV-B","UP");
        f.controller.endAll();assert f.closes==5&&!f.controller.end("b");
        assert RemoteInput.supports(0,"Usage:\n  keyevent [--longpress] <key>\n");
        assert !RemoteInput.supports(0,"Input manager commands:\n  help")&&!RemoteInput.supports(1," keyevent");
        assert RemoteInput.command("input keyevent 19",true).equals("cmd input keyevent 19");
        assert RemoteInput.command("input keyevent 164",false).equals("input keyevent 164");
        try{RemoteInput.command("input keyevent 19; other",true);throw new AssertionError();}catch(IllegalArgumentException expected){}
        assert RemoteInput.accepted(0,"")&&!RemoteInput.accepted(0,"Unknown command: keyevent")&&!RemoteInput.accepted(1,"");
        System.out.println("Remote fixture: old per-key 1440 ms vs persistent 790 ms; warm command 70 ms; deterministic simulated delays, not physical TV. Ordered keys, cold reconnect before dispatch, no ambiguous replay, idle/stale target closed.");
    }
}
