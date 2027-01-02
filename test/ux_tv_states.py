#!/usr/bin/env python3
"""Run the real Activity callbacks and real receipt commit, without Android GPU/network.
Views are observation sinks; held peer verification, offer errors and the UI queue are controlled.
"""
from pathlib import Path
import subprocess,tempfile
base=Path('tv/src/main/java/dev/hck/tv')
files=(base/'TvFiles.java').read_text()
player=(base/'TvPlayback.java').read_text()
def section(s,a,b):
    start=s.index(a); return s[start:s.index(b,start)]
def method(s,start):
    pos=s.index(start); brace=s.index('{',pos); depth=1; i=brace+1
    while depth:
        depth+=(s[i]=='{')-(s[i]=='}');i+=1
    return s[pos:i]
# Include the actual optional presentation overload(s) without duplicating the decision in test data.
renderSource=section(files,'    private void render(', '    private void space(')
renderHead=renderSource[:renderSource.index('        viewing=false;')]
renderTail=renderSource[renderSource.index('        File saved=files.receipt();'):]
methods=renderHead+'        buttons.clear();status.setText(title);description.setText("");\n'+renderTail
methods+=method(files,'    private void check()')+method(files,'    private void receive()')
methods+=method(player,'    private void fail(')
onError=section(files,'        video.setOnErrorListener(', '        try{video.setVideoURI')
src=r"""
package dev.hck.tv;
import java.io.*;import java.nio.file.*;import java.util.*;import java.util.function.*;
class Link {
  static class TvFileOffer {String name="demo.mp4";long size;}
  static class TvFileTransfer {void cancel(){}}
  static class RepairRequired extends IOException{} static class Forbidden extends IOException{}
  int calls,mode,n=16;boolean accept;Runnable held;
  TvFileOffer fileOffer(TvFileTransfer r)throws Exception{calls++;switch(mode){
    case 1:throw new RepairRequired();case 2:throw new Forbidden();
    case 3:throw new java.net.SocketTimeoutException();case 4:return null;
    default: TvFileOffer o=new TvFileOffer();o.size=n;return o;}}
  void receiveFile(TvFileOffer o,TvFileInbox box,TvFileTransfer r,LongConsumer sink)throws Exception{
    byte[] b=new byte[n];b[4]='f';b[5]='t';b[6]='y';b[7]='p';
    box.receive(o.name,n,new ByteArrayInputStream(b),digest->{held.run();return accept;},()->true,sink);}
}
class View {static int VISIBLE=0;String text="";void setText(String s){text=s;}
 void setProgress(int n){}void setIndeterminate(boolean b){}void setVisibility(int i){} }
class Button extends View{Runnable click;void requestFocus(){}}
class Session {boolean frame;Start start=new Start();}class Start {String title="Fixture";}
class Report{boolean frame;}
class Ui {void post(Runnable r){r.run();}}
class Owner {interface Err{boolean run(Object mp,int what,int extra);}Err err;void setOnErrorListener(Err e){err=e;}}
public class TvUxTest{
 final Link link=new Link();final Ui ui=new Ui();final List<Button> buttons=new ArrayList<>();
 final View status=new View(),description=new View(),progress=new View();TvFileInbox files;
 Link.TvFileTransfer task;Link.TvFileOffer offered;long lastPaint;
 boolean closed=false,visible=true,paused=false;Session active;
 final Path tmp;int failed,checks;TvUxTest(Path dir){tmp=dir;box();}
 void box(){files=new TvFileInbox(tmp.toFile(),()->4096L*1024*1024);}
 void checkThat(String id,boolean ok){checks++;if(!ok)failed++;System.out.println((ok?"PASS ":"FAIL ")+id);}
 void finish(){}void cancel(){}void open(File f){}void confirmDelete(File f){}boolean isFinishing(){return false;}boolean isDestroyed(){return false;}
 void log(long a,long b,long c){}void submit(Link.TvFileTransfer r,Runnable op){op.run();}
 void runOnUiThread(Runnable r){r.run();}boolean current(Link.TvFileTransfer r){return task==r;}
 String size(long n){return Long.toString(n);}Button add(String s,Runnable fn){Button v=new Button();v.setText(s);v.click=fn;buttons.add(v);return v;}
 Report sample(Session s,String state,String r,boolean terminal){Report out=new Report();out.frame=s.frame;return out;}void release(Session s){active=null;}void enqueueReport(Report r){}
 void paint(String name,String s,boolean u,boolean p){status.setText(s);}
 static class android {static class os {static class SystemClock {static long elapsedRealtime(){return 1000;}}}static class media {static class MediaPlayer {static final int MEDIA_ERROR_UNSUPPORTED=-1010;}}}
 Owner video;void stopViewer(){}void localError(int errorCode){final Owner owner=video=new Owner();
""" + onError + r"""
 video.err.run(null,1,errorCode);}
""" + methods + r"""
 String first(){return buttons.isEmpty()?"":buttons.get(0).text;}
 String shown(){return status.text+" "+description.text;}
 void run()throws Exception{
  for(int mode:new int[]{1,2,3,4}){
    link.mode=mode;check();String body=shown();
    if(mode<=2){checkThat("phone action & Back mode="+mode,first().equals("Назад")&&buttons.size()==1&&body.contains("телефон"));}
    else{int calls=link.calls;checkThat("manual check mode="+mode,!first().equals("Назад"));buttons.get(0).click.run();checkThat("one retry mode="+mode,link.calls==calls+1);}
  }
  for(int n:new int[]{16,1048592})for(boolean yes:new boolean[]{false,true}){
   link.n=n;link.mode=0;link.accept=yes;check();link.held=()->{
    String msg=shown();checkThat("await digest bytes="+n+" confirm="+yes,
      msg.contains("Проверяем файл")&&!msg.contains("проверено")&&!msg.contains("Сохранён")&&files.receipt()==null);
   };receive();
   checkThat("commit/rollback bytes="+n+" confirm="+yes,yes==(files.receipt()!=null));
   if(yes){int calls=link.calls;box();render("Ваши файлы",null);
     checkThat("offline reopened with zero requests",first().equals("Открыть")&&link.calls==calls);
     if(!files.delete())throw new AssertionError("cleanup");}
  }
  for(boolean frame:new boolean[]{false,true}){Session s=new Session();s.frame=frame;fail(s,"decode");
   checkThat("known frame="+frame,(frame?status.text.contains("прервалось"):status.text.contains("не запустилось"))&&!status.text.contains("формат"));}
  localError(0);checkThat("unknown local media error stays unknown",!shown().contains("не поддерживается")&&shown().contains("копия"));
  localError(-1010);checkThat("explicit unsupported local media",shown().contains("не поддерживается")&&shown().contains("копия"));
  System.out.println("checks="+checks+" failures="+failed);if(failed!=0)throw new AssertionError("TV UX contract");
 }
 public static void main(String[] a)throws Exception{new TvUxTest(Path.of(a[0])).run();}
}
"""
with tempfile.TemporaryDirectory() as d:
    path=Path(d);f=path/'TvUxTest.java';f.write_text(src)
    subprocess.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','-d',d,'shared/src/main/java/dev/hck/diag/TvFileFormat.java',str(base/'TvFileInbox.java'),str(f)],check=True)
    subprocess.run(['java','-ea','-cp',d,'dev.hck.tv.TvUxTest',str(path/'receipt')],check=True)
