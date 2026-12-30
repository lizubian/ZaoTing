package org.zaoting.recorder;

import android.annotation.SuppressLint;
import android.app.*;
import android.content.Intent;
import android.media.*;
import android.os.*;
import android.util.Log;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ListenService extends Service {
    static final String START="listen", STOP="endAudio", MARK="markAudio", SHOW="showAudio";
    static final String TRIAL="trial";
    private static final String CHANNEL=RecordingAccess.LISTEN;
    private static final int ID=16;
    record State(SoundGate.Config config,long delay,long elapsed,int buffered,boolean saving,
                 int automatic,int manual,int parts,int background,String reason,Signal.Reading reading,SoundGate.History.Point[] history) {}
    static volatile State live;
    static volatile String lastResult;
    private final AtomicBoolean mark=new AtomicBoolean();
    private volatile boolean stopped;
    private volatile boolean destroyed;
    private Thread worker;
    private Store store;
    private PowerManager.WakeLock lock;
    private NotificationManager notifications;
    private final Handler main=new Handler(Looper.getMainLooper());

    static SoundGate.Config config(Store store) {
        return new SoundGate.Config(store.prefs.getInt("listen.mode",0),store.prefs.getInt("listen.before",30),
            store.prefs.getInt("listen.after",10),store.prefs.getInt("listen.rise",12),
            store.prefs.getInt("listen.duration",480),store.prefs.getInt("listen.delay",0),
            store.prefs.getInt("listen.preset",SoundGate.PRESET_CLASSIC));
    }
    static void reserve(SoundGate.Config cfg) {
        lastResult=null;
        live=new State(cfg,cfg.delayMin()*60000L,0,0,false,0,0,0,-1,"",Signal.Reading.EMPTY,null);
    }
    @Override public IBinder onBind(Intent intent) { return null; }

    private PendingIntent command(String action) {
        return PendingIntent.getService(this,0,new Intent(this,ListenService.class).setAction(action),
            PendingIntent.FLAG_IMMUTABLE);
    }
    private Notification notice(String text,boolean markable,boolean done) {
        PendingIntent show=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class).setAction(SHOW),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b=new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(done?"噪停记录 · 监听已结束":markable?"噪停记录 · 麦克风监听中":"噪停记录 · 等待监听")
            .setContentText(text).setContentIntent(show).setOngoing(!done).setOnlyAlertOnce(true)
            .setAutoCancel(done).setVisibility(Notification.VISIBILITY_PRIVATE);
        if (markable) b.addAction(new Notification.Action.Builder(null,"标记此刻",command(MARK)).build());
        if (!done) b.addAction(new Notification.Action.Builder(null,"停止",command(STOP)).build());
        return b.build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        String action=intent==null?STOP:intent.getAction();
        if (worker!=null) {
            if (STOP.equals(action)) stopped=true;
            if (MARK.equals(action) && live!=null && live.delay()==0) mark.set(true);
            return START_NOT_STICKY;
        }
        if (!START.equals(action)) { stopSelf(); return START_NOT_STICKY; }
        store=new Store(this);
        SoundGate.Config chosen=config(store);
        SoundGate.Config cfg=intent.getBooleanExtra(TRIAL,false)?chosen.trial():chosen;
        reserve(cfg);
        notifications=getSystemService(NotificationManager.class);
        try {
            notifications.createNotificationChannel(new NotificationChannel(CHANNEL,"声音监听",NotificationManager.IMPORTANCE_LOW));
            notifications.cancel(ID+1);
            startForeground(ID,notice("准备监听 · 点击返回",false,false));
            lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"ZaoTing:listen");
            lock.acquire((cfg.delayMin()+cfg.durationMin()+5)*60000L);
            worker=new Thread(()->runSession(cfg),"SoundMonitor");
            worker.start();
        } catch (RuntimeException e) {
            lastResult="无法启动监听，请检查麦克风权限和应用后台限制";
            live=null;
            releaseLock();
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void releaseLock() {
        if (lock!=null && lock.isHeld()) lock.release();
    }

    private String battery() throws IOException {
        BatteryManager bm=getSystemService(BatteryManager.class);
        int percent=bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        if (bm.isCharging() || percent<0 || percent>100) return "";
        if (percent<=5) throw new IOException("电量不足，已提前停止");
        return percent<=15?"低电量 "+percent+"% · ":"";
    }

    private void checkAccess() throws IOException {
        RecordingAccess.Step step=RecordingAccess.check(this,CHANNEL);
        if (step==RecordingAccess.Step.MICROPHONE) throw new IOException("麦克风未授权");
        if (step!=RecordingAccess.Step.READY) throw new IOException("监听通知被关闭");
    }

    @SuppressLint("MissingPermission")
    private void runSession(SoundGate.Config cfg) {
        String sessionId=ListenSession.newId();
        long request=System.currentTimeMillis(),start=0;
        long deadline=SystemClock.elapsedRealtime()+cfg.delayMin()*60000L;
        SoundGate gate=null;
        WaveTarget target=null;
        AudioRecord mic=null;
        String result="已手动停止";
        try {
            ListenSession waiting=ListenSession.fromGate(sessionId,request,0,request,cfg,null,
                ListenSession.Outcome.PENDING,"等待开始",Collections.emptyList());
            if (!store.prefs.edit().putString(ListenLog.OPEN,waiting.encode()).commit())
                throw new IOException("无法保存监听状态");
            long update=0;
            while (!stopped && SystemClock.elapsedRealtime()<deadline) {
                long left=deadline-SystemClock.elapsedRealtime();
                live=new State(cfg,left,0,0,false,0,0,0,-1,"",Signal.Reading.EMPTY,null);
                if (SystemClock.elapsedRealtime()>=update) {
                    checkAccess();
                    notifications.notify(ID,notice(battery()+Store.duration(left)+" 后开始 · 尚未采集",false,false));
                    update=SystemClock.elapsedRealtime()+1000;
                }
                Thread.sleep(200);
            }
            if (stopped) { result="已取消定时"; return; }
            checkAccess();
            if (CaptureService.activeReading!=null) throw new IOException("视频正在录制");
            if (store.availableBytes()<=Store.RESERVE) throw new IOException("空间不足 200 MiB");
            battery();
            int channel=AudioFormat.CHANNEL_IN_MONO,encoding=AudioFormat.ENCODING_PCM_16BIT;
            int min=AudioRecord.getMinBufferSize(Signal.RATE,channel,encoding);
            boolean raw="true".equals(getSystemService(AudioManager.class).getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED));
            int source=raw?MediaRecorder.AudioSource.UNPROCESSED:MediaRecorder.AudioSource.VOICE_RECOGNITION;
            mic=new AudioRecord(source,Signal.RATE,channel,encoding,Math.max(min*4,Signal.RATE*4));
            mic.startRecording();
            if (mic.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING) throw new IOException("麦克风被占用");
            start=System.currentTimeMillis();
            long origin=SystemClock.elapsedRealtime();
            target=new WaveTarget(store,start,cfg,sessionId);
            gate=new SoundGate(cfg,target);
            Signal signal=new Signal(new Signal.Options(0,0,0,0,store.prefs.getInt("minMs",10),store.prefs.getInt("correction",0)));
            short[] samples=new short[Signal.BLOCK];
            long nextNotify=0,checkpoint=0,lastRead=origin;
            int limit=store.limit(start);
            while (!stopped && gate.elapsed<cfg.length()) {
                long now=SystemClock.elapsedRealtime();
                if (now-origin>=cfg.length()) {
                    if (ListeningHealth.missingAudio(cfg.length(),gate.elapsed))
                        throw new IOException("采集提前中断，请核对实际时长");
                    break;
                }
                if (now>=nextNotify) {
                    checkAccess();
                    if (store.availableBytes()<=Store.RESERVE) throw new IOException("空间不足 200 MiB");
                    AudioRecordingConfiguration status=mic.getActiveRecordingConfiguration();
                    if (status!=null && status.isClientSilenced()) throw new IOException("系统已暂停麦克风输入");
                    if (Math.abs(System.currentTimeMillis()-start-(now-origin))>5000)
                        throw new IOException("设备时间发生跳变，请核对时间");
                    if (ListeningHealth.missingAudio(now-origin,gate.elapsed)) throw new IOException("采集延迟过大，可能丢失声音");
                    limit=store.limit(start+gate.elapsed);
                    String warning=battery()+(store.availableBytes()<500L*1024*1024?"空间不足 500 MiB · ":"");
                    notifications.notify(ID,notice(warning+SoundGate.MODES[cfg.mode()]+" · "+Store.duration(gate.elapsed)
                        +" · 已保存 "+gate.parts+" 段",true,false));
                    nextNotify=now+5000;
                }
                if (now>=checkpoint) {
                    long wall=System.currentTimeMillis();
                    ListenSession snap=ListenSession.fromGate(sessionId,request,start,wall,cfg,gate,
                        ListenSession.Outcome.PENDING,"检查点 "+Store.stamp(wall),target.recorded());
                    store.prefs.edit().putString(ListenLog.OPEN,snap.encode()).apply();
                    checkpoint=now+10000;
                }
                int filled=0;
                while (filled<samples.length && !stopped) {
                    int n=mic.read(samples,filled,samples.length-filled,AudioRecord.READ_NON_BLOCKING);
                    if (n<0) throw new IOException("麦克风读取中断");
                    if (n==0) {
                        if (SystemClock.elapsedRealtime()-lastRead>2500) throw new IOException("未收到麦克风数据");
                        Thread.sleep(12);
                    } else { filled+=n; lastRead=SystemClock.elapsedRealtime(); }
                }
                if (filled!=samples.length) break;
                Signal.Reading reading=signal.process(samples);
                boolean save=mark.getAndSet(false);
                gate.accept(samples,reading,limit,save);
                if (gate.elapsed%100==0 || save)
                    live=new State(cfg,0,gate.elapsed,gate.buffered(),gate.saving,gate.automatic,gate.manual,
                        gate.parts,gate.background.level,gate.reason,reading,gate.history.snapshot());
            }
            if (!stopped) result="已按时结束";
            if (destroyed) result="服务被系统停止";
        } catch (Exception ex) {
            result="监听中断 · "+(ex instanceof IOException?ex.getMessage():"请检查麦克风和系统权限");
            Log.w("Audio","Session stopped",ex);
        } finally {
            if (mic!=null) mic.release();
            if (gate!=null) try { gate.close(); }
            catch (IOException e) { result="末段写入未完成，请检查可用空间"; }
            long endTime=System.currentTimeMillis();
            ListenSession finished=ListenSession.fromGate(sessionId,request,start,endTime,cfg,gate,
                ListenSession.classify(result,start>0),result+" · "+Store.stamp(endTime),
                target==null?Collections.emptyList():target.recorded());
            ListenLog.finish(store,finished.encode());
            String message=result+" · 保存 "+(gate==null?0:gate.parts)+" 段";
            main.post(()->{
                releaseLock();
                stopForeground(STOP_FOREGROUND_REMOVE);
                lastResult=message;
                live=null;
                if (!destroyed) {
                    try {
                        if (RecordingAccess.check(this,CHANNEL)==RecordingAccess.Step.READY)
                            notifications.notify(ID+1,notice(message,false,true));
                    } catch (SecurityException e) { Log.w("Audio","Cannot show completion notification",e); }
                    finally { stopSelf(); }
                }
            });
        }
    }

    @Override public void onDestroy() {
        destroyed=true;
        stopped=true;
        releaseLock();
        super.onDestroy();
    }
}
