package dev.hck.tv;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** Lightweight TV front door. No WebView, server polling, or receiver starts here. */
public final class TvHome extends Activity {
    private static final int BG=0xff0a0d17, CARD=0xff192032, ACCENT=0xffb7a9ff, TEXT=0xfff2f3fb, SECOND=0xffaab3cd;
    private Button cinema;
    private boolean launching;
    private dev.hck.diag.Journal journal;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        journal=dev.hck.diag.Journal.open(getFilesDir());
        dev.hck.diag.Journal.installCrashHandler("tv.crash");
        setContentView(buildHome());
    }
    private int dp(float value) {
        return Math.round(value*getResources().getDisplayMetrics().density);
    }
    private TextView text(String value,float size,int color,boolean bold) {
        TextView t=new TextView(this);
        t.setText(value);t.setTextColor(color);t.setTextSize(size);
        t.setIncludeFontPadding(false);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        return t;
    }
    private GradientDrawable card(int fill,int border,int width) {
        GradientDrawable d=new GradientDrawable();
        d.setColor(fill);d.setCornerRadius(dp(18));d.setStroke(dp(width),border);
        return d;
    }
    private StateListDrawable focusBackground() {
        StateListDrawable states=new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed},card(0xff35365a,ACCENT,3));
        states.addState(new int[]{android.R.attr.state_focused},card(0xff292c49,ACCENT,3));
        states.addState(new int[]{},card(CARD,0xff434d68,1));
        return states;
    }
    private Button button(String title,int id,View.OnClickListener action) {
        Button b=new Button(this);
        b.setId(id);b.setText(title);b.setAllCaps(false);b.setTextColor(TEXT);b.setTextSize(22);
        b.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
        b.setPadding(dp(24),dp(10),dp(24),dp(10));
        b.setMinimumHeight(dp(62));b.setMinHeight(dp(62));b.setBackground(focusBackground());
        b.setFocusable(true);b.setFocusableInTouchMode(true);b.setOnClickListener(action);
        b.setContentDescription(title.replace('\n',' '));
        return b;
    }
    private void add(LinearLayout list,View view,int top) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin=dp(top);list.addView(view,p);
    }
    private String version() {
        try{
            PackageInfo info=getPackageManager().getPackageInfo(getPackageName(),0);
            return info.versionName==null?"":info.versionName;
        }catch(Exception e){return "";}
    }
    private View buildHome() {
        LinearLayout content=new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setBackgroundColor(BG);
        content.setPadding(dp(48),dp(28),dp(48),dp(28));
        TextView brand=text("NODE01   /   TV",19,ACCENT,true);
        brand.setLetterSpacing(.12f);
        add(content,brand,0);
        add(content,text("Домашний экран",38,TEXT,true),12);
        add(content,text("Выберите, что хотите открыть на телевизоре.",19,SECOND,false),8);

        cinema=button("Кинотеатр  ›\nLampa · каталог, поиск и просмотр",View.generateViewId(),v->openCinema());
        cinema.setMinimumHeight(dp(104));cinema.setMinHeight(dp(104));
        add(content,cinema,24);
        TextView note=text("AirPlay и личные файлы в этой версии ещё недоступны.\nСвязь с телефоном проверяется при открытии кинотеатра.",17,SECOND,false);
        note.setFocusable(false);note.setLineSpacing(dp(4),1);
        note.setContentDescription(note.getText());
        add(content,note,14);
        Button exit=button("На главный экран телевизора",View.generateViewId(),v->androidHome());
        exit.setTextSize(19);add(content,exit,20);
        // Explicit D-pad edges; informational text never becomes a dead focus target.
        cinema.setNextFocusDownId(exit.getId());cinema.setNextFocusUpId(cinema.getId());
        exit.setNextFocusUpId(cinema.getId());exit.setNextFocusDownId(exit.getId());
        String release=version();if(!release.isEmpty())add(content,text("Версия клиента  "+release,14,SECOND,false),12);
        return content;
    }
    @Override protected void onResume() {
        super.onResume();
        launching=false;
        if(cinema!=null){cinema.setEnabled(true);cinema.requestFocus();}
    }
    private void openCinema() {
        if(launching||isFinishing()||isDestroyed())return;
        launching=true;
        try {
            Intent i=new Intent(this,Cinema.class);
            i.putExtra(TvHubNavigation.EXTRA_ORIGIN,TvHubNavigation.HUB_ORIGIN);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        }catch(RuntimeException failure){
            launching=false;
            Toast.makeText(this,"Не удалось открыть кинотеатр. Повторите попытку.",Toast.LENGTH_LONG).show();
            if(cinema!=null)cinema.requestFocus();
        }
    }
    private void androidHome() {
        if(isFinishing()||isDestroyed())return;
        journal.log("tv.exit",1,0,0);
        try {
            Intent home=new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(home);
        }catch(RuntimeException ignored){moveTaskToBack(true);}
        finishAndRemoveTask();
    }
    @Override public void onBackPressed(){androidHome();}
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key=event.getKeyCode();
        if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0&&
            (key>=KeyEvent.KEYCODE_DPAD_UP&&key<=KeyEvent.KEYCODE_DPAD_CENTER||
             key==KeyEvent.KEYCODE_BACK||key==KeyEvent.KEYCODE_ENTER))
            journal.log("tv.key",key,0,0);
        return super.dispatchKeyEvent(event);
    }
}
