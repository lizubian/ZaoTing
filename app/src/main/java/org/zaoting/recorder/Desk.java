package org.zaoting.recorder;

import android.graphics.Typeface;
import android.view.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
import static org.zaoting.recorder.Journal.*;

final class Desk extends Ui {
    private Review archive;
    private LinearLayout recent;
    private TextView summary;
    private boolean paused;
    private final android.os.Handler timer = new android.os.Handler(android.os.Looper.getMainLooper());

    Desk(MainActivity a) { super(a); }

    void build(LinearLayout root,int page) {
        archive=null;
        recent=null;
        paused=false;
        LinearLayout bar=put(root,row(),70,0);
        pad(bar,gutter(),0);
        View logo=add(bar,icon("wave",LIME),38,38,0,0,0);
        logo.setBackground(bg(DARK,13,0));
        flex(bar,text(switch(page){
            case 4 -> "本机档案";
            case 1 -> "维权指引";
            case 3 -> "设置";
            default -> "噪停记录";
        },page==4?18:22,INK,true),FILL,11);
        if (page==4) {
            add(bar,button("报告",MINT,DARK,0,14,()->new ListenPage(a).browseReports()),52,42,0,0,0);
            add(bar,button("整理材料",DARK,WHITE,0,14,()->new Materials(a).choose()),83,42,0,0,6);
        }
        else {
            add(bar,icon("lock",GREEN),18,22,0,0,0);
            add(bar,text("仅存本机",12,GREEN,true),WRAP,FILL,0,0,4);
        }
        ScrollView sc=add(root,new ScrollView(a),FILL,0,1,0,0);
        sc.setVerticalScrollBarEnabled(false);
        LinearLayout p=col();
        p.setPadding(dp(gutter()),dp(4),dp(gutter()),dp(28));
        sc.addView(p);
        switch (page) {
            case 0 -> dashboard(p);
            case 1 -> new Guide(a).build(p);
            case 3 -> settings(p);
            case 4 -> {
                archive=new Review(a,p,sc);
                archive.resume();
                tick.run();
            }
        }
        divider(root,0);
        LinearLayout nav=put(root,row(),66,0);
        nav.setBackgroundColor(WHITE);
        pad(nav,gutter(),0);
        int[] pages={0,4,1,3};
        String[] icons={"wave","folder","guide","tune"};
        String[] labels={"记录","档案","指引","设置"};
        for (int i=0;i<4;i++) {
            int target=pages[i];
            boolean on=target==page;
            LinearLayout tab=flex(nav,col(),FILL,0);
            tab.setGravity(Gravity.CENTER);
            View glyph=add(tab,icon(icons[i],on?DARK:MUTED),54,30,0,0,0);
            if (on) glyph.setBackground(bg(LIME,16,0));
            put(tab,center(labels[i],12,on?DARK:MUTED,on),19,2);
            click(tab,()->{ if (!on) a.go(target); });
        }
    }

    private final Runnable tick=new Runnable() {
        @Override public void run() {
            if (archive==null || paused) return;
            archive.tick();
            timer.postDelayed(this,150);
        }
    };
    void leave() {
        timer.removeCallbacksAndMessages(null);
        if (archive!=null) archive.suspend();
        paused=true;
    }
    void refresh() {
        if (paused && archive!=null) {
            paused=false;
            archive.resume();
            tick.run();
        }
        if (recent!=null) redraw();
    }
    boolean closePlayer() { return archive!=null && archive.closePlayer(); }
    void openSession(ListenSession session,int segmentIndex,int atMs,boolean autoPlay) {
        if (archive!=null) archive.loadSession(session,segmentIndex,atMs,autoPlay);
    }
    void openSessionSpan(ListenSession session) {
        if (archive!=null) archive.openSpanForSession(session);
    }

    private void dashboard(LinearLayout p) {
        boolean compact=wide() && shortWindow();
        FrameLayout hero=put(p,new FrameLayout(a),compact?188:wide()?254:226,4);
        hero.setBackground(bg(DARK,26,0));
        hero.setClipToOutline(true);
        hero.addView(new Art.Contours(a),new FrameLayout.LayoutParams(FILL,FILL));
        LinearLayout top=col();
        pad(top,wide()?28:22,compact?16:21);
        hero.addView(top,new FrameLayout.LayoutParams(FILL,FILL));
        String date=new SimpleDateFormat("M 月 d 日   EEEE",Locale.CHINA).format(new Date());
        put(top,text(date,wide()?16:13,0xffc6decf,false),WRAP,0);
        TextView title=put(top,text("记录现场",wide() && !compact?36:29,WHITE,true),WRAP,7);
        add(top,new View(a),FILL,0,1,0,0);
        LinearLayout buttons=put(top,row(),50,0);
        TextView action=flex(buttons,button("声音监听    ↗",LIME,DARK,0,16,()->a.go(5)),FILL,0);
        TextView video=flex(buttons,button("视频录制    ↗",PANEL,WHITE,0,16,()->a.go(2)),FILL,10);
        action.setTypeface(Typeface.DEFAULT_BOLD);
        action.setBackground(bg(LIME,26,0));
        video.setBackground(bg(PANEL,26,0xff87ae98));
        action.post(new Runnable() {
            String previous;
            @Override public void run() {
                if (!action.isAttachedToWindow()) return;
                ListenService.State state=ListenService.live;
                boolean active=CaptureService.activeReading!=null;
                String label=active?"视频录制中":state==null?"记录现场":state.delay()>0?"等待监听":"正在监听";
                if (!label.equals(previous)) {
                    action.setVisibility(active?View.GONE:View.VISIBLE);
                    video.setVisibility(state!=null?View.GONE:View.VISIBLE);
                    video.setText(active?"返回视频录制    ↗":"视频录制    ↗");
                    action.setText(state!=null?"返回声音监听    ↗":"声音监听    ↗");
                    title.setText(label);
                    if (previous!=null && !active && state==null) redraw();
                    previous=label;
                }
                action.postDelayed(this,900);
            }
        });
        LinearLayout left=p,right=p;
        if (wide()) {
            LinearLayout columns=put(p,row(),WRAP,16);
            columns.setGravity(Gravity.TOP);
            left=flex(columns,col(),WRAP,0);
            right=flex(columns,col(),WRAP,24);
        }
        if (ListenService.lastResult!=null && ListenService.live==null) {
            TextView report=put(left,text(ListenService.lastResult+"   ›",14,DARK,true),WRAP,12);
            report.setBackground(bg(MINT,15,0));
            pad(report,14,13);
            click(report,()->a.go(5));
        }
        LinearLayout tools=put(left,row(),WRAP,12);
        quick(tools,"edit","补记事件","时间、地点与影响",0,INCIDENT);
        quick(tools,"chat","记录沟通","处理进展与回执",10,CONTACT);
        LinearLayout draft=put(left,row(),WRAP,12);
        draft.setMinimumHeight(dp(68));
        draft.setBackground(bg(MINT,18,0));
        pad(draft,14,10);
        add(draft,icon("folder",DARK),26,30,0,0,0);
        LinearLayout desc=flex(draft,col(),WRAP,12);
        put(desc,text("整理维权材料",16,DARK,true),WRAP,0);
        put(desc,text("选取原片与手记，生成沟通草稿",12,GREEN,false),WRAP,3);
        add(draft,icon("next",DARK),20,28,0,0,0);
        click(draft,()->new Materials(a).choose());
        if (wide()) {
            LinearLayout templates=card(left,16);
            put(templates,text("常用范本",17,INK,true),WRAP,0);
            for (int i=0;i<Drafts.NAMES.length;i++) {
                int k=i;
                divider(templates,9);
                LinearLayout item=put(templates,row(),43,4);
                flex(item,text(Drafts.NAMES[k],15,GREEN,false),FILL,0);
                add(item,icon("next",GREEN),16,24,0,0,0);
                click(item,()->new Materials(a).preview(k,new ArrayList<>()));
            }
        }
        LinearLayout h=put(right,row(),44,wide()?0:17);
        flex(h,text("最近记录",19,INK,true),FILL,0);
        add(h,button("全部档案  ›",0,GREEN,0,13,()->a.go(4)),80,FILL,0,0,0);
        summary=put(right,text("",13,MUTED,false),WRAP,1);
        recent=put(right,col(),WRAP,2);
        redraw();
    }
    private void quick(LinearLayout p,String glyph,String label,String sub,int gap,String kind) {
        LinearLayout box=flex(p,col(),WRAP,gap);
        pad(box,14,14);
        box.setBackground(bg(WHITE,18,LINE));
        add(box,icon(glyph,GREEN),26,26,0,0,0);
        put(box,text(label,16,INK,true),WRAP,9);
        put(box,text(sub,12,MUTED,false),WRAP,4);
        click(box,()->new Notebook(a).edit(kind,null,this::redraw));
    }
    private void redraw() {
        List<Entry> items=Journal.all(store);
        recent.removeAllViews();
        long clips=items.stream().filter(x->x.clip()!=null).count();
        long millis=items.stream().filter(x->x.clip()!=null).mapToLong(x->x.clip().length()).sum();
        summary.setText(items.isEmpty()?"还没有记录":clips+" 段原片   ·   "+Store.duration(millis)+"   ·   "+(items.size()-clips)+" 条手记");
        if (items.isEmpty()) {
            LinearLayout box=card(recent,10);
            put(box,text("第一次记录，从哪里开始？",15,INK,true),WRAP,0);
            body(box,"在自家室内试录并回放几秒，确认声音清楚。事情已经过去，也可以先写下时间和影响。");
            add(box,button("查看取证与沟通指引  ›",0,GREEN,0,14,()->a.go(1)),154,40,0,6,0);
        }
        for (Entry e:items.subList(0,Math.min(4,items.size()))) {
            LinearLayout line=put(recent,row(),73,9);
            pad(line,14,0);
            line.setBackground(bg(WHITE,16,LINE));
            add(line,icon(e.note()==null?(e.clip().audio()?"wave":"film"):CONTACT.equals(e.note().kind())?"chat":"edit",GREEN),26,26,0,0,0);
            LinearLayout desc=flex(line,col(),WRAP,12);
            TextView title=put(desc,text(e.title(),15,INK,true),WRAP,0);
            title.setSingleLine();
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            put(desc,text(Store.stamp(e.time()),12,MUTED,false),WRAP,4);
            add(line,icon("next",MUTED),18,24,0,0,0);
            click(line,()->{
                if (e.note()!=null) new Notebook(a).edit(e.note().kind(),e.note(),this::redraw);
                else { a.go(4); archive.load(e.clip(),0,false); }
            });
        }
    }

    private void settings(LinearLayout p) {
        LinearLayout box=card(p,2);
        put(box,text("本机存储",17,INK,true),WRAP,0);
        item(box,"剩余空间",String.format(Locale.ROOT,"%.2f GB",store.availableBytes()/1e9),null);
        item(box,"自动分段","约 10 分钟",null);
        boolean loop=store.prefs.getBoolean("loop",false);
        item(box,"循环清理",loop?"已开启  ›":"已关闭  ›",()->confirm("循环清理",
            "开启后，空间不足 200 MB 时，从最早的无标记、未锁定原片开始永久删除。关闭时空间不足会停止录制。请先备份重要记录。",loop?"关闭":"开启",()->{
                store.prefs.edit().putBoolean("loop",!loop).apply(); a.go(3);
            }));
        body(box,"卸载或清除应用数据会删除本机原片和手记。视频、音频副本分别在 Movies/ZaoTing、Music/ZaoTing，材料包在 Download/ZaoTing。请另做离线备份。");
        LinearLayout about=card(p,14);
        put(about,text("隐私与开源",17,INK,true),WRAP,0);
        body(about,"无账号、广告、追踪或联网权限。视频页授权后预览画面和声音，点击开始才保存。声音监听不使用相机，需手动开启并显示通知。位置由你填写。法条和源码链接由外部浏览器打开。");
        item(about,"开源代码","GPL-3.0-only  ›",()->open("https://github.com/lizubian/ZaoTing"));
        item(about,"噪停记录","v"+BuildConfig.VERSION_NAME,null);
    }
    private void item(LinearLayout p,String name,String value,Runnable action) {
        divider(p,12);
        LinearLayout line=put(p,row(),42,4);
        flex(line,text(name,15,INK,false),FILL,0);
        add(line,text(value,14,action==null?MUTED:BLUE,false),WRAP,FILL,0,0,0);
        if (action!=null) click(line,action);
    }
}
