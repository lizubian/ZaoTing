package org.zaoting.recorder;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.Locale;
import static org.zaoting.recorder.Ui.*;

public final class MainActivity extends Activity {
    Store store;
    private LinearLayout root;
    private Home home;
    private Workspace studio;
    private boolean visible;
    private int page;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(this);
        root = new LinearLayout(this) {
            private final Paint nav = new Paint();
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                nav.setColor(page==2 || page==4 ? DARK : 0xfffafafa);
                canvas.drawRect(0,getHeight()-getPaddingBottom(),getWidth(),getHeight(),nav);
            }
        };
        root.setWillNotDraw(false);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(CYAN);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v,insets) -> {
                Insets in = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                    | WindowInsets.Type.ime());
                v.setPadding(in.left,in.top,in.right,in.bottom);
                return insets;
            });
        }
        setContentView(root);
        home = new Home(this);
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::back);
        go(state!=null ? state.getInt("page") : "workspace".equals(getIntent().getAction()) ? 2 : 0);
    }
    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if ("workspace".equals(i.getAction()) && page!=2) go(2);
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("page",page);
    }
    @Override protected void onStart() { super.onStart(); visible=true; if (studio!=null) studio.enter(); }
    @Override protected void onStop() { visible=false; if (studio!=null) studio.leave(); super.onStop(); }
    @Override public void onRequestPermissionsResult(int request,String[] p,int[] grants) {
        super.onRequestPermissionsResult(request,p,grants);
        if (studio!=null && visible) studio.permissions(request);
    }
    @Override public void onBackPressed() { back(); }
    void back() {
        if (page==0) moveTaskToBack(true);
        else go(page==3 || page==4 ? 1 : 0);
    }
    void go(int next) {
        if (studio!=null) { studio.leave(); studio=null; }
        root.removeAllViews();
        page=next;
        root.invalidate();
        if (Build.VERSION.SDK_INT>=30 && getWindow().getInsetsController()!=null) {
            int light=WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            getWindow().getInsetsController().setSystemBarsAppearance((page==2 || page==4)?0:light,light);
        }
        if (next==2 || next==4) {
            studio = new Workspace(this);
            if (next==4) studio.buildHistory(root);
            else studio.build(root);
            if (visible) studio.enter();
        } else home.build(root,next);
    }

    private static final class Home extends Ui {
        private static final int SKY=0xff42bef7, BLACK=0xff050911, CARD=0xff0c1425, HINT=0xff96a7bd;
        Home(MainActivity a) { super(a); }

        void build(LinearLayout root,int page) {
            put(root,header(page==0?"主页":page==1?"个人主页":"我的设置",page==3),44,0);
            ScrollView sc = add(root,new ScrollView(a),FILL,0,1,0,0);
            sc.setBackgroundColor(page==0?BLACK:0xfff5f5f5);
            sc.setVerticalScrollBarEnabled(false);
            LinearLayout p = col();
            sc.addView(p);
            if (page==0) dashboard(p);
            else if (page==1) profile(p);
            else settings(p);
            if (page==3) return;
            LinearLayout nav = put(root,row(),56,0);
            nav.setBackgroundColor(0xfffafafa);
            for (int i=0;i<2;i++) {
                int k = i;
                LinearLayout tab = flex(nav,col(),FILL,0);
                tab.setGravity(Gravity.CENTER);
                TabIcon icon = new TabIcon(a,i==0,page==i);
                put(tab,icon,27,0);
                put(tab,center(i==0?"主页":"我的",12,page==i?0xff77b835:0xff717171,false),18,0);
                click(tab,()->{ if (k!=page) a.go(k); });
            }
        }

        private void dashboard(LinearLayout p) {
            pad(p,16,18);
            LinearLayout brand = put(p,row(),48,0);
            TextView badge = add(brand,center("DATA",9,BLACK,true),34,17,0,0,0);
            badge.setBackground(bg(0xff12a9ef,2,0));
            LinearLayout names = flex(brand,col(),WRAP,8);
            put(names,text("噪停记录",17,WHITE,true),WRAP,0);
            put(names,text("住宅环境噪声记录工具",10,HINT,false),WRAP,4);
            TextView local = add(brand,center(" •  本机存储 · 开源免费  ",10,SKY,true),WRAP,22,0,0,0);
            local.setBackground(bg(0xff08111a,2,0xff153347));
            put(p,new View(a),1,9).setBackgroundColor(0xff0d1722);
            LinearLayout card = put(p,col(),WRAP,18);
            card.setBackground(bg(CARD,12,0xff16425d));
            pad(card,16,17);
            LinearLayout title = put(card,row(),22,0);
            flex(title,text("DATA  CAPTURE   ·   LOOP  RECORDING",9,SKY,true),FILL,0);
            add(title,text("音视频同步记录",10,HINT,false),WRAP,FILL,0,0,0);
            LinearLayout items = put(card,col(),WRAP,16);
            pad(items,13,14);
            items.setBackground(bg(0xff060b15,6,0));
            feature(items,"🔄","全时段循环录制","连续录制，自动分段保存。可开启循环清理，为新记录腾出空间。");
            feature(items,"⚡","突发噪点自动提取","标记超过阈值的时段，保留前后现场声音，回放时可直接定位。");
            feature(items,"📹","音视频双路同步记录","同步保存现场画面和声音，支持低频与全频增强。");
            feature(items,"🛡️","实时水印与片段导出","把分贝、时间和噪音类型写入画面，按噪点或自选时间导出。");
            LinearLayout meter = put(card,row(),70,5);
            TextView val = add(meter,text("00.0",40,WHITE,true),WRAP,FILL,0,0,4);
            val.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);
            add(meter,text("dB(A)",13,SKY,true),WRAP,WRAP,0,16,5);
            flex(meter,new View(a),1,0);
            TextView pulse = add(meter,center("│",20,SKY,false),28,40,0,0,0);
            pulse.setSingleLine();
            pulse.setContentDescription("待机");
            TextView start = put(card,button("⚙  进入全时段录制工作台",0,WHITE,0,15,()->a.go(2)),48,3);
            start.setTypeface(Typeface.DEFAULT_BOLD);
            GradientDrawable gradient = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xff0ea8ec,0xff0085c5});
            gradient.setCornerRadius(dp(7));
            start.setBackground(gradient);
            start.setElevation(dp(5));
            val.post(new Runnable() {
                @Override public void run() {
                    if (!val.isAttachedToWindow()) return;
                    Signal.Reading r = CaptureService.activeReading;
                    val.setText(r == null ? "00.0" : String.format(Locale.ROOT,"%04.1f",r.db()));
                    val.setTextColor(r != null && r.db()>=store.limit(System.currentTimeMillis())?RED:WHITE);
                    pulse.setText(r == null ? "│" : "●");
                    pulse.setTextColor(r == null ? SKY : RED);
                    start.setText(r == null ? "⚙  进入全时段录制工作台" : "正在录制 · 返回录制工作台");
                    val.postDelayed(this,a.visible ? 350 : 1500);
                }
            });
            put(p,text("环境噪声记录与沟通指引",13,HINT,true),WRAP,23);
            put(p,text("点击查看操作步骤和注意事项",11,0xff8091a6,false),WRAP,5);
            guide(p,"01","记录声音发生的时间和环境","先试听一段，确认画面和声音清晰。","把手机放在稳定的位置，避免遮住麦克风。选择噪音类型，先录制并回放一小段。长时间录制前请确认电量和剩余空间。");
            guide(p,"02","定位噪点，导出需要的片段","通过历史记录筛选声音异常的时间段。","点“查看”回放，红线标注了噪点。点“切片”选择噪点或输入起止时间，保存至系统相册。手机读数受设备和环境影响，仅供参考。");
            guide(p,"03","整理记录，保护个人隐私","分享前检查画面、声音和位置备注。","尽量只保留与问题有关的片段。对外分享前，请检查是否录到他人的私密谈话和个人信息，并保管好原始文件。");
        }

        private void feature(LinearLayout p,String symbol,String heading,String desc) {
            LinearLayout r = put(p,row(),WRAP,p.getChildCount()==0?0:13);
            r.setGravity(Gravity.TOP);
            add(r,center(symbol,15,WHITE,false),20,23,0,0,0);
            LinearLayout block = flex(r,col(),WRAP,9);
            put(block,text(heading,14,0xffe5eaf4,true),WRAP,0);
            put(block,text(desc,11,HINT,false),WRAP,4);
        }
        private void guide(LinearLayout p,String id,String title,String sub,String body) {
            LinearLayout box = put(p,col(),WRAP,10);
            box.setBackground(bg(0xff0b111e,5,0));
            pad(box,12,12);
            LinearLayout r = put(box,row(),WRAP,0);
            add(r,text(id,12,SKY,true),26,WRAP,0,0,0);
            LinearLayout b = flex(r,col(),WRAP,0);
            put(b,text(title,13,0xffe3e9f2,true),WRAP,0);
            put(b,text(sub,10,HINT,false),WRAP,4);
            TextView more = add(r,center("查看方案 ▾",10,SKY,true),66,23,0,0,5);
            more.setBackground(bg(0xff071521,2,0xff133449));
            TextView details = put(box,text(body,12,0xffc1d3e2,false),WRAP,10);
            details.setVisibility(View.GONE);
            click(box,()-> {
                boolean expand = details.getVisibility()==View.GONE;
                details.setVisibility(expand?View.VISIBLE:View.GONE);
                more.setText(expand?"收起 ▴":"查看方案 ▾");
            });
        }

        private void profile(LinearLayout p) {
            LinearLayout top = put(p,row(),102,0);
            pad(top,16,10);
            top.setBackgroundColor(CYAN);
            TabIcon avatar = add(top,new TabIcon(a,false,false),58,58,0,0,0);
            avatar.avatar = true;
            avatar.setBackground(bg(0xffc9cdd0,40,WHITE));
            LinearLayout name = flex(top,col(),WRAP,16);
            put(name,text(store.prefs.getString("name","本地用户"),18,WHITE,true),WRAP,0);
            put(name,text("仅保存在此设备",13,0xffdef8f9,false),WRAP,8);
            TextView settings = add(top,center("⚙︎",26,WHITE,false),46,46,0,0,0);
            settings.setContentDescription("我的设置");
            click(top,()->a.go(3));
            LinearLayout content = put(p,col(),WRAP,0);
            pad(content,10,8);
            LinearLayout stats = put(content,row(),76,0);
            stats.setBackground(bg(WHITE,8,0));
            java.util.List<Store.Clip> all = store.list();
            int events = 0;
            long length = 0;
            for (Store.Clip c : all) {events+=c.events().size(); length+=c.length();}
            String[] labels={"录制记录","累计时长","噪点总数"};
            String[] data={all.size()+" 段",Store.duration(length),events+" 个"};
            for (int k=0;k<3;k++) {
                if (k>0) add(stats,new View(a),1,45,0,0,0).setBackgroundColor(GRAY);
                LinearLayout b = flex(stats,col(),WRAP,0);
                put(b,center(labels[k],14,0xff626262,false),22,0);
                put(b,center(data[k],16,INK,true),23,4);
            }
            LinearLayout services = put(content,col(),WRAP,9);
            services.setBackground(bg(WHITE,6,0));
            pad(services,14,11);
            put(services,text("我的服务",16,INK,true),28,0);
            divider(services,7);
            LinearLayout tools = put(services,row(),78,4);
            tool(tools,"▤","录制历史",()->a.go(4));
            tool(tools,"⚙︎","我的设置",()->a.go(3));
            tool(tools,"ⓘ","使用帮助",()->info("使用帮助","点击工作台的“开始录制”。录制时可退到后台，通过通知栏停止。停止后点“查看”“下载”或“切片”。\n\n默认录音保留原始增益。若声音偏小，可调整录音增强。分贝为估算值，可用参考仪器对照校准。"));
            tool(tools,"◇","隐私说明",this::privacy);
        }

        private void tool(LinearLayout p,String icon,String caption,Runnable cb) {
            LinearLayout t = flex(p,col(),WRAP,0);
            put(t,center(icon,25,0xff66b637,false),35,0);
            put(t,center(caption,13,INK,false),24,3);
            click(t,cb);
        }
        private void privacy() {
            info("隐私说明","应用不联网，无账号、广告和追踪。进入工作台并授权后，摄像头和麦克风用于实时预览。只有点开始录制才会保存音视频。位置备注由你填写。\n\n原片保存在应用私有目录，卸载或清除数据会删除原片。导出的视频独立保存在相册，请自行管理。");
        }
        private void settings(LinearLayout p) {
            setting(p,"名字",store.prefs.getString("name","本地用户")+"  ✎",()->input("本地名字",
                store.prefs.getString("name","本地用户"),"输入名字",14,s->{
                    store.prefs.edit().putString("name",s.isEmpty()?"本地用户":s).apply(); a.go(3);
                }));
            boolean loop = store.prefs.getBoolean("loop",false);
            setting(p,"循环清理",loop?"已开启  ›":"已关闭  ›",()->confirm("循环清理",
                "开启后，当剩余空间不足 200 MB，优先删除最早且未检出噪点的完整录制段。删除后无法恢复，已导出的视频不受影响。关闭时空间不足会停止录制。",loop?"关闭":"开启",()->{
                    store.prefs.edit().putBoolean("loop",!loop).apply(); a.go(3);
                }));
            setting(p,"剩余空间",String.format(Locale.ROOT,"%.2f GB",store.availableBytes()/1e9),null);
            setting(p,"自动分段","每 10 分钟",null);
            setting(p,"导出目录","Movies / ZaoTing",null);
            setting(p,"隐私说明","查看  ›",this::privacy);
            setting(p,"开源许可","GPL-3.0-only  ›",()->info("GNU GPL v3","本应用以 GNU GPL 第 3 版发布，允许使用、研究、修改和再分发。完整许可见源码中的 LICENSE 文件。"));
            setting(p,"APK 版本","1.0.0 (1)",null);
            LinearLayout bottom=put(p,col(),WRAP,18);
            pad(bottom,16,12);
            TextView done = put(bottom,button("返 回",0xff88c53b,WHITE,0,17,a::back),46,0);
            done.setBackground(bg(0xff88c53b,24,0));
            put(bottom,center("噪停记录  ·  免费开源版",12,0xff898989,false),36,22);
        }
        private void setting(LinearLayout p,String key,String value,Runnable action) {
            LinearLayout r = put(p,row(),58,1);
            r.setBackgroundColor(WHITE);
            pad(r,17,0);
            flex(r,text(key,15,INK,false),FILL,0);
            add(r,text(value,14,0xff6d7781,false),WRAP,FILL,0,0,0);
            if (action!=null) click(r,action);
        }

        static final class TabIcon extends View {
            final boolean home, active;
            final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
            boolean avatar;
            public TabIcon(Context c) { this(c,true,false); }
            TabIcon(Context c,boolean h,boolean selected) { super(c);home=h;active=selected; }
            @Override protected void onDraw(Canvas c) {
                float s=getHeight()/28f;
                c.translate(getWidth()/2f,0);
                c.scale(s,s);
                Paint p=brush;
                p.setColor(avatar?WHITE:active?(home?0xffd93326:0xff81bd40):0xff888888);
                p.setStrokeWidth(1.7f);
                if (!active || home) p.setStyle(avatar?Paint.Style.FILL:Paint.Style.STROKE);
                if (home) {
                    c.drawRoundRect(-11,6,11,22,1,1,p);
                    c.drawLine(-7,11,0,11,p);
                    c.drawLine(-7,16,7,16,p);
                } else {
                    c.drawCircle(0,9,4.6f,p);
                    c.drawArc(-10,16,10,29,180,180,true,p);
                }
            }
        }
    }
}
