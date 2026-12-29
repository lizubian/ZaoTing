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
    private boolean bound, entered, permissionAsked, waitingNotice;
    private int revision = -1;
    private TextureView preview;
    private TextView cover, status, rear, front, type, db, limits, start, stop, place;
    private Switch location;
    private Plot spectrum,wave;
    private ScrollView scroll;
    private Review review;

    Workspace(MainActivity a) { super(a); }

    void buildHistory(LinearLayout root) {
        put(root,header("录制历史",true),44,0);
        scroll=add(root,new ScrollView(a),FILL,0,1,0,0);
        scroll.setBackgroundColor(DARK);
        LinearLayout p=col();
        pad(p,15,0);
        scroll.addView(p);
        review=new Review(a,p,scroll);
        put(p,new View(a),22,0);
    }

    void build(LinearLayout root) {
        put(root,header("",true),44,0);
        LinearLayout body=add(root,col(),FILL,0,1,0,0);
        body.setBackgroundColor(DARK);
        LinearLayout banner = put(body,col(),WRAP,0);
        pad(banner,15,7);
        status=put(banner,center("●  正在准备摄像头和麦克风",14,0xffd1dce1,false),38,0);
        status.setBackground(bg(0xff2a3339,7,0xff3f484f));
        scroll = add(body,new ScrollView(a),FILL,0,1,0,0);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout p=col();
        p.setPadding(dp(15),0,dp(15),dp(24));
        scroll.addView(p);
        FrameLayout camera=put(p,new FrameLayout(a),Math.min(262,Math.round(
            (a.getResources().getDisplayMetrics().widthPixels/a.getResources().getDisplayMetrics().density-30)*.67f)),0);
        camera.setBackgroundColor(0xff0d131a);
        preview=new TextureView(a);
        camera.addView(preview,new FrameLayout.LayoutParams(FILL,FILL));
        cover=center("正在准备预览…",14,MUTED,false);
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
        LinearLayout cameras = put(p,row(),36,10);
        rear = flex(cameras,button("后置摄像头",PANEL,WHITE,0,13,()->camera(false)),FILL,0);
        front = flex(cameras,button("前置摄像头",PANEL,WHITE,0,13,()->camera(true)),FILL,8);
        selectCamera(store.prefs.getBoolean("front",false));
        type=put(p,button("当前选择："+store.type(),PANEL,ORANGE,0xff555f6e,14,()->{
            if (locked()) return;
            new AlertDialog.Builder(a).setTitle("选择噪音类型")
                .setSingleChoiceItems(Store.TYPES,Arrays.asList(Store.TYPES).indexOf(store.type()),(d,i)->{
                    store.prefs.edit().putString("type",Store.TYPES[i]).apply();
                    type.setText("当前选择："+store.type());
                    d.dismiss();
                }).show();
        }),42,10);
        LinearLayout loc=put(p,row(),49,10);
        pad(loc,11,0);
        loc.setBackground(bg(PANEL,6,0xff555f6e));
        place=flex(loc,text("",12,0xffd6dce6,false),FILL,0);
        location=add(loc,new Switch(a),WRAP,FILL,0,0,0);
        location.setContentDescription("位置水印");
        location.setOnClickListener(v -> togglePlace());
        updatePlace();
        click(loc,this::togglePlace);
        click(place,()->{if (!locked()) editPlace();});
        LinearLayout options = put(p,row(),54,7);
        pad(options,11,4);
        options.setBackground(bg(PANEL,6,0xff555f6e));
        LinearLayout desc = flex(options,col(),WRAP,0);
        put(desc,text("🎚️ 录音增强与噪声识别设置",14,WHITE,false),WRAP,0);
        put(desc,text("调整录音放大倍数、识别灵敏度和分贝校准。",10,MUTED,false),WRAP,3);
        add(options,center("›",24,MUTED,false),22,FILL,0,0,0);
        click(options,()->{ if (!locked()) new Tuning(a).show(()->{
            if (service!=null) service.reload();
            updateLimit();
        }); });
        LinearLayout plots = put(p,row(),92,10);
        spectrum=flex(plots,new Plot(a,true),FILL,0);
        wave=flex(plots,new Plot(a,false),FILL,7);
        LinearLayout meter=put(p,row(),65,6);
        meter.setBackground(bg(PANEL,6,0));
        db=flex(meter,center("00.0",31,GREEN,false),FILL,0);
        db.setSingleLine();
        db.setAutoSizeTextTypeUniformWithConfiguration(14,31,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        add(meter,text("dB  ",12,GREEN,false),WRAP,WRAP,0,21,0);
        limits=add(meter,text("",11,0xffc2cbd9,false),176,FILL,0,0,6);
        updateLimit();
        LinearLayout actions=put(p,row(),48,12);
        start=flex(actions,button("🎙️ 开始录制",GREEN,Color.BLACK,WHITE,17,this::begin),FILL,0);
        stop=flex(actions,button("⏹️ 停止录制",RED,Color.BLACK,WHITE,17,()->{
            if (service!=null && service.recording() && !service.busy) service.stopRecording();
        }),FILL,8);
        stop.setAlpha(.4f);
        stop.setEnabled(false);
        review=new Review(a,p,scroll);
    }

    private void updateLimit() {
        limits.setText("标记阈值  ·  分贝为估算值\n昼间 (6–22 时)   "+store.prefs.getInt("day",55)+" dB\n夜间 (22–6 时)   "+store.prefs.getInt("night",45)+" dB");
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
        place.setText(s.isEmpty()?"水印带上大致位置（手动填写，默认关闭）":"水印位置："+s+"  ✎");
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
        input("位置水印（手动填写）",store.prefs.getString("label",""),"例如 客厅、卧室",16,s->{
            store.prefs.edit().putBoolean("location",!s.isEmpty()).putString("label",s).apply();
            updatePlace();
        });
    }
    private void camera(boolean f) {
        if (!locked() && service!=null) service.switchTo(f);
    }
    private void selectCamera(boolean f) {
        rear.setBackground(bg(f?PANEL:0xff1d604d,6,f?0xff414958:0xff2b9067));
        front.setBackground(bg(!f?PANEL:0xff1d604d,6,!f?0xff414958:0xff2b9067));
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
        if (code==12 && waitingNotice) { waitingNotice=false; begin(); }
        else if (allowed()) bind();
    }
    private void begin() {
        if (!allowed()) { ask(); return; }
        if (locked()) return;
        if (service==null || !service.audioReady || !service.cameraReady) {
            toast("请先确认摄像头和麦克风可用");
            return;
        }
        if (Build.VERSION.SDK_INT>=33 && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED
            && !store.prefs.getBoolean("notifAsked",false)) {
            waitingNotice=true;
            store.prefs.edit().putBoolean("notifAsked",true).apply();
            a.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},12);
            return;
        }
        review.unload();
        try { a.startForegroundService(new Intent(a,CaptureService.class).setAction(CaptureService.START)); }
        catch (RuntimeException e) { toast("录制启动失败，请返回工作台重试"); }
    }

    void enter() {
        if (entered) return;
        entered=true;
        if (preview!=null) {
            if (allowed()) bind();
            else if (!permissionAsked) ask();
        }
        review.resume();
        tick.run();
    }
    void leave() {
        entered=false;
        handler.removeCallbacksAndMessages(null);
        if (service!=null) service.preview(null,0,0);
        if (bound) a.unbindService(connection);
        bound=false;
        service=null;
        review.suspend();
    }
    private void tickReview() {
        review.tick();
        handler.postDelayed(tick,125);
    }
    private void bind() {
        if (!bound && entered) bound=a.bindService(new Intent(a,CaptureService.class),connection,Context.BIND_AUTO_CREATE);
    }
    private final ServiceConnection connection=new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n,IBinder b) {
            service=((CaptureService.Local)b).get();
            revision=service.revision;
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
            if (preview==null) { tickReview(); return; }
            CaptureService s=service;
            boolean recording=s!=null && s.recording(), busy=s!=null && s.busy;
            boolean ready=s!=null && s.audioReady && s.cameraReady;
            if (s!=null && s.revision!=revision) {
                revision=s.revision;
                review.refresh();
            }
            String failure=s==null?null:s.error;
            if (ready && failure==null) cover.setVisibility(View.GONE);
            else {
                cover.setVisibility(View.VISIBLE);
                cover.setText(failure!=null?failure+"\n点击重试":!allowed()?"点击授权相机和麦克风\n仅在开始录制后保存文件":"正在准备预览…");
            }
            if (recording!=lastRecording || busy!=lastBusy) {
                lastRecording=recording;
                lastBusy=busy;
                status.setBackground(bg(recording?0xff4b3039:0xff2a3339,7,recording?0xffa63c4a:0xff3f484f));
                start.setText(recording?"🎙️ 录制中…":"🎙️ 开始录制");
                start.setEnabled(!recording && !busy);
                start.setAlpha(recording || busy?.48f:1);
                stop.setEnabled(recording && !busy);
                stop.setAlpha(recording && !busy?1:.4f);
            }
            status.setText(busy?"正在处理，请稍候…":recording?"🔴  正在录制   "+Store.duration(s.elapsed()):
                failure!=null?"设备异常，点击预览区重试":ready?"●  准备就绪，点击开始录制按钮开始":!allowed()?"请授权相机和麦克风，或查看历史记录":"●  正在准备摄像头和麦克风");
            if (s!=null) {
                if (s.front!=front.isSelected()) selectCamera(s.front);
                Signal.Reading r=s.reading;
                db.setText(String.format(Locale.ROOT,"%04.1f",r.db()));
                db.setTextColor(r.db()>=store.limit(System.currentTimeMillis())?RED:GREEN);
                spectrum.update(r.bars()); wave.update(r.wave());
            }
            tickReview();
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
            setBackgroundColor(0xff1f2936);
            setContentDescription(s?"频谱图":"波形图");
        }
        void update(float[] v) { values=v; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float d=getResources().getDisplayMetrics().density;
            float w=getWidth()-16*d, h=getHeight()-33*d;
            c.translate(8*d,0);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(11*d);
            paint.setColor(0xffc6cdda);
            c.drawText(spectrum?"频谱图":"波形图",0,17*d,paint);
            if (values==null) return;
            paint.setColor(spectrum?0xff33c8ae:TEAL);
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
