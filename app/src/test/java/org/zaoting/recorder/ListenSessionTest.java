package org.zaoting.recorder;

import org.junit.Test;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

public class ListenSessionTest {
    private record Part(long startMs,int part,String reason,long lengthMs,long bytes,
                        List<Signal.Event> events,List<Long> marks) {}

    private static final class Counter implements SoundGate.Target {
        final List<Part> parts=new ArrayList<>();
        long totalBytes;
        private boolean open;
        private long openStart,openBytes,lastEnd;
        private int openPart;
        private String openReason;

        boolean isOpen() { return open; }
        long openBytes() { return openBytes; }

        @Override public void open(long startMs,int part,String reason) {
            assertFalse("上一分段尚未结束",open);
            assertTrue("分段起点不应与前段重叠",startMs>=lastEnd);
            open=true;
            openStart=startMs;
            openPart=part;
            openReason=reason;
            openBytes=0;
        }

        @Override public void write(byte[] buf,int pos,int count) {
            assertTrue("写入前必须先打开分段",open);
            assertTrue(count>=0);
            openBytes+=count;
            totalBytes+=count;
        }

        @Override public void finish(long length,List<Signal.Event> events,List<Long> marks) {
            assertTrue("结束前必须处于打开状态",open);
            assertEquals("分段时长与写入字节数不符",length*WaveFile.BYTES_MS,openBytes);
            open=false;
            lastEnd=openStart+length;
            parts.add(new Part(openStart,openPart,openReason,length,openBytes,
                new ArrayList<>(events),new ArrayList<>(marks)));
        }
    }

    private static long localTime(int year,int month,int day,int hour,int minute,int second) {
        Calendar c=Calendar.getInstance();
        c.clear();
        c.set(year,month-1,day,hour,minute,second);
        c.set(Calendar.MILLISECOND,0);
        return c.getTimeInMillis();
    }

    private static Signal.Reading db(int level,int impulse) {
        return new Signal.Reading(level,level,level,impulse,null,null);
    }

    @Test public void twoAdjacentSessionsIncludingMidnightCrossing() throws IOException {
        short[] pcm=new short[Signal.BLOCK];
        Signal.Reading quiet=db(26,26);

        // 会话 1：自动捕捉，22:30:00–23:30:00（60 分钟）
        long start1=localTime(2026,12,29,22,30,0);
        Counter c1=new Counter();
        SoundGate g1=new SoundGate(new SoundGate.Config(SoundGate.AUTO,30,10,12,60,0),c1);
        for (long t=0;t<g1.cfg.length();t+=SoundGate.FRAME) {
            boolean hit=t==120_000L;
            boolean mark=t==1_800_000L;
            Signal.Reading reading=hit?db(44,44):mark?db(32,32):quiet;
            g1.accept(pcm,reading,45,mark);
        }
        g1.close();
        assertFalse(c1.isOpen());
        assertEquals(2,c1.parts.size());
        assertEquals(90_000L,c1.parts.get(0).startMs());
        assertEquals(40_020L,c1.parts.get(0).lengthMs());
        assertEquals("相对背景",c1.parts.get(0).reason());
        assertEquals(1_770_000L,c1.parts.get(1).startMs());
        assertEquals(40_020L,c1.parts.get(1).lengthMs());
        assertEquals("手动标记",c1.parts.get(1).reason());
        assertEquals(Collections.singletonList(30_000L),c1.parts.get(1).marks());
        assertEquals(80_040L,g1.savedMs);
        assertEquals(80_040L*WaveFile.BYTES_MS,c1.totalBytes);
        assertEquals(1,g1.automatic);
        assertEquals(1,g1.manual);
        assertEquals(1,g1.periods.size());
        long end1=start1+g1.elapsed;
        String report1=ListenLog.summary(start1,start1,g1.cfg,g1,"已按时结束 · "+Store.stamp(end1));
        assertTrue(report1.contains("22:30:00–23:30:00"));

        // 会话 2：连续录音跨午夜，23:35:00–次日 01:35:00（120 分钟）
        long start2=localTime(2026,12,29,23,35,0);
        Counter c2=new Counter();
        SoundGate g2=new SoundGate(new SoundGate.Config(SoundGate.FULL,30,10,12,120,0),c2);
        for (long t=0;t<g2.cfg.length();t+=SoundGate.FRAME) {
            boolean firstMark=t==2_400_000L;   // 00:15:00，第 5 段起点
            boolean secondMark=t==5_400_500L;  // 01:05:00.500，第 10 段内偏移 500 ms
            Signal.Reading reading=firstMark?db(52,52):secondMark?db(35,35):quiet;
            g2.accept(pcm,reading,45,firstMark||secondMark);
        }
        g2.close();
        assertFalse(c2.isOpen());
        assertEquals(12,c2.parts.size());
        for (int i=0;i<12;i++) {
            assertEquals(i*600_000L,c2.parts.get(i).startMs());
            assertEquals(i+1,c2.parts.get(i).part());
            assertEquals(600_000L,c2.parts.get(i).lengthMs());
        }
        assertEquals(Collections.singletonList(0L),c2.parts.get(4).marks());
        assertEquals(Collections.singletonList(500L),c2.parts.get(9).marks());
        assertEquals(7_200_000L*WaveFile.BYTES_MS,c2.totalBytes);
        assertEquals(1,g2.automatic);
        assertEquals(2,g2.manual);
        assertEquals(2,g2.periods.size());
        long end2=start2+g2.elapsed;
        String report2=ListenLog.summary(start2,start2,g2.cfg,g2,"已按时结束 · "+Store.stamp(end2));
        assertTrue(report2.contains("2026-12-29 23:35:00  ·  连续录音"));
        assertTrue(report2.contains("已按时结束 · 2026-12-30 01:35:00"));
        assertTrue(report2.contains("已采集 02:00:00.000  ·  已封装 12 段 / 02:00:00.000"));
        assertTrue(report2.contains("23:35:00–00:35:00    1    /    1    /    52 dB"));
        assertTrue(report2.contains("00:35:00–01:35:00    0    /    1    /    35 dB"));

        // 报告存储、排序及同毫秒键冲突保护
        Map<String,Object> prefs=new HashMap<>();
        String key1=ListenLog.nextKey(prefs.keySet(),end1);
        prefs.put(key1,report1);
        String key2=ListenLog.nextKey(prefs.keySet(),end2);
        prefs.put(key2,report2);
        String key2Dup=ListenLog.nextKey(prefs.keySet(),end2);
        assertNotEquals(key2,key2Dup);
        assertEquals(ListenLog.PREFIX+(end2+1),key2Dup);

        List<ListenLog.Report> all=ListenLog.all(prefs);
        assertEquals(2,all.size());
        assertEquals(key2,all.get(0).key());
        assertEquals(report2,all.get(0).text());
        assertEquals(key1,all.get(1).key());
        assertEquals(report1,all.get(1).text());
    }

    @Test public void delayedStartCancelledBeforeCapture() {
        long requested=localTime(2026,12,29,23,0,0);
        long cancelled=localTime(2026,12,29,23,10,0);
        SoundGate.Config cfg=new SoundGate.Config(SoundGate.AUTO,30,10,12,480,30);
        Map<String,Object> prefs=new HashMap<>();
        prefs.put(ListenLog.OPEN,ListenLog.summary(requested,0,cfg,null,"等待开始"));

        String report=ListenLog.summary(requested,0,cfg,null,"已取消定时 · "+Store.stamp(cancelled));
        assertTrue(report.contains("2026-12-29 23:00:00  ·  自动捕捉"));
        assertTrue(report.contains("已取消定时 · 2026-12-29 23:10:00"));
        assertTrue(report.contains("计划监听 480 分钟"));
        assertTrue(report.contains("未开始采集"));
        assertFalse(report.contains("实际开始"));
        assertFalse(report.contains("已采集"));
        assertFalse(report.contains("自开始起每小时统计"));

        prefs.remove(ListenLog.OPEN);
        String key=ListenLog.nextKey(prefs.keySet(),cancelled);
        prefs.put(key,report);
        List<ListenLog.Report> all=ListenLog.all(prefs);
        assertEquals(1,all.size());
        assertEquals(report,all.get(0).text());
        assertNull(ListenLog.recovered(null,0));
    }

    @Test public void manualModeZeroSavedStillRecordsFullCaptureCoverage() throws IOException {
        long start=localTime(2026,12,29,23,40,0);
        short[] pcm=new short[Signal.BLOCK];
        Counter counter=new Counter();
        SoundGate gate=new SoundGate(new SoundGate.Config(SoundGate.MANUAL,30,10,12,90,0),counter);
        Signal.Reading quiet=db(24,24);
        for (long t=0;t<gate.cfg.length();t+=SoundGate.FRAME) {
            Signal.Reading reading=t==600_000L?db(72,72):t==4_200_000L?db(68,68):quiet;
            gate.accept(pcm,reading,45,false);
        }
        gate.close();
        assertTrue(counter.parts.isEmpty());
        assertEquals(0L,counter.totalBytes);
        assertEquals(0,gate.parts);
        assertEquals(0L,gate.savedMs);
        assertEquals(5_400_000L,gate.elapsed);
        assertEquals(0,gate.buffered());
        assertEquals(2,gate.periods.size());

        long end=start+gate.elapsed;
        String report=ListenLog.summary(start,start,gate.cfg,gate,"已按时结束 · "+Store.stamp(end));
        assertTrue(report.contains("已采集 01:30:00.000  ·  已封装 0 段 / 00:00.000"));
        assertTrue(report.contains("23:40:00–00:40:00    0    /    0    /    72 dB"));
        assertTrue(report.contains("00:40:00–01:10:00    0    /    0    /    68 dB"));
    }

    @Test public void earlyStopOnFinalSegmentPreservesExactFramesWithoutPadding() throws IOException {
        short[] pcm=new short[Signal.BLOCK];

        // 子场景 A：连续录音跨午夜，末段运行 25 分 12.340 秒提前停止
        long start=localTime(2026,12,29,23,50,0);
        Counter fullCounter=new Counter();
        SoundGate full=new SoundGate(new SoundGate.Config(SoundGate.FULL,30,10,12,60,0),fullCounter);
        Signal.Reading quiet=db(25,25);
        long totalMs=1_512_340L;
        for (long t=0;t<totalMs;t+=SoundGate.FRAME) full.accept(pcm,quiet,45,false);
        full.close();
        assertEquals(3,fullCounter.parts.size());
        assertEquals(0L,fullCounter.parts.get(0).startMs());
        assertEquals(600_000L,fullCounter.parts.get(0).lengthMs());
        assertEquals(600_000L,fullCounter.parts.get(1).startMs());
        assertEquals(600_000L,fullCounter.parts.get(1).lengthMs());
        assertEquals(1_200_000L,fullCounter.parts.get(2).startMs());
        assertEquals(312_340L,fullCounter.parts.get(2).lengthMs());
        assertEquals(totalMs*WaveFile.BYTES_MS,fullCounter.totalBytes);
        String fullReport=ListenLog.summary(start,start,full.cfg,full,"已手动停止 · "+Store.stamp(start+totalMs));
        assertTrue(fullReport.contains("已采集 25:12.340  ·  已封装 3 段 / 25:12.340"));
        assertTrue(fullReport.contains("23:50:00–00:15:12"));

        // 子场景 B：自动捕捉触发后，续录仅 1 秒（未满 10 秒）即停止，不补造尾音
        Counter autoCounter=new Counter();
        SoundGate auto=new SoundGate(new SoundGate.Config(SoundGate.AUTO,30,10,12,60,0),autoCounter);
        for (int i=0;i<2000;i++) auto.accept(pcm,quiet,55,false);
        auto.accept(pcm,db(45,45),55,false);
        for (int i=0;i<49;i++) auto.accept(pcm,quiet,55,false);
        auto.close();
        assertEquals(1,autoCounter.parts.size());
        assertEquals(10_000L,autoCounter.parts.get(0).startMs());
        assertEquals(31_000L,autoCounter.parts.get(0).lengthMs());
        assertEquals(31_000L*WaveFile.BYTES_MS,autoCounter.totalBytes);
        assertEquals(Collections.singletonList(new Signal.Event(28_000L,31_000L,45)),autoCounter.parts.get(0).events());
        assertEquals(1,auto.parts);
        assertEquals(31_000L,auto.savedMs);
        assertEquals(1,auto.automatic);
    }

    @Test public void legacyPlainTextReportsCoexistAndSortWithNewReports() {
        long legacyTime=localTime(2026,12,28,23,0,0);
        long newTime=localTime(2026,12,29,23,30,0);
        String legacyText="2026-12-28 23:00:00  ·  自动捕捉\n已按时结束 · 2026-12-29 07:00:00\n"
            +"计划监听 480 分钟\n实际开始 2026-12-28 23:00:00\n已采集 08:00:00.000  ·  已封装 3 段 / 02:00.060\n"
            +"自动候选 3 次  ·  手动标记 0 次\n最高估算读数 61 dB";
        String newText="2026-12-29 23:30:00  ·  连续录音\n已手动停止 · 2026-12-30 00:05:00\n计划监听 480 分钟";
        String tinyText="2020-01-01 00:00:00  ·  手动回溯\n已手动停止";

        Map<String,Object> prefs=new HashMap<>();
        prefs.put(ListenLog.OPEN,"等待开始");
        prefs.put("note:1","[\"user note\"]");
        prefs.put("lock:audio-1.wav",true);
        prefs.put("listen.mode",0);
        prefs.put(ListenLog.PREFIX+"99999999999999",null);
        prefs.put(ListenLog.PREFIX+"900",tinyText);
        prefs.put(ListenLog.PREFIX+legacyTime,legacyText);
        prefs.put(ListenLog.PREFIX+newTime,newText);

        List<ListenLog.Report> reports=ListenLog.all(prefs);
        assertEquals(3,reports.size());
        assertEquals(ListenLog.PREFIX+newTime,reports.get(0).key());
        assertEquals(newText,reports.get(0).text());
        assertEquals(ListenLog.PREFIX+legacyTime,reports.get(1).key());
        assertEquals(legacyText,reports.get(1).text());
        assertEquals(ListenLog.PREFIX+"900",reports.get(2).key());
        assertEquals(tinyText,reports.get(2).text());
    }

    @Test public void recoveryCheckpointAndPartialWaveTruncation() throws IOException {
        // 1. 无残留时不产生恢复报告
        assertNull(ListenLog.recovered(null,0));

        // 2. 延迟等待期间异常中断
        long req=localTime(2026,12,29,22,50,0);
        SoundGate.Config waitCfg=new SoundGate.Config(SoundGate.AUTO,30,10,12,480,30);
        String waitCheckpoint=ListenLog.summary(req,0,waitCfg,null,"等待开始");
        ListenLog.Recovery waitRec=ListenLog.recovered(waitCheckpoint,0);
        assertNotNull(waitRec);
        assertTrue(waitRec.status().contains("恢复 0 段"));
        assertTrue(waitRec.report().contains("以下为最后检查点，实际结束时间及计数可能不同。"));
        assertTrue(waitRec.report().contains("等待开始"));
        assertTrue(waitRec.report().contains("未开始采集"));

        // 3. 无检查点但恢复了孤立残片
        ListenLog.Recovery orphanRec=ListenLog.recovered(null,1);
        assertNotNull(orphanRec);
        assertTrue(orphanRec.status().contains("恢复 1 段"));
        assertFalse(orphanRec.report().contains("以下为最后检查点"));

        // 4. 采集中途崩溃：检查点落后于第 2 段实际写入，并验证真实 .wav.part 尾字节截断
        long start=localTime(2026,12,29,23,0,0);
        Counter counter=new Counter();
        SoundGate gate=new SoundGate(new SoundGate.Config(SoundGate.FULL,30,10,12,60,0),counter);
        short[] pcm=new short[Signal.BLOCK];
        Signal.Reading quiet=db(25,25);
        for (long t=0;t<600_000L;t+=SoundGate.FRAME) gate.accept(pcm,quiet,45,false);
        assertEquals(1,gate.parts);
        assertFalse(counter.isOpen());
        String checkpoint=ListenLog.summary(start,start,gate.cfg,gate,"检查点 2026-12-29 23:10:00");

        ByteArrayOutputStream expectedPcm=new ByteArrayOutputStream();
        for (int f=0;f<6;f++) {
            for (int i=0;i<Signal.BLOCK;i++) {
                short sample=(short)((f*1000+i)%20000-10000);
                pcm[i]=sample;
                expectedPcm.write(sample);
                expectedPcm.write(sample>>8);
            }
            gate.accept(pcm,quiet,45,false);
        }
        assertTrue(counter.isOpen());
        assertEquals(1,gate.parts);
        assertEquals(120L*WaveFile.BYTES_MS,counter.openBytes());

        byte[] cleanBytes=expectedPcm.toByteArray();
        assertEquals(11_520,cleanBytes.length);
        byte[] garbage=new byte[511];
        Arrays.fill(garbage,(byte)0x5a);
        Path temp=Files.createTempFile("recover-session",".wav.part");
        try {
            try (OutputStream out=Files.newOutputStream(temp)) {
                out.write(WaveFile.header(0));
                out.write(cleanBytes);
                out.write(garbage);
            }
            assertEquals(120L,WaveFile.finish(temp.toFile()));
            assertEquals(WaveFile.HEADER+cleanBytes.length,Files.size(temp));
            ByteBuffer header=ByteBuffer.wrap(Files.readAllBytes(temp),0,WaveFile.HEADER).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(36+cleanBytes.length,header.getInt(4));
            assertEquals(cleanBytes.length,header.getInt(40));

            ByteArrayOutputStream sliced=new ByteArrayOutputStream();
            WaveFile.slice(temp.toFile(),new Exports.Range(0,120),sliced);
            byte[] slicedBytes=sliced.toByteArray();
            assertEquals(WaveFile.HEADER+cleanBytes.length,slicedBytes.length);
            assertArrayEquals(cleanBytes,Arrays.copyOfRange(slicedBytes,WaveFile.HEADER,slicedBytes.length));
        } finally {
            Files.deleteIfExists(temp);
        }

        // 不调用 gate.close() 模拟崩溃后的检查点恢复与入库排序
        ListenLog.Recovery crashRec=ListenLog.recovered(checkpoint,1);
        assertNotNull(crashRec);
        assertTrue(crashRec.status().contains("恢复 1 段"));
        assertTrue(crashRec.report().contains("以下为最后检查点，实际结束时间及计数可能不同。"));
        assertTrue(crashRec.report().contains("已封装 1 段 / 10:00.000"));

        Map<String,Object> prefs=new HashMap<>();
        long oldTime=localTime(2026,12,28,22,0,0);
        long recTime=localTime(2026,12,29,23,12,0);
        prefs.put(ListenLog.PREFIX+oldTime,"旧报告");
        prefs.put(ListenLog.OPEN,checkpoint);
        prefs.remove(ListenLog.OPEN);
        prefs.put(ListenLog.nextKey(prefs.keySet(),recTime),crashRec.report());
        assertNull(ListenLog.recovered((String)prefs.get(ListenLog.OPEN),0));
        List<ListenLog.Report> reports=ListenLog.all(prefs);
        assertEquals(2,reports.size());
        assertEquals(crashRec.report(),reports.get(0).text());
        assertEquals("旧报告",reports.get(1).text());
    }
}
