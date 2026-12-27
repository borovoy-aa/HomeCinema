package dev.hck.tv;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import dev.hck.diag.ActionTrace;
import dev.hck.diag.Journal;
import java.util.ArrayList;
import java.util.List;

/** Native, static front door for available TV experiences. Never a HOME launcher. */
public final class TvHome extends Activity {
    private static final int BG=0xff0a0d17, CARD=0xff192032, ACCENT=0xffb7a9ff, TEXT=0xfff2f3fb, SECOND=0xffaab3cd;
    private static final int HUB_OPEN=310, HUB_CINEMA=311, HUB_EXIT=312, HUB_FILES=314;
    private final List<Button> routeButtons=new ArrayList<>();
    private Button cinema,files,exit;
    private TvHubLayout layout;
    private Typeface font=Typeface.DEFAULT;
    private boolean launching;
    private int selectedRoute;
    private Journal journal;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        journal=Journal.open(getFilesDir());
        Journal.installCrashHandler("tv.crash");
        log("tv.start",android.os.Build.VERSION.SDK_INT,1,0);
        final ActionTrace trace=trace(HUB_OPEN);
        try {
            try{font=Typeface.createFromAsset(getAssets(),"onest.ttf");}catch(RuntimeException ignored){}
            Configuration cfg=getResources().getConfiguration();
            layout=new TvHubLayout(cfg.screenWidthDp,cfg.screenHeightDp);
            setContentView(buildHome());
            trace.end(ActionTrace.RETURNED);
        }catch(RuntimeException error){trace.end(ActionTrace.ERROR);throw error;}
    }
    private ActionTrace trace(int kind){return ActionTrace.begin(this::log,ActionTrace.Channel.TV_ACTION,kind,0);}
    private void log(String code,long a,long b,long c){if(journal!=null)journal.log(code,a,b,c);}
    private int dp(float value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private int unit(float value){return dp(layout.unit(value));}
    private TextView text(String value,float size,int color,boolean bold) {
        TextView t=new TextView(this);
        t.setText(value);t.setTextColor(color);t.setTextSize(layout.unit(size));
        t.setIncludeFontPadding(false);
        t.setTypeface(font,bold?Typeface.BOLD:Typeface.NORMAL);
        t.setFocusable(false);
        return t;
    }
    private GradientDrawable card(int fill,int border,int width) {
        GradientDrawable d=new GradientDrawable();
        d.setColor(fill);d.setCornerRadius(unit(18));d.setStroke(Math.max(1,unit(width)),border);
        return d;
    }
    private StateListDrawable focusBackground(boolean primary) {
        StateListDrawable states=new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed},card(0xff35365a,ACCENT,3));
        states.addState(new int[]{android.R.attr.state_focused},card(0xff292c49,ACCENT,3));
        states.addState(new int[]{},card(primary?CARD:0xff121827,0xff434d68,1));
        return states;
    }
    private Button route(String title,String detail,boolean primary,View.OnClickListener click) {
        Button b=new Button(this);
        b.setId(View.generateViewId());b.setAllCaps(false);b.setTextColor(TEXT);
        b.setTypeface(font,Typeface.NORMAL);b.setTextSize(layout.unit(primary?24:detail.isEmpty()?19:22));
        b.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
        b.setPadding(unit(24),unit(10),unit(24),unit(10));
        int height=unit(primary?108:detail.isEmpty()?60:78);
        b.setMinimumHeight(height);b.setMinHeight(height);b.setBackground(focusBackground(primary));
        b.setStateListAnimator(null);b.setSingleLine(false);
        b.setFocusable(true);b.setFocusableInTouchMode(true);b.setOnClickListener(click);
        b.setContentDescription(detail.isEmpty()?title:title+". "+detail);
        SpannableString label=new SpannableString(detail.isEmpty()?title:title+"\n"+detail);
        label.setSpan(new StyleSpan(Typeface.BOLD),0,title.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if(!detail.isEmpty()){
            label.setSpan(new ForegroundColorSpan(SECOND),title.length()+1,label.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            label.setSpan(new RelativeSizeSpan(.69f),title.length()+1,label.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        b.setText(label);
        return b;
    }
    private void add(LinearLayout list,View view,int top) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin=unit(top);list.addView(view,p);
    }
    // Only call this for a shipped and functional destination.
    private Button addRoute(LinearLayout list,String title,String detail,boolean primary,int top,View.OnClickListener click) {
        Button b=route(title,detail,primary,v->{selectedRoute=routeButtons.indexOf(v);click.onClick(v);});
        routeButtons.add(b);add(list,b,top);return b;
    }
    private void wireFocus() {
        for(int i=0;i<routeButtons.size();i++){
            Button here=routeButtons.get(i);
            int up=routeButtons.get(Math.max(0,i-1)).getId();
            int down=routeButtons.get(Math.min(routeButtons.size()-1,i+1)).getId();
            here.setNextFocusUpId(up);here.setNextFocusDownId(down);
            here.setNextFocusLeftId(here.getId());here.setNextFocusRightId(here.getId());
            here.setNextFocusForwardId(down);
        }
    }
    private String version() {
        try {
            PackageInfo info=getPackageManager().getPackageInfo(getPackageName(),0);
            return info.versionName==null?"":info.versionName;
        }catch(Exception e){return "";}
    }
    private View buildHome() {
        routeButtons.clear();
        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(false);scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff101528,BG}));
        LinearLayout content=new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);content.setGravity(Gravity.CENTER_VERTICAL);
        content.setPadding(dp(layout.sidePadding()),dp(layout.verticalPadding()),dp(layout.sidePadding()),dp(layout.verticalPadding()));
        scroll.addView(content,new ScrollView.LayoutParams(ScrollView.LayoutParams.MATCH_PARENT,ScrollView.LayoutParams.WRAP_CONTENT));

        LinearLayout brand=new LinearLayout(this);brand.setOrientation(LinearLayout.HORIZONTAL);brand.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark=new ImageView(this);mark.setImageResource(R.mipmap.node_icon);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams icon=new LinearLayout.LayoutParams(unit(39),unit(39));icon.rightMargin=unit(12);
        brand.addView(mark,icon);
        TextView wordmark=text("NODE01   /   TV",18,ACCENT,true);wordmark.setLetterSpacing(.1f);
        brand.addView(wordmark,new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,LinearLayout.LayoutParams.WRAP_CONTENT));
        add(content,brand,0);
        add(content,text("Смотреть на ТВ",36,TEXT,true),12);
        add(content,text("Кино, сериалы и ваш каталог.",18,SECOND,false),7);

        cinema=addRoute(content,"Кинотеатр  ›","Открыть каталог, поиск и просмотр",true,24,v->openCinema());
        TextView note=text("Связь с телефоном проверяется при входе в кинотеатр.",16,SECOND,false);
        add(content,note,12);
        files=addRoute(content,"Файлы  ›","Личные фото и видео",false,14,v->openFiles());
        exit=addRoute(content,"На главный экран ТВ","",false,12,v->androidHome());
        wireFocus();
        String release=version();
        if(!release.isEmpty())add(content,text("NODE01 TV   ·   "+release,13,SECOND,false),12);
        return scroll;
    }
    @Override protected void onResume() {
        super.onResume();launching=false;
        if(!routeButtons.isEmpty())routeButtons.get(Math.min(selectedRoute,routeButtons.size()-1)).requestFocus();
    }
    @Override protected void onPause(){
        for(int i=0;i<routeButtons.size();i++)if(routeButtons.get(i).hasFocus())selectedRoute=i;
        super.onPause();
    }
    @Override public void onConfigurationChanged(Configuration cfg){
        super.onConfigurationChanged(cfg);
        int selected=0;
        for(int i=0;i<routeButtons.size();i++)if(routeButtons.get(i).hasFocus())selected=i;
        layout=new TvHubLayout(cfg.screenWidthDp,cfg.screenHeightDp);
        setContentView(buildHome());
        selectedRoute=selected;
        if(!routeButtons.isEmpty())routeButtons.get(Math.min(selectedRoute,routeButtons.size()-1)).requestFocus();
    }
    @Override protected void onDestroy(){log("tv.stop",1,1,0);super.onDestroy();}
    private void openCinema() {
        ActionTrace span=trace(HUB_CINEMA);
        if(launching||isFinishing()||isDestroyed()){span.end(ActionTrace.REJECTED);return;}
        launching=true;
        try {
            Intent i=new Intent(this,Cinema.class);
            i.putExtra(TvHubNavigation.EXTRA_ORIGIN,TvHubNavigation.HUB_ORIGIN);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            span.end(ActionTrace.RETURNED);
        }catch(RuntimeException failure){
            span.end(ActionTrace.ERROR);launching=false;
            Toast.makeText(this,"Не удалось открыть кинотеатр. Повторите попытку.",Toast.LENGTH_LONG).show();
            if(cinema!=null)cinema.requestFocus();
        }
    }
    private void openFiles(){
        ActionTrace span=trace(HUB_FILES);
        if(launching||isFinishing()||isDestroyed()){span.end(ActionTrace.REJECTED);return;}
        launching=true;
        try {
            // Same Hub task; Files Back returns here, not to the independent Cinema task.
            startActivity(new Intent(this,TvFiles.class));span.end(ActionTrace.RETURNED);
        }catch(RuntimeException failure){
            span.end(ActionTrace.ERROR);launching=false;
            Toast.makeText(this,"Не удалось открыть файлы. Повторите попытку.",Toast.LENGTH_LONG).show();
            if(files!=null)files.requestFocus();
        }
    }
    private void androidHome() {
        ActionTrace span=trace(HUB_EXIT);
        if(isFinishing()||isDestroyed()){span.end(ActionTrace.REJECTED);return;}
        log("tv.exit",1,1,0);
        try {
            Intent home=new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(home);span.end(ActionTrace.RETURNED);
        }catch(RuntimeException ignored){span.end(ActionTrace.ERROR);moveTaskToBack(true);}
        finishAndRemoveTask();
    }
    @Override public void onBackPressed(){androidHome();}
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key=event.getKeyCode();
        boolean meaningful=event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0&&
            (key>=KeyEvent.KEYCODE_DPAD_UP&&key<=KeyEvent.KEYCODE_DPAD_CENTER||
             key==KeyEvent.KEYCODE_BACK||key==KeyEvent.KEYCODE_ENTER);
        ActionTrace span=meaningful?trace(100+key):null;
        try {
            boolean handled;
            if(key==KeyEvent.KEYCODE_BACK){if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0)androidHome();handled=true;}
            else if(key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER){
                // A fast reopen after Back can deliver a handled key-down
                // without the Button receiving a matching pressed/key-up
                // sequence during the window transition. The three known Hub
                // routes are explicit one-shot actions on an initial key-down.
                // Repeats and the matching key-up never activate another route.
                View focused=getCurrentFocus();
                if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0&&
                    !launching&&!isFinishing()&&!isDestroyed()&&hasWindowFocus()&&
                    routeButtons.contains(focused)&&focused.isEnabled()&&focused.isShown()&&focused.hasFocus()){
                    focused.performClick();
                }
                handled=true;
            }else if(key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN){
                // ScrollView's default arrow handling can scroll the viewport
                // without moving focus when focus candidates are near its edge.
                // This finite vertical route list owns Up/Down; never wrap or
                // let a decorative container take the remote's focus.
                if(event.getAction()==KeyEvent.ACTION_DOWN&&!launching&&!isFinishing()&&!isDestroyed()&&
                    hasWindowFocus()&&!routeButtons.isEmpty()){
                    int index=routeButtons.indexOf(getCurrentFocus());
                    int target=index<0?Math.min(selectedRoute,routeButtons.size()-1):
                        Math.max(0,Math.min(routeButtons.size()-1,index+(key==KeyEvent.KEYCODE_DPAD_DOWN?1:-1)));
                    if(routeButtons.get(target).requestFocus())selectedRoute=target;
                }
                handled=true;
            }else handled=super.dispatchKeyEvent(event);
            if(span!=null)span.end(handled?ActionTrace.HANDLED:ActionTrace.IGNORED);
            return handled;
        }catch(RuntimeException error){if(span!=null)span.end(ActionTrace.ERROR);throw error;}
    }
}
