package org.zaoting.recorder;

import java.util.*;

/** Pure Java structured monitoring session model. Never stores audio samples, notes, or location labels. */
final class ListenSession {
    static final String HEADER="ZT-SESSION-1";
    enum Outcome { PENDING, COMPLETED, STOPPED, CANCELLED, INTERRUPTED, CRASHED }
    record HourStat(long beginMs,int automatic,int manual,double peakDb) {}
    record PartRef(String fileName,int part,long offsetMs,long lengthMs,int automatic,int manual,boolean recovered) {}
    record RecoveredPart(String sessionId,long startMs,PartRef ref) {}

    final String id;
    final int mode;
    final SoundGate.Config config;
    final long requestedMs,startedMs,endedMs,elapsedMs,savedMs;
    final int parts,recoveredParts,automatic,manual;
    final double maxDb;
    final Outcome outcome;
    final String status;
    final List<HourStat> periods;
    final List<PartRef> partRefs;
    private final int[] minutePeaks;

    ListenSession(String id,SoundGate.Config config,long requestedMs,long startedMs,long endedMs,
                  long elapsedMs,long savedMs,int parts,int recoveredParts,int automatic,int manual,
                  double maxDb,Outcome outcome,String status,List<HourStat> periods,
                  List<PartRef> partRefs,int[] minutePeaks) {
        this.id=id==null?"":id;
        this.config=Objects.requireNonNull(config);
        this.mode=config.mode();
        this.requestedMs=requestedMs;
        this.startedMs=startedMs;
        this.endedMs=endedMs;
        this.elapsedMs=Math.max(0,elapsedMs);
        this.savedMs=Math.max(0,savedMs);
        this.parts=Math.max(0,parts);
        this.recoveredParts=Math.max(0,recoveredParts);
        this.automatic=Math.max(0,automatic);
        this.manual=Math.max(0,manual);
        this.maxDb=maxDb;
        this.outcome=outcome==null?Outcome.INTERRUPTED:outcome;
        this.status=status==null?"":status;
        this.periods=Collections.unmodifiableList(new ArrayList<>(periods==null?Collections.emptyList():periods));
        this.partRefs=Collections.unmodifiableList(new ArrayList<>(partRefs==null?Collections.emptyList():partRefs));
        this.minutePeaks=minutePeaks==null?new int[0]:minutePeaks.clone();
    }

    String id() { return id; }
    int mode() { return mode; }
    SoundGate.Config config() { return config; }
    long requestedMs() { return requestedMs; }
    long startedMs() { return startedMs; }
    long endedMs() { return endedMs; }
    long elapsedMs() { return elapsedMs; }
    long savedMs() { return savedMs; }
    long plannedMs() { return config.length(); }
    int parts() { return parts; }
    int recoveredParts() { return recoveredParts; }
    int automatic() { return automatic; }
    int manual() { return manual; }
    double maxDb() { return maxDb; }
    Outcome outcome() { return outcome; }
    String status() { return status; }
    List<HourStat> periods() { return periods; }
    List<PartRef> partRefs() { return partRefs; }
    int[] minutePeaks() { return minutePeaks.clone(); }

    static String newId() {
        return "s-"+UUID.randomUUID().toString().replace("-","").substring(0,16);
    }

    static Outcome classify(String result,boolean started) {
        if ("已取消定时".equals(result)) return Outcome.CANCELLED;
        if ("已按时结束".equals(result)) return Outcome.COMPLETED;
        if ("已手动停止".equals(result)) return Outcome.STOPPED;
        return started?Outcome.INTERRUPTED:Outcome.INTERRUPTED;
    }

    static ListenSession fromGate(String id,long requestedMs,long startedMs,long endedMs,
                                  SoundGate.Config cfg,SoundGate gate,Outcome outcome,
                                  String status,List<PartRef> partRefs) {
        if (startedMs==0 || gate==null) {
            return new ListenSession(id,cfg,requestedMs,0,endedMs,0,0,0,0,0,0,0,
                outcome,status,Collections.emptyList(),partRefs,new int[0]);
        }
        List<HourStat> stats=new ArrayList<>(gate.periods.size());
        for (SoundGate.Period p:gate.periods) stats.add(new HourStat(p.begin,p.automatic,p.manual,p.peak));
        return new ListenSession(id,cfg,requestedMs,startedMs,endedMs,gate.elapsed,gate.savedMs,
            gate.parts,0,gate.automatic,gate.manual,gate.maxDb,outcome,status,stats,partRefs,gate.minutePeaks());
    }

    static ListenSession recover(String rawPending,List<RecoveredPart> recovered,long nowMs) {
        ListenSession base=decode(rawPending);
        List<RecoveredPart> all=recovered==null?Collections.emptyList():recovered;
        boolean hasTagged=false;
        for (RecoveredPart item:all) if (item.sessionId()!=null && !item.sessionId().isEmpty()) { hasTagged=true; break; }
        if (base==null && !hasTagged) return null;

        if (base!=null) {
            LinkedHashMap<String,PartRef> merged=new LinkedHashMap<>();
            for (PartRef ref:base.partRefs) merged.put(ref.fileName(),ref);
            int recCount=0;
            for (RecoveredPart item:all) {
                boolean match=item.sessionId()==null || item.sessionId().isEmpty() || base.id.equals(item.sessionId());
                if (!match) continue;
                PartRef ref=item.ref();
                PartRef recRef=new PartRef(ref.fileName(),ref.part(),ref.offsetMs(),ref.lengthMs(),
                    ref.automatic(),ref.manual(),true);
                merged.put(recRef.fileName(),recRef);
                recCount++;
            }
            String status="上次监听异常中断，原因未知。恢复 "+recCount+" 段，未落盘的声音无法恢复。";
            long savedTotal=base.savedMs;
            for (PartRef ref:merged.values()) {
                boolean existed=false;
                for (PartRef orig:base.partRefs) if (orig.fileName().equals(ref.fileName())) { existed=true; break; }
                if (!existed) savedTotal+=Math.max(0,ref.lengthMs());
            }
            return new ListenSession(base.id,base.config,base.requestedMs,base.startedMs,nowMs,
                base.elapsedMs,savedTotal,merged.size(),recCount,base.automatic,base.manual,base.maxDb,
                Outcome.CRASHED,status,base.periods,new ArrayList<>(merged.values()),base.minutePeaks);
        }

        String sessionId="";
        long earliestStart=Long.MAX_VALUE;
        long savedTotal=0;
        List<PartRef> refs=new ArrayList<>();
        for (RecoveredPart item:all) {
            if (item.sessionId()==null || item.sessionId().isEmpty()) continue;
            if (sessionId.isEmpty()) sessionId=item.sessionId();
            if (!sessionId.equals(item.sessionId())) continue;
            PartRef ref=item.ref();
            PartRef recRef=new PartRef(ref.fileName(),ref.part(),ref.offsetMs(),ref.lengthMs(),
                ref.automatic(),ref.manual(),true);
            refs.add(recRef);
            savedTotal+=Math.max(0,ref.lengthMs());
            long candidate=Math.max(0,item.startMs()-Math.max(0,ref.offsetMs()));
            earliestStart=Math.min(earliestStart,candidate);
        }
        long started=earliestStart==Long.MAX_VALUE?0:earliestStart;
        SoundGate.Config fallback=new SoundGate.Config(SoundGate.FULL,30,10,12,480,0);
        String status="上次监听异常中断，原因未知。恢复 "+refs.size()+" 段，未落盘的声音无法恢复。";
        return new ListenSession(sessionId,fallback,started,started,nowMs,0,savedTotal,
            refs.size(),refs.size(),0,0,0,Outcome.CRASHED,status,Collections.emptyList(),refs,new int[0]);
    }

    String outcomeLabel() {
        return switch (outcome) {
            case PENDING -> "进行中";
            case COMPLETED -> "已按时结束";
            case STOPPED -> "已手动停止";
            case CANCELLED -> "已取消定时";
            case INTERRUPTED -> "监听中断";
            case CRASHED -> "异常中断";
        };
    }

    private static String precise(long ms) {
        return Store.duration(ms)+String.format(Locale.ROOT,".%03d",Math.max(0,ms)%1000);
    }

    String toSummaryText() {
        StringBuilder body=new StringBuilder(Store.stamp(requestedMs)).append("  ·  ").append(SoundGate.MODES[mode])
            .append('\n').append(status.isEmpty()?outcomeLabel():status)
            .append("\n计划监听 ").append(config.durationMin()).append(" 分钟");
        if (startedMs==0) return body.append("\n未开始采集").toString();
        body.append("\n实际开始 ").append(Store.stamp(startedMs))
            .append("\n已采集 ").append(precise(elapsedMs))
            .append("  ·  已封装 ").append(parts).append(" 段 / ").append(precise(savedMs))
            .append("\n自动候选 ").append(automatic).append(" 次  ·  手动标记 ").append(manual).append(" 次")
            .append("\n最高估算读数 ").append(Math.round(maxDb)).append(" dB")
            .append('\n').append(config.description())
            .append("\n候选按相邻触发间隔不超过 4.5 秒合并，未核实声源。保存时长含前后留声，不能视为扰民时长。");
        if (outcome==Outcome.CRASHED)
            body.append("\n以下统计基于最后检查点，实际结束时间及计数可能不同。");
        if (!periods.isEmpty()) {
            body.append("\n\n自开始起每小时统计\n时段  /  自动候选  /  手动  /  最高估算");
            for (HourStat period:periods) {
                long end=startedMs+Math.min(Math.max(elapsedMs,period.beginMs()),period.beginMs()+3600000);
                body.append('\n').append(Store.clock(startedMs+period.beginMs())).append("–").append(Store.clock(end))
                    .append("    ").append(period.automatic()).append("    /    ").append(period.manual())
                    .append("    /    ").append(Math.round(period.peakDb())).append(" dB");
            }
        }
        return body.toString();
    }

    String encode() {
        StringBuilder out=new StringBuilder(HEADER)
            .append("\nid=").append(escape(id))
            .append("\nmode=").append(mode)
            .append("\ncfg=").append(config.mode()).append(',').append(config.before()).append(',')
            .append(config.after()).append(',').append(config.rise()).append(',')
            .append(config.durationMin()).append(',').append(config.delayMin())
            .append("\nrequested=").append(requestedMs)
            .append("\nstarted=").append(startedMs)
            .append("\nended=").append(endedMs)
            .append("\nelapsed=").append(elapsedMs)
            .append("\nsaved=").append(savedMs)
            .append("\nparts=").append(parts)
            .append("\nrecovered=").append(recoveredParts)
            .append("\nauto=").append(automatic)
            .append("\nmanual=").append(manual)
            .append("\nmaxDb=").append(maxDb)
            .append("\noutcome=").append(outcome.name())
            .append("\nstatus=").append(escape(status));
        if (config.preset()!=SoundGate.PRESET_CLASSIC) out.append("\npreset=").append(config.preset());
        if (minutePeaks.length>0) {
            out.append("\npeaks=");
            for (int i=0;i<minutePeaks.length;i++) {
                if (i>0) out.append(',');
                out.append(minutePeaks[i]);
            }
        }
        for (HourStat p:periods) {
            out.append("\nperiod=").append(p.beginMs()).append(',').append(p.automatic()).append(',')
                .append(p.manual()).append(',').append(p.peakDb());
        }
        for (PartRef r:partRefs) {
            out.append("\npart=").append(escape(r.fileName())).append('|').append(r.part()).append('|')
                .append(r.offsetMs()).append('|').append(r.lengthMs()).append('|')
                .append(r.automatic()).append('|').append(r.manual()).append('|')
                .append(r.recovered()?1:0);
        }
        return out.toString();
    }

    static ListenSession decode(String raw) {
        if (raw==null || !raw.startsWith(HEADER+"\n")) return null;
        try {
            String id="",status="";
            SoundGate.Config cfg=null;
            int preset=SoundGate.PRESET_CLASSIC;
            long requested=0,started=0,ended=0,elapsed=0,saved=0;
            int parts=0,recovered=0,auto=0,manual=0;
            double maxDb=0;
            Outcome outcome=Outcome.INTERRUPTED;
            List<HourStat> periods=new ArrayList<>();
            List<PartRef> refs=new ArrayList<>();
            int[] peaks=new int[0];

            String[] lines=raw.split("\n",-1);
            for (int i=1;i<lines.length;i++) {
                String line=lines[i];
                if (line.isEmpty()) continue;
                int eq=line.indexOf('=');
                if (eq<=0) continue;
                String k=line.substring(0,eq),v=line.substring(eq+1);
                switch (k) {
                    case "id" -> id=unescape(v);
                    case "cfg" -> {
                        String[] f=v.split(",",-1);
                        if (f.length!=6) return null;
                        cfg=new SoundGate.Config(Integer.parseInt(f[0]),Integer.parseInt(f[1]),
                            Integer.parseInt(f[2]),Integer.parseInt(f[3]),Integer.parseInt(f[4]),Integer.parseInt(f[5]));
                    }
                    case "requested" -> requested=Long.parseLong(v);
                    case "started" -> started=Long.parseLong(v);
                    case "ended" -> ended=Long.parseLong(v);
                    case "elapsed" -> elapsed=Long.parseLong(v);
                    case "saved" -> saved=Long.parseLong(v);
                    case "parts" -> parts=Integer.parseInt(v);
                    case "recovered" -> recovered=Integer.parseInt(v);
                    case "auto" -> auto=Integer.parseInt(v);
                    case "manual" -> manual=Integer.parseInt(v);
                    case "maxDb" -> maxDb=Double.parseDouble(v);
                    case "outcome" -> outcome=Outcome.valueOf(v);
                    case "status" -> status=unescape(v);
                    case "preset" -> preset=Integer.parseInt(v);
                    case "peaks" -> {
                        if (!v.isEmpty()) {
                            String[] f=v.split(",",-1);
                            peaks=new int[f.length];
                            for (int j=0;j<f.length;j++) peaks[j]=Integer.parseInt(f[j]);
                        }
                    }
                    case "period" -> {
                        String[] f=v.split(",",-1);
                        if (f.length==4) periods.add(new HourStat(Long.parseLong(f[0]),
                            Integer.parseInt(f[1]),Integer.parseInt(f[2]),Double.parseDouble(f[3])));
                    }
                    case "part" -> {
                        String[] f=v.split("\\|",-1);
                        if (f.length==7) refs.add(new PartRef(unescape(f[0]),Integer.parseInt(f[1]),
                            Long.parseLong(f[2]),Long.parseLong(f[3]),Integer.parseInt(f[4]),
                            Integer.parseInt(f[5]),"1".equals(f[6])));
                    }
                }
            }
            if (cfg==null) return null;
            if (preset!=cfg.preset()) cfg=new SoundGate.Config(cfg.mode(),cfg.before(),cfg.after(),
                cfg.rise(),cfg.durationMin(),cfg.delayMin(),preset);
            return new ListenSession(id,cfg,requested,started,ended,elapsed,saved,parts,recovered,
                auto,manual,maxDb,outcome,status,periods,refs,peaks);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String escape(String text) {
        if (text==null) return "";
        StringBuilder out=new StringBuilder(text.length());
        for (int i=0;i<text.length();i++) {
            char ch=text.charAt(i);
            switch (ch) {
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '|' -> out.append("\\p");
                default -> out.append(ch);
            }
        }
        return out.toString();
    }

    private static String unescape(String text) {
        if (text==null) return "";
        StringBuilder out=new StringBuilder(text.length());
        for (int i=0;i<text.length();i++) {
            char ch=text.charAt(i);
            if (ch=='\\' && i+1<text.length()) {
                char next=text.charAt(++i);
                switch (next) {
                    case '\\' -> out.append('\\');
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 'p' -> out.append('|');
                    default -> out.append(next);
                }
            } else out.append(ch);
        }
        return out.toString();
    }
}
