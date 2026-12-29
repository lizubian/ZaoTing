package org.zaoting.recorder;

import android.app.*;
import android.content.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;

final class ListenPage extends Ui {
    private final Handler handler=new Handler(Looper.getMainLooper());
    private SoundGate.Config cfg;
    private LinearLayout options,reports,modeBar;
    private TextView plan;
    private TextView state,clock,value,sub,stats,begin,stop,mark,warn;
    private Workspace.Plot plot;
    private Trend trend;
    private LinearLayout graph,checks;
    private TextView permissions,power,advice,trial;
    private boolean active;
    private long lastReport;
    private String result;

    ListenPage(MainActivity a) { super(a); }

    void build(LinearLayout root) {
        LinearLayout bar=put(root,header("声音监听",true),54,0);
        bar.removeViewAt(bar.getChildCount()-1);
        add(bar,button("档案",0,GREEN,0,14,()->a.go(4)),55,FILL,0,0,0);
        ScrollView sc=add(root,new ScrollView(a),FILL,0,1,0,0);
        LinearLayout content=col();
        pad(content,gutter(),8);
        sc.addView(content);
        LinearLayout left=content,right=content;
        if (wide()) {
            LinearLayout two=put(content,row(),WRAP,0);
            two.setGravity(Gravity.TOP);
            left=flex(two,col(),WRAP,0);
            right=flex(two,col(),WRAP,18);
        }
        LinearLayout panel=put(left,col(),WRAP,0);
        panel.setBackground(bg(DARK,22,0));
        pad(panel,18,17);
        LinearLayout head=put(panel,row(),WRAP,0);
        flex(head,text("仅麦克风   /   WAV",13,0xffc4ded5,false),WRAP,0);
        state=add(head,text("",14,LIME,true),WRAP,WRAP,0,0,0);
        LinearLayout meter=put(panel,row(),56,6);
        clock=flex(meter,text("00:00",32,WHITE,true),FILL,0);
        clock.setSingleLine();
        clock.setAutoSizeTextTypeUniformWithConfiguration(16,32,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        value=add(meter,text("",14,LIME,true),WRAP,WRAP,0,0,5);
        plot=put(panel,new Workspace.Plot(a,false),wide()?126:74,6);
        plan=put(panel,text("",14,WHITE,false),WRAP,5);
        plan.setBackground(bg(PANEL,13,0));
        pad(plan,12,11);
        sub=put(panel,text("",13,WHITE,false),WRAP,11);
        stats=put(panel,text("",13,0xffc4ded5,false),WRAP,7);
        warn=put(left,text("",13,ORANGE,true),WRAP,10);
        checks=card(left,10);
        put(checks,text("监听前检查",16,INK,true),WRAP,0);
        permissions=put(checks,text("",14,GREEN,true),WRAP,9);
        power=put(checks,text("",13,MUTED,false),WRAP,7);
        advice=put(checks,text("",13,ORANGE,true),WRAP,7);
        LinearLayout tools=put(checks,row(),44,10);
        flex(tools,button("后台运行说明",MINT,DARK,0,13,this::backgroundHelp),FILL,0);
        trial=flex(tools,button("试录 1 分钟",MINT,DARK,0,13,this::tryMinute),FILL,6);
        graph=card(right,wide()?0:10);
        put(graph,text("近 60 秒   /   每秒最高估算 dB",15,INK,true),WRAP,0);
        trend=put(graph,new Trend(a),145,11);
        put(graph,text("绿色为读数，橙色为自动候选，红点为手动标记",12,MUTED,false),WRAP,8);
        modeBar=put(right,row(),46,wide()?0:10);
        options=put(right,col(),WRAP,0);
        reports=put(wide()?left:right,col(),WRAP,0);
        LinearLayout buttons=put(root,row(),74,0);
        pad(buttons,gutter(),10);
        begin=flex(buttons,button("开始监听",DARK,WHITE,0,16,()->request(false)),FILL,0);
        mark=flex(buttons,button("标记此刻",DARK,WHITE,0,16,()->send(ListenService.MARK)),FILL,0);
        stop=flex(buttons,button("停止监听",RED,WHITE,0,16,()->send(ListenService.STOP)),FILL,8);
        cfg=ListenService.config(store);
        update();
    }

    private void set(String key,int value) {
        store.prefs.edit().putInt("listen."+key,value).apply();
        cfg=ListenService.config(store);
        controls();
        refreshIdle();
    }
    private String duration(int min) {
        return min%60==0?min/60+" 小时":min+" 分钟";
    }
    private void choice(LinearLayout p,String name,String value,Runnable cb) {
        LinearLayout line=put(p,row(),WRAP,0);
        line.setMinimumHeight(dp(48));
        flex(line,text(name,14,INK,false),FILL,0);
        TextView detail=add(line,text(value+"   ›",14,GREEN,true),WRAP,WRAP,0,0,6);
        detail.setMaxWidth(dp(wide()?138:160));
        pad(detail,0,6);
        click(line,cb);
    }
    private void pick(String name,String key,int[] values,String[] labels) {
        new AlertDialog.Builder(a).setTitle(name).setItems(labels,(d,i)->set(key,values[i])).show();
    }
    private void controls() {
        modeBar.removeAllViews();
        options.removeAllViews();
        modeBar.setVisibility(active?View.GONE:View.VISIBLE);
        if (active) {
            LinearLayout card=card(options,10);
            put(card,text(cfg.description(),15,INK,true),WRAP,0);
            body(card,"设置已锁定。可切到后台，通过通知返回或停止。退出或强制清理应用可能中断监听。");
            body(card,"请勿收集他人私密谈话。自动候选、估算读数仅用于定位声音，回放前请先停止监听。");
            return;
        }
        for (int i=0;i<3;i++) {
            int k=i;
            flex(modeBar,button(SoundGate.MODES[i],cfg.mode()==i?DARK:WHITE,cfg.mode()==i?WHITE:MUTED,0,14,
                ()->set("mode",k)),FILL,i==0?0:6);
        }
        LinearLayout box=card(options,10);
        put(box,text(switch (cfg.mode()) {
            case SoundGate.MANUAL -> "点标记才保存最近的声音。停止时会丢弃未标记的缓存。";
            case SoundGate.FULL -> "全程保存 WAV，约 10 分钟一段。手动与自动标记可定位回放。";
            default -> "超出阈值或点标记时，保存前后声音。未触发的声音只在内存中循环覆盖。";
        },14,MUTED,false),WRAP,0);
        divider(box,10);
        choice(box,"开始时间",cfg.delayMin()==0?"立即":duration(cfg.delayMin())+"后",()->
            pick("从点击开启时算起","delay",new int[]{0,1,5,15,30,60,120},new String[]{"立即","1 分钟后","5 分钟后","15 分钟后","30 分钟后","1 小时后","2 小时后"}));
        choice(box,"监听时长",duration(cfg.durationMin()),()->{
            int[] times={1,15,30,60,120,240,360,480,600,720};
            String[] labels=new String[times.length];
            for (int i=0;i<times.length;i++) labels[i]=duration(times[i]);
            pick("到时自动停止","duration",times,labels);
        });
        if (cfg.mode()!=SoundGate.FULL) {
            choice(box,"回溯时长",cfg.before()+" 秒",()->pick("保留最近的声音","before",
                new int[]{15,30,60,120},new String[]{"15 秒","30 秒","60 秒","120 秒"}));
            choice(box,"触发后续录",cfg.after()+" 秒",()->pick("最后一次触发后继续录制","after",
                new int[]{10,30,60},new String[]{"10 秒","30 秒","60 秒"}));
        }
        if (cfg.mode()!=SoundGate.MANUAL) {
            choice(box,"自适应触发",cfg.rise()==0?"仅固定阈值":"背景 +"+cfg.rise()+" dB",()->
                pick("背景变化及短促冲击","rise",new int[]{0,8,12,18,24},
                    new String[]{"关闭，仅按固定阈值","灵敏 · +8 dB","标准 · +12 dB","较稳 · +18 dB","保守 · +24 dB"}));
            choice(box,"固定阈值",store.prefs.getInt("day",55)+" / "+store.prefs.getInt("night",45)+" dB",()->{
                new AlertDialog.Builder(a).setTitle("固定阈值 · 同步影响视频标记")
                    .setItems(new String[]{"06–22 时","其余时段"},(d,index)->{
                        String key=index==0?"day":"night";
                        input("输入 20 至 110 的整数",String.valueOf(store.prefs.getInt(key,index==0?55:45)),"dB",3,v->{
                            try {
                                int n=Integer.parseInt(v);
                                if (n<20 || n>110) throw new NumberFormatException();
                                store.prefs.edit().putInt(key,n).apply();
                                controls();
                            } catch (NumberFormatException e) {toast("阈值未更改，请输入 20 至 110 的整数");}
                        });
                    }).show();
            });
            choice(box,"触发持续时间",store.prefs.getInt("minMs",10)+" ms",()->number("持续 1 至 30 毫秒 · 与视频共用","minMs",1,30,10));
        }
        choice(box,"读数偏移",store.prefs.getInt("correction",0)+" dB",()->
            number("参考仪器减去本机读数 · 与视频共用","correction",-40,40,0));
        choice(box,"声音分类",store.type(),()->new AlertDialog.Builder(a).setTitle("记录分类").setItems(Store.TYPES,(d,i)->{
            store.prefs.edit().putString("type",Store.TYPES[i]).apply();
            controls();
        }).show());
        choice(box,"地点备注",store.place().isEmpty()?"未填":store.place(),()->input("地点备注 · 与视频设置共用",store.place(),"留空可关闭",16,v->{
            store.prefs.edit().putString("label",v).putBoolean("location",!v.isEmpty()).apply();
            controls();
        }));
        put(options,button("了解回溯、触发与隐私   ›",0,GREEN,0,14,this::help),48,5);
    }

    private void number(String title,String key,int min,int max,int def) {
        input(title,String.valueOf(store.prefs.getInt(key,def)),min+" 至 "+max,3,str->{
            try {
                int n=Integer.parseInt(str);
                if (n<min || n>max) throw new NumberFormatException();
                store.prefs.edit().putInt(key,n).apply();
                controls();
            } catch (NumberFormatException e) { toast("未更改，请输入 "+min+" 至 "+max+" 的整数"); }
        });
    }
    private void help() {
        info("监听说明","仅在你开启后使用麦克风，不开启相机。延迟期间保持通知，不采集声音。请在合法位置使用，避开私密谈话。\n\n每次保存只回溯尚未写入的声音，刚开启或紧接上一段时可能不足设定时长。重复触发会延长保存，停止或到时立即封装已触发部分。\n\n自适应模式在采集 5 秒后，参考最近 30 秒的较低声级，同时识别短促冲击。固定阈值仍生效。自动候选会误报或漏报，设备估算不能代替测量。\n\nWAV 为 48 kHz 单声道 PCM，关闭应用增益，仍可能受设备处理影响。每小时约 346 MB。空间不足 200 MiB 或未充电且电量不超过 5% 时提前停止。建议接电并先锁屏试录。");
    }
    private void backgroundHelp() {
        confirm("准备长时间监听","先试录 1 分钟，切到桌面或锁屏，再到档案回放。系统可能在省电或后台受限时中断录音。\n\n华为设备可在系统设置里搜索「应用启动管理」，检查是否允许噪停记录在后台活动。请保持通知开启，勿从最近任务中清理应用。\n\n只能检查系统公开的限制，无法保证整夜运行。","应用设置",()->RecordingAccess.details(this));
    }
    void refreshChecks() {
        if (active || cfg==null) return;
        RecordingAccess.Step step=RecordingAccess.check(a,RecordingAccess.LISTEN);
        ListeningHealth health=ListeningHealth.read(a,store);
        boolean ready=step==RecordingAccess.Step.READY;
        permissions.setText(switch(step) {
            case MICROPHONE -> "需要麦克风权限，授权后再检查通知";
            case REQUEST_NOTICE,APP_NOTICE -> "麦克风已授权，请允许应用发送通知";
            case CHANNEL_NOTICE -> "请开启「声音监听」通知类别";
            case READY -> "麦克风已授权  ·  通知已开启";
        });
        permissions.setTextColor(ready?GREEN:ORANGE);
        String charge=health.charging()?"已接电":health.battery()>=0?"电量 "+health.battery()+"%":"电量未知";
        power.setText(a.getString(R.string.power_status,charge,health.restricted()?"后台受限":"未检测到后台限制",
            health.powerSave()?" · 省电模式":""));
        String risk=health.warning(cfg);
        advice.setText(risk);
        advice.setVisibility(risk.isEmpty()?View.GONE:View.VISIBLE);
        trial.setVisibility(ready?View.VISIBLE:View.GONE);
        begin.setText(switch(step) {
            case MICROPHONE -> "授权麦克风";
            case REQUEST_NOTICE,APP_NOTICE -> "开启应用通知";
            case CHANNEL_NOTICE -> "开启监听通知";
            case READY -> cfg.delayMin()==0?"开始监听":"开启定时监听";
        });
        sub.setText(a.getString(R.string.storage_estimate,health.space()/1e9,cfg.length()*WaveFile.BYTES_MS/1000000));
    }
    private void tryMinute() {
        confirm("立即连续试录 1 分钟？","将使用麦克风并保存整段声音。锁屏后可从通知返回，结束后请到档案回放。不会更改你的监听计划。","开始试录",()->request(true));
    }
    private void request(boolean test) {
        if (ListenService.live!=null || CaptureService.activeReading!=null) {toast("已有录制任务");return;}
        if (!RecordingAccess.ready(this,RecordingAccess.LISTEN)) return;
        SoundGate.Config plan=test?cfg.trial():cfg;
        ListeningHealth health=ListeningHealth.read(a,store);
        if (!health.blocked().isEmpty()) {refreshChecks();toast(health.blocked());return;}
        if (health.shortOnSpace(plan) || health.restricted() || (health.powerSave() && plan.durationMin()>1)) {
            confirm("请确认监听条件",health.warning(plan)+"。建议先试录，必要时调整系统设置或缩短时长。","仍然开启",()->start(plan,test));return;
        }
        start(plan,test);
    }
    void permissions(int code) {
        if (code!=RecordingAccess.MIC_REQUEST && code!=RecordingAccess.NOTICE_REQUEST) return;
        refreshChecks();
        RecordingAccess.denied(this,code,RecordingAccess.LISTEN);
    }
    private void start(SoundGate.Config plan,boolean test) {
        if (ListenService.live!=null || CaptureService.activeReading!=null) return;
        if (RecordingAccess.check(a,RecordingAccess.LISTEN)!=RecordingAccess.Step.READY) {refreshChecks();return;}
        ListenService.reserve(plan);
        try { a.startForegroundService(new Intent(a,ListenService.class).setAction(ListenService.START)
            .putExtra(ListenService.TRIAL,test)); }
        catch (RuntimeException e) { ListenService.live=null; toast("系统未允许启动，请保持应用在前台重试"); }
        update();
    }
    private void send(String action) {
        if (ListenService.live==null) return;
        try {
            a.startService(new Intent(a,ListenService.class).setAction(action));
            if (ListenService.MARK.equals(action)) toast("已请求标记此刻");
        } catch (RuntimeException e) { toast("操作失败，请检查通知栏"); }
    }
    private void refreshIdle() {
        graph.setVisibility(View.GONE);
        state.setText("未监听");
        plot.setVisibility(View.GONE);
        plan.setVisibility(View.VISIBLE);
        String when=cfg.delayMin()==0?"立即开始":duration(cfg.delayMin())+"后开始";
        String save=cfg.mode()==SoundGate.FULL?"每 10 分钟分段":"回溯 "+cfg.before()+" 秒  ·  续录 "+cfg.after()+" 秒";
        boolean compact=wide() && a.getResources().getConfiguration().screenWidthDp<760;
        plan.setText(String.join(compact?"\n":"  /  ",when,save));
        clock.setText(duration(cfg.durationMin()));
        value.setText("计划时长");
        stats.setText("不启用相机  ·  请避开他人私密谈话");
        refreshChecks();
        warn.setText(result);
        warn.setVisibility(result==null?View.GONE:View.VISIBLE);
    }

    private void reportList() {
        reports.removeAllViews();
        List<ListenLog.Report> list=ListenLog.all(store);
        if (list.isEmpty()) return;
        heading(reports,"监听报告");
        for (ListenLog.Report item:list.subList(0,Math.min(3,list.size()))) {
            LinearLayout box=card(reports,10);
            String[] lines=item.text().split("\n",3);
            put(box,text(lines[0],14,INK,true),WRAP,0);
            if (lines.length>1) body(box,lines[1]+"   ›");
            click(box,()->report(item));
        }
        if (list.size()>3) put(reports,button("所有报告  ·  "+list.size(),MINT,DARK,0,14,this::browseReports),45,8);
    }
    void browseReports() {
        List<ListenLog.Report> list=ListenLog.all(store);
        if (list.isEmpty()) { toast("监听结束后自动生成报告"); return; }
        String[] titles=new String[list.size()];
        for (int i=0;i<list.size();i++) titles[i]=list.get(i).text().split("\n",2)[0];
        new AlertDialog.Builder(a).setTitle("监听报告").setItems(titles,(d,i)->report(list.get(i))).show();
    }
    private void report(ListenLog.Report item) {
        Sheet sheet=new Sheet("监听报告");
        body(sheet.panel,item.text()).setTextIsSelectable(true);
        LinearLayout actions=put(sheet.panel,row(),46,14);
        flex(actions,button("复制报告",MINT,DARK,0,14,()->copy(item.text())),FILL,0);
        flex(actions,button("导出 TXT",DARK,WHITE,0,14,()->confirm("导出个人监听报告？",
            "保存到公共下载目录，仅包含本次统计和时间，不附录音。请妥善保管。","导出",()->Evidence.IO.execute(()->{
                try {
                    String name=Exports.report(a.getContentResolver(),item.text());
                    a.runOnUiThread(()->{ if (!a.isDestroyed()) info("已导出报告","Download/ZaoTing/"+name); });
                } catch (Exception ex) { a.runOnUiThread(()->toast("报告保存失败，请检查剩余空间")); }
            }))),FILL,8);
        if (reports!=null) put(sheet.panel,button("前往本机档案",MINT,DARK,0,14,()->{sheet.dialog.dismiss();a.go(4);}),46,9);
        put(sheet.panel,button("删除此报告",WHITE,RED,0,14,()->confirm("删除报告？","录音文件和已导出材料不受影响。","删除",()->{
            store.prefs.edit().remove(item.key()).apply();
            sheet.dialog.dismiss();
            if (reports!=null) reportList();
        })),45,7);
        sheet.show();
    }
    private void update() {
        ListenService.State live=ListenService.live;
        if ((modeBar.getChildCount()==0 && !active) || active!=(live!=null) || !Objects.equals(result,ListenService.lastResult)) {
            active=live!=null;
            result=ListenService.lastResult;
            cfg=active?live.config():ListenService.config(store);
            begin.setVisibility(active?View.GONE:View.VISIBLE);
            checks.setVisibility(active?View.GONE:View.VISIBLE);
            stop.setVisibility(active?View.VISIBLE:View.GONE);
            mark.setVisibility(active?View.VISIBLE:View.GONE);
            controls();
            reportList();
            if (!active) refreshIdle();
        }
        if (live==null) return;
        boolean waiting=live.delay()>0;
        graph.setVisibility(waiting?View.GONE:View.VISIBLE);
        if (!waiting) trend.update(live.history());
        mark.setVisibility(waiting?View.GONE:View.VISIBLE);
        mark.setEnabled(live.elapsed()>0);
        mark.setText(live.saving()?"标记此刻":"回溯并保存");
        stop.setText(waiting?"取消定时":"停止监听");
        state.setText(waiting?"等待开始":live.saving()?"正在保存":"监听中");
        clock.setText(Store.duration(waiting?live.delay()+999:live.elapsed()));
        value.setText(waiting?"倒计时":String.format(Locale.ROOT,"估算 %.1f dB",live.reading().db()));
        plot.setVisibility(waiting?View.GONE:View.VISIBLE);
        plan.setVisibility(waiting?View.VISIBLE:View.GONE);
        if (waiting) plan.setText(a.getString(R.string.expected_start,Store.clock(System.currentTimeMillis()+live.delay())));
        if (!waiting) plot.update(live.reading().wave());
        sub.setText(waiting?"开始前不采集声音":"剩余 "+Store.duration(cfg.length()-live.elapsed())+"  ·  已保存 "+live.parts()+" 段");
        stats.setText(waiting?"计划时长 "+duration(cfg.durationMin()):"自动候选 "+live.automatic()+"  ·  手动 "+live.manual()
            +(live.background()<0?"":"  ·  背景约 "+live.background()+" dB"));
        String hint="";
        if (!waiting) {
            hint=live.saving()?"本段触发原因  ·  "+(live.reason().isEmpty()?"连续录音":live.reason())
                :"当前可回溯 "+live.buffered()/1000+" 秒，未触发的声音不会保存";
            if (SystemClock.elapsedRealtime()>=lastReport) {
                lastReport=SystemClock.elapsedRealtime()+2000;
                BatteryManager bm=a.getSystemService(BatteryManager.class);
                int battery=bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                warn.setTag(store.availableBytes()<500L*1024*1024?"剩余空间不足 500 MiB":!bm.isCharging() && battery>=0 && battery<=15?"电量仅剩 "+battery+"%":"");
            }
            if (warn.getTag()!=null && !warn.getTag().toString().isEmpty()) hint=warn.getTag()+" · "+hint;
        }
        warn.setText(hint);
        warn.setVisibility(hint.isEmpty()?View.GONE:View.VISIBLE);
    }
    void resume() { handler.removeCallbacks(ticker); ticker.run(); }
    void pause() { handler.removeCallbacks(ticker); }
    private final Runnable ticker=new Runnable() {
        public void run() { update();handler.postDelayed(this,250); }
    };
}
