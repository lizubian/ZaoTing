package org.zaoting.recorder;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.util.*;

final class Workspace extends Ui {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private CaptureService service;
    private boolean bound, entered, permissionAsked;
    private int threshold = -1;
    private TextureView preview;
    private TextView cover, status, rear, front, type, db, limits, start, stop, place;
    private Switch location;
    private Plot spectrum,wave;
    private ScrollView scroll;
    private TextView mode;

    Workspace(MainActivity a) { super(a); }

    void build(LinearLayout root) {
        LinearLayout header=put(root,header("现场录制",true),54,0);
        header.removeViewAt(header.getChildCount()-1);
        add(header,button("档案",0,GREEN,0,14,()->a.go(4)),55,FILL,0,0,0);
        scroll=add(root,new ScrollView(a),FILL,0,1,0,0);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout p=col();
        pad(p,gutter(),8);
        scroll.addView(p);
        LinearLayout split=put(p,row(),WRAP,0);
        split.setGravity(Gravity.TOP);
        int width=a.getResources().getConfiguration().screenWidthDp-2*gutter();
        int height=a.getResources().getConfiguration().screenHeightDp;
        int camWidth=wide()?Math.min((width-20)/2,Math.max(160,(height-232)*9/16))
            :Math.min(180,Math.round((width-10)*.43f));
        int camHeight=Math.round(camWidth*16f/9);
        LinearLayout left=add(split,col(),camWidth,WRAP,0,0,0);
        LinearLayout right=flex(split,col(),WRAP,wide()?20:10);
        FrameLayout camera=put(left,new FrameLayout(a),camHeight,0);
        camera.setBackground(bg(0xff0e2421,0,0));
        preview=new TextureView(a);
        camera.addView(preview,new FrameLayout.LayoutParams(FILL,FILL));
        cover=center("正在准备预览…",14,WHITE,false);
        pad(cover,18,8);
        camera.addView(cover,new FrameLayout.LayoutParams(FILL,FILL));
        click(cover,()->{ if (!allowed()) ask(); else if (service!=null && service.error!=null) {leave(); enter();} });
        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture t,int w,int h) { attach(); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t,int w,int h) { attach(); }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) {
                if (service!=null) service.preview(null,0,0);
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture t) {}
        });
        LinearLayout cameras=put(wide()?left:p,row(),46,10);
        rear=flex(cameras,button("后置",WHITE,INK,0,14,()->camera(false)),FILL,0);
        front=flex(cameras,button("前置",WHITE,INK,0,14,()->camera(true)),FILL,8);
        selectCamera(store.prefs.getBoolean("front",false));
        LinearLayout panel=put(right,col(),wide()?WRAP:camHeight,0);
        panel.setBackground(bg(DARK,18,0));
        pad(panel,wide()?18:10,wide()?16:10);
        LinearLayout meter=put(panel,row(),wide()?68:44,0);
        db=flex(meter,text("—",wide()?40:30,LIME,true),FILL,0);
        db.setSingleLine();
        db.setAutoSizeTextTypeUniformWithConfiguration(14,wide()?40:30,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        add(meter,text("估算 dB",12,WHITE,false),WRAP,FILL,0,0,4);
        spectrum=add(panel,new Plot(a,true),FILL,wide()?92:0,wide()?0:1,6,0);
        wave=add(panel,new Plot(a,false),FILL,wide()?92:0,wide()?0:1,7,0);
        limits=put(panel,text("",12,WHITE,false),WRAP,9);
        updateLimit();
        LinearLayout items=card(wide()?right:p,12);
        mode=put(items,button("",MINT,DARK,0,14,()->{
            if (locked()) return;
            new AlertDialog.Builder(a).setTitle("录制方式")
                .setItems(new String[]{"留存模式 · 无水印、无应用录音增益","水印模式 · 叠加时间及估算值，允许增益"},(d,i)->{
                    store.prefs.edit().putBoolean("clean",i==0).apply();
                    if (service!=null) service.reload();
                    updateMode();
                }).show();
        }),46,0);
        updateMode();
        type=put(items,button(a.getString(R.string.capture_category,store.type()),GRAY,INK,0,14,()->{
            if (locked()) return;
            new AlertDialog.Builder(a).setTitle("记录分类")
                .setSingleChoiceItems(Store.TYPES,Arrays.asList(Store.TYPES).indexOf(store.type()),(d,i)->{
                    store.prefs.edit().putString("type",Store.TYPES[i]).apply();
                    type.setText(a.getString(R.string.capture_category,store.type()));
                    d.dismiss();
                }).show();
        }),46,9);
        LinearLayout loc=put(items,row(),52,5);
        place=flex(loc,text("",14,INK,false),FILL,0);
        location=add(loc,new Switch(a),WRAP,FILL,0,0,0);
        location.setContentDescription("地点备注");
        location.setOnClickListener(v -> togglePlace());
        updatePlace();
        click(loc,this::togglePlace);
        click(place,()->{if (!locked()) editPlace();});
        divider(items,1);
        put(items,button("录音增益、自动标记与校准   ›",0,GREEN,0,14,()->{
            if (!locked()) new Tuning(a).show(()->{
                if (service!=null) service.reload();
                updateLimit();
            });
        }),48,3);
        body(wide()?right:p,"估算值仅供定位片段。录制时可退到后台，通过通知停止。手动标记会锁定所在分段。请勿拍摄他人私密空间。");
        LinearLayout footer=put(root,col(),WRAP,0);
        pad(footer,gutter(),10);
        status=put(footer,center("准备中",13,MUTED,false),WRAP,0);
        LinearLayout actions=put(footer,row(),52,9);
        start=flex(actions,button("开始录制",DARK,WHITE,0,17,this::begin),FILL,0);
        stop=flex(actions,button("停止并保存",RED,WHITE,0,16,()->{
            if (service!=null && service.recording() && !service.busy) service.stopRecording();
        }),FILL,8);
        stop.setVisibility(View.GONE);
    }

    private void updateMode() {
        mode.setText(store.clean()?"留存模式    无水印、无应用增益    ›":"水印模式    时间、读数及分类    ›");
    }

    private void updateLimit() {
        threshold=store.limit(System.currentTimeMillis());
        limits.setText(a.getString(R.string.mark_threshold,threshold));
    }
    private boolean locked() {
        if (service!=null && (service.busy || service.recording())) {
            toast("请先停止录制再更改设置");
            return true;
        }
        return false;
    }
    private void updatePlace() {
        String s=store.place();
        location.setChecked(!s.isEmpty());
        place.setText(s.isEmpty()?"添加地点备注":"地点  "+s+"  ✎");
    }
    private void togglePlace() {
        updatePlace();
        if (locked()) return;
        if (!location.isChecked()) editPlace();
        else {
            store.prefs.edit().putBoolean("location",false).apply();
            updatePlace();
        }
    }
    private void editPlace() {
        input("地点备注（水印模式会写入画面）",store.prefs.getString("label",""),"例如 客厅、卧室",16,s->{
            store.prefs.edit().putBoolean("location",!s.isEmpty()).putString("label",s).apply();
            updatePlace();
        });
    }
    private void camera(boolean f) {
        if (!locked() && service!=null) service.switchTo(f);
    }
    private void selectCamera(boolean f) {
        rear.setBackground(bg(f?WHITE:LIME,14,f?LINE:0));
        front.setBackground(bg(!f?WHITE:LIME,14,!f?LINE:0));
        front.setSelected(f);
    }

    private boolean allowed() {
        return a.checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED &&
            a.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED;
    }
    private void ask() {
        if (permissionAsked && !a.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
                && !a.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+a.getPackageName())));
            return;
        }
        permissionAsked=true;
        a.requestPermissions(new String[]{Manifest.permission.CAMERA,Manifest.permission.RECORD_AUDIO},11);
    }
    void permissions(int code) {
        if (preview==null) return;
        if (code==RecordingAccess.NOTICE_REQUEST) RecordingAccess.denied(this,code,RecordingAccess.VIDEO);
        else if (allowed()) bind();
        refreshAccess();
    }
    void refreshAccess() {
        if (start==null || (service!=null && service.recording())) return;
        start.setText(idleAction());
    }
    private String idleAction() {
        if (!allowed()) return "授权相机和麦克风";
        return RecordingAccess.check(a,RecordingAccess.VIDEO)==RecordingAccess.Step.READY?"开始录制":"开启录制通知";
    }
    private void begin() {
        if (!allowed()) { ask(); return; }
        if (locked()) return;
        if (service==null || !service.audioReady || !service.cameraReady) {
            toast("请先确认摄像头和麦克风可用");
            return;
        }
        if (!RecordingAccess.ready(this,RecordingAccess.VIDEO)) return;
        try { a.startForegroundService(new Intent(a,CaptureService.class).setAction(CaptureService.START)); }
        catch (RuntimeException e) { toast("录制启动失败，请返回录制页重试"); }
    }

    void enter() {
        if (entered) return;
        entered=true;
        refreshAccess();
        if (preview!=null) {
            if (allowed()) bind();
            else if (!permissionAsked) ask();
        }
        tick.run();
    }
    void leave() {
        entered=false;
        handler.removeCallbacksAndMessages(null);
        if (service!=null) service.preview(null,0,0);
        if (bound) a.unbindService(connection);
        bound=false;
        service=null;
    }
    private void bind() {
        if (!bound && entered) bound=a.bindService(new Intent(a,CaptureService.class),connection,Context.BIND_AUTO_CREATE);
    }
    private final ServiceConnection connection=new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n,IBinder b) {
            service=((CaptureService.Local)b).get();
            attach();
        }
        @Override public void onServiceDisconnected(ComponentName n) { service=null; }
    };
    private void attach() {
        if (service!=null && preview.isAvailable()) service.preview(new Surface(preview.getSurfaceTexture()),preview.getWidth(),preview.getHeight());
    }
    private final Runnable tick = new Runnable() {
        boolean lastRecording, lastBusy;
        @Override public void run() {
            if (!entered) return;
            CaptureService s=service;
            boolean recording=s!=null && s.recording(), busy=s!=null && s.busy;
            boolean ready=s!=null && s.audioReady && s.cameraReady;
            if (threshold!=store.limit(System.currentTimeMillis())) updateLimit();
            String failure=s==null?null:s.error;
            if (ready && failure==null) cover.setVisibility(View.GONE);
            else {
                cover.setVisibility(View.VISIBLE);
                cover.setText(failure!=null?failure+"\n点击重试":!allowed()?"点击授权相机和麦克风\n仅在开始录制后保存文件":"正在准备预览…");
            }
            if (recording!=lastRecording || busy!=lastBusy) {
                lastRecording=recording;
                lastBusy=busy;
                start.setText(recording?"标记此刻":idleAction());
                start.setEnabled(!busy);
                start.setAlpha(busy?.5f:1);
                stop.setVisibility(recording?View.VISIBLE:View.GONE);
                stop.setEnabled(!busy);
                click(start,()->{
                    if (!recording) { begin(); return; }
                    long ms=service==null?-1:service.mark();
                    if (ms>=0) toast("已标记  "+Store.duration(ms));
                });
            }
            status.setTextColor(recording?RED:MUTED);
            status.setText(busy?"正在处理，请稍候…":recording?"正在录制   "+Store.duration(s.elapsed()):
                failure!=null?"设备异常，请点预览重试":ready?"预览中  ·  尚未保存音视频":!allowed()?"请点预览授权相机和麦克风":"正在准备摄像头和麦克风");
            if (s!=null) {
                if (s.front!=front.isSelected()) selectCamera(s.front);
                Signal.Reading r=s.reading;
                db.setText(String.format(Locale.ROOT,"%.1f",r.db()));
                db.setTextColor(r.db()>=threshold?0xffffbc85:LIME);
                spectrum.update(r.bars()); wave.update(r.wave());
            }
            handler.postDelayed(this,150);
        }
    };

    static final class Plot extends View {
        private final boolean spectrum;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float[] values;
        public Plot(Context c) { this(c,true); }
        Plot(Context c,boolean s) {
            super(c);
            spectrum=s;
            setBackgroundColor(PANEL);
            setContentDescription(s?"频谱图":"波形图");
        }
        void update(float[] v) { values=v; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float d=getResources().getDisplayMetrics().density;
            float w=getWidth()-16*d, h=getHeight()-33*d;
            c.translate(8*d,0);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(11*d);
            paint.setColor(0xffe1eee3);
            c.drawText(spectrum?"频谱图":"波形图",0,17*d,paint);
            if (values==null) return;
            paint.setColor(spectrum?LIME:TEAL);
            c.translate(0,26*d);
            if (spectrum) {
                float dx=w/values.length;
                for (int i=0;i<values.length;i++)
                    c.drawRoundRect(i*dx,h-Math.max(1.5f*d,values[i]*h),i*dx+dx*.67f,h,dx*.32f,dx*.32f,paint);
            } else {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(.5f*d);
                paint.setAlpha(80);
                c.drawLine(0,h/2,w,h/2,paint);
                paint.setAlpha(255);
                paint.setStrokeWidth(1.6f*d);
                for (int k=0;k<2;k++) {
                    path.reset();
                    for (int i=0;i<values.length;i++) {
                        float x=w*i/(values.length-1), y=h*(.25f+.5f*k+values[i]*(k==0?.2f:-.2f));
                        if (i==0) path.moveTo(x,y); else path.lineTo(x,y);
                    }
                    c.drawPath(path,paint);
                }
            }
        }
    }
}
