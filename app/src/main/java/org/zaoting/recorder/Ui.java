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
    static final int WHITE=0xffffffff, PAPER=0xfff5f6f0, INK=0xff162f2b, MUTED=0xff5c706b, DARK=0xff103d37,
        PANEL=0xff204b44, LIME=0xffd0f48b, BLUE=0xff126353, RED=0xffb73c30, LINE=0xffdee6df,
        GREEN=0xff166758, ORANGE=0xff99501c, GRAY=0xffedf1eb, MINT=0xffdff0e4, TEAL=0xff8edad1;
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
        t.setBackground(bg(color,13,stroke));
        t.setSingleLine();
        t.setAutoSizeTextTypeUniformWithConfiguration(10,sp,1,TypedValue.COMPLEX_UNIT_SP);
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
        Dialog dialog=new AlertDialog.Builder(a).setTitle(title).setView(box).setNegativeButton("取消",null)
            .setPositiveButton("保存",(d,i)->save.accept(field.getText().toString().trim())).create();
        holdOrientation(dialog);
        dialog.show();
    }
    private void holdOrientation(Dialog dialog) {
        a.orientation(true);
        dialog.setOnDismissListener(d->{ if (!a.isDestroyed()) a.orientation(false); });
    }
    LinearLayout header(String title, boolean back) {
        LinearLayout bar = row();
        if (back) {
            View arrow=add(bar,icon("back",INK),48,48,0,0,0);
            arrow.setContentDescription("返回");
            click(arrow,a::back);
        }
        flex(bar,center(title,18,INK,true),52,0);
        if (back) add(bar,new View(a),48,44,0,0,0);
        return bar;
    }
    void divider(LinearLayout p,int top) {
        View v = put(p,new View(a),1,top);
        v.setBackgroundColor(LINE);
    }

    static boolean twoColumns(int width,float scale) {
        // Leave room for both columns, the center gap and larger accessibility fonts.
        return width>=600 && width>=60+Math.ceil(510*scale);
    }
    boolean wide() {
        android.content.res.Configuration c=a.getResources().getConfiguration();
        return twoColumns(c.screenWidthDp,c.fontScale);
    }
    boolean shortWindow() { return a.getResources().getConfiguration().screenHeightDp<700; }
    int gutter() {
        int width=a.getResources().getConfiguration().screenWidthDp;
        return wide() && width>=700 ? Math.max(32,(width-960)/2) : 18;
    }
    LinearLayout card(LinearLayout parent,int margin) {
        LinearLayout box=put(parent,col(),WRAP,margin);
        box.setBackground(bg(WHITE,20,LINE));
        pad(box,16,15);
        return box;
    }
    TextView body(LinearLayout p,String s) {
        TextView t=put(p,text(s,14,MUTED,false),WRAP,7);
        t.setLineSpacing(dp(4),1.05f);
        return t;
    }
    TextView heading(LinearLayout p,String s) {
        return put(p,text(s,18,INK,true),WRAP,23);
    }
    View icon(String name,int color) { return new Art.Icon(a,name,color); }
    EditText field(LinearLayout p,String label,String value,String hint,int lines,int max) {
        put(p,text(label,13,INK,true),WRAP,14);
        EditText f=put(p,new EditText(a),WRAP,6);
        f.setTextSize(15);
        f.setTextColor(INK);
        f.setHintTextColor(MUTED);
        f.setBackground(bg(PAPER,11,LINE));
        pad(f,12,11);
        f.setSingleLine(lines==1);
        f.setMinLines(lines);
        f.setGravity(Gravity.TOP|Gravity.START);
        f.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        f.setHint(hint);
        f.setContentDescription(label);
        f.setText(value);
        return f;
    }
    void open(String url) {
        try { a.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse(url))); }
        catch (android.content.ActivityNotFoundException e) { copy(url); }
    }
    void copy(String content) {
        android.content.ClipData data=android.content.ClipData.newPlainText("噪停记录",content);
        if (android.os.Build.VERSION.SDK_INT>=33) {
            android.os.PersistableBundle bundle=new android.os.PersistableBundle();
            bundle.putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE,true);
            data.getDescription().setExtras(bundle);
        }
        a.getSystemService(android.content.ClipboardManager.class).setPrimaryClip(data);
        toast("已复制到剪贴板");
    }

    class Sheet {
        final Dialog dialog = new Dialog(a);
        final LinearLayout panel = col();
        final TextView close;
        Sheet(String title) {
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            ScrollView scroll = new ScrollView(a);
            scroll.setBackground(bg(WHITE,22,0));
            scroll.setClipToOutline(true);
            pad(panel,19,17);
            scroll.addView(panel);
            LinearLayout top = put(panel,row(),34,0);
            flex(top,text(title,17,INK,true),FILL,0);
            close = add(top,center("×",26,MUTED,false),32,FILL,0,0,0);
            close.setContentDescription("关闭");
            click(close,dialog::dismiss);
            divider(panel,4);
            dialog.setContentView(scroll);
        }
        void show() {
            holdOrientation(dialog);
            dialog.show();
            Window w = dialog.getWindow();
            w.setLayout(Math.min(dp(590),(int)(a.getResources().getDisplayMetrics().widthPixels*.89f)),WRAP);
            w.setDimAmount(.62f);
        }
    }
}
