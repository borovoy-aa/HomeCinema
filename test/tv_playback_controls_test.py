"""Exercise the actual Activity callbacks with a fake clock/Views, without an emulator."""
from pathlib import Path
from tempfile import TemporaryDirectory
import subprocess

source = Path("tv/src/main/java/dev/hck/tv/TvPlayback.java").read_text()
def part(start, end):
    a=source.index(start)
    return source[a:source.index(end,a)]
# Exercise actual callback code. No GPU latency is inferred from write counts.
body=part("    private final Runnable hideControls", "    private volatile int launchGeneration")
body+=part("    private void paint(", "    private void render(")
body+=part("    @Override public boolean dispatchKeyEvent(", "    @Override protected void onNewIntent")
prog="""
import java.util.Objects;
class View {
    static final int VISIBLE=0,INVISIBLE=4,GONE=8;
    String text="";int writes,visibility;boolean enabled=true,focused;
    void setText(String s){text=s;writes++;}
    String getText(){return text;}
    void setEnabled(boolean e){enabled=e;}
    boolean isEnabled(){return enabled;}
    int getVisibility(){return visibility;}
    void setVisibility(int v){visibility=v;}
    boolean hasFocus(){return focused;}
    void requestFocus(){focused=true;}
}
class TextView extends View{}
class KeyEvent{
    static final int ACTION_DOWN=0,ACTION_UP=1,KEYCODE_BACK=4,KEYCODE_DPAD_LEFT=21;
    int getAction(){return 0;}int getKeyCode(){return 21;}
}
class Main {
    long clock,deadline=-1; Runnable job;
    void removeCallbacks(Runnable r){if(job==r)job=null;}
    void postDelayed(Runnable r,long delay){deadline=clock+delay;job=r;}
    void tick(long t){clock=t;if(job!=null&&deadline<=clock){Runnable j=job;job=null;j.run();}}
}
class Parent {public boolean dispatchKeyEvent(KeyEvent event){return false;}}
public class OverlayTest extends Parent {
    final Main ui=new Main();
    final TextView heading=new TextView(),status=new TextView(),toggle=new TextView(),back=new TextView();
    final View controlsPanel=new View(); boolean closed,visible=true;
""" + body + """
    void run(){
        paint("A","start",false,false);
        paint("A","play",true,true);
        int start=heading.writes+toggle.writes+status.writes;
        for(int i=0;i<50;i++)paint("A","play",true,true);
        int redundant=heading.writes+toggle.writes+status.writes-start;
        ui.tick(4400);dispatchKeyEvent(new KeyEvent());ui.tick(4501);
        boolean early=controlsPanel.visibility!=View.VISIBLE;
        System.out.println("redundant text writes="+redundant+" hidden during input="+early);
        assert !early : "hidden during navigation";
        assert redundant==0;
        ui.tick(8901);assert controlsPanel.visibility==View.INVISIBLE;
        assert dispatchKeyEvent(new KeyEvent());assert controlsPanel.visibility==View.VISIBLE;
        paint("A","paused",true,false);ui.tick(20000);assert controlsPanel.visibility==View.VISIBLE;
        paint("B","play",true,true);assert heading.text.equals("B");
        closed=true;ui.tick(30000);assert controlsPanel.visibility==View.VISIBLE;
    }
    public static void main(String[] argv){new OverlayTest().run();}
}
"""
with TemporaryDirectory() as folder:
    file=Path(folder)/"OverlayTest.java"
    file.write_text(prog)
    subprocess.run(["javac","-d",folder,str(file)],check=True)
    subprocess.run(["java","-ea","-cp",folder,"OverlayTest"],check=True)
