package org.zaoting.recorder;

import java.io.*;
import java.util.*;

/** Sample-clocked capture policy. No dependency on Android services or the wall clock. */
final class SoundGate {
    static final int AUTO=0, MANUAL=1, FULL=2;
    static final String[] MODES={"自动捕捉","手动回溯","连续录音"};
    static final int PRESET_CLASSIC=0, PRESET_QUIET_NIGHT=1, PRESET_SENSITIVE=2;
    static final String[] PRESETS={"标准（原版）","静室夜间（少误报）","低频与撞击增强"};
    static final int FRAME=20, BYTES=Signal.BLOCK*2;

    static String presetDescription(int preset) {
        return switch (preset) {
            case PRESET_QUIET_NIGHT -> "抬高静室下限并自适应持续周期起伏（如规律呼吸/鼾声）以减少误存，仍保留高于周期声级或达固定阈值的突发声响。";
            case PRESET_SENSITIVE -> "降低低频与持续声触发门槛，放慢保存期间背景更新，减少漏掉持续嗡声。";
            default -> "沿用 v1.2 原始触发逻辑，便于对照核验。";
        };
    }

    static String explainReason(String reason) {
        if (reason==null || reason.isEmpty()) return "";
        return switch (reason) {
            case "固定阈值" -> "持续时间与估算声级达到固定阈值";
            case "相对背景" -> "相对近 30 秒背景声级明显升高";
            case "短促冲击" -> "出现高于背景的短时尖峰";
            case "持续低频" -> "250 Hz 以下低频能量连续升高";
            case "持续声升高" -> "整段平均估算声级连续高于背景";
            case "手动标记" -> "由你手动点击标记保存";
            case "连续录音" -> "连续模式全程保存";
            default -> reason;
        };
    }

    record Policy(int relativeFloor,int impulseFloor,int impulseMargin,int impulseContrast,
                  boolean slowBackground,boolean cyclicAdapt,int sustainedMs,int sustainedFloor,int sustainedRise,
                  int lowFloor,int lowRise) {
        static final Policy CLASSIC=new Policy(20,30,8,0,false,false,0,0,0,0,0);
        static final Policy QUIET_NIGHT=new Policy(38,46,10,0,true,true,3000,36,8,46,10);
        static final Policy SENSITIVE=new Policy(28,40,6,0,true,false,2500,32,7,42,8);
        static Policy of(int preset) {
            return switch (preset) {
                case PRESET_QUIET_NIGHT -> QUIET_NIGHT;
                case PRESET_SENSITIVE -> SENSITIVE;
                default -> CLASSIC;
            };
        }
    }

    record Config(int mode,int before,int after,int rise,int durationMin,int delayMin,int preset) {
        Config(int mode,int before,int after,int rise,int durationMin,int delayMin) {
            this(mode,before,after,rise,durationMin,delayMin,PRESET_CLASSIC);
        }
        Config {
            if (mode<0 || mode>2 || before<0 || before>120 || after<1 || after>60 ||
                    rise<0 || rise>40 || durationMin<1 || durationMin>1440 || delayMin<0 || delayMin>1440 ||
                    preset<PRESET_CLASSIC || preset>PRESET_SENSITIVE)
                throw new IllegalArgumentException("监听参数无效");
        }
        long length() { return durationMin*60000L; }
        Config trial() { return new Config(FULL,before,after,rise,1,0,preset); }
        String description() {
            return MODES[mode]+(mode==FULL?"":" · 回溯 "+before+" 秒 · 续录 "+after+" 秒")
                +(mode==MANUAL?"":rise==0?" · 仅固定阈值":" · 背景 +"+rise+" dB / 固定阈值 / 冲击")
                +(preset==PRESET_CLASSIC || mode==MANUAL?"":" · 预设 "+PRESETS[preset]);
        }
    }
    interface Target {
        void open(long startMs,int part,String reason) throws IOException;
        void write(byte[] buf,int pos,int count) throws IOException;
        void finish(long length,List<Signal.Event> events,List<Long> marks) throws IOException;
    }

    // The lower quintile of 20 ms measurements over 30 s resists short and loud peaks.
    static final class Background {
        private final int[] samples=new int[1500],hist=new int[161];
        private int pos,count;
        int level=-1;
        void add(double db) {
            if (count==samples.length) hist[samples[pos]]--;
            else count++;
            samples[pos]=(int)Math.min(hist.length-1,Math.max(0,Math.round(db)));
            hist[samples[pos]]++;
            pos=(pos+1)%samples.length;
            if (count<250 || pos%25!=0) return;
            int n=count/5;
            for (int i=0;i<hist.length;i++) if ((n-=hist[i])<=0) { level=i; break; }
        }
    }

    // Real-time tracker for steady periodic fluctuations (2–8 s rhythm, e.g., regular breathing/snoring).
    static final class Cyclic {
        private final int[] samples=new int[1500],hist=new int[161];
        private final ArrayDeque<Long> starts=new ArrayDeque<>();
        private int pos,count,p20=-1,p85=-1,quietFrames,endQuietFrames;
        private boolean inBurst;
        private long burstStart;

        void add(double db,long elapsedMs) {
            if (count==samples.length) hist[samples[pos]]--;
            else count++;
            int bin=(int)Math.min(hist.length-1,Math.max(0,Math.round(db)));
            samples[pos]=bin;
            hist[bin]++;
            pos=(pos+1)%samples.length;
            if (count>=250 && pos%25==0) {
                int n20=count/5,n85=count*17/20;
                p20=p85=0;
                int acc=0;
                for (int i=0;i<hist.length;i++) {
                    acc+=hist[i];
                    if (acc>=n20 && p20==0) p20=i;
                    if (acc>=n85) { p85=i; break; }
                }
            }
            if (p20<0) return;
            boolean isQuiet=db<=p20+5;
            if (!inBurst) {
                if (isQuiet) quietFrames++;
                else if (db>=Math.max(28,p20+8)) {
                    if (quietFrames>=50) { inBurst=true; burstStart=elapsedMs; endQuietFrames=0; }
                    quietFrames=0;
                }
            } else if (elapsedMs-burstStart>3500) {
                inBurst=false; quietFrames=0; endQuietFrames=0;
            } else if (isQuiet) {
                if (++endQuietFrames>=15) {
                    inBurst=false; quietFrames=endQuietFrames; endQuietFrames=0;
                    starts.addLast(burstStart);
                }
            } else endQuietFrames=0;
            while (!starts.isEmpty() && elapsedMs-starts.peekFirst()>45_000L) starts.removeFirst();
        }

        boolean active() {
            if (count<500 || p20<0 || p85-p20<8 || starts.size()<4) return false;
            int rhythms=0;
            long prev=-1;
            for (long t:starts) {
                if (prev>=0) {
                    long gap=t-prev;
                    if (gap>=2000 && gap<=8000) rhythms++;
                }
                prev=t;
            }
            return rhythms>=3;
        }

        int upper() { return p85; }
    }

    static final class Ring {
        private final byte[] bytes;
        private int pos,used;
        Ring(int seconds) { bytes=new byte[seconds*Signal.RATE*2]; }
        int duration() { return used/WaveFile.BYTES_MS; }
        void add(byte[] frame) {
            if (bytes.length==0) return;
            System.arraycopy(frame,0,bytes,pos,BYTES);
            pos=(pos+BYTES)%bytes.length;
            used=Math.min(bytes.length,used+BYTES);
        }
        void drain(Target out) throws IOException {
            if (used==0) return;
            int start=(pos-used+bytes.length)%bytes.length;
            int head=Math.min(used,bytes.length-start);
            out.write(bytes,start,head);
            if (head<used) out.write(bytes,0,used-head);
            pos=used=0;
        }
        void clear() { Arrays.fill(bytes,(byte)0); pos=used=0; }
    }

    final Config cfg;
    final Policy policy;
    final Background background=new Background();
    final Background lowBackground=new Background();
    final Cyclic cyclic=new Cyclic();
    private final Target target;
    private final Ring ring;
    private final byte[] frame=new byte[BYTES];
    private final long segment;
    private long begin,until,lastHit=-10000;
    private int bgSkip,sustainBroad,sustainLow,quietBroad,quietLow;
    private Signal.Events events;
    private List<Long> marks;
    /** Rolling one-second maximum of the displayed estimate, not the trigger statistic. */
    static final class History {
        record Point(int level,boolean auto,boolean manual) {}
        private final Point[] ring=new Point[60];
        private int next,count;
        private int max;
        private boolean auto,manual;
        void frame(double level,boolean triggered,boolean marked,long elapsed) {
            max=Math.max(max,(int)Math.round(level));
            auto|=triggered;
            manual|=marked;
            if (elapsed%1000!=0) return;
            ring[next]=new Point(max,auto,manual);
            next=(next+1)%ring.length;
            count=Math.min(ring.length,count+1);
            max=0;
            auto=manual=false;
        }
        Point[] snapshot() {
            Point[] result=new Point[count];
            for (int i=0;i<count;i++) result[i]=ring[(next+ring.length-count+i)%ring.length];
            return result;
        }
    }
    final History history=new History();
    static final class Period {
        final long begin;
        int automatic,manual;
        double peak;
        Period(long begin) { this.begin=begin; }
    }
    final List<Period> periods=new ArrayList<>();
    private final List<Integer> minutePeaks=new ArrayList<>();
    long elapsed,savedMs;
    int parts,automatic,manual;
    boolean saving;
    double maxDb;
    String reason="";
    int buffered() { return ring.duration(); }
    int[] minutePeaks() {
        int[] copy=new int[minutePeaks.size()];
        for (int i=0;i<copy.length;i++) copy[i]=minutePeaks.get(i);
        return copy;
    }

    SoundGate(Config cfg,Target target) { this(cfg,target,600000,Policy.of(cfg.preset())); }
    SoundGate(Config cfg,Target target,long segment) { this(cfg,target,segment,Policy.of(cfg.preset())); }
    SoundGate(Config cfg,Target target,long segment,Policy policy) {
        this.cfg=cfg;
        this.policy=Objects.requireNonNull(policy);
        this.target=target;
        this.segment=segment;
        ring=new Ring(cfg.mode==FULL?0:cfg.before);
    }

    private String detect(Signal.Reading r,int fixed) {
        if (cfg.mode==MANUAL) { sustainBroad=sustainLow=quietBroad=quietLow=0; return ""; }
        if (r.peak()>=fixed) return "固定阈值";
        int base=background.level;
        if (cfg.rise==0 || base<0) { sustainBroad=sustainLow=quietBroad=quietLow=0; return ""; }
        boolean cyclicOn=policy.cyclicAdapt() && cyclic.active();
        int relGate=Math.max(policy.relativeFloor(),base+cfg.rise);
        int impGate=Math.max(policy.impulseFloor(),base+cfg.rise+policy.impulseMargin());
        if (cyclicOn) {
            relGate=Math.max(relGate,cyclic.upper()+6);
            impGate=Math.max(impGate,cyclic.upper()+10);
        }
        if (r.peak()>=relGate) return "相对背景";
        boolean impulseHit=r.impulse()>=impGate
            && (policy.impulseContrast()<=0 || r.impulse()-r.blockDb()>=policy.impulseContrast());
        if (impulseHit) return "短促冲击";
        if (policy.sustainedMs()>0) {
            int needFrames=Math.max(1,policy.sustainedMs()/FRAME);
            double broadGate=Math.max(policy.sustainedFloor(),base+Math.min(cfg.rise,policy.sustainedRise()));
            if (r.blockDb()>=broadGate) { sustainBroad++; quietBroad=0; }
            else if (++quietBroad>=20) { sustainBroad=0; }
            else sustainBroad=Math.max(0,sustainBroad-1);
            if (lowBackground.level>=0 && r.lowDb()>0) {
                double lowGate=Math.max(policy.lowFloor(),lowBackground.level+policy.lowRise());
                if (r.lowDb()>=lowGate) { sustainLow++; quietLow=0; }
                else if (++quietLow>=20) { sustainLow=0; }
                else sustainLow=Math.max(0,sustainLow-1);
            } else { sustainLow=0; quietLow=0; }
            if (sustainLow>=needFrames) return "持续低频";
            if (sustainBroad>=needFrames) return "持续声升高";
        }
        return "";
    }

    void accept(short[] pcm,Signal.Reading reading,int fixed,boolean mark) throws IOException {
        for (int i=0;i<pcm.length;i++) {
            frame[2*i]=(byte)pcm[i];
            frame[2*i+1]=(byte)(pcm[i]>>8);
        }
        String trigger=detect(reading,fixed);
        boolean hit=!trigger.isEmpty();
        if (cfg.mode!=MANUAL && policy.cyclicAdapt()) cyclic.add(reading.blockDb(),elapsed);
        boolean updateBg=!policy.slowBackground() || (!saving && !hit) || (++bgSkip%4==0);
        if (updateBg) {
            background.add(reading.blockDb());
            if (reading.lowDb()>0) lowBackground.add(reading.lowDb());
        }
        maxDb=Math.max(maxDb,reading.db());
        if (elapsed%3600000==0) periods.add(new Period(elapsed));
        Period period=periods.get(periods.size()-1);
        period.peak=Math.max(period.peak,reading.db());
        if (elapsed%60000==0) minutePeaks.add(0);
        int mi=minutePeaks.size()-1;
        minutePeaks.set(mi,Math.max(minutePeaks.get(mi),Math.min(120,Math.max(0,(int)Math.round(reading.db())))));
        if (hit || mark) {
            until=elapsed+FRAME+cfg.after*1000L;
            reason=mark?"手动标记":trigger;
        }
        if (!saving && (cfg.mode==FULL || elapsed<until)) {
            begin=elapsed-ring.duration();
            events=new Signal.Events();
            marks=new ArrayList<>();
            target.open(begin,parts+1,cfg.mode==FULL?"连续录音":reason);
            saving=true;
            ring.drain(target);
        }
        if (!saving) ring.add(frame);
        else {
            target.write(frame,0,BYTES);
            if (hit) {
                if (elapsed-lastHit>4500) { automatic++; period.automatic++; }
                lastHit=elapsed;
                events.hit(elapsed-begin,Math.max(reading.peak(),reading.impulse()));
            }
            if (mark) { marks.add(elapsed-begin); manual++; period.manual++; }
        }
        elapsed+=FRAME;
        history.frame(reading.db(),hit,mark,elapsed);
        if (saving && (elapsed-begin>=segment || (cfg.mode!=FULL && elapsed>=until))) closePart();
    }

    private void closePart() throws IOException {
        saving=false;
        long length=elapsed-begin;
        target.finish(length,events.clipped(0,length),marks);
        savedMs+=length;
        parts++;
    }

    void close() throws IOException {
        ring.clear();
        if (saving) closePart();
    }
}
