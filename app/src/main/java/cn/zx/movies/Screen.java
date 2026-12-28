package cn.zx.movies;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.core.graphics.PathParser;
import java.util.concurrent.*;

abstract class Screen extends Activity {
    static final int BG=0xff0c1017,PANEL=0xff191f29,MINT=0xff75f2c2,WHITE=0xfff6f8fa,
        MUTED=0xffa0aabd,INK=0xff0c2421,FULL=-1,AUTO=-2, C=Gravity.CENTER,V=Gravity.CENTER_VERTICAL;
    static final ExecutorService pool=Executors.newFixedThreadPool(6);
    static final String HOME="M3 10L12 3L21 10V20Q21 21 20 21H15V14H9V21H4Q3 21 3 20Z",
        LIB="M5 4H19Q21 4 21 6V18Q21 20 19 20H5Q3 20 3 18V6Q3 4 5 4ZM8 4V20M16 4V20M3 9H8M3 15H8M16 9H21M16 15H21",
        ME="M12 3A4 4 0 1 1 11.99 3M4 21Q4 14 12 14Q20 14 20 21",
        SEARCH="M10.5 3A7.5 7.5 0 1 1 10.49 3M16 16L21 21",
        PLUS="M12 5V19M5 12H19",BACK="M15 5L8 12L15 19",PLAY="M6 3L21 12L6 21Z",PAUSE="M5 4H10V20H5ZM14 4H19V20H14Z",
        CLOCK="M12 2A10 10 0 1 1 11.99 2M12 6V12L16 14",
        STAR="M12 2L15 8.6L22 9.4L17 14.3L18.4 21.5L12 18L5.6 21.5L7 14.3L2 9.4L9 8.6Z",
        MAX="M3 9V4H9M15 4H21V9M21 15V20H15M9 20H3V15",CHECK="M4 12L10 18L21 6",
        SWITCH="M3 7H20L16 3M21 17H4L8 21";
    int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    int width(){return getResources().getDisplayMetrics().widthPixels;}
    LinearLayout col(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setGravity(V);return l;}
    void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    void gap(LinearLayout l,int n){
        boolean horizontal=l.getOrientation()==LinearLayout.HORIZONTAL;
        l.addView(new Space(this),horizontal?dp(n):1,horizontal?1:dp(n));
    }
    void flex(LinearLayout l,View v,int h){l.addView(v,new LinearLayout.LayoutParams(0,h,1));}
    void fill(LinearLayout l,View v){l.addView(v,new LinearLayout.LayoutParams(FULL,0,1));}
    GradientDrawable bg(int color,int r){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(r));return g;
    }
    void round(View v,int r,int color){v.setBackground(bg(color,r));v.setClipToOutline(true);}
    TextView label(String s,int size,int color,boolean bold){
        TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setTextColor(color);
        v.setGravity(V);v.setIncludeFontPadding(false);
        if(bold)v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }
    TextView button(String s,boolean primary,View.OnClickListener click){
        TextView t=label(s,14,primary?INK:WHITE,true);t.setGravity(C);pad(t,15,9);
        round(t,22,primary?MINT:PANEL);t.setOnClickListener(click);return t;
    }
    View icon(String shape,int size,int color,boolean solid){
        Path path=PathParser.createPathFromPathData(shape);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setStyle(solid?Paint.Style.FILL:Paint.Style.STROKE);
        p.setColor(color);p.setStrokeWidth(1.9f);p.setStrokeJoin(Paint.Join.ROUND);p.setStrokeCap(Paint.Cap.ROUND);
        return new View(this){
            @Override protected void onDraw(Canvas c){
                float s=dp(size)/24f;c.translate((getWidth()-dp(size))/2f,(getHeight()-dp(size))/2f);
                c.scale(s,s);c.drawPath(path,p);
            }
        };
    }
    View action(String path,String hint,int size,int tint,View.OnClickListener click){
        View v=icon(path,size,tint,path.equals(PLAY)||path.equals(PAUSE));v.setContentDescription(hint);
        v.setOnClickListener(click);return v;
    }
    LinearLayout chip(String path,String text,int fg,int bg,View.OnClickListener click){
        LinearLayout l=row();l.setGravity(C);pad(l,13,0);round(l,25,bg);
        l.addView(icon(path,18,fg,path.equals(PLAY)),dp(19),dp(22));gap(l,5);
        l.addView(label(text,14,fg,true));l.setOnClickListener(click);return l;
    }
    void mount(View root){
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });
        setContentView(root);
    }
    void toast(String msg){Toast.makeText(this,msg,Toast.LENGTH_SHORT).show();}
    ScrollView scroll(View content){
        ScrollView s=new ScrollView(this);s.setVerticalScrollBarEnabled(false);
        s.addView(content,new ScrollView.LayoutParams(FULL,AUTO));return s;
    }
    HorizontalScrollView strip(View content){
        HorizontalScrollView s=new HorizontalScrollView(this);s.setHorizontalScrollBarEnabled(false);s.addView(content);return s;
    }
    void ui(Runnable r){runOnUiThread(()->{if(!isDestroyed()&&!isFinishing())r.run();});}
    static String clock(long ms){
        long s=Math.max(0,ms)/1000;
        return String.format(java.util.Locale.ROOT,s>=3600?"%d:%02d:%02d":"%2$02d:%3$02d",s/3600,s/60%60,s%60);
    }
}
