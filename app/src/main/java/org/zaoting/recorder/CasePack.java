package org.zaoting.recorder;

import java.io.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.zaoting.recorder.Journal.Entry;

/** Pure Java multi-night filtering, timeline summary, and minimum-disclosure 3-tier export engine. */
final class CasePack {
    enum ExportMode {
        TIMELINE_ONLY("仅时间线"),
        KEY_EXCERPTS("附重点片段"),
        FULL_ORIGINALS("附完整原片");
        final String label;
        ExportMode(String label) { this.label=label; }
    }

    record Filter(long fromMs,long toMs,boolean manualMarksOnly,String matter) {}

    record Counts(int confirmedEvents,int manualMarks,int deviceCandidates,
                  int incidentNotes,int contactNotes,int recurrenceNotes,
                  int audioClips,int videoClips) {}

    record ExcerptSpec(Store.Clip clip,long fromMs,long toMs,List<Long> markOffsets,String entryName) {
        long lengthMs() { return toMs-fromMs; }
        long estimatedBytes() { return WaveFile.HEADER+lengthMs()*WaveFile.BYTES_MS; }
    }

    record ExportPreview(ExportMode mode,List<String> files,long estimatedBytes,
                         List<String> locations,int noteCount,int excerptCount,
                         int originalCount,List<String> warnings) {}

    @FunctionalInterface
    interface DigestCheck {
        String verify(Store.Clip clip,OutputStream copy) throws Exception;
    }

    static List<Entry> filter(List<Entry> all,Map<String,String> matters,Filter f) {
        List<Entry> out=new ArrayList<>();
        if (all==null) return out;
        String wantedMatter=f!=null && f.matter()!=null?f.matter().trim():"";
        for (Entry e:all) {
            if (e==null) continue;
            if (f!=null) {
                if (f.fromMs()>0 && e.time()<f.fromMs()) continue;
                if (f.toMs()>0 && e.time()>f.toMs()) continue;
                if (!wantedMatter.isEmpty()) {
                    String m=matters==null?"":matters.getOrDefault(e.key(),"");
                    if (!wantedMatter.equals(m)) continue;
                }
                if (f.manualMarksOnly() && e.clip()!=null && e.clip().marks().isEmpty()) continue;
            }
            out.add(e);
        }
        out.sort(Comparator.comparingLong(Entry::time));
        return out;
    }

    static Counts summarize(List<Entry> selected) {
        int manualMarks=0,deviceCandidates=0,incident=0,contact=0,recurrence=0,audio=0,video=0;
        if (selected!=null) for (Entry e:selected) {
            if (e.clip()!=null) {
                Store.Clip c=e.clip();
                if (c.audio()) audio++;
                else video++;
                manualMarks+=c.marks().size();
                deviceCandidates+=c.events().size();
            } else if (e.note()!=null) {
                String k=e.note().kind();
                if (Journal.CONTACT.equals(k)) contact++;
                else if (Journal.AGAIN.equals(k)) recurrence++;
                else incident++;
            }
        }
        return new Counts(incident+recurrence+manualMarks,manualMarks,deviceCandidates,
            incident,contact,recurrence,audio,video);
    }

    static List<ExcerptSpec> planExcerpts(List<Entry> selected) {
        List<ExcerptSpec> specs=new ArrayList<>();
        if (selected==null) return specs;
        for (Entry e:selected) {
            Store.Clip c=e.clip();
            if (c==null || !c.audio() || c.marks().isEmpty() || c.length()<=0) continue;
            List<Long> sorted=new ArrayList<>(c.marks());
            Collections.sort(sorted);
            List<long[]> windows=new ArrayList<>();
            List<List<Long>> groupedMarks=new ArrayList<>();
            for (long m:sorted) {
                if (m<0 || m>c.length()) continue;
                long left=Math.max(0,m-10_000L);
                long right=Math.min(c.length(),m+10_000L);
                if (right<=left) continue;
                if (!windows.isEmpty() && left<=windows.get(windows.size()-1)[1]) {
                    long[] prev=windows.get(windows.size()-1);
                    prev[1]=Math.max(prev[1],right);
                    groupedMarks.get(groupedMarks.size()-1).add(m);
                } else {
                    windows.add(new long[]{left,right});
                    List<Long> g=new ArrayList<>();
                    g.add(m);
                    groupedMarks.add(g);
                }
            }
            String base=stripExt(c.file().getName());
            for (int i=0;i<windows.size();i++) {
                long from=windows.get(i)[0],to=windows.get(i)[1];
                String entryName="excerpts/"+base+"_"+from+"-"+to+".wav";
                specs.add(new ExcerptSpec(c,from,to,Collections.unmodifiableList(groupedMarks.get(i)),entryName));
            }
        }
        return specs;
    }

    static ExportPreview preview(List<Entry> selected,ExportMode mode,boolean includeLocation) {
        List<String> files=new ArrayList<>(Arrays.asList("沟通草稿.txt","材料目录.txt","打印版.html"));
        List<String> warnings=new ArrayList<>();
        TreeSet<String> locs=new TreeSet<>();
        long bytes=0;
        int noteCount=0,excerptCount=0,originalCount=0;
        if (selected!=null) for (Entry e:selected) {
            if (e.note()!=null) {
                noteCount++;
                if (includeLocation && !e.note().where().isEmpty()) locs.add(e.note().where());
            } else if (e.clip()!=null) {
                if (includeLocation && !e.clip().place().isEmpty()) locs.add(e.clip().place());
            }
        }
        if (mode==ExportMode.KEY_EXCERPTS) {
            List<ExcerptSpec> excerpts=planExcerpts(selected);
            Set<String> covered=new HashSet<>();
            for (ExcerptSpec ex:excerpts) {
                files.add(ex.entryName());
                bytes+=ex.estimatedBytes();
                covered.add(ex.clip().file().getName());
                excerptCount++;
            }
            if (!excerpts.isEmpty()) files.add("SHA256SUMS.txt");
            if (selected!=null) for (Entry e:selected) {
                Store.Clip c=e.clip();
                if (c!=null && !covered.contains(c.file().getName())) {
                    if (!c.audio()) warnings.add(c.file().getName()+"（视频原片）：重点片段模式仅列入时间线，如需视频请选择「附完整原片」");
                    else warnings.add(c.file().getName()+"（无手动标记）：重点片段模式仅列入时间线，不自动附带声音");
                }
            }
        } else if (mode==ExportMode.FULL_ORIGINALS) {
            if (selected!=null) for (Entry e:selected) {
                Store.Clip c=e.clip();
                if (c!=null) {
                    files.add("originals/"+c.file().getName());
                    bytes+=Math.max(0,c.file().length());
                    originalCount++;
                }
            }
            if (originalCount>0) files.add("SHA256SUMS.txt");
            warnings.add("完整原片 ZIP 未加密，包含所选文件的全部原始声音或画面，请按需最小化分享。");
        }
        if (!includeLocation) warnings.add("已关闭地点备注披露；如正文或手记文字中自行写有地址，请提交前核对。");
        return new ExportPreview(mode,files,bytes,new ArrayList<>(locs),noteCount,excerptCount,originalCount,warnings);
    }

    static String timelineText(List<Entry> selected,Map<String,String> matters,boolean includeLocation) {
        if (selected==null || selected.isEmpty()) return "暂无符合条件的记录";
        List<Entry> ordered=new ArrayList<>(selected);
        ordered.sort(Comparator.comparingLong(Entry::time));
        Counts counts=summarize(ordered);

        String commonMatter=singleMatter(ordered,matters);
        long first=ordered.get(0).time(),last=ordered.get(ordered.size()-1).time();
        StringBuilder out=new StringBuilder("多晚记录时间线（本机整理）\n");
        if (!commonMatter.isEmpty()) out.append("事项：").append(commonMatter).append('\n');
        out.append("时间范围：").append(Store.stamp(first).substring(0,10))
            .append(" 至 ").append(Store.stamp(last).substring(0,10))
            .append('\n')
            .append("个人确认记录：").append(counts.confirmedEvents()).append(" 项")
            .append("（发生补记 ").append(counts.incidentNotes())
            .append(" · 再次发生 ").append(counts.recurrenceNotes())
            .append(" · 手动标记 ").append(counts.manualMarks()).append("）\n")
            .append("沟通/答复手记：").append(counts.contactNotes()).append(" 条\n")
            .append("所选原片：录音 ").append(counts.audioClips()).append(" 段 · 视频 ").append(counts.videoClips()).append(" 段\n")
            .append("设备自动候选：").append(counts.deviceCandidates()).append(" 处（仅供定位参考，不能视为扰民次数）\n");

        int n=0;
        for (Entry e:ordered) {
            out.append("\n〔").append(++n).append("〕").append(Store.stamp(e.time())).append("  ");
            if (e.note()!=null) {
                Journal.Note note=e.note();
                String tag=Journal.CONTACT.equals(note.kind())?"[沟通/答复]":Journal.AGAIN.equals(note.kind())?"[再次发生]":"[发生]";
                out.append(tag).append(' ');
                if (includeLocation && !note.where().isEmpty()) out.append(note.where()).append(" · ");
                out.append(note.detail());
                if (!note.result().isEmpty()) out.append("\n    答复/影响：").append(note.result());
            } else {
                Store.Clip c=e.clip();
                out.append(c.audio()?"[录音] ":"[视频] ").append(c.type())
                    .append(" · ").append(Store.duration(c.length()));
                if (includeLocation && !c.place().isEmpty()) out.append(" · ").append(c.place());
                out.append(" · 手动 ").append(c.marks().size()).append(" 处 / 自动候选 ").append(c.events().size()).append(" 处");
            }
        }
        return out.toString();
    }

    static void pack(ZipOutputStream zip,List<Entry> selected,Map<String,String> matters,
                     ExportMode mode,boolean includeLocation,String draft,DigestCheck checker) throws Exception {
        zip.setLevel(Deflater.NO_COMPRESSION);
        List<Entry> ordered=new ArrayList<>(selected==null?Collections.emptyList():selected);
        ordered.sort(Comparator.comparingLong(Entry::time));
        Counts counts=summarize(ordered);

        // Pre-verify involved originals before writing any excerpt entry so mismatch aborts cleanly.
        List<ExcerptSpec> excerpts=mode==ExportMode.KEY_EXCERPTS?planExcerpts(ordered):Collections.emptyList();
        Map<String,String> sourceDigests=new LinkedHashMap<>();
        if (mode==ExportMode.KEY_EXCERPTS) {
            for (ExcerptSpec ex:excerpts) {
                String name=ex.clip().file().getName();
                if (!sourceDigests.containsKey(name)) {
                    sourceDigests.put(name,checker.verify(ex.clip(),null));
                }
            }
        }

        StringBuilder sums=new StringBuilder();
        if (mode==ExportMode.KEY_EXCERPTS) {
            for (ExcerptSpec ex:excerpts) {
                zip.putNextEntry(new ZipEntry(ex.entryName()));
                MessageDigest md=MessageDigest.getInstance("SHA-256");
                DigestOutputStream hashing=new DigestOutputStream(zip,md);
                WaveFile.slice(ex.clip().file(),new Exports.Range(ex.fromMs(),ex.toMs()),hashing);
                hashing.flush();
                zip.closeEntry();
                sums.append(hex(md.digest())).append("  ").append(ex.entryName()).append('\n');
            }
        } else if (mode==ExportMode.FULL_ORIGINALS) {
            for (Entry e:ordered) {
                Store.Clip c=e.clip();
                if (c==null) continue;
                String path="originals/"+c.file().getName();
                zip.putNextEntry(new ZipEntry(path));
                String hash=checker.verify(c,zip);
                zip.closeEntry();
                sourceDigests.put(c.file().getName(),hash);
                sums.append(hash).append("  ").append(path).append('\n');
            }
        }

        StringBuilder index=new StringBuilder("材料目录  |  噪停记录\n");
        index.append("导出模式：").append(mode.label)
            .append("  ·  地点备注：").append(includeLocation?"按勾选包含":"已省略（最小化披露）")
            .append("\n生成时间：").append(Store.stamp(System.currentTimeMillis()))
            .append("  ").append(TimeZone.getDefault().getID()).append('\n');
        String commonMatter=singleMatter(ordered,matters);
        if (!commonMatter.isEmpty()) index.append("所属事项：").append(commonMatter).append('\n');
        index.append("分列统计：个人确认记录 ").append(counts.confirmedEvents()).append(" 项（发生 ").append(counts.incidentNotes())
            .append(" / 再次发生 ").append(counts.recurrenceNotes())
            .append(" / 手动标记 ").append(counts.manualMarks()).append("） · 沟通手记 ").append(counts.contactNotes())
            .append(" 条 · 设备自动候选 ").append(counts.deviceCandidates()).append(" 处（仅供定位，不能视为扰民次数）\n")
            .append("说明：原片来自应用录制，设备时钟、分类、手记未经第三方核验。SHA-256 仅核对文件字节，不证明时间、地点或内容真实。\n");

        Map<String,List<ExcerptSpec>> excerptsByClip=new HashMap<>();
        for (ExcerptSpec ex:excerpts) {
            excerptsByClip.computeIfAbsent(ex.clip().file().getName(),k->new ArrayList<>()).add(ex);
        }

        int n=0;
        for (Entry e:ordered) {
            index.append("\n〔").append(++n).append("〕").append(Store.stamp(e.time())).append('\n');
            Store.Clip c=e.clip();
            if (c==null) {
                Journal.Note note=e.note();
                index.append("个人手记（本人陈述） · ").append(note.kind())
                    .append(" · 最后保存 ").append(Store.stamp(note.saved())).append('\n');
                if (includeLocation && !note.where().isEmpty()) index.append(note.where()).append(" · ");
                index.append(note.detail());
                if (!note.result().isEmpty()) index.append('\n').append(note.result());
                index.append('\n');
            } else {
                String name=c.file().getName();
                index.append(name).append(" · 第 ").append(c.part()).append(" 段 · ")
                    .append(c.length()).append(" ms · ").append(c.type());
                if (includeLocation && !c.place().isEmpty()) index.append(" · 地点备注 ").append(c.place());
                index.append("\n手动标记 ").append(c.marks().size()).append(" 处 · 设备自动候选 ").append(c.events().size()).append(" 处");
                if (mode==ExportMode.TIMELINE_ONLY) {
                    index.append("\n附件状态：仅时间线模式，未附媒体文件\n");
                } else if (mode==ExportMode.KEY_EXCERPTS) {
                    List<ExcerptSpec> list=excerptsByClip.get(name);
                    if (list==null || list.isEmpty()) {
                        index.append("\n附件状态：未附媒体文件（仅列入时间线）\n");
                    } else {
                        String srcHash=sourceDigests.getOrDefault(name,"");
                        index.append("\n源 SHA-256：").append(srcHash);
                        for (ExcerptSpec ex:list) {
                            index.append("\n重点片段副本：").append(ex.entryName())
                                .append(" · 源偏移 ").append(ex.fromMs()).append("–").append(ex.toMs()).append(" ms")
                                .append("（").append(ex.lengthMs()).append(" ms，由原片只读裁切，非完整原片）");
                        }
                        index.append('\n');
                    }
                } else {
                    String srcHash=sourceDigests.getOrDefault(name,"");
                    index.append("\n附件：originals/").append(name)
                        .append(" · ").append(c.file().length()).append(" 字节")
                        .append("\nSHA-256：").append(srcHash)
                        .append("\n手动标记（毫秒偏移） ").append(c.marks()).append('\n');
                }
            }
            index.append("拟说明的事实及对应时段 ____________________\n");
        }
        index.append("\n另附材料及来源 __________   提交人签名 __________   提交日期 __________\n");

        writeText(zip,"材料目录.txt",index.toString());
        writeText(zip,"沟通草稿.txt",draft==null?"":draft);
        writeText(zip,"打印版.html",Evidence.printable(draft==null?"":draft,index.toString()));
        if (sums.length()>0) writeText(zip,"SHA256SUMS.txt",sums.toString());
    }

    private static String singleMatter(List<Entry> entries,Map<String,String> matters) {
        if (matters==null || entries.isEmpty()) return "";
        String first=null;
        for (Entry e:entries) {
            String m=matters.getOrDefault(e.key(),"");
            if (m.isEmpty()) return "";
            if (first==null) first=m;
            else if (!first.equals(m)) return "";
        }
        return first==null?"":first;
    }

    private static String stripExt(String name) {
        int dot=name.lastIndexOf('.');
        return dot>0?name.substring(0,dot):name;
    }

    private static String hex(byte[] digest) {
        StringBuilder out=new StringBuilder(digest.length*2);
        for (byte b:digest) out.append(String.format(Locale.ROOT,"%02x",b&255));
        return out.toString();
    }

    private static void writeText(ZipOutputStream zip,String path,String text) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(text.getBytes(UTF_8));
        zip.closeEntry();
    }
}
