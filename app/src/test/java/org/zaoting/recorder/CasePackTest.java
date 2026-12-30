package org.zaoting.recorder;

import org.junit.Test;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;
import static org.zaoting.recorder.Journal.*;

public class CasePackTest {
    private static long localTime(int year,int month,int day,int hour,int minute,int second) {
        Calendar c=Calendar.getInstance();
        c.clear();
        c.set(year,month-1,day,hour,minute,second);
        c.set(Calendar.MILLISECOND,0);
        return c.getTimeInMillis();
    }

    private static byte[] patternPcm(long durationMs,int seed) {
        int samples=(int)(durationMs*Signal.RATE/1000);
        byte[] pcm=new byte[samples*2];
        for (int i=0;i<samples;i++) {
            short v=(short)(((i*29+seed*613)%18000)-9000);
            pcm[2*i]=(byte)v;
            pcm[2*i+1]=(byte)(v>>8);
        }
        return pcm;
    }

    private static Path writeWav(Path dir,String name,byte[] pcm) throws IOException {
        Path p=dir.resolve(name);
        try (OutputStream out=Files.newOutputStream(p)) {
            out.write(WaveFile.header(pcm.length));
            out.write(pcm);
        }
        return p;
    }

    private static String sha256(Path file) throws Exception {
        try (InputStream in=Files.newInputStream(file)) {
            return Evidence.digest(in,null);
        }
    }

    private static Map<String,byte[]> unzip(byte[] data) throws IOException {
        Map<String,byte[]> out=new LinkedHashMap<>();
        try (ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry entry;
            while ((entry=zip.getNextEntry())!=null) out.put(entry.getName(),zip.readAllBytes());
        }
        return out;
    }

    private static CasePack.DigestCheck verifyingChecker(Map<String,String> expected) {
        return (clip,copy)->{
            try (InputStream in=Files.newInputStream(clip.file().toPath())) {
                String hash=Evidence.digest(in,copy);
                String want=expected.get(clip.file().getName());
                if (want!=null && !want.equals(hash))
                    throw new IOException("原片与已存指纹不一致");
                return hash;
            }
        };
    }

    @Test public void filtersTwoUnrelatedMattersAcrossMultipleNightsWithoutLeaking() throws Exception {
        Path dir=Files.createTempDirectory("zt-case-filter");
        try {
            byte[] pcmA=patternPcm(30_000,1);
            byte[] pcmB=patternPcm(20_000,2);
            Path fA=writeWav(dir,"matter-a.wav",pcmA);
            Path fB=writeWav(dir,"matter-b.wav",pcmB);
            Map<String,String> digests=new HashMap<>();
            digests.put("matter-a.wav",sha256(fA));
            digests.put("matter-b.wav",sha256(fB));

            long d1=localTime(2026,12,27,23,15,0);
            long d2=localTime(2026,12,28,10,0,0);
            long d3=localTime(2026,12,29,23,40,0);

            Entry aIncident=new Entry(null,new Note("note:a1",d1,d1+1000,INCIDENT,"主卧北墙","撞击声响起","影响入睡"));
            Entry aClip=new Entry(new Store.Clip(fA.toFile(),d1+60_000L,30_000L,"脚步与撞击","主卧北墙",1,
                Arrays.asList(new Signal.Event(1000,3000,66),new Signal.Event(9000,11000,62)),
                Collections.singletonList(15_000L),"s"),null);
            Entry aContact=new Entry(null,new Note("note:a2",d2,d2+1000,CONTACT,"物业值班室","提交沟通","工单 W-102"));
            Entry aAgain=new Entry(null,new Note("note:a3",d3,d3+1000,AGAIN,"主卧北墙","再次出现连续闷响","仍被惊醒"));

            // 不相关事项 B
            Entry bIncident=new Entry(null,new Note("note:b1",d1+5000,d1+6000,INCIDENT,"临街书房","低频嗡声","工单 H-999"));
            Entry bClip=new Entry(new Store.Clip(fB.toFile(),d2+3600_000L,20_000L,"设备低频","临街书房",1,
                Collections.singletonList(new Signal.Event(2000,5000,51)),
                Collections.emptyList(),"s"),null);

            Map<String,String> matters=new HashMap<>();
            matters.put(aIncident.key(),"夜间撞击");
            matters.put(aClip.key(),"夜间撞击");
            matters.put(aContact.key(),"夜间撞击");
            matters.put(aAgain.key(),"夜间撞击");
            matters.put(bIncident.key(),"临街低频");
            matters.put(bClip.key(),"临街低频");

            List<Entry> all=Arrays.asList(bClip,aAgain,aContact,bIncident,aClip,aIncident);
            List<Entry> onlyA=CasePack.filter(all,matters,new CasePack.Filter(0,0,true,"夜间撞击"));
            assertEquals(4,onlyA.size());

            // 仅近两天范围筛选
            List<Entry> recentA=CasePack.filter(all,matters,new CasePack.Filter(d2-1000,0,false,"夜间撞击"));
            assertEquals(2,recentA.size());
            assertEquals("note:a2",recentA.get(0).key());
            assertEquals("note:a3",recentA.get(1).key());

            // 在所有 3 种模式下关闭地点披露，核对无事项 B、无工单 H-999、无地点泄露
            String draftNoLoc=Drafts.compose(1,onlyA,false);
            assertFalse(draftNoLoc.contains("主卧北墙"));
            assertFalse(draftNoLoc.contains("物业值班室"));
            assertFalse(draftNoLoc.contains("临街书房"));
            assertFalse(draftNoLoc.contains("H-999"));

            for (CasePack.ExportMode mode:CasePack.ExportMode.values()) {
                ByteArrayOutputStream zipOut=new ByteArrayOutputStream();
                try (ZipOutputStream zip=new ZipOutputStream(zipOut)) {
                    CasePack.pack(zip,onlyA,matters,mode,false,draftNoLoc,verifyingChecker(digests));
                }
                Map<String,byte[]> entries=unzip(zipOut.toByteArray());
                for (Map.Entry<String,byte[]> e:entries.entrySet()) {
                    assertFalse("ZIP 文件名不得含未选事项: "+e.getKey(),e.getKey().contains("matter-b"));
                    if (e.getKey().endsWith(".txt") || e.getKey().endsWith(".html")) {
                        String text=new String(e.getValue(),UTF_8);
                        assertFalse(mode+" "+e.getKey()+" 不得混入事项 B",text.contains("临街低频"));
                        assertFalse(mode+" "+e.getKey()+" 不得混入工单 H-999",text.contains("H-999"));
                        assertFalse(mode+" "+e.getKey()+" 不得混入未选原片",text.contains("matter-b"));
                        assertFalse(mode+" "+e.getKey()+" 关闭地点后不得混入主卧北墙",text.contains("主卧北墙"));
                        assertFalse(mode+" "+e.getKey()+" 关闭地点后不得混入物业值班室",text.contains("物业值班室"));
                        assertFalse(mode+" "+e.getKey()+" 关闭地点后不得混入临街书房",text.contains("临街书房"));
                    }
                }
            }
        } finally {
            try (var stream=Files.walk(dir)) {
                stream.sorted(Comparator.reverseOrder()).forEach(p->{ try { Files.deleteIfExists(p); } catch (IOException ignored) {} });
            }
        }
    }

    @Test public void separatesConfirmedCountsFromAutoCandidatesAndChainsChronology() {
        long t1=localTime(2026,12,28,23,0,0);
        long t2=localTime(2026,12,28,23,10,0);
        long t3=localTime(2026,12,29,9,30,0);
        long t4=localTime(2026,12,29,23,20,0);
        List<Entry> entries=Arrays.asList(
            new Entry(null,new Note("note:4",t4,t4,AGAIN,"卧室","再次听到","惊醒")),
            new Entry(null,new Note("note:3",t3,t3,CONTACT,"物业","协调沟通","工单 01")),
            new Entry(new Store.Clip(new File("c.wav"),t2,40_000L,"脚步与撞击","卧室",1,
                Arrays.asList(new Signal.Event(1000,2000,60),new Signal.Event(5000,6000,61),
                    new Signal.Event(9000,10000,62)),
                Collections.singletonList(15_000L),"s"),null),
            new Entry(null,new Note("note:1",t1,t1,INCIDENT,"卧室","首次撞击","醒来"))
        );
        CasePack.Counts counts=CasePack.summarize(entries);
        assertEquals(3,counts.confirmedEvents()); // 1 incident + 1 again + 1 manual mark
        assertEquals(1,counts.manualMarks());
        assertEquals(3,counts.deviceCandidates());
        assertEquals(1,counts.contactNotes());
        assertEquals(1,counts.audioClips());
        assertEquals(0,counts.videoClips());

        String timeline=CasePack.timelineText(entries,Collections.emptyMap(),true);
        int i1=timeline.indexOf("[发生]");
        int i2=timeline.indexOf("[录音]");
        int i3=timeline.indexOf("[沟通/答复]");
        int i4=timeline.indexOf("[再次发生]");
        assertTrue(i1>=0 && i1<i2 && i2<i3 && i3<i4);
        assertTrue(timeline.contains("个人确认记录：3 项"));
        assertTrue(timeline.contains("设备自动候选：3 处（仅供定位参考，不能视为扰民次数）"));
        assertFalse(timeline.contains("扰民 3 次"));
    }

    @Test public void threeExportModesProduceAccurateDisclosuresAndValidKeyExcerpts() throws Exception {
        Path dir=Files.createTempDirectory("zt-case-modes");
        try {
            byte[] pcm=patternPcm(60_000,5);
            Path f=writeWav(dir,"night.wav",pcm);
            String origHash=sha256(f);
            Map<String,String> digests=Collections.singletonMap("night.wav",origHash);

            long t=localTime(2026,12,29,23,0,0);
            // 两个相邻手动标记（12s 和 20s）应合并为 [2000, 30000]，第三个在 50s -> [40000, 60000]
            Store.Clip clip=new Store.Clip(f.toFile(),t,60_000L,"脚步与撞击","主卧",1,
                Collections.singletonList(new Signal.Event(1000,2000,60)),
                Arrays.asList(12_000L,20_000L,50_000L),"s");
            Store.Clip video=new Store.Clip(dir.resolve("clip.mp4").toFile(),t+120_000L,8000L,"生活噪音","阳台",1,
                Collections.emptyList(),Collections.emptyList(),"s");
            List<Entry> selected=Arrays.asList(new Entry(clip,null),new Entry(video,null));

            // 1. TIMELINE_ONLY：无媒体、无校验清单
            CasePack.ExportPreview p1=CasePack.preview(selected,CasePack.ExportMode.TIMELINE_ONLY,false);
            assertEquals(3,p1.files().size());
            assertEquals(0,p1.estimatedBytes());
            assertTrue(p1.locations().isEmpty());
            ByteArrayOutputStream z1=new ByteArrayOutputStream();
            try (ZipOutputStream zip=new ZipOutputStream(z1)) {
                CasePack.pack(zip,selected,Collections.emptyMap(),CasePack.ExportMode.TIMELINE_ONLY,false,"草稿",verifyingChecker(digests));
            }
            Map<String,byte[]> e1=unzip(z1.toByteArray());
            assertEquals(3,e1.size());
            assertFalse(e1.containsKey("SHA256SUMS.txt"));

            // 2. KEY_EXCERPTS：重叠标记合并为 2 段只读副本，视频原片仅提醒不附带
            CasePack.ExportPreview p2=CasePack.preview(selected,CasePack.ExportMode.KEY_EXCERPTS,true);
            assertEquals(2,p2.excerptCount());
            assertEquals(Arrays.asList("主卧","阳台"),p2.locations());
            assertTrue(p2.warnings().stream().anyMatch(w->w.contains("clip.mp4")));

            List<Entry> wavOnly=Collections.singletonList(new Entry(clip,null));
            ByteArrayOutputStream z2=new ByteArrayOutputStream();
            try (ZipOutputStream zip=new ZipOutputStream(z2)) {
                CasePack.pack(zip,wavOnly,Collections.emptyMap(),CasePack.ExportMode.KEY_EXCERPTS,true,"草稿",verifyingChecker(digests));
            }
            Map<String,byte[]> e2=unzip(z2.toByteArray());
            assertEquals(6,e2.size()); // 3 docs + 2 excerpts + SHA256SUMS.txt
            byte[] ex1=e2.get("excerpts/night_2000-30000.wav");
            byte[] ex2=e2.get("excerpts/night_40000-60000.wav");
            assertNotNull(ex1);
            assertNotNull(ex2);
            assertArrayEquals(Arrays.copyOfRange(pcm,2000*96,30000*96),Arrays.copyOfRange(ex1,44,ex1.length));
            assertArrayEquals(Arrays.copyOfRange(pcm,40000*96,60000*96),Arrays.copyOfRange(ex2,44,ex2.length));
            String idx2=new String(e2.get("材料目录.txt"),UTF_8);
            assertTrue(idx2.contains("源偏移 2000–30000 ms"));
            assertTrue(idx2.contains("重点片段副本"));
            assertTrue(idx2.contains(origHash));

            // 3. FULL_ORIGINALS：逐字节等于完整原片
            ByteArrayOutputStream z3=new ByteArrayOutputStream();
            try (ZipOutputStream zip=new ZipOutputStream(z3)) {
                CasePack.pack(zip,wavOnly,Collections.emptyMap(),CasePack.ExportMode.FULL_ORIGINALS,true,"草稿",verifyingChecker(digests));
            }
            Map<String,byte[]> e3=unzip(z3.toByteArray());
            assertArrayEquals(Files.readAllBytes(f),e3.get("originals/night.wav"));
            assertTrue(new String(e3.get("SHA256SUMS.txt"),UTF_8).contains(origHash+"  originals/night.wav"));

            // 原片 SHA-256 严格不变
            assertEquals(origHash,sha256(f));
        } finally {
            try (var stream=Files.walk(dir)) {
                stream.sorted(Comparator.reverseOrder()).forEach(p->{ try { Files.deleteIfExists(p); } catch (IOException ignored) {} });
            }
        }
    }

    @Test public void abortsExportOnChecksumMismatchAndPreservesOriginals() throws Exception {
        Path dir=Files.createTempDirectory("zt-case-mismatch");
        try {
            byte[] pcm=patternPcm(20_000,3);
            Path f=writeWav(dir,"guard.wav",pcm);
            String before=sha256(f);
            Store.Clip clip=new Store.Clip(f.toFile(),1000L,20_000L,"设备低频","卧室",1,
                Collections.emptyList(),Collections.singletonList(10_000L),"s");
            List<Entry> selected=Collections.singletonList(new Entry(clip,null));
            Map<String,String> bad=Collections.singletonMap("guard.wav","0000000000000000000000000000000000000000000000000000000000000000");

            for (CasePack.ExportMode mode:Arrays.asList(CasePack.ExportMode.KEY_EXCERPTS,CasePack.ExportMode.FULL_ORIGINALS)) {
                try {
                    try (ZipOutputStream zip=new ZipOutputStream(new ByteArrayOutputStream())) {
                        CasePack.pack(zip,selected,Collections.emptyMap(),mode,true,"草稿",verifyingChecker(bad));
                    }
                    fail(mode+" 校验失败时必须中止导出");
                } catch (IOException expected) {
                    assertTrue(expected.getMessage().contains("不一致"));
                }
            }
            assertTrue(Files.exists(f));
            assertEquals(before,sha256(f));
        } finally {
            try (var stream=Files.walk(dir)) {
                stream.sorted(Comparator.reverseOrder()).forEach(p->{ try { Files.deleteIfExists(p); } catch (IOException ignored) {} });
            }
        }
    }
}
