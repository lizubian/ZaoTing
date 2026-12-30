package org.zaoting.recorder;

import org.junit.Test;
import java.io.IOException;
import java.util.*;
import static org.junit.Assert.*;

public class DetectionBenchmarkTest {
    private record Window(long fromMs,long toMs,String label) {}
    private record Scenario(String name,long durationMs,short[][] frames,Signal.Reading[] readings,
                            List<Window> targets,int fixedLimit) {}
    private record Metric(String scenario,String policy,int hits,int totalTargets,int falseTriggers,
                          double falsePerHour,double savedMinPerHour,double targetSavedRatio) {}

    private static final SoundGate.Policy ONLY_SLOW_BG=
        new SoundGate.Policy(20,30,8,0,true,false,0,0,0,0,0);
    private static final SoundGate.Policy ONLY_SUSTAINED=
        new SoundGate.Policy(20,30,8,0,false,false,3000,36,8,46,10);
    private static final SoundGate.Policy ONLY_QUIET_FLOOR=
        new SoundGate.Policy(38,46,10,0,false,false,0,0,0,0,0);
    private static final SoundGate.Policy ONLY_CYCLIC=
        new SoundGate.Policy(20,30,8,0,false,true,0,0,0,0,0);

    private static final LinkedHashMap<String,SoundGate.Policy> POLICIES=new LinkedHashMap<>();
    static {
        POLICIES.put("CLASSIC",SoundGate.Policy.CLASSIC);
        POLICIES.put("ONLY_SLOW_BG",ONLY_SLOW_BG);
        POLICIES.put("ONLY_SUSTAINED",ONLY_SUSTAINED);
        POLICIES.put("ONLY_QUIET_FLOOR",ONLY_QUIET_FLOOR);
        POLICIES.put("ONLY_CYCLIC",ONLY_CYCLIC);
        POLICIES.put("QUIET_NIGHT",SoundGate.Policy.QUIET_NIGHT);
        POLICIES.put("SENSITIVE",SoundGate.Policy.SENSITIVE);
    }

    private static double rmsForDb(double db) {
        return Math.pow(10,(db-100.0)/20.0);
    }

    private static void addNoise(short[] pcm,Random rng,double db) {
        double amp=rmsForDb(db)*32768.0*Math.sqrt(3.0);
        for (int i=0;i<pcm.length;i++) {
            double v=pcm[i]+(rng.nextDouble()*2-1)*amp;
            pcm[i]=(short)Math.max(-32767,Math.min(32767,Math.round(v)));
        }
    }

    private static void addTone(short[] pcm,long frameStartSample,double freqHz,double unweightedDb,
                                long startSample,long endSample) {
        double amp=rmsForDb(unweightedDb)*Math.sqrt(2.0)*32768.0;
        for (int i=0;i<pcm.length;i++) {
            long s=frameStartSample+i;
            if (s<startSample || s>=endSample) continue;
            double v=pcm[i]+amp*Math.sin(2*Math.PI*freqHz*s/Signal.RATE);
            pcm[i]=(short)Math.max(-32767,Math.min(32767,Math.round(v)));
        }
    }

    private static Scenario buildScenario(String name,long durationSec,int fixedLimit,long seed,
                                          List<Window> targets,FrameFill filler) {
        int totalFrames=(int)(durationSec*1000/SoundGate.FRAME);
        short[][] frames=new short[totalFrames][Signal.BLOCK];
        Signal.Reading[] readings=new Signal.Reading[totalFrames];
        Random rng=new Random(seed);
        Signal signal=new Signal(new Signal.Options(0,0,0,0,10,0));
        for (int f=0;f<totalFrames;f++) {
            short[] pcm=frames[f];
            filler.fill(pcm,f,rng);
            short[] before=pcm.clone();
            readings[f]=signal.process(pcm);
            assertArrayEquals("Signal.process 不得修改原片 PCM",before,pcm);
        }
        return new Scenario(name,durationSec*1000,frames,readings,targets,fixedLimit);
    }

    @FunctionalInterface
    private interface FrameFill {
        void fill(short[] pcm,int frameIdx,Random rng);
    }

    private static List<Scenario> buildAllScenarios() {
        List<Scenario> list=new ArrayList<>();

        // 1. 低频持续嗡声：22 dB 底噪 + 2 次 45s 90 Hz 低频嗡声（A 计权约 31 dB，250 Hz 低频约 52 dB）
        List<Window> humTargets=Arrays.asList(
            new Window(30_000L,75_000L,"低频嗡声1"),
            new Window(120_000L,165_000L,"低频嗡声2")
        );
        list.add(buildScenario("1_低频持续嗡声",210,45,101L,humTargets,(pcm,f,rng)->{
            addNoise(pcm,rng,22);
            long s0=(long)f*Signal.BLOCK;
            for (Window w:humTargets)
                addTone(pcm,s0,90,52,w.fromMs()*Signal.RATE/1000,w.toMs()*Signal.RATE/1000);
        }));

        // 2. 短促撞击：22 dB 底噪 + 4 次 4 ms 1 kHz 高能量撞击（冲击约 62 dB，10 ms 持续较低）
        List<Window> impactTargets=Arrays.asList(
            new Window(30_000L,30_004L,"撞击1"),
            new Window(65_000L,65_004L,"撞击2"),
            new Window(100_000L,100_004L,"撞击3"),
            new Window(135_000L,135_004L,"撞击4")
        );
        list.add(buildScenario("2_短促撞击",180,45,102L,impactTargets,(pcm,f,rng)->{
            addNoise(pcm,rng,22);
            long s0=(long)f*Signal.BLOCK;
            for (Window w:impactTargets)
                addTone(pcm,s0,1000,62,w.fromMs()*Signal.RATE/1000,w.toMs()*Signal.RATE/1000);
        }));

        // 3. 间歇脚步：24 dB 底噪 + 3 组间歇闷响（每组 5 声 14 ms 180 Hz，间隔 0.8 s，A 计权约 50 dB）
        List<Window> stepTargets=Arrays.asList(
            new Window(30_000L,34_000L,"脚步组1"),
            new Window(80_000L,84_000L,"脚步组2"),
            new Window(130_000L,134_000L,"脚步组3")
        );
        list.add(buildScenario("3_间歇脚步",180,45,103L,stepTargets,(pcm,f,rng)->{
            addNoise(pcm,rng,24);
            long s0=(long)f*Signal.BLOCK;
            for (Window g:stepTargets) {
                for (int k=0;k<5;k++) {
                    long startMs=g.fromMs()+k*800L;
                    addTone(pcm,s0,180,62,startMs*Signal.RATE/1000,(startMs+14)*Signal.RATE/1000);
                }
            }
        }));

        // 4. 风扇底噪：180 s 稳态 40 dB 连续噪声（含 ±1.5 dB 慢起伏）
        list.add(buildScenario("4_风扇底噪",180,45,104L,Collections.emptyList(),(pcm,f,rng)->{
            double drift=1.5*Math.sin(f*0.02);
            addNoise(pcm,rng,40+drift);
        }));

        // 5. 背景突变：60 s 22 dB 后永久升高到 36 dB 并持续 180 s
        list.add(buildScenario("5_背景突变",240,45,105L,Collections.emptyList(),(pcm,f,rng)->{
            double level=f*SoundGate.FRAME<60_000L?22:36;
            addNoise(pcm,rng,level);
        }));

        // 6. 安静对照：180 s 纯 20 dB 安静房间
        list.add(buildScenario("6_安静对照",180,45,106L,Collections.emptyList(),(pcm,f,rng)->{
            addNoise(pcm,rng,20);
        }));

        // 7. 静室微动静对照（复现昨晚 MatePad 11）：300 s 20 dB 卧室 + 每 45 s 一次 38 dB 轻微动静
        list.add(buildScenario("7_静室微动静(昨晚复现)",300,45,107L,Collections.emptyList(),(pcm,f,rng)->{
            addNoise(pcm,rng,20);
            long s0=(long)f*Signal.BLOCK;
            for (long t=30_000L;t<280_000L;t+=45_000L) {
                addTone(pcm,s0,600,40,t*Signal.RATE/1000,(t+1500)*Signal.RATE/1000);
            }
        }));

        // 8. 周期性呼噜声（复现昨晚满 10 分钟大段）：300 s 20 dB 卧室 + 每 4.0 s 一次 1.3 s ~42 dB(A) 呼噜（多谐波+平滑包络）
        list.add(buildScenario("8_周期性呼噜声(昨晚复现)",300,45,108L,Collections.emptyList(),(pcm,f,rng)->{
            addNoise(pcm,rng,20);
            addSnore(pcm,(long)f*Signal.BLOCK,15_000L,295_000L,rng);
        }));

        // 9. 呼噜声中夹杂真实撞击与脚步：同款 42 dB 周期呼噜 + 2 次 62 dB 4 ms 短促撞击 + 1 组 50 dB 间歇脚步
        List<Window> mixedTargets=Arrays.asList(
            new Window(120_000L,120_004L,"撞击1"),
            new Window(190_000L,194_000L,"脚步组1"),
            new Window(260_000L,260_004L,"撞击2")
        );
        list.add(buildScenario("9_呼噜声中夹杂真实撞击",300,45,109L,mixedTargets,(pcm,f,rng)->{
            addNoise(pcm,rng,20);
            long s0=(long)f*Signal.BLOCK;
            addSnore(pcm,s0,15_000L,295_000L,rng);
            addTone(pcm,s0,1000,62,120_000L*Signal.RATE/1000,120_004L*Signal.RATE/1000);
            addTone(pcm,s0,1000,62,260_000L*Signal.RATE/1000,260_004L*Signal.RATE/1000);
            for (int k=0;k<5;k++) {
                long ms=190_000L+k*800L;
                addTone(pcm,s0,180,62,ms*Signal.RATE/1000,(ms+14)*Signal.RATE/1000);
            }
        }));

        return list;
    }

    private static void addSnore(short[] pcm,long frameStartSample,long fromMs,long toMs,Random rng) {
        double breathPeriodMs=4000.0,inhaleMs=1300.0;
        for (int i=0;i<pcm.length;i++) {
            double tMs=(frameStartSample+i)*1000.0/Signal.RATE;
            if (tMs<fromMs || tMs>=toMs) continue;
            double phase=(tMs-fromMs)%breathPeriodMs;
            if (phase>=inhaleMs) continue;
            double env=Math.sin(Math.PI*phase/inhaleMs); // smooth breathing envelope
            double t=tMs/1000.0;
            // Multi-harmonic ~120/240/480 Hz + light airflow noise, ~41–43 dB(A) peak
            double tone=0.0038*Math.sin(2*Math.PI*120*t)
                +0.0028*Math.sin(2*Math.PI*240*t)
                +0.0019*Math.sin(2*Math.PI*480*t)
                +0.0012*(rng.nextDouble()*2-1);
            double v=pcm[i]+tone*env*32768.0;
            pcm[i]=(short)Math.max(-32767,Math.min(32767,Math.round(v)));
        }
    }

    private static Metric evaluate(Scenario sc,String policyName,SoundGate.Policy policy) throws IOException {
        List<long[]> savedSpans=new ArrayList<>();
        final long[] openStart={-1};
        SoundGate.Target target=new SoundGate.Target() {
            public void open(long startMs,int part,String reason) { openStart[0]=startMs; }
            public void write(byte[] buf,int pos,int count) {}
            public void finish(long length,List<Signal.Event> events,List<Long> marks) {
                savedSpans.add(new long[]{openStart[0],openStart[0]+length});
            }
        };
        SoundGate.Config cfg=new SoundGate.Config(SoundGate.AUTO,30,10,12,10,0,SoundGate.PRESET_CLASSIC);
        SoundGate gate=new SoundGate(cfg,target,600_000L,policy);
        for (int i=0;i<sc.frames().length;i++) {
            gate.accept(sc.frames()[i],sc.readings()[i],sc.fixedLimit(),false);
        }
        gate.close();

        // 计算目标事件命中数与目标覆盖率
        int hits=0;
        long targetTotalMs=0,targetCoveredMs=0;
        for (Window w:sc.targets()) {
            long wLen=Math.max(1,w.toMs()-w.fromMs());
            targetTotalMs+=wLen;
            long cov=0;
            for (long[] span:savedSpans) {
                long ov=Math.max(0,Math.min(span[1],w.toMs())-Math.max(span[0],w.fromMs()));
                cov+=ov;
            }
            if (cov>0) hits++;
            targetCoveredMs+=Math.min(wLen,cov);
        }

        // 统计非目标触发段（或空目标场景下的全部保存段）作为误触发
        int falseTriggers=0;
        for (long[] span:savedSpans) {
            boolean touchesTarget=false;
            for (Window w:sc.targets()) {
                if (span[0]<w.toMs() && span[1]>w.fromMs()) { touchesTarget=true; break; }
            }
            if (!touchesTarget) falseTriggers++;
        }
        // 在无目标场景下也记录自动候选数作为误触发参考（取更严格的触发段数与候选数最大值）
        if (sc.targets().isEmpty()) falseTriggers=Math.max(falseTriggers,gate.automatic);

        double hours=sc.durationMs()/3600_000.0;
        double falsePerHour=falseTriggers/hours;
        double savedMinPerHour=(gate.savedMs/60_000.0)/hours;
        double ratio=targetTotalMs==0?0:targetCoveredMs/(double)targetTotalMs;
        return new Metric(sc.name(),policyName,hits,sc.targets().size(),falseTriggers,falsePerHour,savedMinPerHour,ratio);
    }

    @Test public void benchmarkAllSevenScenariosAcrossSingleChangesAndPresets() throws IOException {
        List<Scenario> scenarios=buildAllScenarios();
        StringBuilder table=new StringBuilder("\n=== v1.5.0 7 类真实 PCM 场景单变量与预设对照表 ===\n");
        table.append(String.format(Locale.ROOT,"%-22s | %-16s | %5s | %8s | %10s | %6s\n",
            "场景","策略","命中","误报/时","保存分/时","覆盖率"));
        table.append("------------------------------------------------------------------------------------\n");

        Map<String,Map<String,Metric>> results=new LinkedHashMap<>();
        for (Scenario sc:scenarios) {
            double maxPeak=0;
            for (Signal.Reading r:sc.readings()) maxPeak=Math.max(maxPeak,r.peak());
            table.append(String.format(Locale.ROOT,"[实测峰值 %.1f dB(A)] %s\n",maxPeak,sc.name()));
            Map<String,Metric> row=new LinkedHashMap<>();
            for (Map.Entry<String,SoundGate.Policy> entry:POLICIES.entrySet()) {
                Metric m=evaluate(sc,entry.getKey(),entry.getValue());
                row.put(entry.getKey(),m);
                String hitStr=m.totalTargets()==0?"-":m.hits()+"/"+m.totalTargets();
                String covStr=m.totalTargets()==0?"-":String.format(Locale.ROOT,"%.0f%%",m.targetSavedRatio()*100);
                table.append(String.format(Locale.ROOT,"%-22s | %-16s | %5s | %8.1f | %10.1f | %6s\n",
                    m.scenario(),m.policy(),hitStr,m.falsePerHour(),m.savedMinPerHour(),covStr));
            }
            results.put(sc.name(),row);
            table.append("------------------------------------------------------------------------------------\n");
        }
        System.out.println(table);

        // 关键验收断言：
        // 1. 安静对照下所有预设均 0 误触发、0 落盘
        for (String p:Arrays.asList("CLASSIC","QUIET_NIGHT","SENSITIVE")) {
            assertEquals(p+" 安静对照应 0 误触发",0,results.get("6_安静对照").get(p).falseTriggers());
            assertEquals(p+" 安静对照应 0 保存",0,results.get("6_安静对照").get(p).savedMinPerHour(),0.001);
        }
        // 2. 风扇稳态底噪下 QUIET_NIGHT 与 SENSITIVE 均 0 误触发
        assertEquals("风扇底噪 QUIET_NIGHT 应 0 误触发",0,results.get("4_风扇底噪").get("QUIET_NIGHT").falseTriggers());
        assertEquals("风扇底噪 SENSITIVE 应 0 误触发",0,results.get("4_风扇底噪").get("SENSITIVE").falseTriggers());
        // 3. 短促撞击与间歇脚步在 QUIET_NIGHT 和 SENSITIVE 下保持 100% 命中
        assertEquals(4,results.get("2_短促撞击").get("QUIET_NIGHT").hits());
        assertEquals(4,results.get("2_短促撞击").get("SENSITIVE").hits());
        assertEquals(3,results.get("3_间歇脚步").get("QUIET_NIGHT").hits());
        assertEquals(3,results.get("3_间歇脚步").get("SENSITIVE").hits());
        // 4. 低频持续嗡声在 QUIET_NIGHT 和 SENSITIVE 下应全部命中（对比原版改善）
        assertEquals(2,results.get("1_低频持续嗡声").get("QUIET_NIGHT").hits());
        assertEquals(2,results.get("1_低频持续嗡声").get("SENSITIVE").hits());
        // 5. 复现昨晚 MatePad 11 的 38 dB 静室微动静：QUIET_NIGHT 相比 CLASSIC 明显降低误触发和保存分钟数
        Metric classicMinor=results.get("7_静室微动静(昨晚复现)").get("CLASSIC");
        Metric nightMinor=results.get("7_静室微动静(昨晚复现)").get("QUIET_NIGHT");
        assertTrue("QUIET_NIGHT 应显著降低昨晚复现场景的误触发: classic="+classicMinor.falseTriggers()+" night="+nightMinor.falseTriggers(),
            nightMinor.falseTriggers()<classicMinor.falseTriggers());
        assertTrue("QUIET_NIGHT 应显著节省昨晚复现场景的保存时长",
            nightMinor.savedMinPerHour()<classicMinor.savedMinPerHour());
        // 6. 周期性呼噜声：先确认 CLASSIC 与 ONLY_QUIET_FLOOR 确实被 42 dB 呼噜大量误触发，
        //    再验证 QUIET_NIGHT 将误保存分钟数降低 80% 以上
        Metric classicSnore=results.get("8_周期性呼噜声(昨晚复现)").get("CLASSIC");
        Metric floorSnore=results.get("8_周期性呼噜声(昨晚复现)").get("ONLY_QUIET_FLOOR");
        Metric nightSnore=results.get("8_周期性呼噜声(昨晚复现)").get("QUIET_NIGHT");
        assertTrue("测试前置：CLASSIC 应被 42 dB 呼噜大量误触发: "+classicSnore.savedMinPerHour(),
            classicSnore.savedMinPerHour()>30);
        assertTrue("测试前置：ONLY_QUIET_FLOOR 应被 42 dB 呼噜大量误触发: "+floorSnore.savedMinPerHour(),
            floorSnore.savedMinPerHour()>30);
        assertTrue("QUIET_NIGHT 应将纯呼噜声保存时长较 CLASSIC 降低 80% 以上: classic="
            +classicSnore.savedMinPerHour()+" night="+nightSnore.savedMinPerHour(),
            nightSnore.savedMinPerHour()<=classicSnore.savedMinPerHour()*0.20);
        assertTrue("QUIET_NIGHT 应将纯呼噜声保存时长较 ONLY_QUIET_FLOOR 降低 80% 以上: floor="
            +floorSnore.savedMinPerHour()+" night="+nightSnore.savedMinPerHour(),
            nightSnore.savedMinPerHour()<=floorSnore.savedMinPerHour()*0.20);
        // 7. 呼噜声中夹杂真实撞击与脚步：QUIET_NIGHT 保持 3/3 (100%) 命中且大幅少保存
        Metric classicMixed=results.get("9_呼噜声中夹杂真实撞击").get("CLASSIC");
        Metric nightMixed=results.get("9_呼噜声中夹杂真实撞击").get("QUIET_NIGHT");
        assertEquals("呼噜声中 QUIET_NIGHT 不得漏掉真实撞击与脚步",3,nightMixed.hits());
        assertTrue("呼噜声中夹杂撞击时 QUIET_NIGHT 应显著少于 CLASSIC 保存时长: classic="
            +classicMixed.savedMinPerHour()+" night="+nightMixed.savedMinPerHour(),
            nightMixed.savedMinPerHour()<classicMixed.savedMinPerHour()*0.6);
    }

    @Test public void preservesWarmupMergeRetriggerManualSilenceAndOriginalPcmAcrossPresets() throws IOException {
        for (int preset=0;preset<=2;preset++) {
            short[] pcm=new short[Signal.BLOCK];
            Signal.Reading quiet=new Signal.Reading(22,22,22,22,null,null,30);
            Signal.Reading loud=new Signal.Reading(55,55,55,55,null,null,60);

            // 1. 5 秒预热期间不触发自适应，不修改 PCM
            long[] saved={0};
            SoundGate.Target sink=new SoundGate.Target() {
                public void open(long startMs,int part,String reason) {}
                public void write(byte[] buf,int pos,int count) { saved[0]+=count; }
                public void finish(long length,List<Signal.Event> events,List<Long> marks) {}
            };
            SoundGate warmup=new SoundGate(new SoundGate.Config(SoundGate.AUTO,1,1,12,1,0,preset),sink);
            Signal.Reading mild=new Signal.Reading(42,42,42,42,null,null,40);
            for (int i=0;i<200;i++) {
                Arrays.fill(pcm,(short)(i%100));
                short[] before=pcm.clone();
                warmup.accept(pcm,mild,55,false);
                assertArrayEquals(before,pcm);
            }
            assertEquals(-1,warmup.background.level);
            assertFalse(warmup.saving);
            warmup.close();
            assertEquals(0L,saved[0]);

            // 2. 4.5 秒内相邻触发合并为 1 个自动候选且重复触发延长续录
            saved[0]=0;
            SoundGate merge=new SoundGate(new SoundGate.Config(SoundGate.AUTO,1,2,12,1,0,preset),sink);
            for (int i=0;i<250;i++) merge.accept(pcm,quiet,55,false);
            merge.accept(pcm,loud,55,false);
            for (int i=0;i<50;i++) merge.accept(pcm,quiet,55,false); // +1 s
            merge.accept(pcm,loud,55,false); // 再次触发延长 +2 s
            for (int i=0;i<100;i++) merge.accept(pcm,quiet,55,false);
            merge.close();
            assertEquals("preset "+preset+" 应合并为 1 个候选",1,merge.automatic);
            assertTrue("preset "+preset+" 续录应被延长至 >= 4s",merge.savedMs>=4000L);

            // 3. 无标记手动模式 0 字节落盘
            saved[0]=0;
            SoundGate manual=new SoundGate(new SoundGate.Config(SoundGate.MANUAL,1,1,12,1,0,preset),sink);
            for (int i=0;i<120;i++) manual.accept(pcm,loud,55,false);
            manual.close();
            assertEquals(0L,saved[0]);
            assertEquals(0,manual.parts);
        }
    }

    @Test public void sessionRoundTripPreservesPresetAndExplanationsAvoidSpeculation() {
        long start=1798556400000L;
        for (int preset=0;preset<=2;preset++) {
            SoundGate.Config cfg=new SoundGate.Config(SoundGate.AUTO,30,10,12,480,0,preset);
            ListenSession session=new ListenSession("s-p"+preset,cfg,start,start,start+3600_000L,
                3600_000L,0,0,0,0,0,30,ListenSession.Outcome.COMPLETED,"已按时结束",
                Collections.emptyList(),Collections.emptyList(),new int[60]);
            String encoded=session.encode();
            if (preset==0) assertFalse(encoded.contains("\npreset="));
            else assertTrue(encoded.contains("\npreset="+preset));
            ListenSession decoded=ListenSession.decode(encoded);
            assertNotNull(decoded);
            assertEquals(preset,decoded.config().preset());
        }

        String[] reasons={"固定阈值","相对背景","短促冲击","持续低频","持续声升高","手动标记","连续录音"};
        String[] forbidden={"邻居","楼上","楼下","住户","空调外机","拖凳子","故意"};
        for (String r:reasons) {
            String desc=SoundGate.explainReason(r);
            assertFalse("解释不应为空: "+r,desc.isEmpty());
            for (String bad:forbidden) assertFalse("解释不应猜测声源("+bad+"): "+desc,desc.contains(bad));
        }
    }
}
