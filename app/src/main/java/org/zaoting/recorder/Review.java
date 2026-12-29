package org.zaoting.recorder;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.media.MediaPlayer;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.text.*;
import java.util.*;
import java.util.concurrent.*;

final class Review extends Ui {
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor();
    private final ScrollView scroll;
    private final LinearLayout list;
    private final FrameLayout pane;
    private final VideoView video;
    private final TextView placeholder, stamp, time, progress;
    private TextView play;
    private final Timeline timeline;
    private Store.Clip current;
    private boolean ready, dragging, writing, active;
    private int resumeAt, shown=12;

    Review(MainActivity a,LinearLayout p,ScrollView sc) {
        super(a);

        scroll=sc;
        pane=put(p,new FrameLayout(a),145,20);
        android.graphics.drawable.GradientDrawable background=bg(PANEL,7,0);
        background.setStroke(dp(1),0xff626b78,dp(4),dp(3));
        pane.setBackground(background);
        video=new VideoView(a);
        pane.addView(video,new FrameLayout.LayoutParams(FILL,FILL,Gravity.CENTER));
        video.setVisibility(View.GONE);
        placeholder=center("🎬  点历史记录里的“▶️ 查看”加载一段录制内容",12,0xffd1d7e3,false);
        pane.addView(placeholder,new FrameLayout.LayoutParams(FILL,FILL));
        stamp=put(p,center("",11,MUTED,false),25,0);
        stamp.setVisibility(View.GONE);
        LinearLayout controls=put(p,col(),WRAP,10);
        controls.setBackground(bg(PANEL,7,0));
        pad(controls,9,4);
        timeline=put(controls,new Timeline(a),32,0);
        timeline.setContentDescription("播放进度，红线为噪点");
        time=put(controls,center("00:00 / 00:00",12,0xffd2d9e6,false),22,0);
        timeline.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar,int value,boolean user) {
                if (current!=null && user) updateTime(value);
            }
            public void onStartTrackingTouch(SeekBar bar) { dragging=true; }
            public void onStopTrackingTouch(SeekBar bar) {
                if (ready) video.seekTo(bar.getProgress());
                dragging=false;
            }
        });
        LinearLayout r=put(p,row(),48,13);
        play=flex(r,button("▶️ 播放",BLUE,Color.BLACK,WHITE,18,()->{
            if (!chosen() || !ready) return;
            if (CaptureService.activeReading!=null) {toast("请先停止录制，避免回放声音被录入");return;}
            if (video.isPlaying()) video.pause();
            else {
                if (video.getCurrentPosition()>=video.getDuration()-100) video.seekTo(0);
                video.start();
            }
            play.setText(video.isPlaying()?"⏸️ 暂停":"▶️ 播放");
        }),FILL,0);
        flex(r,button("📥 下载",ORANGE,Color.BLACK,WHITE,18,()->{
            if (chosen()) export(current,Collections.singletonList(null));
        }),FILL,8);
        put(p,button("✂️ 导出本次录制片段",PANEL,ORANGE,ORANGE,14,()->{
            if (chosen()) cuts(current);
        }),40,10);
        progress=put(p,center("",12,ORANGE,false),WRAP,10);
        pad(progress,7,8);
        progress.setBackground(bg(0xff39382b,6,0));
        progress.setVisibility(View.GONE);
        list=put(p,col(),WRAP,14);
        list.setBackground(bg(PANEL,8,0));
        pad(list,12,12);
    }

    void resume() {
        active=true;
        refresh();
        if (current!=null && current.file().isFile() && CaptureService.activeReading==null) load(current,resumeAt,false);
        else if (current!=null) unload();
    }
    void suspend() {
        active=false;
        if (ready) resumeAt=video.getCurrentPosition();
        video.stopPlayback();
        ready=false;
    }
    void unload() {
        current=null;
        timeline.clip=null;
        ready=false;
        video.stopPlayback();
        video.setVisibility(View.GONE);
        pane.getLayoutParams().height=dp(145);
        pane.requestLayout();
        placeholder.setVisibility(View.VISIBLE);
        stamp.setVisibility(View.GONE);
        play.setText("▶️ 播放");
        timeline.setProgress(0);
        timeline.invalidate();
        time.setText("00:00 / 00:00");
    }

    void tick() {
        if (ready && current!=null && !dragging) {
            int pos=video.getCurrentPosition();
            timeline.setProgress(pos);
            updateTime(pos);
        }
    }
    private void updateTime(int pos) {
        time.setText(Store.duration(pos)+" / "+Store.duration(timeline.getMax()));
    }
    private boolean chosen() {
        if (current!=null && current.file().exists()) return true;
        toast("请先在录制历史中点击“查看”");
        history();
        return false;
    }
    void history() { scroll.post(()->scroll.smoothScrollTo(0,list.getTop())); }

    private void load(Store.Clip c,int at,boolean autoPlay) {
        if (CaptureService.activeReading!=null) {toast("请先停止录制再回放");return;}
        if (!c.file().exists()) { toast("文件已不存在"); refresh(); return; }
        unload();
        current=c;
        resumeAt=at;
        timeline.clip=c;
        placeholder.setVisibility(View.GONE);
        stamp.setText(Store.stamp(c.start())+"  (第 "+c.part()+" 段)  ·  "+c.events().size()+" 个噪点");
        stamp.setVisibility(View.VISIBLE);
        pane.getLayoutParams().height=Math.min(dp(600),Math.round(
            a.getResources().getDisplayMetrics().heightPixels*.56f));
        pane.requestLayout();
        video.setVisibility(View.VISIBLE);
        video.setOnPreparedListener(mp->{
            if (current!=c || !active) return;
            ready=true;
            timeline.setMax(Math.max(1,video.getDuration()));
            mp.seekTo(Math.max(0,at),MediaPlayer.SEEK_CLOSEST);
            if (autoPlay) video.start();
            play.setText(autoPlay?"⏸️ 暂停":"▶️ 播放");
        });
        video.setOnCompletionListener(mp->play.setText("▶️ 播放"));
        video.setOnErrorListener((mp,what,extra)->{toast("播放失败，请检查录制文件");unload();return true;});
        video.setVideoPath(c.file().getAbsolutePath());
        scroll.post(()->scroll.smoothScrollTo(0,pane.getTop()-dp(5)));
    }

    void refresh() {
        list.removeAllViews();
        put(list,text("📋 录制历史记录",15,WHITE,true),26,0);
        List<Store.Clip> recordings=store.list();
        if (recordings.isEmpty())
            put(list,center("暂无录制记录，停止录制后会显示在这里",12,MUTED,false),68,4);
        int n=recordings.size();
        for (Store.Clip c:recordings.subList(0,Math.min(shown,recordings.size()))) {
            LinearLayout card=put(list,col(),WRAP,10);
            card.setBackground(bg(DARK,7,0));
            pad(card,10,10);
            LinearLayout row=put(card,row(),22,0);
            flex(row,text("记录 #"+n--+" [已结束]",13,ORANGE,true),FILL,0);
            add(row,text(Store.stamp(c.start()),11,MUTED,false),WRAP,FILL,0,0,0);
            put(card,text("⏱ 录制时长："+Store.duration(c.length())+"   ·   "+c.type()+"   ·   "+
                c.events().size()+" 个噪点\n📍 位置："+(c.place().isEmpty()?"（未记录地址）":c.place()),12,0xffccd4de,false),WRAP,5);
            LinearLayout actions=put(card,row(),49,10);
            flex(actions,button("▶️查看",BLUE,Color.BLACK,WHITE,16,()->load(c,0,false)),FILL,0);
            flex(actions,button("📥下载",ORANGE,Color.BLACK,WHITE,16,
                ()->export(c,Collections.singletonList(null))),FILL,5);
            flex(actions,button("✂️切片",0xffedcd68,Color.BLACK,WHITE,16,()->cuts(c)),FILL,5);
            flex(actions,button("🗑️删除",RED,Color.BLACK,WHITE,16,()->{
                if (writing) {toast("正在导出，请稍候");return;}
                confirm("删除这段录制？",Store.stamp(c.start())+"\n本机原片和噪点标记会被永久删除。已导出的文件不受影响。","删除",()->{
                    if (current!=null && current.file().equals(c.file())) unload();
                    toast(c.delete()?"已删除":"删除失败");
                    refresh();
                });
            }),FILL,5);
        }
        if (recordings.size()>shown) put(list,button("加载更多",DARK,WHITE,0,14,()->{shown+=12;refresh();}),43,12);
    }

    private void export(Store.Clip clip,List<Exports.Range> ranges) {
        if (writing) {toast("正在导出，请稍候");return;}
        if (ranges.isEmpty()) {toast("请先选择噪点");return;}
        writing=true;
        progress.setVisibility(View.VISIBLE);
        progress.setText("正在导出至系统相册…");
        WRITER.execute(()->{
            int success=0;
            for (Exports.Range r:ranges) {
                try { Exports.save(a.getContentResolver(),clip,r); success++; }
                catch (Exception e) { android.util.Log.e("Export","Save",e); }
            }
            String message="导出完成，成功 "+success+" 个，失败 "+(ranges.size()-success)+" 个"+
                (success>0?"。已存入相册 Movies/ZaoTing":"。请检查存储空间");
            a.runOnUiThread(()->{
                writing=false;
                progress.setText(message);
                toast(message);
            });
        });
    }

    private void cuts(Store.Clip c) {
        if (ready && video.isPlaying()) { video.pause();play.setText("▶️ 播放"); }
        Sheet sheet=new Sheet("✂️ 噪点微剪辑分段导出");
        LinearLayout p=sheet.panel;
        put(p,text("导出目标："+Store.stamp(c.start()),12,0xff818e9c,false),WRAP,10);
        put(p,text("方式一：按突发噪点聚合点选择导出",13,0xff556274,false),WRAP,10);
        if (c.events().isEmpty()) {
            put(p,text("未标记噪点，可在下方自定义时间段。",12,0xff8896a6,false),WRAP,8);
        } else {
            List<CheckBox> checks=new ArrayList<>();
            TextView chosen=button("",ORANGE,WHITE,0,14,()->{
                List<Exports.Range> ranges=new ArrayList<>();
                for (int i=0;i<checks.size();i++) if (checks.get(i).isChecked()) {
                    Signal.Event e=c.events().get(i);
                    ranges.add(new Exports.Range(e.from(),e.to()));
                }
                if (!ranges.isEmpty()) sheet.dialog.dismiss();
                export(c,ranges);
            });
            Runnable update=()->chosen.setText("导出所选噪点 ("+checks.stream().filter(CheckBox::isChecked).count()+"个)");
            add(p,button("全选 / 反选",GRAY,INK,0,14,()->{
                boolean select=checks.stream().anyMatch(b->!b.isChecked());
                for(CheckBox b:checks) b.setChecked(select);
            }),110,40,0,8,0);
            for (Signal.Event e:c.events()) {
                LinearLayout line=put(p,row(),55,4);
                line.setBackground(bg(GRAY,5,0));
                pad(line,5,3);
                CheckBox b=flex(line,new CheckBox(a),FILL,0);
                b.setText("噪点 #"+(checks.size()+1)+"  ·  "+Math.round(e.peak())+" dB\n"+Store.clock(c.start()+e.from())+" ~ "+Store.clock(c.start()+e.to()));
                b.setTextColor(INK);
                b.setTextSize(12);
                b.setButtonTintList(ColorStateList.valueOf(ORANGE));
                b.setChecked(true);
                checks.add(b);
                b.setOnCheckedChangeListener((v,on)->update.run());
                add(line,button("🎯 定位",BLUE,INK,WHITE,15,()->{
                    sheet.dialog.dismiss();load(c,(int)e.from(),true);
                }),75,44,0,0,4);
            }
            update.run();
            put(p,chosen,43,10);
        }
        divider(p,14);
        put(p,text("方式二：自定义时间段导出",13,0xff556274,false),WRAP,12);
        LinearLayout box=put(p,col(),WRAP,6);
        box.setBackground(bg(GRAY,6,0));
        pad(box,10,9);
        long start=c.start()/1000*1000;
        long end=start+((c.length()+999)/1000)*1000;
        EditText[] from=dateTime(box,"起始时间",start);
        EditText[] to=dateTime(box,"结束时间",end);
        put(box,text("输入本段内的日期和时间，精确到秒。为保证画面可解码，起点会向前对齐到最近的关键帧。",11,0xff6f7f91,false),WRAP,7);
        put(p,button("导出自定义时间段",BLUE,WHITE,0,14,()->{
            try {
                long left=read(from),right=read(to);
                if (left<start || right>end || right<=left) {toast("起止时间须位于本段内，且结束晚于开始");return;}
                Exports.Range r=new Exports.Range(left-start,Math.min(c.length(),right-start));
                if (!r.valid(c.length())) { toast("所选时间段无效"); return; }
                sheet.dialog.dismiss();
                export(c,Collections.singletonList(r));
            } catch (Exception e) {toast("请使用 yyyy-MM-dd 和 HH:mm:ss 格式");}
        }),44,12);
        sheet.show();
    }
    private EditText[] dateTime(LinearLayout p,String label,long value) {
        put(p,text(label,12,0xff586373,false),22,3);
        LinearLayout r=put(p,row(),42,1);
        EditText[] fields={new EditText(a),new EditText(a)};
        for (int i=0;i<2;i++) {
            EditText field=fields[i];
            field.setSingleLine();
            field.setInputType(InputType.TYPE_CLASS_DATETIME|(i==0?InputType.TYPE_DATETIME_VARIATION_DATE:InputType.TYPE_DATETIME_VARIATION_TIME));
            field.setBackground(bg(WHITE,5,0xffc8d2e0));
            field.setGravity(Gravity.CENTER);
            field.setTextSize(16);
            field.setText(Store.stamp(value).split(" ")[i]);
            field.setContentDescription(label+(i==0?"日期":"时刻"));
            add(r,field,0,FILL,i==0?1.25f:1f,0,i==0?0:7);
        }
        return fields;
    }
    private long read(EditText[] fields) throws ParseException {
        String value=fields[0].getText()+" "+fields[1].getText();
        SimpleDateFormat f=new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.CHINA);
        f.setLenient(false);
        Date date=f.parse(value);
        if (date==null || !value.equals(f.format(date))) throw new ParseException(value,0);
        return date.getTime();
    }

    private static final class Timeline extends SeekBar {
        Store.Clip clip;
        final Paint paint=new Paint();
        Timeline(Context c) {
            super(c);
            setThumb(null);
            setProgressDrawable(null);
            setPadding(0,0,0,0);
        }
        @Override protected synchronized void onDraw(Canvas c) {
            int w=getWidth(),h=getHeight();
            float x=w*(float)getProgress()/Math.max(1,getMax());
            paint.setColor(0xff555f6f);
            c.drawRect(0,h*.24f,w,h*.76f,paint);
            paint.setColor(BLUE);
            c.drawRect(0,h*.24f,x,h*.76f,paint);
            if (clip==null) return;
            paint.setColor(RED);
            paint.setStrokeWidth(3);
            for (Signal.Event e:clip.events()) {
                float mark=w*(float)e.from()/clip.length();
                c.drawLine(mark,h*.23f,mark,h*.77f,paint);
            }
            paint.setColor(WHITE);
            c.drawLine(x,h*.21f,x,h*.79f,paint);
        }
    }
}
