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
    private final LinearLayout list,player;
    private final FrameLayout pane;
    private final VideoView video;
    private final TextView stamp, time, progress, sessionBar;
    private TextView play, anchorToggle, stageBtn, spanBtn;
    private final LinearLayout seekRow;
    private final TextView saveCopy,audioLabel;
    private final Envelope amplitude;
    private final Timeline timeline;
    private Store.Clip current;
    private SessionIndex activeIndex;
    private int activeSeg=-1;
    private boolean showAutoAnchors;
    private String sessionFilterId;
    private boolean ready, dragging, writing, active;
    private int resumeAt, shown=12;

    Review(MainActivity a,LinearLayout p,ScrollView sc) {
        super(a);

        scroll=sc;
        player=put(p,col(),WRAP,0);
        p=player;
        player.setVisibility(View.GONE);
        pane=put(p,new FrameLayout(a),145,20);
        pane.setBackground(bg(DARK,15,0));
        video=new VideoView(a);
        pane.addView(video,new FrameLayout.LayoutParams(FILL,FILL,Gravity.CENTER));
        video.setVisibility(View.GONE);
        amplitude=new Envelope(a);
        pane.addView(amplitude,new FrameLayout.LayoutParams(FILL,FILL));
        audioLabel=center("WAV  ·  48 kHz 单声道    /    相对振幅",13,LIME,true);
        pane.addView(audioLabel,new FrameLayout.LayoutParams(FILL,dp(38)));
        stamp=put(p,center("",11,MUTED,false),25,0);
        stamp.setVisibility(View.GONE);
        sessionBar=put(p,center("",12,GREEN,true),WRAP,2);
        sessionBar.setVisibility(View.GONE);
        LinearLayout controls=put(p,col(),WRAP,10);
        controls.setBackground(bg(PANEL,7,0));
        pad(controls,9,4);
        timeline=put(controls,new Timeline(a),32,0);
        timeline.setContentDescription("播放进度，橙线为自动标记，浅绿为手动标记");
        time=put(controls,center(a.getString(R.string.playback_time,"00:00","00:00"),12,0xffd2d9e6,false),22,0);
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
        seekRow=put(p,row(),40,8);
        seekRow.setVisibility(View.GONE);
        anchorToggle=flex(seekRow,button("手动",DARK,WHITE,0,12,()->{
            showAutoAnchors=!showAutoAnchors;
            updateAnchorToggle();
        }),FILL,0);
        flex(seekRow,button("上一处",MINT,DARK,0,12,()->jumpAnchor(false)),FILL,5);
        flex(seekRow,button("-10s",GRAY,DARK,0,12,()->stepPlayback(-10000)),FILL,5);
        flex(seekRow,button("+10s",GRAY,DARK,0,12,()->stepPlayback(10000)),FILL,5);
        flex(seekRow,button("下一处",MINT,DARK,0,12,()->jumpAnchor(true)),FILL,5);
        LinearLayout r=put(p,row(),48,10);
        play=flex(r,button("播放",DARK,WHITE,0,15,()->{
            if (!chosen() || !ready) return;
            if (CaptureService.activeReading!=null || ListenService.live!=null) {toast("请先停止录制，避免回放声音被录入");return;}
            if (video.isPlaying()) video.pause();
            else {
                if (video.getCurrentPosition()>=video.getDuration()-100) video.seekTo(0);
                video.start();
            }
            play.setText(video.isPlaying()?"暂停":"播放");
        }),FILL,0);
        saveCopy=flex(r,button("存相册",MINT,DARK,0,14,()->{
            if (chosen()) export(current,Collections.singletonList(null));
        }),FILL,6);
        flex(r,button("导出片段",MINT,DARK,0,14,()->{
            if (chosen()) cuts(current);
        }),FILL,6);
        LinearLayout r2=put(p,row(),42,8);
        stageBtn=flex(r2,button("加入材料",MINT,DARK,0,13,()->{
            if (!chosen()) return;
            boolean added=store.toggleStage(current);
            updateStageBtn();
            toast(added?"已加入材料预选，前往「整理材料」可导出":"已从材料预选移除");
        }),FILL,0);
        spanBtn=flex(r2,button("跨段导出",GREEN,WHITE,0,13,()->{
            if (activeIndex==null || activeSeg<0 || activeSeg>=activeIndex.segments.size()) return;
            SessionIndex.Segment seg=activeIndex.segments.get(activeSeg);
            int pos=ready?video.getCurrentPosition():resumeAt;
            exportSpan(activeIndex,seg.sessionOffsetMs()+Math.max(0,pos));
        }),FILL,6);
        spanBtn.setVisibility(View.GONE);
        flex(r2,button("收起播放器",WHITE,DARK,LINE,13,this::unload),FILL,6);
        LinearLayout parent=(LinearLayout)player.getParent();
        progress=put(parent,center("",12,ORANGE,false),WRAP,10);
        pad(progress,7,8);
        progress.setBackground(bg(0xffffead2,6,0));
        progress.setVisibility(View.GONE);
        list=put(parent,col(),WRAP,0);
    }

    void resume() {
        active=true;
        refresh();
        if (current!=null && current.file().isFile() && CaptureService.activeReading==null && ListenService.live==null)
            loadInternal(current,resumeAt,false,activeIndex,activeSeg);
        else if (current!=null) unload();
    }
    void suspend() {
        active=false;
        if (ready) resumeAt=video.getCurrentPosition();
        video.stopPlayback();
        ready=false;
    }
    boolean closePlayer() {
        if (current==null) return false;
        unload();
        return true;
    }
    void unload() {
        player.setVisibility(View.GONE);
        current=null;
        activeIndex=null;
        activeSeg=-1;
        timeline.clip=null;
        ready=false;
        video.stopPlayback();
        video.setVisibility(View.GONE);
        pane.getLayoutParams().height=dp(145);
        pane.requestLayout();
        stamp.setVisibility(View.GONE);
        sessionBar.setVisibility(View.GONE);
        seekRow.setVisibility(View.GONE);
        spanBtn.setVisibility(View.GONE);
        play.setText("播放");
        timeline.setProgress(0);
        timeline.invalidate();
        time.setText(a.getString(R.string.playback_time,"00:00","00:00"));
    }

    void tick() {
        if (ready && current!=null && !dragging) {
            int pos=video.getCurrentPosition();
            timeline.setProgress(pos);
            updateTime(pos);
        }
    }
    private void updateTime(int pos) {
        time.setText(a.getString(R.string.playback_time,Store.duration(pos),Store.duration(timeline.getMax())));
    }
    private boolean chosen() {
        if (current!=null && current.file().exists()) return true;
        toast("请先选择原片");
        history();
        return false;
    }
    void history() { scroll.post(()->scroll.smoothScrollTo(0,list.getTop())); }

    void loadSession(ListenSession session,int segIndex,int at,boolean autoPlay) {
        SessionIndex index=SessionIndex.build(session,store.list());
        if (segIndex<0 || segIndex>=index.segments.size()) {
            toast("该分段原片已不在本机");
            return;
        }
        sessionFilterId=session.id();
        shown=12;
        filter=1;
        refresh();
        SessionIndex.Segment seg=index.segments.get(segIndex);
        showAutoAnchors=index.manualAnchors.isEmpty() && !index.autoAnchors.isEmpty();
        loadInternal(seg.clip(),at,autoPlay,index,segIndex);
    }

    void openSpanForSession(ListenSession session) {
        SessionIndex index=SessionIndex.build(session,store.list());
        if (index.segments.isEmpty()) {
            toast("本次监听没有可导出的本机原片");
            return;
        }
        long center=index.segments.get(0).sessionOffsetMs()+index.segments.get(0).clip().length()/2;
        if (!index.manualAnchors.isEmpty()) center=index.manualAnchors.get(0).sessionOffsetMs();
        else if (!index.autoAnchors.isEmpty()) center=index.autoAnchors.get(0).sessionOffsetMs();
        exportSpan(index,center);
    }

    void load(Store.Clip c,int at,boolean autoPlay) {
        SessionIndex foundIndex=null;
        int foundSeg=-1;
        if (c.audio() && !c.session().isEmpty()) {
            for (ListenLog.Report rep:ListenLog.all(store)) {
                if (rep.structured() && c.session().equals(rep.session().id())) {
                    foundIndex=SessionIndex.build(rep.session(),store.list());
                    foundSeg=foundIndex.segmentIndexOf(c);
                    break;
                }
            }
            showAutoAnchors=foundIndex!=null
                ?foundIndex.manualAnchors.isEmpty() && !foundIndex.autoAnchors.isEmpty()
                :c.marks().isEmpty() && !c.events().isEmpty();
        } else if (c.audio()) {
            showAutoAnchors=c.marks().isEmpty() && !c.events().isEmpty();
        }
        loadInternal(c,at,autoPlay,foundIndex,foundSeg);
    }

    private void loadInternal(Store.Clip c,int at,boolean autoPlay,SessionIndex index,int segIndex) {
        if (CaptureService.activeReading!=null || ListenService.live!=null) {toast("请先停止录制再回放");return;}
        if (!c.file().exists()) { toast("文件已不存在"); refresh(); return; }
        unload();
        player.setVisibility(View.VISIBLE);
        current=c;
        activeIndex=index;
        activeSeg=segIndex;
        resumeAt=Math.max(0,at);
        timeline.clip=c;
        stamp.setText(a.getString(R.string.part_info,Store.stamp(c.start()),c.part(),c.marks().size(),c.events().size()));
        stamp.setVisibility(View.VISIBLE);
        if (activeIndex!=null && activeSeg>=0 && activeSeg<activeIndex.segments.size()) {
            String missing=activeIndex.missingParts>0?a.getString(R.string.session_missing_suffix,activeIndex.missingParts):"";
            sessionBar.setText(a.getString(R.string.session_progress,activeSeg+1,activeIndex.segments.size(),missing));
            sessionBar.setVisibility(View.VISIBLE);
            spanBtn.setVisibility(activeIndex.segments.size()>=2?View.VISIBLE:View.GONE);
        } else {
            sessionBar.setVisibility(View.GONE);
            spanBtn.setVisibility(View.GONE);
        }
        seekRow.setVisibility(c.audio()?View.VISIBLE:View.GONE);
        updateAnchorToggle();
        updateStageBtn();
        audioLabel.setVisibility(c.audio()?View.VISIBLE:View.GONE);
        amplitude.setVisibility(c.audio()?View.VISIBLE:View.GONE);
        amplitude.peaks=null;
        if (c.audio()) WRITER.execute(()->{
            if (current!=c) return;
            try {
                float[] data=WaveFile.envelope(c.file(),128);
                a.runOnUiThread(()->{
                    if (current==c) { amplitude.peaks=data; amplitude.invalidate(); }
                });
            } catch (java.io.IOException ignored) { /* Playback is independent of the waveform. */ }
        });
        saveCopy.setText(c.audio()?"存到音乐":"存相册");
        pane.getLayoutParams().height=c.audio()?dp(134):Math.min(dp(600),Math.round(
            a.getResources().getDisplayMetrics().heightPixels*.56f));
        pane.requestLayout();
        video.setVisibility(View.VISIBLE);
        video.setOnPreparedListener(mp->{
            if (current!=c || !active) return;
            ready=true;
            timeline.setMax(Math.max(1,video.getDuration()));
            int seekTarget=Math.max(0,Math.min(at,Math.max(0,video.getDuration()-1)));
            mp.seekTo(seekTarget,MediaPlayer.SEEK_CLOSEST);
            if (autoPlay && CaptureService.activeReading==null && ListenService.live==null) video.start();
            play.setText(autoPlay?"暂停":"播放");
        });
        video.setOnCompletionListener(mp->{
            if (current!=c) return;
            play.setText("播放");
            if (activeIndex!=null && activeSeg>=0 && activeSeg<activeIndex.segments.size()
                    && CaptureService.activeReading==null && ListenService.live==null) {
                SessionIndex.Segment seg=activeIndex.segments.get(activeSeg);
                if (seg.hasNextContiguous() && activeSeg+1<activeIndex.segments.size()) {
                    SessionIndex.Segment next=activeIndex.segments.get(activeSeg+1);
                    toast("已连续衔接至第 "+next.clip().part()+" 段");
                    loadInternal(next.clip(),0,true,activeIndex,next.index());
                    return;
                }
                if (seg.nextGapMs()>SessionIndex.CONTIGUOUS_TOLERANCE_MS) {
                    sessionBar.setText(a.getString(R.string.segment_gap_notice,Store.duration(seg.nextGapMs())));
                    sessionBar.setVisibility(View.VISIBLE);
                }
            }
        });
        video.setOnErrorListener((mp,what,extra)->{toast("播放失败，请检查录制文件");unload();return true;});
        video.setVideoPath(c.file().getAbsolutePath());
        scroll.post(()->scroll.smoothScrollTo(0,0));
    }

    private void updateAnchorToggle() {
        anchorToggle.setText(showAutoAnchors?"自动":"手动");
        anchorToggle.setBackground(bg(showAutoAnchors?ORANGE:DARK,13,0));
    }

    private void updateStageBtn() {
        boolean staged=current!=null && store.isStaged(current);
        stageBtn.setText(staged?"已在材料":"加入材料");
    }

    private void stepPlayback(long deltaMs) {
        if (!chosen()) return;
        int pos=ready?video.getCurrentPosition():resumeAt;
        boolean playing=ready && video.isPlaying();
        if (activeIndex!=null && activeSeg>=0 && activeSeg<activeIndex.segments.size()) {
            SessionIndex.SeekTarget target=activeIndex.stepBy(activeSeg,pos,deltaMs);
            if (!target.notice().isEmpty()) {
                sessionBar.setText(target.notice());
                sessionBar.setVisibility(View.VISIBLE);
                toast(target.notice());
            }
            if (target.crossedSegment()) {
                SessionIndex.Segment next=activeIndex.segments.get(target.segmentIndex());
                loadInternal(next.clip(),(int)target.clipOffsetMs(),playing,activeIndex,target.segmentIndex());
                return;
            }
            if (ready) {
                video.seekTo((int)target.clipOffsetMs());
                timeline.setProgress((int)target.clipOffsetMs());
                updateTime((int)target.clipOffsetMs());
            }
            return;
        }
        int nextPos=(int)Math.max(0,Math.min(current.length(),pos+deltaMs));
        if (ready) {
            video.seekTo(nextPos);
            timeline.setProgress(nextPos);
            updateTime(nextPos);
        }
    }

    private void jumpAnchor(boolean forward) {
        if (!chosen()) return;
        int pos=ready?video.getCurrentPosition():resumeAt;
        boolean playing=ready && video.isPlaying();
        if (activeIndex!=null && activeSeg>=0 && activeSeg<activeIndex.segments.size()) {
            SessionIndex.Segment seg=activeIndex.segments.get(activeSeg);
            long currentOffset=seg.sessionOffsetMs()+pos;
            List<SessionIndex.Anchor> list=showAutoAnchors?activeIndex.autoAnchors:activeIndex.manualAnchors;
            SessionIndex.Anchor target=forward
                ?SessionIndex.nextAnchor(list,currentOffset)
                :SessionIndex.previousAnchor(list,currentOffset);
            if (target==null) {
                toast((forward?"后面没有":"前面没有")+(showAutoAnchors?"自动候选":"手动标记"));
                return;
            }
            int at=(int)Math.max(0,target.clipOffsetMs()-3000);
            if (target.segmentIndex()!=activeSeg) {
                loadInternal(target.clip(),at,playing,activeIndex,target.segmentIndex());
                toast("已跳至第 "+target.clip().part()+" 段 · "+Store.clock(target.wallTimeMs()));
            } else if (ready) {
                video.seekTo(at);
                timeline.setProgress(at);
                updateTime(at);
            }
            return;
        }
        List<Long> offsets=new ArrayList<>();
        if (showAutoAnchors) for (Signal.Event e:current.events()) offsets.add(e.from());
        else offsets.addAll(current.marks());
        Collections.sort(offsets);
        Long target=null;
        if (forward) {
            for (long ms:offsets) if (ms>pos+250) { target=ms; break; }
        } else {
            for (long ms:offsets) if (ms<pos-250) target=ms; else break;
        }
        if (target==null) {
            toast((forward?"本段后面没有":"本段前面没有")+(showAutoAnchors?"自动候选":"手动标记"));
            return;
        }
        int at=(int)Math.max(0,target-3000);
        if (ready) {
            video.seekTo(at);
            timeline.setProgress(at);
            updateTime(at);
        }
    }

    private void exportSpan(SessionIndex index,long centerOffsetMs) {
        if (writing) {toast("正在导出，请稍候");return;}
        long start=index.session.startedMs();
        long defaultFrom=Math.max(0,centerOffsetMs-15000);
        long defaultTo=Math.min(index.windowEndMs,Math.max(defaultFrom+1000,centerOffsetMs+15000));
        Sheet sheet=new Sheet("跨段导出（只读副本）");
        LinearLayout p=sheet.panel;
        body(p,"将按会话时刻裁剪涉及的原片，只读不修改源文件。若跨真实空缺，会拆分为多段独立 WAV 并注明缺口，绝不补造声音。");
        EditText fromField=field(p,"起始时刻（HH:mm:ss）",Store.clock(start+defaultFrom),"如 02:12:45",1,8);
        EditText toField=field(p,"结束时刻（HH:mm:ss）",Store.clock(start+defaultTo),"如 02:13:15",1,8);
        LinearLayout buttons=put(p,row(),46,12);
        TextView preview=put(p,text("点击上方「预览涉及片段」核对源文件、偏移和缺口。",13,MUTED,false),WRAP,10);
        preview.setBackground(bg(PAPER,10,LINE));
        preview.setLineSpacing(dp(3),1.05f);
        pad(preview,10,8);
        flex(buttons,button("预览涉及片段",MINT,DARK,0,14,()->{
            SessionIndex.SpanPlan plan=resolveSpanPlan(index,fromField.getText().toString().trim(),
                toField.getText().toString().trim());
            if (plan==null) { toast("请输入有效的 HH:mm:ss 时段"); return; }
            if (plan.isEmpty()) { preview.setText("所选时段没有可导出的本机原片。"); return; }
            preview.setText(plan.manifest(index.session,Collections.emptyMap()));
        }),FILL,0);
        flex(buttons,button("导出 ZIP",GREEN,WHITE,0,14,()->{
            SessionIndex.SpanPlan plan=resolveSpanPlan(index,fromField.getText().toString().trim(),
                toField.getText().toString().trim());
            if (plan==null) { toast("请输入有效的 HH:mm:ss 时段"); return; }
            if (plan.isEmpty()) { toast("所选时段没有可导出的本机原片"); return; }
            long approxBytes=plan.exportedMs()*WaveFile.BYTES_MS;
            if (store.availableBytes()<approxBytes+Store.RESERVE) { toast("剩余空间不足，请先腾出空间"); return; }
            writing=true;
            sheet.dialog.dismiss();
            progress.setVisibility(View.VISIBLE);
            progress.setText(R.string.span_exporting);
            WRITER.execute(()->{
                try {
                    String name=Exports.saveSpan(a.getContentResolver(),index.session,plan);
                    a.runOnUiThread(()->{
                        writing=false;
                        String msg="已导出跨段副本：Download/ZaoTing/"+name;
                        progress.setText(msg);
                        toast("跨段导出完成");
                    });
                } catch (Exception ex) {
                    android.util.Log.e("Export","Span",ex);
                    a.runOnUiThread(()->{
                        writing=false;
                        String msg="跨段导出未完成："+ex.getMessage();
                        progress.setText(msg);
                        toast(msg);
                    });
                }
            });
        }),FILL,8);
        sheet.show();
    }

    private static SessionIndex.SpanPlan resolveSpanPlan(SessionIndex index,String fromClock,String toClock) {
        try {
            long start=index.session.startedMs();
            long fromWall=parseClockInSession(index,fromClock);
            long toWall=parseClockInSession(index,toClock);
            if (fromWall<0 || toWall<0) return null;
            if (toWall<=fromWall) toWall+=86_400_000L;
            if (toWall<=fromWall) return null;
            return index.planSpan(Math.max(0,fromWall-start),Math.min(index.windowEndMs,toWall-start));
        } catch (RuntimeException e) { return null; }
    }

    private static long parseClockInSession(SessionIndex index,String clock) {
        String[] parts=clock.split(":",-1);
        if (parts.length!=3) return -1;
        int h=Integer.parseInt(parts[0]),m=Integer.parseInt(parts[1]),s=Integer.parseInt(parts[2]);
        if (h<0 || h>23 || m<0 || m>59 || s<0 || s>59) return -1;
        long start=index.session.startedMs();
        long end=start+index.windowEndMs;
        long[] shifts={-86_400_000L,0L,86_400_000L};
        long best=-1,bestDist=Long.MAX_VALUE;
        for (long shift:shifts) {
            Calendar c=Calendar.getInstance();
            c.setTimeInMillis(start+shift);
            c.set(Calendar.HOUR_OF_DAY,h);
            c.set(Calendar.MINUTE,m);
            c.set(Calendar.SECOND,s);
            c.set(Calendar.MILLISECOND,0);
            long cand=c.getTimeInMillis();
            if (cand>=start && cand<=end) return cand;
            long dist=cand<start?start-cand:cand-end;
            if (dist<bestDist) { bestDist=dist; best=cand; }
        }
        return best;
    }

    private int filter;
    void refresh() {
        list.removeAllViews();
        List<Journal.Entry> all=Journal.all(store);
        LinearLayout tabs=put(list,row(),44,8);
        String[] titles={"全部","录音","视频","手记","已锁定"};
        for (int i=0;i<titles.length;i++) {
            int k=i;
            flex(tabs,button(titles[i],k==filter?DARK:WHITE,k==filter?WHITE:MUTED,0,14,()->{
                filter=k;
                shown=12;
                refresh();
            }),FILL,i==0?0:6);
        }
        all.removeIf(item->switch(filter) {
            case 1 -> item.clip()==null || !item.clip().audio();
            case 2 -> item.clip()==null || item.clip().audio();
            case 3 -> item.note()==null;
            case 4 -> item.clip()==null || !store.locked(item.clip());
            default -> false;
        });
        if (sessionFilterId!=null) {
            String sid=sessionFilterId;
            all.removeIf(item->item.clip()==null || !sid.equals(item.clip().session()));
            LinearLayout banner=put(list,row(),42,8);
            banner.setBackground(bg(MINT,12,0));
            pad(banner,12,0);
            flex(banner,text("仅看本次监听（共 "+all.size()+" 段）",13,DARK,true),FILL,0);
            add(banner,button("显示全部",WHITE,DARK,LINE,12,()->{
                sessionFilterId=null;
                shown=12;
                refresh();
            }),68,32,0,0,6);
        }
        if (all.isEmpty()) {
            LinearLayout box=card(list,16);
            put(box,text("这里还没有记录",17,INK,true),WRAP,0);
            body(box,"完成录制、补记事件或记录沟通后，可以在这里查找和整理材料。");
            put(box,button("去记录",MINT,DARK,0,15,()->a.go(0)),46,14);
        }
        String day="";
        for (Journal.Entry e:all.subList(0,Math.min(shown,all.size()))) {
            String date=Store.stamp(e.time()).substring(0,10);
            if (!date.equals(day)) {
                day=date;
                heading(list,day);
            }
            LinearLayout card=card(list,10);
            LinearLayout line=put(card,row(),WRAP,0);
            Store.Clip c=e.clip();
            add(line,icon(c!=null?(c.audio()?"wave":"film"):e.note().kind().equals(Journal.CONTACT)?"chat":"edit",GREEN),24,26,0,0,0);
            flex(line,text(e.title(),15,INK,true),WRAP,9);
            add(line,text(Store.clock(e.time()),13,MUTED,false),WRAP,WRAP,0,0,5);
            if (c==null) {
                TextView details=body(card,e.detail()+(e.note().result().isEmpty()?"":"\n"+e.note().result()));
                details.setMaxLines(5);
                details.setEllipsize(android.text.TextUtils.TruncateAt.END);
                put(card,text("查看或编辑手记   ›",13,GREEN,true),WRAP,10);
                click(card,()->new Notebook(a).edit(e.note().kind(),e.note(),this::refresh));
                continue;
            }
            boolean locked=store.locked(c);
            body(card,(locked?"已锁定   ·   ":"")+e.detail());
            LinearLayout actions=put(card,row(),44,13);
            flex(actions,button("回放",DARK,WHITE,0,14,()->load(c,0,false)),FILL,0);
            flex(actions,button("片段",MINT,DARK,0,14,()->cuts(c)),FILL,6);
            flex(actions,button(locked?"解锁":"锁定",GRAY,DARK,0,14,()->{
                if (locked) confirm("解除原片锁定？","解锁后可手动删除此原片。","解锁",()->{store.lock(c,false);refresh();});
                else {store.lock(c,true);refresh();}
            }),FILL,6);
            flex(actions,button("更多",GRAY,DARK,0,14,()->more(c)),FILL,6);
        }
        if (all.size()>shown) put(list,button("加载更多",DARK,WHITE,0,14,()->{shown+=12;refresh();}),46,12);
    }

    private void more(Store.Clip c) {
        Sheet sheet=new Sheet("原片详情");
        LinearLayout box=sheet.panel;
        String currentMatter=store.matter(c.file().getName());
        body(box,c.file().getName()+"\n"+c.setup()
            +(currentMatter.isEmpty()?"":"\n所属事项："+currentMatter));
        put(box,button(currentMatter.isEmpty()?"设置所属事项":"修改所属事项（"+currentMatter+"）",MINT,DARK,0,14,()->
            input("所属事项（留空清除，用于多晚归类）",currentMatter,"如 卧室夜间撞击",24,v->{
                store.setMatter(c.file().getName(),v);
                toast(v.isEmpty()?"已清除所属事项":"已归类至「"+v+"」");
                sheet.dialog.dismiss();
            })),44,10);
        body(box,"文件指纹仅用于核对字节。旧原片首次核对会建立当前指纹，不证明录制时间、声源或内容真实。");
        TextView check=body(box,"");
        check.setTextIsSelectable(true);
        put(box,button("核对 SHA-256 指纹",DARK,WHITE,0,14,()->{
            check.setText("正在读取原片…");
            Evidence.IO.execute(()->{
                try {
                    Evidence.Check result=Evidence.check(c,null,false);
                    a.runOnUiThread(()->check.setText(a.getString(R.string.checksum_status,
                        result.first()?"已建立指纹":"与已存指纹一致",result.origin(),result.digest())));
                } catch (Exception ex) {
                    a.runOnUiThread(()->check.setText(a.getString(R.string.checksum_error,ex.getMessage())));
                }
            });
        }),46,11);
        put(box,button(c.audio()?"完整复制到音乐":"完整复制到相册",MINT,DARK,0,14,()->{
            sheet.dialog.dismiss();
            export(c,Collections.singletonList(null));
        }),46,9);
        if (!store.locked(c)) put(box,button("删除原片",WHITE,RED,LINE,14,()->{
            if (writing) {toast("正在导出，请稍候");return;}
            confirm("删除这段录制？",Store.stamp(c.start())+"\n本机原片及标记将永久删除，已导出的文件不受影响。","删除",()->{
                sheet.dialog.dismiss();
                if (current!=null && current.file().equals(c.file())) unload();
                toast(store.remove(c)?"已删除":"删除失败，请确认是否已锁定");
                refresh();
            });
        }),44,9);
        sheet.show();
    }

    private void export(Store.Clip clip,List<Exports.Range> ranges) {
        if (writing) {toast("正在导出，请稍候");return;}
        if (ranges.isEmpty()) {toast("请先选择噪点");return;}
        writing=true;
        progress.setVisibility(View.VISIBLE);
        progress.setText("正在导出至公共目录…");
        WRITER.execute(()->{
            int success=0;
            for (Exports.Range r:ranges) {
                try { Exports.save(a.getContentResolver(),clip,r); success++; }
                catch (Exception e) { android.util.Log.e("Export","Save",e); }
            }
            String message="导出完成，成功 "+success+" 个，失败 "+(ranges.size()-success)+" 个"+
                (success>0?(clip.audio()?"。已存入 Music/ZaoTing":"。已存入 Movies/ZaoTing"):"。请检查存储空间");
            a.runOnUiThread(()->{
                writing=false;
                progress.setText(message);
                toast(message);
            });
        });
    }

    private void cuts(Store.Clip c) {
        if (ready && video.isPlaying()) { video.pause();play.setText("播放"); }
        Sheet sheet=new Sheet("定位与导出片段");
        LinearLayout p=sheet.panel;
        put(p,text("导出目标："+Store.stamp(c.start()),12,0xff818e9c,false),WRAP,10);
        body(p,"导出副本不会修改原文件。自动标记只是设备估算。");
        if (!c.marks().isEmpty()) {
            heading(p,"手动标记");
            for (long ms:c.marks()) {
                LinearLayout line=put(p,row(),44,8);
                flex(line,button("定位  "+Store.duration(ms),MINT,DARK,0,14,()->{
                    sheet.dialog.dismiss();
                    load(c,(int)Math.max(0,ms-3000),true);
                }),FILL,0);
                flex(line,button("导出前后各 10 秒",GREEN,WHITE,0,14,()->{
                    sheet.dialog.dismiss();
                    export(c,Collections.singletonList(new Exports.Range(Math.max(0,ms-10000),Math.min(c.length(),ms+10000))));
                }),FILL,6);
            }
        }
        heading(p,"自动标记");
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
            Runnable update=()->chosen.setText(a.getString(R.string.export_events,checks.stream().filter(CheckBox::isChecked).count()));
            add(p,button("全选 / 反选",GRAY,INK,0,14,()->{
                boolean select=checks.stream().anyMatch(b->!b.isChecked());
                for(CheckBox b:checks) b.setChecked(select);
            }),110,40,0,8,0);
            for (Signal.Event e:c.events()) {
                LinearLayout line=put(p,row(),55,4);
                line.setBackground(bg(GRAY,5,0));
                pad(line,5,3);
                CheckBox b=flex(line,new CheckBox(a),FILL,0);
                b.setText(a.getString(R.string.noise_event,checks.size()+1,Math.round(e.peak()),
                    Store.clock(c.start()+e.from()),Store.clock(c.start()+e.to())));
                b.setTextColor(INK);
                b.setTextSize(12);
                b.setButtonTintList(ColorStateList.valueOf(ORANGE));
                b.setChecked(true);
                checks.add(b);
                b.setOnCheckedChangeListener((v,on)->update.run());
                add(line,button("定位",BLUE,WHITE,WHITE,15,()->{
                    sheet.dialog.dismiss();load(c,(int)e.from(),true);
                }),75,44,0,0,4);
            }
            update.run();
            put(p,chosen,43,10);
        }
        divider(p,14);
        put(p,text("自定义时间段导出",13,0xff556274,false),WRAP,12);
        LinearLayout box=put(p,col(),WRAP,6);
        box.setBackground(bg(GRAY,6,0));
        pad(box,10,9);
        long start=c.start()/1000*1000;
        long end=start+((c.length()+999)/1000)*1000;
        EditText[] from=dateTime(box,"起始时间",start);
        EditText[] to=dateTime(box,"结束时间",end);
        put(box,text(c.audio()?"精确到秒，按所选起止时间导出 WAV。":"输入本段内的日期和时间，精确到秒。为保证画面可解码，起点会向前对齐到最近的关键帧。",11,0xff6f7f91,false),WRAP,7);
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

    private static final class Envelope extends View {
        private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        float[] peaks;
        public Envelope(Context c) { super(c); setBackgroundColor(DARK); }
        @Override protected void onDraw(Canvas canvas) {
            if (peaks==null) return;
            float dx=getWidth()/(float)peaks.length,center=getHeight()*.59f;
            pen.setColor(TEAL);
            for (int i=0;i<peaks.length;i++) {
                float y=Math.max(1,peaks[i]*getHeight()*.32f);
                canvas.drawRect(i*dx,center-y,(i+.72f)*dx,center+y,pen);
            }
        }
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
            paint.setColor(0xffff9866);
            paint.setStrokeWidth(3);
            for (Signal.Event e:clip.events()) {
                float mark=w*(float)e.from()/clip.length();
                c.drawLine(mark,h*.23f,mark,h*.77f,paint);
            }
            paint.setColor(LIME);
            paint.setStrokeWidth(6);
            for (long ms:clip.marks()) {
                float mark=w*(float)ms/clip.length();
                c.drawLine(mark,h*.1f,mark,h*.9f,paint);
            }
            paint.setColor(WHITE);
            c.drawLine(x,h*.21f,x,h*.79f,paint);
        }
    }
}
