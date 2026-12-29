package org.zaoting.recorder;

import java.util.*;

/** Checkpoints contain counts and timing only. Unsaved samples never leave the ring buffer. */
final class ListenLog {
    static final String OPEN="audio.pending", PREFIX="audio.report.";
    record Report(String key,String text) {}

    private static String precise(long ms) {
        return Store.duration(ms)+String.format(Locale.ROOT,".%03d",ms%1000);
    }

    static String summary(long requested,long started,SoundGate.Config cfg,SoundGate gate,String status) {
        StringBuilder body=new StringBuilder(Store.stamp(requested)+"  ·  "+SoundGate.MODES[cfg.mode()])
            .append("\n").append(status).append("\n计划监听 ").append(cfg.durationMin()).append(" 分钟");
        if (started==0 || gate==null) return body.append("\n未开始采集").toString();
        body.append("\n实际开始 ").append(Store.stamp(started))
            .append("\n已采集 ").append(precise(gate.elapsed))
            .append("  ·  已封装 ").append(gate.parts).append(" 段 / ").append(precise(gate.savedMs))
            .append("\n自动候选 ").append(gate.automatic).append(" 次  ·  手动标记 ").append(gate.manual).append(" 次")
            .append("\n最高估算读数 ").append(Math.round(gate.maxDb)).append(" dB")
            .append("\n").append(cfg.description())
            .append("\n候选按相邻触发间隔不超过 4.5 秒合并，未核实声源。保存时长含前后留声，不能视为扰民时长。");
        if (!gate.periods.isEmpty()) {
            body.append("\n\n自开始起每小时统计\n时段  /  自动候选  /  手动  /  最高估算");
            for (SoundGate.Period period:gate.periods) {
                long end=started+Math.min(gate.elapsed,period.begin+3600000);
                body.append('\n').append(Store.clock(started+period.begin)).append("–").append(Store.clock(end))
                    .append("    ").append(period.automatic).append("    /    ").append(period.manual)
                    .append("    /    ").append(Math.round(period.peak)).append(" dB");
            }
        }
        return body.toString();
    }

    static void finish(Store store,String text) {
        if (!store.prefs.edit().remove(OPEN).putString(PREFIX+System.currentTimeMillis(),text).commit())
            android.util.Log.w("Audio","未能持久保存监听报告");
    }

    static String recover(Store store) {
        String last=store.prefs.getString(OPEN,null);
        int recovered=WaveTarget.recover(store);
        if (last==null && recovered==0) return null;
        String status="上次监听异常中断，原因未知。恢复 "+recovered+" 段，未落盘的声音无法恢复。";
        finish(store,status+(last==null?"":"\n以下为最后检查点，实际结束时间及计数可能不同。\n"+last));
        return status;
    }

    static List<Report> all(Store store) {
        List<Report> reports=new ArrayList<>();
        store.prefs.getAll().forEach((k,v)->{
            if (k.startsWith(PREFIX)) reports.add(new Report(k,v.toString()));
        });
        reports.sort(Comparator.comparing(Report::key).reversed());
        return reports;
    }
}
