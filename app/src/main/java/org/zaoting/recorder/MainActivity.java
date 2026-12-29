package org.zaoting.recorder;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;

import static org.zaoting.recorder.Ui.*;

public final class MainActivity extends Activity {
    Store store;
    private LinearLayout root;
    private Desk home;
    private Workspace studio;
    private boolean visible;
    private int page;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(this);
        root = new LinearLayout(this) {
            private final Paint nav = new Paint();
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                nav.setColor(page==2 ? PAPER : WHITE);
                canvas.drawRect(0,getHeight()-getPaddingBottom(),getWidth(),getHeight(),nav);
            }
        };
        root.setWillNotDraw(false);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(PAPER);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v,insets) -> {
                Insets in = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                    | WindowInsets.Type.ime());
                v.setPadding(in.left,in.top,in.right,in.bottom);
                return insets;
            });
        }
        setContentView(root);
        home = new Desk(this);
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::back);
        go(state!=null ? state.getInt("page") : "workspace".equals(getIntent().getAction()) ? 2 : 0);
    }
    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if ("workspace".equals(i.getAction()) && page!=2) go(2);
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("page",page);
    }
    @Override protected void onStart() { super.onStart(); visible=true; if (studio!=null) studio.enter(); else home.refresh(); }
    @Override protected void onStop() { visible=false; if (studio!=null) studio.leave(); else home.leave(); super.onStop(); }
    @Override public void onRequestPermissionsResult(int request,String[] p,int[] grants) {
        super.onRequestPermissionsResult(request,p,grants);
        if (studio!=null && visible) studio.permissions(request);
    }
    @Override public void onBackPressed() { back(); }
    void back() {
        if (page==0) moveTaskToBack(true);
        else if (page!=4 || !home.closePlayer()) go(0);
    }
    void go(int next) {
        if (studio!=null) { studio.leave(); studio=null; }
        home.leave();
        root.removeAllViews();
        page=next;
        root.invalidate();
        if (next==2) {
            studio = new Workspace(this);
            studio.build(root);
            if (visible) studio.enter();
        } else home.build(root,next);
    }
}
