package org.zaoting.recorder;

import java.util.*;

/** Checkpoints contain counts and timing only. Unsaved samples never leave the ring buffer. */
final class ListenLog {
    static final String OPEN="audio.pending", PREFIX="audio.report.";
    record Report(String key,String raw,ListenSession session) {
        Report(String key,String raw) {
            this(key,raw,ListenSession.decode(raw));
        }
        String text() {
            return session!=null?session.toSummaryText():raw;
        }
        boolean structured() {
            return session!=null;
        }
    }
    record Recovery(String status,String report) {}

    static String nextKey(Set<String> keys,long now) {
        long stamp=now;
        while (keys.contains(PREFIX+stamp)) stamp++;
        return PREFIX+stamp;
    }

    private static long keyTime(String key) {
        try { return Long.parseLong(key.substring(PREFIX.length())); }
        catch (RuntimeException e) { return Long.MIN_VALUE; }
    }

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

    static Recovery recovered(String checkpoint,int segments) {
        int count=Math.max(0,segments);
        if (checkpoint==null && count==0) return null;
        String status="上次监听异常中断，原因未知。恢复 "+count+" 段，未落盘的声音无法恢复。";
        return new Recovery(status,status+(checkpoint==null?"":"\n以下为最后检查点，实际结束时间及计数可能不同。\n"+checkpoint));
    }

    static List<Report> all(Map<String,?> entries) {
        List<Report> reports=new ArrayList<>();
        entries.forEach((k,v)->{
            if (k!=null && k.startsWith(PREFIX) && v!=null) reports.add(new Report(k,v.toString()));
        });
        reports.sort(Comparator.comparingLong((Report r)->keyTime(r.key())).thenComparing(Report::key).reversed());
        return reports;
    }

    static void finish(Store store,String text) {
        String key=nextKey(store.prefs.getAll().keySet(),System.currentTimeMillis());
        if (!store.prefs.edit().remove(OPEN).putString(key,text).commit())
            android.util.Log.w("Audio","未能持久保存监听报告");
    }

    static String recover(Store store) {
        String last=store.prefs.getString(OPEN,null);
        List<ListenSession.RecoveredPart> parts=WaveTarget.recoverParts(store);
        if (last==null && parts.isEmpty()) return null;
        ListenSession structured=ListenSession.recover(last,parts,System.currentTimeMillis());
        if (structured!=null) {
            finish(store,structured.encode());
            return structured.status();
        }
        Recovery result=recovered(last,parts.size());
        if (result==null) return null;
        finish(store,result.report());
        return result.status();
    }

    static List<Report> all(Store store) {
        return all(store.prefs.getAll());
    }
}
