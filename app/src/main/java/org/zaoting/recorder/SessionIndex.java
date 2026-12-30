package org.zaoting.recorder;

import java.util.*;

/** Pure Java index for locating times, prioritizing manual markers, stepping across segments, and planning exports. */
final class SessionIndex {
    static final long CONTIGUOUS_TOLERANCE_MS=40L;
    private static final long HOUR_MS=3600_000L;
    private static final long MINUTE_MS=60_000L;

    enum HourState { SAVED, QUIET, INTERRUPTED, UNKNOWN }
    enum AnchorKind { MANUAL, AUTO }
    enum LocateStatus { EXACT_HIT, NOT_SAVED, MISSING_FILE, INTERRUPTED, UNKNOWN, OUT_OF_SESSION }

    record Segment(int index,Store.Clip clip,long sessionOffsetMs,long sessionEndMs,long prevGapMs,long nextGapMs) {
        boolean hasPrevContiguous() { return index>0 && prevGapMs>=0 && prevGapMs<=CONTIGUOUS_TOLERANCE_MS; }
        boolean hasNextContiguous() { return nextGapMs>=0 && nextGapMs<=CONTIGUOUS_TOLERANCE_MS; }
    }

    record HourRow(int index,long slotBeginMs,long slotEndMs,long wallBeginMs,long wallEndMs,
                   long capturedMs,long savedMs,int automatic,int manual,double peakDb,
                   HourState state,String label,String detail,List<Segment> segments,int missingCount) {}

    record Anchor(AnchorKind kind,int segmentIndex,Store.Clip clip,long clipOffsetMs,
                  long sessionOffsetMs,long endClipOffsetMs,double peakDb,long wallTimeMs) {}

    record LocateResult(LocateStatus status,long targetWallMs,long targetOffsetMs,
                        Segment hitSegment,long hitClipOffsetMs,Anchor hitAnchor,
                        Segment nearestSegment,long nearestDistanceMs,String message) {}

    record SeekTarget(int segmentIndex,long clipOffsetMs,boolean crossedSegment,long blockedGapMs,String notice) {}

    record SpanSlice(Store.Clip clip,long clipFromMs,long clipToMs,long sessionFromMs,long sessionToMs) {
        long lengthMs() { return clipToMs-clipFromMs; }
    }

    record SpanGap(long sessionFromMs,long sessionToMs) {
        long durationMs() { return sessionToMs-sessionFromMs; }
    }

    record SpanPlan(long requestedFromMs,long requestedToMs,List<SpanSlice> slices,List<SpanGap> gaps) {
        boolean isEmpty() { return slices.isEmpty(); }
        boolean hasGaps() { return !gaps.isEmpty(); }
        long exportedMs() {
            long sum=0;
            for (SpanSlice s:slices) sum+=s.lengthMs();
            return sum;
        }
        long gapMs() {
            long sum=0;
            for (SpanGap g:gaps) sum+=g.durationMs();
            return sum;
        }
        List<List<SpanSlice>> contiguousRuns() {
            List<List<SpanSlice>> runs=new ArrayList<>();
            List<SpanSlice> current=null;
            SpanSlice prev=null;
            for (SpanSlice s:slices) {
                if (current==null || (prev!=null && s.sessionFromMs()-prev.sessionToMs()>CONTIGUOUS_TOLERANCE_MS)) {
                    current=new ArrayList<>();
                    runs.add(current);
                }
                current.add(s);
                prev=s;
            }
            return runs;
        }
        String manifest(ListenSession session,Map<String,String> sourceDigests) {
            StringBuilder out=new StringBuilder("跨段音频导出说明  |  噪停记录\n");
            out.append("会话 ").append(session.id())
                .append("  ·  开始 ").append(Store.stamp(session.startedMs()))
                .append('\n').append("请求范围 ")
                .append(Store.stamp(session.startedMs()+requestedFromMs)).append(" – ")
                .append(Store.stamp(session.startedMs()+requestedToMs))
                .append("（").append(Store.duration(requestedToMs-requestedFromMs)).append("）")
                .append("\n实际导出时长 ").append(Store.duration(exportedMs()))
                .append("（").append(exportedMs()).append(" ms）")
                .append("  ·  缺口时长 ").append(Store.duration(gapMs()))
                .append("（").append(gapMs()).append(" ms）\n")
                .append("说明：本导出为原片只读副本，不会修改源文件。副本与原片字节不同，请一并保留对应原片与 SHA-256 校验值。\n");
            List<List<SpanSlice>> runs=contiguousRuns();
            boolean singleClean=!hasGaps() && runs.size()==1;
            out.append("\n包含源文件切片\n");
            int n=0;
            for (int r=0;r<runs.size();r++) {
                String outName=singleClean?"跨段试听副本.wav":"连续片段_"+(r+1)+".wav";
                out.append("输出 ").append(outName).append('\n');
                for (SpanSlice s:runs.get(r)) {
                    Store.Clip c=s.clip();
                    String hash=sourceDigests==null?"":sourceDigests.getOrDefault(c.file().getName(),"");
                    out.append("〔").append(++n).append("〕").append(c.file().getName())
                        .append(" · 第 ").append(c.part()).append(" 段")
                        .append(" · 源偏移 ").append(s.clipFromMs()).append("–").append(s.clipToMs()).append(" ms")
                        .append("（").append(s.lengthMs()).append(" ms）")
                        .append(" · 对应会话 ").append(Store.clock(session.startedMs()+s.sessionFromMs()))
                        .append("–").append(Store.clock(session.startedMs()+s.sessionToMs()));
                    if (!hash.isEmpty()) out.append("\n    源 SHA-256 ").append(hash);
                    out.append('\n');
                }
            }
            if (hasGaps()) {
                out.append("\n缺口记录（未录制/缺失区间，导出未补造声音）\n");
                for (SpanGap g:gaps) {
                    out.append("- ").append(Store.clock(session.startedMs()+g.sessionFromMs()))
                        .append("–").append(Store.clock(session.startedMs()+g.sessionToMs()))
                        .append("（").append(g.durationMs()).append(" ms）：未录制/缺失区间，导出未补造声音\n");
                }
            }
            return out.toString();
        }
    }

    final ListenSession session;
    final List<Segment> segments;
    final List<ListenSession.PartRef> missingRefs;
    final int missingParts;
    final List<HourRow> hours;
    final List<Anchor> manualAnchors;
    final List<Anchor> autoAnchors;
    final long windowEndMs;

    private SessionIndex(ListenSession session,List<Segment> segments,List<ListenSession.PartRef> missingRefs,
                         List<HourRow> hours,List<Anchor> manualAnchors,List<Anchor> autoAnchors,long windowEndMs) {
        this.session=session;
        this.segments=Collections.unmodifiableList(segments);
        this.missingRefs=Collections.unmodifiableList(missingRefs);
        this.missingParts=missingRefs.size();
        this.hours=Collections.unmodifiableList(hours);
        this.manualAnchors=Collections.unmodifiableList(manualAnchors);
        this.autoAnchors=Collections.unmodifiableList(autoAnchors);
        this.windowEndMs=windowEndMs;
    }

    static SessionIndex build(ListenSession session,List<Store.Clip> allClips) {
        List<Store.Clip> matched=new ArrayList<>();
        String sid=session.id();
        if (sid!=null && !sid.isEmpty() && allClips!=null) {
            for (Store.Clip c:allClips) {
                if (c!=null && sid.equals(c.session())) matched.add(c);
            }
        }
        matched.sort((a,b)->{
            long oa=clipOffset(session,a),ob=clipOffset(session,b);
            int cmp=Long.compare(oa,ob);
            if (cmp!=0) return cmp;
            cmp=Integer.compare(a.part(),b.part());
            if (cmp!=0) return cmp;
            return Long.compare(a.start(),b.start());
        });

        List<Segment> segments=new ArrayList<>(matched.size());
        Set<String> presentNames=new HashSet<>();
        long latestEnd=0;
        for (int i=0;i<matched.size();i++) {
            Store.Clip c=matched.get(i);
            presentNames.add(c.file().getName());
            long offset=clipOffset(session,c);
            long end=offset+Math.max(0,c.length());
            latestEnd=Math.max(latestEnd,end);
            long prevGap=i==0?-1L:Math.max(0,offset-(clipOffset(session,matched.get(i-1))+matched.get(i-1).length()));
            long nextGap=i==matched.size()-1?-1L:Math.max(0,clipOffset(session,matched.get(i+1))-end);
            segments.add(new Segment(i,c,offset,end,prevGap,nextGap));
        }

        List<ListenSession.PartRef> missing=new ArrayList<>();
        for (ListenSession.PartRef ref:session.partRefs()) {
            if (!presentNames.contains(ref.fileName())) missing.add(ref);
        }

        List<Anchor> manual=new ArrayList<>();
        List<Anchor> auto=new ArrayList<>();
        for (Segment seg:segments) {
            Store.Clip c=seg.clip();
            for (long m:c.marks()) {
                long clamped=Math.max(0,Math.min(c.length(),m));
                long sOff=seg.sessionOffsetMs()+clamped;
                manual.add(new Anchor(AnchorKind.MANUAL,seg.index(),c,clamped,sOff,clamped,0,
                    session.startedMs()+sOff));
            }
            for (Signal.Event e:c.events()) {
                long from=Math.max(0,Math.min(c.length(),e.from()));
                long to=Math.max(from,Math.min(c.length(),e.to()));
                long sOff=seg.sessionOffsetMs()+from;
                auto.add(new Anchor(AnchorKind.AUTO,seg.index(),c,from,sOff,to,e.peak(),
                    session.startedMs()+sOff));
            }
        }
        manual.sort(Comparator.comparingLong(Anchor::sessionOffsetMs));
        auto.sort(Comparator.comparingLong(Anchor::sessionOffsetMs));

        long windowEnd=Math.max(session.plannedMs(),Math.max(session.elapsedMs(),latestEnd));
        List<HourRow> hours=buildHours(session,segments,missing,windowEnd);
        return new SessionIndex(session,segments,missing,hours,manual,auto,windowEnd);
    }

    private static long clipOffset(ListenSession session,Store.Clip c) {
        if (c.offset()>=0) return c.offset();
        return session.startedMs()>0?Math.max(0,c.start()-session.startedMs()):0;
    }

    private static long overlap(long a1,long a2,long b1,long b2) {
        return Math.max(0,Math.min(a2,b2)-Math.max(a1,b1));
    }

    private static List<HourRow> buildHours(ListenSession session,List<Segment> segments,
                                            List<ListenSession.PartRef> missing,long windowEnd) {
        if (session.startedMs()==0) return Collections.emptyList();
        long effectiveEnd=Math.max(HOUR_MS,windowEnd);
        if (windowEnd>0) effectiveEnd=windowEnd;
        int count=(int)((effectiveEnd+HOUR_MS-1)/HOUR_MS);
        List<HourRow> rows=new ArrayList<>(count);
        for (int i=0;i<count;i++) {
            long slotBegin=i*HOUR_MS;
            long slotEnd=Math.min(effectiveEnd,slotBegin+HOUR_MS);
            long slotLen=slotEnd-slotBegin;
            long wallBegin=session.startedMs()+slotBegin;
            long wallEnd=session.startedMs()+slotEnd;
            long captured=overlap(0,session.elapsedMs(),slotBegin,slotEnd);

            List<Segment> segs=new ArrayList<>();
            long saved=0;
            for (Segment seg:segments) {
                long ov=overlap(seg.sessionOffsetMs(),seg.sessionEndMs(),slotBegin,slotEnd);
                if (ov>0 || (seg.sessionOffsetMs()>=slotBegin && seg.sessionOffsetMs()<slotEnd)) {
                    segs.add(seg);
                    saved+=ov;
                }
            }
            int missingCount=0;
            for (ListenSession.PartRef ref:missing) {
                long rStart=Math.max(0,ref.offsetMs());
                long rEnd=rStart+Math.max(0,ref.lengthMs());
                if (overlap(rStart,rEnd,slotBegin,slotEnd)>0 || (rStart>=slotBegin && rStart<slotEnd)) missingCount++;
            }

            int hAuto=0,hManual=0;
            double hPeak=0;
            for (ListenSession.HourStat stat:session.periods()) {
                if (stat.beginMs()>=slotBegin && stat.beginMs()<slotEnd) {
                    hAuto=stat.automatic();
                    hManual=stat.manual();
                    hPeak=stat.peakDb();
                    break;
                }
            }

            HourState state;
            String label,detail;
            if (session.outcome()==ListenSession.Outcome.CRASHED && slotBegin>=session.elapsedMs()) {
                if (!segs.isEmpty()) {
                    state=HourState.SAVED;
                    label="已保存";
                    detail="已恢复 "+segs.size()+" 段原片，其余时段状态未知";
                } else {
                    state=HourState.UNKNOWN;
                    label="状态未知";
                    detail="状态未知 · 检查点之后无记录";
                }
            } else if (session.outcome()==ListenSession.Outcome.CRASHED && captured<slotLen) {
                if (!segs.isEmpty()) {
                    state=HourState.SAVED;
                    label="已保存";
                    detail="已保存 "+segs.size()+" 段 · 检查点止于 "+Store.clock(session.startedMs()+session.elapsedMs())+"，之后状态未知";
                } else {
                    state=HourState.UNKNOWN;
                    label="状态未知";
                    detail="状态未知 · 检查点止于 "+Store.clock(session.startedMs()+session.elapsedMs());
                }
            } else if (session.outcome()==ListenSession.Outcome.INTERRUPTED && captured==0) {
                state=HourState.INTERRUPTED;
                label="确认中断";
                detail="确认中断 · 未采集";
            } else if (session.outcome()==ListenSession.Outcome.INTERRUPTED && captured<slotLen) {
                state=HourState.INTERRUPTED;
                label="确认中断";
                detail=segs.isEmpty()?"本小时中断，无已保存片段":"本小时中断，保留中断前 "+segs.size()+" 段片段";
            } else if (session.outcome()==ListenSession.Outcome.STOPPED && captured==0) {
                state=HourState.INTERRUPTED;
                label="提前停止";
                detail="已手动停止 · 未采集";
            } else if (!segs.isEmpty() || missingCount>0) {
                state=HourState.SAVED;
                label=segs.isEmpty()?"原片缺失":"已保存";
                if (segs.isEmpty()) detail="原有 "+missingCount+" 段原片已不在本机";
                else if (missingCount>0) detail="可回放 "+segs.size()+" 段，缺失 "+missingCount+" 段";
                else detail="可回放 "+segs.size()+" 段 / "+Store.duration(saved);
            } else if (captured>0) {
                state=HourState.QUIET;
                label="正常采集未触发";
                detail=session.mode()==SoundGate.MANUAL?"手动模式未标记":"未触发保存（低读数或静音不代表采集失败）";
            } else {
                state=HourState.UNKNOWN;
                label="状态未知";
                detail="无该时段记录";
            }
            rows.add(new HourRow(i,slotBegin,slotEnd,wallBegin,wallEnd,captured,saved,hAuto,hManual,
                hPeak,state,label,detail,Collections.unmodifiableList(segs),missingCount));
        }
        return rows;
    }

    int segmentIndexOf(Store.Clip clip) {
        if (clip==null) return -1;
        String name=clip.file().getName();
        for (Segment seg:segments) if (seg.clip().file().getName().equals(name)) return seg.index();
        return -1;
    }

    long resolveApproxWallTime(int hourOfDay,int minute) {
        long start=session.startedMs();
        long end=start+windowEndMs;
        long[] days={-86_400_000L,0L,86_400_000L};
        long best=start,bestDist=Long.MAX_VALUE;
        for (long dayShift:days) {
            Calendar c=Calendar.getInstance();
            c.setTimeInMillis(start+dayShift);
            c.set(Calendar.HOUR_OF_DAY,hourOfDay);
            c.set(Calendar.MINUTE,minute);
            c.set(Calendar.SECOND,0);
            c.set(Calendar.MILLISECOND,0);
            long candidate=c.getTimeInMillis();
            if (candidate>=start && candidate<=end) return candidate;
            long dist=candidate<start?start-candidate:candidate-end;
            if (dist<bestDist) { bestDist=dist; best=candidate; }
        }
        return best;
    }

    LocateResult locateWallTime(long targetWallMs) {
        if (session.startedMs()==0) {
            return new LocateResult(LocateStatus.OUT_OF_SESSION,targetWallMs,-1,null,0,null,null,-1,"本次监听未开始采集");
        }
        long targetOffset=targetWallMs-session.startedMs();
        long rangeFrom=targetOffset;
        long rangeTo=targetOffset+MINUTE_MS;
        if (targetOffset<0 || targetOffset>=windowEndMs) {
            return new LocateResult(LocateStatus.OUT_OF_SESSION,targetWallMs,targetOffset,null,0,null,null,-1,
                "所选时刻不在本次监听时段内");
        }

        // 优先命中手动标记
        for (Anchor a:manualAnchors) {
            if (a.sessionOffsetMs()>=rangeFrom && a.sessionOffsetMs()<rangeTo) {
                Segment seg=segments.get(a.segmentIndex());
                return new LocateResult(LocateStatus.EXACT_HIT,targetWallMs,targetOffset,seg,a.clipOffsetMs(),a,
                    seg,0,"已定位到手动标记 · "+Store.clock(a.wallTimeMs()));
            }
        }
        // 其次命中自动候选
        for (Anchor a:autoAnchors) {
            if (a.sessionOffsetMs()>=rangeFrom && a.sessionOffsetMs()<rangeTo) {
                Segment seg=segments.get(a.segmentIndex());
                return new LocateResult(LocateStatus.EXACT_HIT,targetWallMs,targetOffset,seg,a.clipOffsetMs(),a,
                    seg,0,"已定位到自动候选 · "+Store.clock(a.wallTimeMs()));
            }
        }
        // 再次命中覆盖该分钟的已保存原片
        for (Segment seg:segments) {
            if (overlap(seg.sessionOffsetMs(),seg.sessionEndMs(),rangeFrom,rangeTo)>0) {
                long clipOff=Math.min(seg.clip().length(),Math.max(0,targetOffset-seg.sessionOffsetMs()));
                return new LocateResult(LocateStatus.EXACT_HIT,targetWallMs,targetOffset,seg,clipOff,null,
                    seg,0,"已定位到第 "+seg.clip().part()+" 段 · "+Store.clock(targetWallMs));
            }
        }
        // 检查是否原有分段已缺失
        for (ListenSession.PartRef ref:missingRefs) {
            long rStart=Math.max(0,ref.offsetMs());
            long rEnd=rStart+Math.max(0,ref.lengthMs());
            if (overlap(rStart,rEnd,rangeFrom,rangeTo)>0) {
                return new LocateResult(LocateStatus.MISSING_FILE,targetWallMs,targetOffset,null,0,null,null,-1,
                    "该时段曾保存第 "+ref.part()+" 段，但原片已不在本机");
            }
        }
        // 超出已确认采集时长
        if (targetOffset>=session.elapsedMs()) {
            if (session.outcome()==ListenSession.Outcome.CRASHED) {
                return new LocateResult(LocateStatus.UNKNOWN,targetWallMs,targetOffset,null,0,null,null,-1,
                    "该时段位于异常中断检查点之后，状态未知");
            }
            if (session.outcome()==ListenSession.Outcome.INTERRUPTED || session.outcome()==ListenSession.Outcome.STOPPED) {
                return new LocateResult(LocateStatus.INTERRUPTED,targetWallMs,targetOffset,null,0,null,null,-1,
                    "该时段监听已中断或已提前停止，未采集");
            }
        }

        // 正常采集但未保存：不自动播放附近片段，仅附最近片段距离供用户决定
        Segment nearest=null;
        long nearestDist=Long.MAX_VALUE;
        for (Segment seg:segments) {
            long dist;
            if (targetOffset<seg.sessionOffsetMs()) dist=seg.sessionOffsetMs()-targetOffset;
            else if (targetOffset>=seg.sessionEndMs()) dist=targetOffset-seg.sessionEndMs();
            else dist=0;
            if (dist<nearestDist) { nearestDist=dist; nearest=seg; }
        }
        String msg="该时段未保存录音";
        if (nearest!=null) msg+="，最近已保存片段在 "+Store.clock(nearest.clip().start())+"（相距 "+Store.duration(nearestDist)+"）";
        return new LocateResult(LocateStatus.NOT_SAVED,targetWallMs,targetOffset,null,0,null,
            nearest,nearest==null?-1:nearestDist,msg);
    }

    LocateResult locateHour(int hourIndex) {
        if (hourIndex<0 || hourIndex>=hours.size()) {
            return new LocateResult(LocateStatus.OUT_OF_SESSION,0,-1,null,0,null,null,-1,"无效的小时段");
        }
        HourRow row=hours.get(hourIndex);
        if (!row.segments().isEmpty()) {
            for (Anchor a:manualAnchors) {
                if (a.sessionOffsetMs()>=row.slotBeginMs() && a.sessionOffsetMs()<row.slotEndMs()) {
                    Segment seg=segments.get(a.segmentIndex());
                    return new LocateResult(LocateStatus.EXACT_HIT,a.wallTimeMs(),a.sessionOffsetMs(),
                        seg,a.clipOffsetMs(),a,seg,0,"已定位到本小时手动标记");
                }
            }
            for (Anchor a:autoAnchors) {
                if (a.sessionOffsetMs()>=row.slotBeginMs() && a.sessionOffsetMs()<row.slotEndMs()) {
                    Segment seg=segments.get(a.segmentIndex());
                    return new LocateResult(LocateStatus.EXACT_HIT,a.wallTimeMs(),a.sessionOffsetMs(),
                        seg,a.clipOffsetMs(),a,seg,0,"已定位到本小时自动候选");
                }
            }
            Segment first=row.segments().get(0);
            long clipOff=Math.max(0,Math.min(first.clip().length(),row.slotBeginMs()-first.sessionOffsetMs()));
            return new LocateResult(LocateStatus.EXACT_HIT,session.startedMs()+first.sessionOffsetMs()+clipOff,
                first.sessionOffsetMs()+clipOff,first,clipOff,null,first,0,"已定位到第 "+first.clip().part()+" 段");
        }
        if (row.missingCount()>0) {
            return new LocateResult(LocateStatus.MISSING_FILE,row.wallBeginMs(),row.slotBeginMs(),null,0,null,null,-1,
                "本小时原有 "+row.missingCount()+" 段原片已不在本机");
        }
        if (row.state()==HourState.UNKNOWN) {
            return new LocateResult(LocateStatus.UNKNOWN,row.wallBeginMs(),row.slotBeginMs(),null,0,null,null,-1,
                row.detail());
        }
        if (row.state()==HourState.INTERRUPTED) {
            return new LocateResult(LocateStatus.INTERRUPTED,row.wallBeginMs(),row.slotBeginMs(),null,0,null,null,-1,
                row.detail());
        }
        return new LocateResult(LocateStatus.NOT_SAVED,row.wallBeginMs(),row.slotBeginMs(),null,0,null,null,-1,
            "本小时正常采集但未保存录音");
    }

    static Anchor previousAnchor(List<Anchor> list,long currentSessionOffsetMs) {
        Anchor found=null;
        for (Anchor a:list) {
            if (a.sessionOffsetMs()<currentSessionOffsetMs-250) found=a;
            else break;
        }
        return found;
    }

    static Anchor nextAnchor(List<Anchor> list,long currentSessionOffsetMs) {
        for (Anchor a:list) {
            if (a.sessionOffsetMs()>currentSessionOffsetMs+250) return a;
        }
        return null;
    }

    SeekTarget stepBy(int currentSegIndex,long currentClipPosMs,long deltaMs) {
        if (currentSegIndex<0 || currentSegIndex>=segments.size()) {
            return new SeekTarget(currentSegIndex,Math.max(0,currentClipPosMs),false,-1,"");
        }
        Segment seg=segments.get(currentSegIndex);
        long target=currentClipPosMs+deltaMs;
        if (target>=0 && target<=seg.clip().length()) {
            return new SeekTarget(currentSegIndex,target,false,-1,"");
        }
        if (deltaMs>0) {
            if (seg.hasNextContiguous() && currentSegIndex+1<segments.size()) {
                Segment next=segments.get(currentSegIndex+1);
                long overflow=target-seg.clip().length();
                long pos=Math.min(next.clip().length(),overflow);
                return new SeekTarget(next.index(),pos,true,-1,"已衔接至第 "+next.clip().part()+" 段");
            }
            long gap=seg.nextGapMs()>CONTIGUOUS_TOLERANCE_MS?seg.nextGapMs():-1;
            String notice=gap>0?"与下一段存在 "+Store.duration(gap)+" 空缺，未补造声音":"已到本场末段结尾";
            return new SeekTarget(currentSegIndex,seg.clip().length(),false,gap,notice);
        }
        if (seg.hasPrevContiguous() && currentSegIndex>0) {
            Segment prev=segments.get(currentSegIndex-1);
            long underflow=-target;
            long pos=Math.max(0,prev.clip().length()-underflow);
            return new SeekTarget(prev.index(),pos,true,-1,"已回到第 "+prev.clip().part()+" 段");
        }
        long gap=seg.prevGapMs()>CONTIGUOUS_TOLERANCE_MS?seg.prevGapMs():-1;
        String notice=gap>0?"与上一段存在 "+Store.duration(gap)+" 空缺，未补造声音":"已到本场首段起点";
        return new SeekTarget(currentSegIndex,0,false,gap,notice);
    }

    SpanPlan planSpan(long fromSessionMs,long toSessionMs) {
        long from=Math.max(0,fromSessionMs);
        long to=Math.max(from,toSessionMs);
        List<SpanSlice> slices=new ArrayList<>();
        List<SpanGap> gaps=new ArrayList<>();
        if (to<=from) return new SpanPlan(from,to,slices,gaps);

        long cursor=from;
        for (Segment seg:segments) {
            if (seg.sessionEndMs()<=from) continue;
            if (seg.sessionOffsetMs()>=to) break;
            long sFrom=Math.max(from,seg.sessionOffsetMs());
            long sTo=Math.min(to,seg.sessionEndMs());
            if (sTo<=sFrom) continue;
            if (sFrom-cursor>CONTIGUOUS_TOLERANCE_MS) gaps.add(new SpanGap(cursor,sFrom));
            slices.add(new SpanSlice(seg.clip(),sFrom-seg.sessionOffsetMs(),sTo-seg.sessionOffsetMs(),sFrom,sTo));
            cursor=Math.max(cursor,sTo);
        }
        if (to-cursor>CONTIGUOUS_TOLERANCE_MS) gaps.add(new SpanGap(cursor,to));
        return new SpanPlan(from,to,Collections.unmodifiableList(slices),Collections.unmodifiableList(gaps));
    }
}
