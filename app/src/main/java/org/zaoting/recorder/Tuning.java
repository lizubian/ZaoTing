package org.zaoting.recorder;

import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.widget.*;

import java.util.LinkedHashMap;
import java.util.Map;

final class Tuning extends Ui {
    private final Map<String, SeekBar> controls = new LinkedHashMap<>();
    Tuning(MainActivity a) { super(a); }

    void show(Runnable saved) {
        Sheet sheet=new Sheet("录音与自动标记");
        LinearLayout p=sheet.panel;
        group(p,"① 录制放大","只在水印模式生效，改变写入文件的声音。增益过高可能产生失真，0 dB 保持原始增益。");
        slider(p,"low","低频放大",0,40,0,"dB");
        slider(p,"full","全频放大",0,30,0,"dB");
        group(p,"② 识别增益","只影响噪点识别、读数和水印。需要保留校准读数时，请保持两项为 0 dB。");
        slider(p,"detectLow","低频放大",0,40,0,"dB");
        slider(p,"detectFull","全频放大",0,30,0,"dB");
        group(p,"③ 短促噪音灵敏度","设置声音连续超过阈值的最短时间。数值越小，越容易标记短促声响。");
        slider(p,"minMs","持续时长",1,30,10,"ms");
        group(p,"④ 昼夜标记阈值和校准","阈值由你设定。将手机与参考仪器并排测量，用参考值减去本机读数，得到校准偏移。手机读数仅供参考。");
        slider(p,"day","昼间 6–22 时",20,110,55,"dB");
        slider(p,"night","夜间 22–6 时",20,110,45,"dB");
        slider(p,"correction","校准偏移",-40,40,0,"dB");
        put(p,button("保存设置",DARK,WHITE,0,15,()->{
            SharedPreferences.Editor e=store.prefs.edit();
            controls.forEach((key,view)->e.putInt(key,view.getProgress()));
            e.apply();
            saved.run();
            sheet.dialog.dismiss();
            toast("设置已保存");
        }),43,14);
        put(p,button("恢复默认值",GRAY,INK,0,14,()->{
            controls.values().forEach(v->v.setProgress((int)v.getTag()));
        }),40,8);
        sheet.show();
    }

    private void group(LinearLayout p,String title,String info) {
        put(p,text(title,13,0xff526070,true),WRAP,16);
        put(p,text(info,12,0xff7a8795,false),WRAP,5);
    }
    private void slider(LinearLayout p,String key,String title,int min,int max,int def,String unit) {
        LinearLayout top=put(p,row(),37,7);
        TextView label=flex(top,text("",14,INK,false),FILL,0);
        SeekBar bar=new SeekBar(a);
        bar.setMin(min);
        bar.setMax(max);
        bar.setTag(def);
        bar.setContentDescription(title);
        bar.setProgressTintList(ColorStateList.valueOf(GREEN));
        bar.setThumbTintList(ColorStateList.valueOf(GREEN));
        controls.put(key,bar);
        add(top,button("−",GRAY,INK,0,18,()->bar.incrementProgressBy(-1)),39,32,0,0,0);
        add(top,button("+",GRAY,INK,0,18,()->bar.incrementProgressBy(1)),39,32,0,0,6);
        put(p,bar,32,2);
        Runnable update=()->label.setText(a.getString(R.string.tuning_value,title,bar.getProgress(),unit));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b,int value,boolean user) { update.run(); }
            public void onStartTrackingTouch(SeekBar b) {}
            public void onStopTrackingTouch(SeekBar b) {}
        });
        bar.setProgress(store.prefs.getInt(key,def));
        update.run();
        LinearLayout r=put(p,row(),16,0);
        flex(r,text(min+" "+unit,10,0xff808c99,false),FILL,0);
        add(r,text(max+" "+unit,10,0xff808c99,false),WRAP,FILL,0,0,0);
    }
}
