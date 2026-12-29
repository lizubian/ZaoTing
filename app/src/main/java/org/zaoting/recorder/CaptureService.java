package org.zaoting.recorder;

import android.annotation.SuppressLint;
import android.app.*;
import android.content.Intent;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.media.*;
import android.os.*;
import android.util.Log;
import android.util.Size;
import android.view.Surface;
import android.widget.Toast;

import java.util.*;

public final class CaptureService extends Service {
    static final String START = "record", STOP = "stop";
    final class Local extends Binder {
        CaptureService get() { return CaptureService.this; }
    }
    private final Local binder = new Local();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread renderThread = new HandlerThread("CameraGL");
    private Handler gl;
    private Renderer renderer;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private int generation;
    private Store store;
    private Thread mic;
    private PowerManager.WakeLock wake;
    private volatile boolean destroyed, failed;
    private volatile Movie movie;
    // Immutable reading only, so the dashboard can show an active session without binding the camera.
    static volatile Signal.Reading activeReading;
    private volatile Signal.Options options;
    private volatile int threshold;
    volatile Signal.Reading reading = Signal.Reading.EMPTY;
    volatile boolean front, cameraReady, audioReady, busy;
    volatile String error;

    long mark() {
        Movie current = movie;
        return current==null ? -1 : current.mark();
    }
    boolean recording() { return movie != null; }
    long elapsed() {
        Movie m = movie;
        return m == null ? 0 : m.elapsedUs()/1000;
    }

    @Override public void onCreate() {
        super.onCreate();
        store = new Store(this);
        options = store.options();
        threshold = store.limit(System.currentTimeMillis());
        front = store.prefs.getBoolean("front",false);
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"ZaoTing:capture");
        renderThread.start();
        gl = new Handler(renderThread.getLooper());
        gl.post(() -> {
            try {
                renderer = new Renderer();
                renderer.init();
                openCamera();
            } catch (Exception e) { fail("相机初始化失败",e); }
        });
        mic = new Thread(this::readMic,"Microphone");
        mic.start();
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    void reload() { if (!recording()) options = store.options(); }

    void preview(Surface target,int width,int height) {
        if (destroyed || !gl.post(() -> {
            try { renderer.setPreview(target,width,height); }
            catch (Exception ex) { Log.w("Capture","Preview surface lost",ex); }
        })) {
            if (target != null) target.release();
        }
    }

    void switchTo(boolean useFront) {
        if (recording() || busy || front == useFront) return;
        cameraReady = false;
        gl.post(() -> {
            if (movie != null || destroyed) return;
            front = useFront;
            store.prefs.edit().putBoolean("front",front).apply();
            try { openCamera(); } catch (Exception e) { fail("切换摄像头失败",e); }
        });
    }

    private void closeCamera() {
        generation++;
        cameraReady = false;
        if (session != null) session.close();
        if (camera != null) camera.close();
        session = null;
        camera = null;
    }

    @SuppressLint("MissingPermission")
    private void openCamera() throws Exception {
        closeCamera();
        int token = generation;
        CameraManager manager = getSystemService(CameraManager.class);
        String[] ids = manager.getCameraIdList();
        if (ids.length == 0) throw new IllegalStateException("未找到摄像头");
        String id = ids[0];
        int side = front ? CameraCharacteristics.LENS_FACING_FRONT : CameraCharacteristics.LENS_FACING_BACK;
        for (String candidate : ids) {
            if (Objects.equals(manager.getCameraCharacteristics(candidate).get(CameraCharacteristics.LENS_FACING), side)) {
                id = candidate;
                break;
            }
        }
        CameraCharacteristics c = manager.getCameraCharacteristics(id);
        front = Objects.equals(c.get(CameraCharacteristics.LENS_FACING),CameraCharacteristics.LENS_FACING_FRONT);
        // Natural-landscape tablets can report a rotated display even in portrait.
        android.hardware.display.DisplayManager displays=getSystemService(android.hardware.display.DisplayManager.class);
        android.view.Display display=displays.getDisplay(android.view.Display.DEFAULT_DISPLAY);
        int degrees=display==null?0:display.getRotation()*90;
        int rotation = (c.get(CameraCharacteristics.SENSOR_ORIENTATION)+(front?degrees:-degrees)+360)%360;
        store.prefs.edit().putBoolean("front",front).apply();
        Size[] sizes = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP).getOutputSizes(SurfaceTexture.class);
        Size size = Arrays.stream(sizes).min(Comparator.comparingInt(s ->
            Math.abs(s.getWidth()-1280) + Math.abs(s.getHeight()-720)))
            .orElseThrow(()-> new IllegalStateException("摄像头没有可用的输出尺寸"));
        Surface source = renderer.camera(size.getWidth(),size.getHeight(),rotation,gl, () -> {
            if (destroyed || failed || generation != token) return;
            try {
                Movie current = movie;
                renderer.render(current,reading.db(),threshold);
                cameraReady = true;
            } catch (Exception ex) { fail("画面处理失败",ex); }
        });
        manager.openCamera(id,new CameraDevice.StateCallback() {
            @Override public void onOpened(CameraDevice device) {
                if (token != generation || destroyed) { device.close(); return; }
                camera = device;
                try {
                    CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                    b.addTarget(source);
                    device.createCaptureSession(Collections.singletonList(source),new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession s) {
                            if (generation != token || destroyed) { s.close(); return; }
                            session = s;
                            try { s.setRepeatingRequest(b.build(),null,gl); }
                            catch (Exception e) { fail("无法获取摄像画面",e); }
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession s) {
                            if (generation == token) fail("无法配置相机",null);
                        }
                    },gl);
                } catch (Exception e) { fail("无法启动摄像头",e); }
            }
            @Override public void onDisconnected(CameraDevice d) {
                d.close();
                if (generation == token && !destroyed) fail("摄像头连接中断",null);
            }
            @Override public void onError(CameraDevice d,int code) {
                d.close();
                if (generation == token && !destroyed) fail("摄像头不可用 ("+code+")",null);
            }
        },gl);
    }

    @SuppressLint("MissingPermission")
    private void readMic() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
        AudioRecord record = null;
        try {
            int min = AudioRecord.getMinBufferSize(Signal.RATE,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
            AudioManager manager = getSystemService(AudioManager.class);
            int source = "true".equals(manager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED))
                ? MediaRecorder.AudioSource.UNPROCESSED : MediaRecorder.AudioSource.VOICE_RECOGNITION;
            record = new AudioRecord(source,Signal.RATE,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,
                Math.max(min*2,Signal.BLOCK*12));
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                throw new IllegalStateException("麦克风被占用");
            short[] pcm = new short[Signal.BLOCK];
            Signal.Options active = options;
            Signal signal = new Signal(active);
            int tick = 0;
            while (!destroyed && !failed) {
                int filled = 0;
                while (filled < pcm.length && !destroyed) {
                    int n = record.read(pcm,filled,pcm.length-filled);
                    if (n <= 0) throw new IllegalStateException("录音中断");
                    filled += n;
                }
                if (destroyed) break;
                if (tick++ % 50 == 0) threshold = store.limit(System.currentTimeMillis());
                Movie current = movie;
                if (active != options) { active = options; signal = new Signal(active); }
                reading = signal.process(pcm);
                audioReady = true;
                if (current != null) {
                    current.onAudio(pcm,reading,threshold);
                    if (movie == current) activeReading = reading;
                }
            }
        } catch (Exception e) { if (!destroyed) fail("录音或写入失败",e); }
        finally {
            audioReady = false;
            if (record != null) record.release();
        }
    }

    private void fail(String message,Exception ex) {
        if (destroyed || failed) return;
        failed = true;
        error = message + (ex != null && ex.getMessage()!=null ? " · "+ex.getMessage() : "");
        Log.e("Capture",message,ex);
        main.post(() -> {
            if (!destroyed) {
                Toast.makeText(this,error,Toast.LENGTH_LONG).show();
                stopRecording();
            }
        });
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if (intent == null || !START.equals(intent.getAction())) stopRecording();
        else if (!busy && !recording()) startRecording();
        return START_NOT_STICKY;
    }

    private void startRecording() {
        if (failed || !cameraReady || !audioReady) { stopSelf(); return; }
        busy = true;
        String channel = RecordingAccess.VIDEO;
        if (RecordingAccess.check(this,channel)!=RecordingAccess.Step.READY) {
            busy=false;
            Toast.makeText(this,"请检查麦克风权限和录制通知",Toast.LENGTH_LONG).show();
            stopSelf();
            return;
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(channel,"录制状态",NotificationManager.IMPORTANCE_LOW));
        PendingIntent show = PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class).setAction("workspace"),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this,1,new Intent(this,CaptureService.class).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this,channel).setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("噪停记录 · 正在录制").setContentText("摄像头和麦克风正在使用中，点此返回现场录制")
            .setOngoing(true).setContentIntent(show).setUsesChronometer(true)
            .addAction(new Notification.Action.Builder(null,"停止录制",stop).build()).build();
        try {
            startForeground(7,n);
            wake.acquire(26L * 60 * 60 * 1000);
        } catch (RuntimeException e) { fail("无法启动前台录制",e); return; }
        gl.post(() -> {
            Movie m = new Movie(store);
            try {
                renderer.setEncoder(m.open());
                movie = m;
                busy = false;
            } catch (Exception e) {
                try { m.close(); } catch (Exception ignored) {}
                fail("启动录制失败",e);
            }
        });
    }

    void stopRecording() {
        busy = true;
        gl.post(() -> {
            boolean saved = finishMovie();
            main.post(() -> {
                if (wake.isHeld()) wake.release();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
                busy = false;
                if (!destroyed && saved) Toast.makeText(this,"已保存到本机档案",Toast.LENGTH_SHORT).show();
            });
        });
    }

    private boolean finishMovie() {
        Movie m = movie;
        movie = null;
        activeReading = null;
        if (m == null) return false;
        try {
            try { renderer.setEncoder(null); }
            catch (RuntimeException e) { Log.w("Capture","Encoder surface unavailable",e); }
            boolean saved = m.close();
            if (!saved) error = "本段太短，未保存有效音视频";
            options = store.options();
            return saved;
        } catch (Exception e) {
            Log.e("Capture","Close",e);
            error = "保存失败，请检查可用空间";
            return false;
        }
    }

    @Override public void onDestroy() {
        destroyed = true;
        gl.post(() -> {
            closeCamera();
            finishMovie();
            try {
                if (renderer != null) renderer.close();
            } finally {
                if (wake.isHeld()) wake.release();
                renderThread.quitSafely();
            }
        });
        super.onDestroy();
    }
}
