package org.zaoting.recorder;

import android.app.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.*;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

import static android.view.ViewGroup.LayoutParams.*;

class Ui {
    static final int WHITE=0xffffffff, INK=0xff1c2636, MUTED=0xff9ba9b9, DARK=0xff1d272d,
        PANEL=0xff2e3643, CYAN=0xff00bbce, BLUE=0xff1e91ff, RED=0xffff4558,
        GREEN=0xff2bd675, ORANGE=0xffffa600, GRAY=0xffedf0f4, TEAL=0xff52d6ca;
    static final int FILL=MATCH_PARENT, WRAP=WRAP_CONTENT;
    final MainActivity a;
    final Store store;
    Ui(MainActivity activity) { a=activity; store = a.store; }

    int dp(float n) { return Math.round(n*a.getResources().getDisplayMetrics().density); }
    int size(int n) { return n < 0 ? n : dp(n); }
    GradientDrawable bg(int color,int radius,int border) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        if (border!=0) d.setStroke(dp(1),border);
        return d;
    }
    LinearLayout row() {
        LinearLayout v = new LinearLayout(a);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setOrientation(LinearLayout.HORIZONTAL);
        return v;
    }
    LinearLayout col() {
        LinearLayout v = new LinearLayout(a);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }
    void pad(View v,int x,int y) { v.setPadding(dp(x),dp(y),dp(x),dp(y)); }
    <T extends View> T add(LinearLayout parent,T child,int w,int h,float weight,int marginTop,int left) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(size(w),size(h),weight);
        p.setMargins(dp(left),dp(marginTop),0,0);
        parent.addView(child,p);
        return child;
    }
    <T extends View> T put(LinearLayout p,T child,int h,int top) { return add(p,child,FILL,h,0,top,0); }
    <T extends View> T flex(LinearLayout p,T child,int h,int left) { return add(p,child,0,h,1,0,left); }
    TextView text(String s,float sp,int color,boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setIncludeFontPadding(false);
        t.setLineSpacing(dp(1),1.04f);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    TextView center(String s,float sp,int color,boolean bold) {
        TextView t = text(s,sp,color,bold);
        t.setGravity(Gravity.CENTER);
        return t;
    }
    void click(View v, Runnable action) {
        v.setOnClickListener(x -> action.run());
        TypedValue value = new TypedValue();
        a.getTheme().resolveAttribute(android.R.attr.selectableItemBackground,value,true);
        v.setForeground(a.getDrawable(value.resourceId));
    }
    TextView button(String s,int color,int ink,int stroke,int sp,Runnable event) {
        TextView t = center(s,sp,ink,false);
        t.setBackground(bg(color,6,stroke));
        t.setSingleLine();
        t.setAutoSizeTextTypeUniformWithConfiguration(10,sp,1,TypedValue.COMPLEX_UNIT_SP);
        t.setContentDescription(s);
        pad(t,3,1);
        click(t,event);
        return t;
    }
    void toast(String msg) { Toast.makeText(a,msg,Toast.LENGTH_SHORT).show(); }
    void info(String title,String message) {
        new AlertDialog.Builder(a).setTitle(title).setMessage(message).setPositiveButton("知道了",null).show();
    }
    void confirm(String title,String message,String ok,Runnable yes) {
        new AlertDialog.Builder(a).setTitle(title).setMessage(message).setNegativeButton("取消",null)
            .setPositiveButton(ok,(d,i)->yes.run()).show();
    }
    void input(String title,String value,String hint,int max,java.util.function.Consumer<String> save) {
        EditText field = new EditText(a);
        field.setSingleLine();
        field.setText(value);
        field.setSelection(value.length());
        field.setHint(hint);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        LinearLayout box = col();
        pad(box,20,8);
        put(box,field,52,0);
        new AlertDialog.Builder(a).setTitle(title).setView(box).setNegativeButton("取消",null)
            .setPositiveButton("保存",(d,i)->save.accept(field.getText().toString().trim())).show();
    }
    LinearLayout header(String title, boolean back) {
        LinearLayout bar = row();
        bar.setBackgroundColor(CYAN);
        TextView arrow = add(bar,center(back?"〈":"",21,INK,false),48,44,0,0,0);
        if (back) {
            arrow.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
            arrow.setPadding(0,0,dp(7),0);
            arrow.setContentDescription("返回");
            click(arrow,a::back);
        }
        flex(bar,center(title,17,0xff06131d,false),44,0);
        add(bar,new View(a),48,44,0,0,0);
        return bar;
    }
    void divider(LinearLayout p,int top) {
        View v = put(p,new View(a),1,top);
        v.setBackgroundColor(0xffebedf0);
    }

    class Sheet {
        final Dialog dialog = new Dialog(a);
        final LinearLayout panel = col();
        Sheet(String title) {
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            ScrollView scroll = new ScrollView(a);
            scroll.setBackground(bg(WHITE,13,0));
            scroll.setClipToOutline(true);
            pad(panel,15,15);
            scroll.addView(panel);
            LinearLayout top = put(panel,row(),34,0);
            flex(top,text(title,15,INK,true),FILL,0);
            TextView close = add(top,center("×",26,MUTED,false),32,FILL,0,0,0);
            close.setContentDescription("关闭");
            click(close,dialog::dismiss);
            divider(panel,4);
            dialog.setContentView(scroll);
        }
        void show() {
            dialog.show();
            Window w = dialog.getWindow();
            w.setLayout(Math.min(dp(480),(int)(a.getResources().getDisplayMetrics().widthPixels*.89f)),WRAP);
            w.setDimAmount(.62f);
        }
    }
}
