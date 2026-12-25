package dev.hck.diag;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

public class ActionTraceTest {
    public static void main(String[] args)throws Exception{
        AtomicLong clock=new AtomicLong(1000000);
        Journal journal=new Journal(Files.createTempDirectory("node01-actions").toFile());
        ActionTrace a=ActionTrace.begin(journal::log,ActionTrace.Channel.PHONE_ACTION,6,2,clock::get);
        ActionTrace first=ActionTrace.begin(journal::log,ActionTrace.Channel.PHONE_CALL,3,a.id,clock::get);
        ActionTrace second=ActionTrace.begin(journal::log,ActionTrace.Channel.PHONE_CALL,3,a.id,clock::get);
        first.target(2);assert first.id!=second.id;
        clock.addAndGet(10000000);second.end(ActionTrace.ERROR);
        clock.addAndGet(20000000);first.end(ActionTrace.RETURNED);first.end(ActionTrace.ERROR);
        a.end(ActionTrace.CANCELLED);
        ActionTrace pending=ActionTrace.begin(journal::log,ActionTrace.Channel.TV_ACTION,8,0,clock::get);
        pending.end(ActionTrace.UNOBSERVED);
        ActionTrace click=ActionTrace.begin(journal::log,ActionTrace.Channel.TV_ACTION,4,0,clock::get);
        ActionTrace request=ActionTrace.begin(journal::log,ActionTrace.Channel.TV_REQUEST,1,click.id,clock::get);
        click.end(ActionTrace.OBSERVED);request.end(504);
        ActionTrace web=ActionTrace.begin(journal::log,ActionTrace.Channel.PANEL,1,0,clock::get);web.end(200);
        journal.log("raw query personal title /api?apikey=secret",1,2,3);
        journal.log("my-private-video.mp4",1,2,3);
        assert !Journal.valid("123\t123000\tphone.call_begin\tsecret-api-key\t0\t0");
        assert !Journal.valid("123\t123000\ttv.action_begin\t1\tpersonal-file.mp4\t0");
        String log=journal.snapshot();
        assert log.contains("\tphone.action_begin\t"+a.id+"\t6\t2");
        assert log.contains("\tphone.call_begin\t"+first.id+"\t3\t"+a.id);
        assert log.contains("\tphone.call_begin\t"+second.id+"\t3\t"+a.id);
        assert log.contains("\tphone.call_target\t"+first.id+"\t2\t0");
        assert log.contains("\tphone.call_end\t"+second.id+"\t2\t10");
        assert log.contains("\tphone.call_end\t"+first.id+"\t1\t30");
        assert log.lines().filter(x->x.contains("\tphone.call_end\t"+first.id+"\t")).count()==1;
        assert log.contains("\ttv.action_end\t"+pending.id+"\t7\t");
        assert log.contains("\ttv.call_begin\t"+request.id+"\t1\t"+click.id);
        assert log.contains("\ttv.call_end\t"+request.id+"\t504\t");
        assert log.contains("\tphone.panel_end\t"+web.id+"\t200\t");
        assert !log.contains("secret")&&!log.contains("personal title")&&!log.contains("mp4");
        System.out.println("Action journal: correlated concurrent phone calls, selected slot, one terminal response, cancelled/unobserved TV action, actual request HTTP outcome, no raw query/key/filename");
    }
}