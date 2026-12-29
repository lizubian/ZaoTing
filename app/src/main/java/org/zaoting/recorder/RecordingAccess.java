package org.zaoting.recorder;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;

/** Inspect the actual notification switches even on systems with no runtime permission dialog. */
final class RecordingAccess {
    static final String LISTEN="listen", VIDEO="capture";
    static final int MIC_REQUEST=71, NOTICE_REQUEST=72;
    enum Step { MICROPHONE, REQUEST_NOTICE, APP_NOTICE, CHANNEL_NOTICE, READY }

    static Step next(boolean microphone,boolean runtimeNeeded,boolean appEnabled,boolean channelEnabled) {
        if (!microphone) return Step.MICROPHONE;
        if (runtimeNeeded) return Step.REQUEST_NOTICE;
        if (!appEnabled) return Step.APP_NOTICE;
        return channelEnabled?Step.READY:Step.CHANNEL_NOTICE;
    }

    static Step check(Context context,String channel) {
        NotificationManager nm=context.getSystemService(NotificationManager.class);
        NotificationChannel c=nm.getNotificationChannel(channel);
        return next(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED,
            Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED,
            nm.areNotificationsEnabled(),c==null || c.getImportance()!=NotificationManager.IMPORTANCE_NONE);
    }

    static boolean ready(Ui ui,String channel) {
        Step step=check(ui.a,channel);
        switch (step) {
            case MICROPHONE -> ui.a.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},MIC_REQUEST);
            case REQUEST_NOTICE -> {
                if (Build.VERSION.SDK_INT>=33)
                    ui.a.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTICE_REQUEST);
            }
            case APP_NOTICE,CHANNEL_NOTICE -> settings(ui,step,channel);
            case READY -> { return true; }
        }
        return false;
    }

    static void denied(Ui ui,int request,String channel) {
        Step step=check(ui.a,channel);
        boolean mic=request==MIC_REQUEST;
        if (mic ? step!=Step.MICROPHONE : step==Step.READY) return;
        ui.confirm(mic?"麦克风未授权":"通知未开启",mic?
            "请在应用权限中允许使用麦克风，返回后再点开始。":
            "请允许「噪停记录」发送通知，以便在后台查看状态和随时停止。返回后再点开始。",
            "打开设置",()->settings(ui,step,channel));
    }

    static void settings(Ui ui,Step step,String channel) {
        String pkg=ui.a.getPackageName();
        if (step==Step.CHANNEL_NOTICE && open(ui.a,new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE,pkg).putExtra(Settings.EXTRA_CHANNEL_ID,channel))) return;
        if (step!=Step.MICROPHONE && open(ui.a,new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE,pkg))) return;
        details(ui);
    }

    static void details(Ui ui) {
        if (!open(ui.a,new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+ui.a.getPackageName()))))
            ui.info("请手动打开设置","在系统设置的应用管理中找到「噪停记录」，查看应用权限、通知和电池选项。");
    }
    private static boolean open(Activity a,Intent intent) {
        try { a.startActivity(intent);return true; }
        catch (ActivityNotFoundException | SecurityException ex) { return false; }
    }
}
