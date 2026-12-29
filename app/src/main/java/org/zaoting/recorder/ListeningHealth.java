package org.zaoting.recorder;

import android.app.ActivityManager;
import android.content.Context;
import android.os.*;

record ListeningHealth(long space,int battery,boolean charging,boolean restricted,boolean powerSave) {
    static ListeningHealth read(Context context,Store store) {
        BatteryManager bm=context.getSystemService(BatteryManager.class);
        return new ListeningHealth(store.availableBytes(),bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
            bm.isCharging(),context.getSystemService(ActivityManager.class).isBackgroundRestricted(),
            context.getSystemService(PowerManager.class).isPowerSaveMode());
    }
    String blocked() {
        if (space<=Store.RESERVE) return "剩余空间不足，请先腾出 200 MiB 以上空间";
        if (!charging && battery>=0 && battery<=5) return "电量过低，请先接通电源";
        return "";
    }
    boolean shortOnSpace(SoundGate.Config cfg) {
        return space<=Store.RESERVE+cfg.length()*WaveFile.BYTES_MS;
    }
    String warning(SoundGate.Config cfg) {
        if (!blocked().isEmpty()) return blocked();
        if (shortOnSpace(cfg)) return "空间可能不足以保存全程";
        if (restricted) return "系统限制后台运行，锁屏后可能中断";
        if (powerSave) return "省电模式已开启，锁屏后可能中断";
        if (!charging && battery>=0 && battery<=15) return "电量较低，建议接通电源";
        if (space<500L*1024*1024) return "剩余空间不足 500 MiB";
        return "";
    }
    static boolean missingAudio(long clockMs,long samplesMs) {
        return clockMs-samplesMs>3000;
    }
}
