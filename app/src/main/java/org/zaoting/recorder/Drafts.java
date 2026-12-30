package org.zaoting.recorder;

import java.util.*;
import static org.zaoting.recorder.Journal.Entry;

final class Drafts {
    static final String[] NAMES={"邻里沟通","物业 / 居委会调解","12345 诉求","向公安机关反映情况"};
    static final String[] EXAMPLES={
        "您好，周二晚上十一点多，我在卧室听到几次拖动物品的声音，睡着后又被惊醒。声音也可能经楼板传过来，想请您一起排查。如果是挪动家具，方便试试加软垫吗？谢谢。",
        "致梧桐苑物业服务中心\n12 月 8 日和 10 日 23:10 至 23:40，我在次卧反复听到撞击声，关窗后仍被惊醒。来源尚未确认。请协助在相近时段到场核查，协调相关住户，并告知处理结果。可提供两晚原片。",
        "海棠路东侧工地在 12 月 12 日 23:15 至次日 00:20 持续有机械声，影响附近住户休息。我在家中录了两段视频。请转有权部门，核实施工作业情况、区域、夜间规定、是否有连续施工依据及公告，并反馈工单编号和结果。",
        "12 月 8 日 23:10 起，我在卧室听到反复响起的音响声，无法入睡。9 日物业上门劝阻，10 日社区组织调解，约定调低音量。11 日 23:20 又连续响了约 40 分钟。我有两次原片和调解记录，愿配合核查。请依法处理并告知受理情况。"
    };

    static String compose(int kind,List<Entry> entries) {
        return compose(kind,entries,true);
    }

    static String compose(int kind,List<Entry> entries,boolean includeLocation) {
        StringBuilder out=new StringBuilder(switch(kind) {
            case 0 -> "您好，我在【地点】听到了【声音特征】，对我的影响是【实际影响】。";
            case 1 -> "关于协助核查及调解噪声问题的请求\n致【物业服务人 / 居委会等】\n我在【具体地点】受到【声音】影响，具体影响为【据实填写】。";
            case 2 -> "噪声问题反映及转办请求\n事发区域【市、区、街道及位置】\n声音特征与出现规律【据实填写】\n对正常生活、工作或学习的影响【填写】";
            case 3 -> "关于持续噪声干扰的情况说明\n致【辖区公安机关】\n事发地点【填写】\n所见所闻及声源核实情况【不确定请注明】\n对正常生活、工作或学习的具体影响【填写】";
            default -> throw new IllegalArgumentException();
        });
        if (entries.isEmpty()) out.append("\n发生日期、起止时间及频次【填写】");
        else {
            out.append("\n\n相关记录（设备时间或个人补记）\n");
            int n=0;
            for (Entry item:entries) {
                out.append("〔").append(++n).append("〕").append(Store.stamp(item.time())).append("  ");
                if (item.note()!=null) {
                    Journal.Note note=item.note();
                    if (includeLocation) out.append(note.line());
                    else out.append(note.kind()).append(" · ").append(note.detail())
                        .append(note.result().isEmpty()?"":"\n"+note.result());
                } else {
                    out.append("设备录制 · ").append(item.title());
                    if (includeLocation && !item.clip().place().isEmpty()) out.append(" ").append(item.clip().place());
                }
                out.append('\n');
            }
        }
        if (kind!=0) out.append("\n此前沟通和处理经过、回执、后续情况【如有请写明，未发生的事项请勿填写】\n");
        out.append(switch(kind) {
            case 0 -> "\n想请您一起确认声音来源，是否方便【具体建议】？感谢理解。";
            case 1 -> "\n请协助核查声源、劝阻或调解，记录处理经过，并在【方便联系的时间】告知处理结果。";
            case 2 -> "\n请按当地职责分工转交主管部门，核查【希望核实的情况】，依法处理并告知工单编号、承办部门及结果。";
            default -> "\n请核查实际声源、处理后是否持续干扰等情况，依法处理并告知受理情况。我愿配合提供相关材料。";
        });
        if (kind!=0) out.append("\n随附材料【按实际提交内容列明】\n反映人及联系方式【按需填写】\n日期【填写】");
        return out.toString();
    }
}
