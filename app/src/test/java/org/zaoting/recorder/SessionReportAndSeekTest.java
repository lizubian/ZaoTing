package org.zaoting.recorder;

import org.junit.Test;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class SessionReportAndSeekTest {
    private static long localTime(int year,int month,int day,int hour,int minute,int second) {
        Calendar c=Calendar.getInstance();
        c.clear();
        c.set(year,month-1,day,hour,minute,second);
        c.set(Calendar.MILLISECOND,0);
        return c.getTimeInMillis();
    }

    private static byte[] patternPcm(long durationMs,int seed) {
        int totalSamples=(int)(durationMs*Signal.RATE/1000);
        byte[] pcm=new byte[totalSamples*2];
        for (int i=0;i<totalSamples;i++) {
            short sample=(short)(((i*31+seed*997)%20000)-10000);
            pcm[2*i]=(byte)sample;
            pcm[2*i+1]=(byte)(sample>>8);
        }
        return pcm;
    }

    private static Path writeWav(Path dir,String name,byte[] pcm) throws IOException {
        Path file=dir.resolve(name);
        try (OutputStream out=Files.newOutputStream(file)) {
            out.write(WaveFile.header(pcm.length));
            out.write(pcm);
        }
        return file;
    }

    private static String sha256(Path file) throws Exception {
        try (InputStream in=Files.newInputStream(file)) {
            return Evidence.digest(in,null);
        }
    }

    private static Map<String,byte[]> readZip(byte[] bytes) throws IOException {
        Map<String,byte[]> out=new LinkedHashMap<>();
        try (ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry=zip.getNextEntry())!=null) out.put(entry.getName(),zip.readAllBytes());
        }
        return out;
    }

    @Test public void structuredSessionEncodeDecodeRoundTripAndPrivacy() {
        long start=localTime(2026,12,29,23,0,0);
        SoundGate.Config cfg=new SoundGate.Config(SoundGate.AUTO,30,10,12,120,0);
        List<ListenSession.HourStat> periods=Arrays.asList(
            new ListenSession.HourStat(0,1,2,61.4),
            new ListenSession.HourStat(3_600_000L,0,1,43.2)
        );
        List<ListenSession.PartRef> refs=Arrays.asList(
            new ListenSession.PartRef("audio-1-1.wav",1,90_000L,40_020L,1,0,false),
            new ListenSession.PartRef("audio-1-2.wav",2,3_600_000L,40_020L,0,1,true)
        );
        int[] peaks=new int[]{28,31,61,27};
        ListenSession original=new ListenSession("s-abc1234567890001",cfg,start,start,start+7_200_000L,
            7_200_000L,80_040L,2,1,1,3,61.4,ListenSession.Outcome.COMPLETED,
            "已按时结束 · 含|特殊字符\n换行",periods,refs,peaks);

        String encoded=original.encode();
        ListenSession decoded=ListenSession.decode(encoded);
        assertNotNull(decoded);
        assertEquals(original.id(),decoded.id());
        assertEquals(original.mode(),decoded.mode());
        assertEquals(original.config(),decoded.config());
        assertEquals(original.requestedMs(),decoded.requestedMs());
        assertEquals(original.startedMs(),decoded.startedMs());
        assertEquals(original.endedMs(),decoded.endedMs());
        assertEquals(original.elapsedMs(),decoded.elapsedMs());
        assertEquals(original.savedMs(),decoded.savedMs());
        assertEquals(original.parts(),decoded.parts());
        assertEquals(original.recoveredParts(),decoded.recoveredParts());
        assertEquals(original.automatic(),decoded.automatic());
        assertEquals(original.manual(),decoded.manual());
        assertEquals(original.maxDb(),decoded.maxDb(),0.001);
        assertEquals(original.outcome(),decoded.outcome());
        assertEquals(original.status(),decoded.status());
        assertEquals(periods,decoded.periods());
        assertEquals(refs,decoded.partRefs());
        assertArrayEquals(peaks,decoded.minutePeaks());

        // 确认编码与摘要不包含任何私人地点备注、手记或音频载荷
        assertFalse(encoded.contains("卧室"));
        assertFalse(encoded.contains("note:"));
        assertFalse(encoded.contains("place="));
        assertFalse(decoded.toSummaryText().contains("卧室"));

        // 旧版纯文本报告不会被误解码，原文保持完整
        String legacy="2026-12-28 23:00:00  ·  自动捕捉\n已按时结束\n计划监听 480 分钟";
        assertNull(ListenSession.decode(legacy));
        ListenLog.Report legacyReport=new ListenLog.Report(ListenLog.PREFIX+start,legacy);
        assertFalse(legacyReport.structured());
        assertEquals(legacy,legacyReport.text());
    }

    @Test public void distinguishesSameNightSessionsMidnightCancelManualZeroInterruptAndCrash() {
        long s1Start=localTime(2026,12,29,21,0,0);
        long s2Start=localTime(2026,12,29,23,0,0);
        SoundGate.Config autoCfg=new SoundGate.Config(SoundGate.AUTO,30,10,12,60,0);
        SoundGate.Config nightCfg=new SoundGate.Config(SoundGate.AUTO,30,10,12,240,0);

        Store.Clip s1Clip=new Store.Clip(new File("s1.wav"),s1Start+60_000L,40_000L,"脚步与撞击","卧室",1,
            Collections.emptyList(),Collections.singletonList(30_000L),"setup","s-one",60_000L);
        Store.Clip legacyClip=new Store.Clip(new File("legacy.wav"),s2Start+60_000L,40_000L,"生活噪音","卧室",1,
            Collections.emptyList(),Collections.emptyList(),"旧版"); // session = ""
        Store.Clip s2Clip=new Store.Clip(new File("s2.wav"),s2Start+3_900_000L,40_000L,"脚步与撞击","卧室",1,
            Collections.emptyList(),Collections.singletonList(10_000L),"setup","s-two",3_900_000L);
        List<Store.Clip> pool=Arrays.asList(s1Clip,legacyClip,s2Clip);

        // 会话 1 与会话 2 严格按 sessionId 隔离，旧版无会话 ID 原片不会被猜测归入任何会话
        ListenSession s1=new ListenSession("s-one",autoCfg,s1Start,s1Start,s1Start+3_600_000L,
            3_600_000L,40_000L,1,0,0,1,42,ListenSession.Outcome.COMPLETED,"已按时结束",
            Collections.singletonList(new ListenSession.HourStat(0,0,1,42)),
            Collections.singletonList(new ListenSession.PartRef("s1.wav",1,60_000L,40_000L,0,1,false)),new int[60]);
        SessionIndex idx1=SessionIndex.build(s1,pool);
        assertEquals(1,idx1.segments.size());
        assertEquals("s1.wav",idx1.segments.get(0).clip().file().getName());

        // 会话 2：第 1 段正常，第 2 段记录了但文件已删除（missingParts == 1）
        ListenSession s2=new ListenSession("s-two",nightCfg,s2Start,s2Start,s2Start+14_400_000L,
            14_400_000L,80_000L,2,0,1,1,55,ListenSession.Outcome.COMPLETED,"已按时结束",
            Collections.emptyList(),
            Arrays.asList(
                new ListenSession.PartRef("s2.wav",1,3_900_000L,40_000L,0,1,false),
                new ListenSession.PartRef("s2-missing.wav",2,7_500_000L,40_000L,1,0,false)
            ),new int[240]);
        SessionIndex idx2=SessionIndex.build(s2,pool);
        assertEquals(1,idx2.segments.size());
        assertEquals("s2.wav",idx2.segments.get(0).clip().file().getName());
        assertEquals(1,idx2.missingParts);
        assertEquals(SessionIndex.HourState.QUIET,idx2.hours.get(0).state());
        assertEquals(SessionIndex.HourState.SAVED,idx2.hours.get(1).state());
        assertEquals(SessionIndex.HourState.SAVED,idx2.hours.get(2).state());
        assertEquals("原片缺失",idx2.hours.get(2).label());
        assertTrue(idx2.hours.get(2).detail().contains("已不在本机"));
        assertEquals(SessionIndex.HourState.QUIET,idx2.hours.get(3).state());

        // 延迟取消
        ListenSession cancelled=ListenSession.fromGate("s-cancel",s2Start,0,s2Start+600_000L,
            new SoundGate.Config(SoundGate.AUTO,30,10,12,480,30),null,
            ListenSession.Outcome.CANCELLED,"已取消定时",Collections.emptyList());
        assertTrue(SessionIndex.build(cancelled,pool).hours.isEmpty());
        assertTrue(cancelled.toSummaryText().contains("未开始采集"));

        // 手动零保存：低读数/静音仍是 QUIET（正常采集未触发）
        ListenSession manualZero=new ListenSession("s-manual",
            new SoundGate.Config(SoundGate.MANUAL,30,10,12,120,0),s2Start,s2Start,s2Start+7_200_000L,
            7_200_000L,0,0,0,0,0,12,ListenSession.Outcome.COMPLETED,"已按时结束",
            Collections.emptyList(),Collections.emptyList(),new int[120]);
        SessionIndex mIdx=SessionIndex.build(manualZero,pool);
        assertEquals(2,mIdx.hours.size());
        assertEquals(SessionIndex.HourState.QUIET,mIdx.hours.get(0).state());
        assertEquals(SessionIndex.HourState.QUIET,mIdx.hours.get(1).state());

        // 确认中断
        ListenSession interrupted=new ListenSession("s-int",nightCfg,s2Start,s2Start,s2Start+5_400_000L,
            5_400_000L,0,0,0,0,0,30,ListenSession.Outcome.INTERRUPTED,"监听中断 · 通知被关闭",
            Collections.emptyList(),Collections.emptyList(),new int[90]);
        SessionIndex iIdx=SessionIndex.build(interrupted,pool);
        assertEquals(SessionIndex.HourState.QUIET,iIdx.hours.get(0).state());
        assertEquals(SessionIndex.HourState.INTERRUPTED,iIdx.hours.get(1).state());
        assertEquals(SessionIndex.HourState.INTERRUPTED,iIdx.hours.get(2).state());
        assertEquals(SessionIndex.HourState.INTERRUPTED,iIdx.hours.get(3).state());

        // 异常中断恢复（基于最后检查点，检查点后标为 UNKNOWN）
        ListenSession pending=new ListenSession("s-crash",nightCfg,s2Start,s2Start,s2Start+3_600_000L,
            3_600_000L,0,0,0,0,0,31,ListenSession.Outcome.PENDING,"检查点",
            Collections.emptyList(),Collections.emptyList(),new int[60]);
        ListenSession crashed=ListenSession.recover(pending.encode(),
            Collections.singletonList(new ListenSession.RecoveredPart("s-crash",s2Start+7_200_000L,
                new ListenSession.PartRef("rec.wav",1,7_200_000L,12_000L,0,0,true))),
            s2Start+10_000_000L);
        assertNotNull(crashed);
        assertEquals(ListenSession.Outcome.CRASHED,crashed.outcome());
        assertEquals(1,crashed.recoveredParts());
        Store.Clip recClip=new Store.Clip(new File("rec.wav"),s2Start+7_200_000L,12_000L,"脚步与撞击","",1,
            Collections.emptyList(),Collections.emptyList(),"recovered","s-crash",7_200_000L);
        SessionIndex cIdx=SessionIndex.build(crashed,Collections.singletonList(recClip));
        assertEquals(SessionIndex.HourState.QUIET,cIdx.hours.get(0).state());
        assertEquals(SessionIndex.HourState.UNKNOWN,cIdx.hours.get(1).state());
        assertEquals(SessionIndex.HourState.SAVED,cIdx.hours.get(2).state());
        assertTrue(cIdx.hours.get(2).detail().contains("状态未知"));
        assertEquals(SessionIndex.HourState.UNKNOWN,cIdx.hours.get(3).state());
    }

    @Test public void crossBoundaryImpactPlaybackAndExportPreserveOriginalSha256() throws Exception {
        Path dir=Files.createTempDirectory("zt-cross");
        try {
            byte[] pcm1=patternPcm(2000,1);
            byte[] pcm2=patternPcm(2000,2);
            Path f1=writeWav(dir,"audio-1-1.wav",pcm1);
            Path f2=writeWav(dir,"audio-1-2.wav",pcm2);
            String h1Before=sha256(f1),h2Before=sha256(f2);

            long start=localTime(2026,12,30,2,12,58);
            Store.Clip c1=new Store.Clip(f1.toFile(),start,2000,"脚步与撞击","",1,
                Collections.singletonList(new Signal.Event(1500,2000,72)),Collections.singletonList(1800L),"s","s-cross",0);
            Store.Clip c2=new Store.Clip(f2.toFile(),start+2000,2000,"脚步与撞击","",2,
                Collections.singletonList(new Signal.Event(0,800,70)),Collections.emptyList(),"s","s-cross",2000);
            ListenSession session=new ListenSession("s-cross",new SoundGate.Config(SoundGate.FULL,30,10,12,1,0),
                start,start,start+4000,4000,4000,2,0,1,1,72,ListenSession.Outcome.COMPLETED,"已按时结束",
                Collections.emptyList(),Collections.emptyList(),new int[1]);
            SessionIndex index=SessionIndex.build(session,Arrays.asList(c1,c2));

            // 前后跨段步进
            SessionIndex.SeekTarget forward=index.stepBy(0,1500,1000);
            assertTrue(forward.crossedSegment());
            assertEquals(1,forward.segmentIndex());
            assertEquals(500,forward.clipOffsetMs());
            SessionIndex.SeekTarget backward=index.stepBy(1,300,-1000);
            assertTrue(backward.crossedSegment());
            assertEquals(0,backward.segmentIndex());
            assertEquals(1300,backward.clipOffsetMs());

            // 跨交界导出 [1000, 3000) -> 从第 1 段后 1 秒到第 2 段前 1 秒
            SessionIndex.SpanPlan plan=index.planSpan(1000,3000);
            assertFalse(plan.hasGaps());
            assertEquals(2,plan.slices().size());
            assertEquals(2000,plan.exportedMs());

            Map<String,String> digests=new LinkedHashMap<>();
            digests.put(f1.getFileName().toString(),h1Before);
            digests.put(f2.getFileName().toString(),h2Before);
            ByteArrayOutputStream zipBytes=new ByteArrayOutputStream();
            try (ZipOutputStream zip=new ZipOutputStream(zipBytes)) {
                Exports.packSpan(zip,session,plan,digests);
            }
            Map<String,byte[]> entries=readZip(zipBytes.toByteArray());
            assertTrue(entries.containsKey("跨段试听副本.wav"));
            assertTrue(entries.containsKey("来源说明.txt"));
            assertTrue(entries.containsKey("SHA256SUMS.txt"));

            byte[] outWav=entries.get("跨段试听副本.wav");
            ByteArrayOutputStream expected=new ByteArrayOutputStream();
            expected.write(pcm1,1000*WaveFile.BYTES_MS,1000*WaveFile.BYTES_MS);
            expected.write(pcm2,0,1000*WaveFile.BYTES_MS);
            assertEquals(WaveFile.HEADER+expected.size(),outWav.length);
            assertArrayEquals(expected.toByteArray(),Arrays.copyOfRange(outWav,WaveFile.HEADER,outWav.length));

            String manifest=new String(entries.get("来源说明.txt"),UTF_8);
            assertTrue(manifest.contains("audio-1-1.wav"));
            assertTrue(manifest.contains("audio-1-2.wav"));
            assertTrue(manifest.contains("1000–2000 ms"));
            assertTrue(manifest.contains("0–1000 ms"));
            assertTrue(manifest.contains(h1Before));
            assertTrue(manifest.contains(h2Before));

            String outHash=Evidence.digest(new ByteArrayInputStream(outWav),null);
            assertTrue(new String(entries.get("SHA256SUMS.txt"),UTF_8).contains(outHash+"  跨段试听副本.wav"));

            // 原片 SHA-256 严格未变
            assertEquals(h1Before,sha256(f1));
            assertEquals(h2Before,sha256(f2));
        } finally {
            try (var stream=Files.walk(dir)) {
                stream.sorted(Comparator.reverseOrder()).forEach(path->{ try { Files.deleteIfExists(path); } catch (IOException ignored) {} });
            }
        }
    }

    @Test public void crossSegmentExportWithRealGapRefusesToFabricateSilence() throws Exception {
        Path dir=Files.createTempDirectory("zt-gap");
        try {
            byte[] pcm1=patternPcm(1000,7);
            byte[] pcm2=patternPcm(1000,9);
            Path f1=writeWav(dir,"gap-1.wav",pcm1);
            Path f2=writeWav(dir,"gap-2.wav",pcm2);
            long start=localTime(2026,12,30,1,0,0);
            Store.Clip c1=new Store.Clip(f1.toFile(),start,1000,"设备低频","",1,
                Collections.emptyList(),Collections.emptyList(),"s","s-gap",0);
            Store.Clip c2=new Store.Clip(f2.toFile(),start+6000,1000,"设备低频","",2,
                Collections.emptyList(),Collections.emptyList(),"s","s-gap",6000);
            ListenSession session=new ListenSession("s-gap",new SoundGate.Config(SoundGate.AUTO,30,10,12,1,0),
                start,start,start+7000,7000,2000,2,0,0,0,50,ListenSession.Outcome.COMPLETED,"已按时结束",
                Collections.emptyList(),Collections.emptyList(),new int[1]);
            SessionIndex index=SessionIndex.build(session,Arrays.asList(c1,c2));

            // 步进遇 5 秒真实空缺必须停下并提示
            SessionIndex.SeekTarget blocked=index.stepBy(0,800,1000);
            assertFalse(blocked.crossedSegment());
            assertEquals(1000,blocked.clipOffsetMs());
            assertEquals(5000,blocked.blockedGapMs());
            assertTrue(blocked.notice().contains("空缺"));

            SessionIndex.SpanPlan plan=index.planSpan(0,7000);
            assertTrue(plan.hasGaps());
            assertEquals(2000,plan.exportedMs());
            assertEquals(5000,plan.gapMs());
            assertEquals(2,plan.contiguousRuns().size());

            ByteArrayOutputStream zipBytes=new ByteArrayOutputStream();
            try (ZipOutputStream zip=new ZipOutputStream(zipBytes)) {
                Exports.packSpan(zip,session,plan,Collections.emptyMap());
            }
            Map<String,byte[]> entries=readZip(zipBytes.toByteArray());
            assertFalse(entries.containsKey("跨段试听副本.wav"));
            assertTrue(entries.containsKey("连续片段_1.wav"));
            assertTrue(entries.containsKey("连续片段_2.wav"));
            assertEquals(WaveFile.HEADER+pcm1.length,entries.get("连续片段_1.wav").length);
            assertEquals(WaveFile.HEADER+pcm2.length,entries.get("连续片段_2.wav").length);
            String manifest=new String(entries.get("来源说明.txt"),UTF_8);
            assertTrue(manifest.contains("5000 ms"));
            assertTrue(manifest.contains("未补造声音"));
        } finally {
            try (var stream=Files.walk(dir)) {
                stream.sorted(Comparator.reverseOrder()).forEach(path->{ try { Files.deleteIfExists(path); } catch (IOException ignored) {} });
            }
        }
    }

    @Test public void approximateTimeLookupAndManualPriorityAvoidMisplayingNearbyClips() {
        long start=localTime(2026,12,29,23,0,0);
        // 02:13 在会话偏移 3h13m = 11_580_000 ms
        long targetOffset=3*3600_000L+13*60_000L;
        Store.Clip hitClip=new Store.Clip(new File("hit.wav"),start+targetOffset-10_000L,50_000L,"脚步与撞击","",1,
            Collections.singletonList(new Signal.Event(2000,15_000,66)),
            Collections.singletonList(25_000L),"s","s-night",targetOffset-10_000L);
        Store.Clip farClip=new Store.Clip(new File("far.wav"),start+7*3600_000L-30_000L,30_000L,"生活噪音","",2,
            Collections.singletonList(new Signal.Event(1000,5000,60)),
            Collections.emptyList(),"s","s-night",7*3600_000L-30_000L);
        ListenSession session=new ListenSession("s-night",new SoundGate.Config(SoundGate.AUTO,30,10,12,480,0),
            start,start,start+8*3600_000L,8*3600_000L,80_000L,2,0,2,1,66,
            ListenSession.Outcome.COMPLETED,"已按时结束",Collections.emptyList(),Collections.emptyList(),new int[480]);
        SessionIndex index=SessionIndex.build(session,Arrays.asList(hitClip,farClip));

        // 02:13 跨午夜解析正确且优先命中手动标记而非更早的自动候选
        long wall0213=index.resolveApproxWallTime(2,13);
        assertEquals(start+targetOffset,wall0213);
        SessionIndex.LocateResult hit=index.locateWallTime(wall0213);
        assertEquals(SessionIndex.LocateStatus.EXACT_HIT,hit.status());
        assertNotNull(hit.hitAnchor());
        assertEquals(SessionIndex.AnchorKind.MANUAL,hit.hitAnchor().kind());
        assertEquals(25_000L,hit.hitClipOffsetMs());

        // 04:30 未保存：绝不误播附近片段，hitSegment 为 null
        long wall0430=index.resolveApproxWallTime(4,30);
        SessionIndex.LocateResult miss=index.locateWallTime(wall0430);
        assertEquals(SessionIndex.LocateStatus.NOT_SAVED,miss.status());
        assertNull(miss.hitSegment());
        assertNotNull(miss.nearestSegment());
        assertTrue(miss.message().contains("未保存"));

        // 按小时定位与锚点前后切换
        SessionIndex.LocateResult hour3=index.locateHour(3);
        assertEquals(SessionIndex.LocateStatus.EXACT_HIT,hour3.status());
        assertEquals(SessionIndex.AnchorKind.MANUAL,hour3.hitAnchor().kind());
        assertEquals(SessionIndex.LocateStatus.NOT_SAVED,index.locateHour(5).status());

        SessionIndex.Anchor nextAuto=SessionIndex.nextAnchor(index.autoAnchors,targetOffset);
        assertNotNull(nextAuto);
        assertEquals("far.wav",nextAuto.clip().file().getName());
        SessionIndex.Anchor prevAuto=SessionIndex.previousAnchor(index.autoAnchors,nextAuto.sessionOffsetMs());
        assertNotNull(prevAuto);
        assertEquals("hit.wav",prevAuto.clip().file().getName());
    }

    @Test public void fortyEightSegmentOvernightArchiveIndexLocateAndPaginate() throws IOException {
        long start=localTime(2026,12,29,23,0,0);
        List<Store.Clip> clips=new ArrayList<>(48);
        List<ListenSession.PartRef> refs=new ArrayList<>(48);
        SoundGate gate=new SoundGate(new SoundGate.Config(SoundGate.FULL,30,10,12,480,0),
            new SoundGate.Target() {
                public void open(long startMs,int part,String reason) {}
                public void write(byte[] buf,int pos,int count) {}
                public void finish(long length,List<Signal.Event> events,List<Long> marks) {}
            });
        // 使用轻量合成峰值验证 480 分钟汇总（避免在单测中循环 144 万帧浪费时间）
        int[] peaks=new int[480];
        Arrays.fill(peaks,26);
        peaks[193]=71; // 02:13

        for (int i=0;i<48;i++) {
            long off=i*600_000L;
            String name="audio-8h-"+(i+1)+".wav";
            List<Long> marks=new ArrayList<>();
            List<Signal.Event> events=new ArrayList<>();
            if (i==19) { marks.add(180_000L); events.add(new Signal.Event(599_000L,600_000L,71)); }
            if (i==20) events.add(new Signal.Event(0,1_500L,69));
            refs.add(new ListenSession.PartRef(name,i+1,off,600_000L,events.size(),marks.size(),false));
            if (i==35) continue; // 模拟第 36 段文件被用户删除
            clips.add(new Store.Clip(new File(name),start+off,600_000L,"设备低频","",i+1,
                events,marks,"s","s-8h",off));
        }
        ListenSession session=new ListenSession("s-8h",gate.cfg,start,start,start+8*3600_000L,
            8*3600_000L,48*600_000L,48,0,2,1,71,ListenSession.Outcome.COMPLETED,"已按时结束",
            Collections.emptyList(),refs,peaks);

        long t0=System.nanoTime();
        SessionIndex index=SessionIndex.build(session,clips);
        long elapsedMs=(System.nanoTime()-t0)/1_000_000L;
        assertTrue("48 段索引耗时不应过高: "+elapsedMs+" ms",elapsedMs<500);
        assertEquals(47,index.segments.size());
        assertEquals(1,index.missingParts);
        assertEquals(8,index.hours.size());
        assertEquals(1,index.manualAnchors.size());
        assertEquals(2,index.autoAnchors.size());

        // 02:13 定位到第 20 段（02:10–02:20）内的手动标记
        SessionIndex.LocateResult hit=index.locateWallTime(index.resolveApproxWallTime(2,13));
        assertEquals(SessionIndex.LocateStatus.EXACT_HIT,hit.status());
        assertEquals(20,hit.hitSegment().clip().part());
        assertEquals(180_000L,hit.hitClipOffsetMs());

        // 跨第 20/21 段交界规划（02:19:50–02:20:10）
        long boundary=20*600_000L;
        SessionIndex.SpanPlan cross=index.planSpan(boundary-10_000L,boundary+10_000L);
        assertFalse(cross.hasGaps());
        assertEquals(2,cross.slices().size());
        assertEquals(20_000L,cross.exportedMs());

        // 模拟 12 条/页分页加载（47 段 -> 4 页：12, 12, 12, 11）
        int total=index.segments.size(),pages=0;
        for (int shown=0;shown<total;shown+=12) pages++;
        assertEquals(4,pages);
    }
}
