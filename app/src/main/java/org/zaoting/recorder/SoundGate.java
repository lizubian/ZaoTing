package org.zaoting.recorder;

import java.io.*;
import java.util.*;

/** Sample-clocked capture policy. No dependency on Android services or the wall clock. */
final class SoundGate {
    static final int AUTO=0, MANUAL=1, FULL=2;
    static final String[] MODES={"自动捕捉","手动回溯","连续录音"};
    static final int FRAME=20, BYTES=Signal.BLOCK*2;
    record Config(int mode,int before,int after,int rise,int durationMin,int delayMin) {
        Config {
            if (mode<0 || mode>2 || before<0 || before>120 || after<1 || after>60 ||
                    rise<0 || rise>40 || durationMin<1 || durationMin>1440 || delayMin<0 || delayMin>1440)
                throw new IllegalArgumentException("监听参数无效");
        }
        long length() { return durationMin*60000L; }
        Config trial() { return new Config(FULL,before,after,rise,1,0); }
        String description() {
            return MODES[mode]+(mode==FULL?"":" · 回溯 "+before+" 秒 · 续录 "+after+" 秒")
                +(mode==MANUAL?"":rise==0?" · 仅固定阈值":" · 背景 +"+rise+" dB / 固定阈值 / 冲击");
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
    final Background background=new Background();
    private final Target target;
    private final Ring ring;
    private final byte[] frame=new byte[BYTES];
    private final long segment;
    private long begin,until,lastHit=-10000;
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

    SoundGate(Config cfg,Target target) { this(cfg,target,600000); }
    SoundGate(Config cfg,Target target,long segment) {
        this.cfg=cfg;
        this.target=target;
        this.segment=segment;
        ring=new Ring(cfg.mode==FULL?0:cfg.before);
    }

    private String detect(Signal.Reading r,int fixed) {
        if (cfg.mode==MANUAL) return "";
        if (r.peak()>=fixed) return "固定阈值";
        int base=background.level;
        if (cfg.rise==0 || base<0) return "";
        if (r.peak()>=Math.max(20,base+cfg.rise)) return "相对背景";
        if (r.impulse()>=Math.max(30,base+cfg.rise+8)) return "短促冲击";
        return "";
    }

    void accept(short[] pcm,Signal.Reading reading,int fixed,boolean mark) throws IOException {
        for (int i=0;i<pcm.length;i++) {
            frame[2*i]=(byte)pcm[i];
            frame[2*i+1]=(byte)(pcm[i]>>8);
        }
        String trigger=detect(reading,fixed);
        background.add(reading.blockDb());
        maxDb=Math.max(maxDb,reading.db());
        if (elapsed%3600000==0) periods.add(new Period(elapsed));
        Period period=periods.get(periods.size()-1);
        period.peak=Math.max(period.peak,reading.db());
        if (elapsed%60000==0) minutePeaks.add(0);
        int mi=minutePeaks.size()-1;
        minutePeaks.set(mi,Math.max(minutePeaks.get(mi),Math.min(120,Math.max(0,(int)Math.round(reading.db())))));
        boolean hit=!trigger.isEmpty();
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
