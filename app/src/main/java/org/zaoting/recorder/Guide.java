package org.zaoting.recorder;

import android.view.*;
import android.widget.*;
import java.util.ArrayList;

/** Offline summaries, with the authoritative text opened only on explicit request. */
final class Guide extends Ui {
    Guide(MainActivity a) { super(a); }

    void build(LinearLayout p) {
        LinearLayout intro=card(p,3);
        intro.setBackground(bg(DARK,20,0));
        put(intro,text("先记录事实，再选择渠道",20,WHITE,true),WRAP,0);
        TextView note=body(intro,"在自家等合法位置记录，避开他人住宅内部、私密活动和谈话。如有威胁或紧急危险，请先避险并拨打 110。");
        note.setTextColor(0xffdfeee5);
        LinearLayout left=p,right=p;
        if (wide()) {
            LinearLayout columns=put(p,row(),WRAP,0);
            columns.setGravity(Gravity.TOP);
            left=flex(columns,col(),WRAP,0);
            right=flex(columns,col(),WRAP,20);
        }
        heading(left,"沟通范本");
        body(left,"点开可填写和复制。示例均为虚构，不会混入你的记录。");
        LinearLayout grid=null;
        for (int i=0;i<Drafts.NAMES.length;i++) {
            int k=i;
            if (i%2==0) grid=put(left,row(),51,9);
            flex(grid,button(Drafts.NAMES[i],MINT,DARK,0,14,()->new Materials(a).preview(k,new ArrayList<>())),FILL,i%2*9);
        }
        put(left,button("用我的记录生成草稿",DARK,WHITE,0,15,()->new Materials(a).choose()),48,12);
        heading(left,"怎样保留材料");
        expand(left,"01   记录时间和环境",
            "检查设备时钟和时区，记下所在房间、门窗状态、声音的规律和实际影响。试录并回放，固定设备，留出前后安静时段。声源不明就写明待核，不凭听感断定户号。\n\n应用默认不加水印和录音增益。麦克风、系统处理、压缩、摆放及校准都会影响录音。分贝估算和自定义标记只用于查找片段。");
        expand(left,"02   保存原片与处理记录",
            "手动标记的分段自动锁定，其他重要原片请在档案中锁定。尽快备份原设备上的完整录制，剪辑、增强或脱敏版本单独命名。锁定仅防应用内误删。\n\n每次通过“记录沟通”写下时间、对象、采取的措施、工单号和结果。另存回执或聊天原件。再发生时另写一条补记，勾选“再次发生”。");
        expand(left,"03   提交前逐项核对",
            "在档案里勾选相关记录，导出后核对原片和目录。文件指纹只比对字节，不能证明声源、时间或地点，也不等于公证。材料包未加密，请勿直接在群聊公开。\n\n民事举证注意保留视听资料原始载体、电子数据原件或符合规则的副本。逐项编号，注明来源、内容、证明事项，签名并注明提交日期。真实性和证明力由法院结合全案判断。");
        heading(right,"按声源找渠道");
        body(right,"非紧急诉求不清楚由谁管，可向当地 12345 咨询或请求转办，并保留工单编号。");
        expand(right,"邻里、装修与公共设备",
            "《生态环境法典》第594、595、597、599条。家庭活动注意控制音量。已竣工交付建筑内装修应遵守作业时间并减噪，具体时段查当地规定。电梯、水泵异响可请物业查验维护和减振情况。\n\n在噪声敏感建筑物集中区域，可请居委会、业委会、物业等及时劝阻和调解，无效时向有职责或当地指定部门反映。");
        expand(right,"商铺、广场音响与持续扰民",
            "记录经营地点、扩音设备、活动时段及影响。可向场地管理者及当地主管部门反映。参见《生态环境法典》第590至593条。\n\n《治安管理处罚法》第88条针对违反社会生活噪声防治规定，经基层自治组织、业委会、物业服务人、有关部门等依法劝阻、调解和处理未制止，仍继续干扰正常生活、工作和学习的情形。向公安机关反映时据实说明前后经过，是否处罚由公安机关依法判断。紧急报警无需等待调解。");
        expand(right,"工地、工厂与交通噪声",
            "建筑施工、工业与交通运输有各自规则。工地请记录位置、作业种类、时段和公告。噪声敏感建筑物集中区域原则上禁止夜间有噪声的施工作业，抢修、抢险及必须连续作业等有例外，可请主管部门核查相应证明和公告（法典第572条）。\n\n工厂可向当地生态环境部门反映。交通噪声注明路段、车流或班次，按当地分工转办。不要将社会生活噪声的治安条款套用于所有声源。");
        expand(right,"多少分贝算违法？",
            "没有适用于所有场所的单一数值。法典第547条涉及超过排放标准或者未依法采取防控措施，并干扰正常生活、工作和学习。应结合声源、区域、时段和适用标准核查。需要时咨询主管部门如何规范监测。应用的昼夜分界和标记阈值均不作法律判断。");
        heading(right,"核对原文");
        body(right,"中国大陆 · 2026 年 12 月核对。以下为一般信息，个案请核实当地规定。外部链接需要浏览器。");
        link(right,"生态环境法典 · 第547条等","https://www.mee.gov.cn/ywgz/fgbz/fl/202603/t20260313_1146496.shtml");
        link(right,"治安管理处罚法 · 第88条","https://www.szns.gov.cn/nsnsgafj/gkmlpt/content/12/12854/post_12854926.html");
        link(right,"民事诉讼证据规定 · 第15、19、93条","https://www.court.gov.cn/zixun/xiangqing/212721.html");
        link(right,"民法典 · 第1032、1033条","https://www.court.gov.cn/zixun/xiangqing/233181.html");
        link(right,"12345 与 110 的受理分工","https://www.mee.gov.cn/zcwj/gwywj/202205/t20220516_982293.shtml");
    }

    private void link(LinearLayout p,String label,String url) {
        put(p,button(label+"    ↗",WHITE,BLUE,LINE,14,()->open(url)),46,8);
    }
    private void expand(LinearLayout p,String title,String content) {
        LinearLayout card=card(p,10);
        LinearLayout line=put(card,row(),WRAP,0);
        flex(line,text(title,15,INK,true),WRAP,0);
        TextView plus=add(line,center("+",21,GREEN,false),26,25,0,0,0);
        TextView detail=body(card,content);
        detail.setVisibility(View.GONE);
        click(line,()->{
            boolean show=detail.getVisibility()!=View.VISIBLE;
            detail.setVisibility(show?View.VISIBLE:View.GONE);
            plus.setText(show?"−":"+");
        });
    }
}
