package org.zaoting.recorder;

import android.app.TimePickerDialog;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Displays both structured session reports (v1.3+/v1.4+) and legacy plain-text reports. */
final class ReportSheet extends Ui {
    private boolean showAuto;
    private boolean showAllAnchors;
    private int expandedHour=-1;
    private int pickHour,pickMinute;

    ReportSheet(MainActivity a) { super(a); }

    void show(ListenLog.Report item,Runnable onDeleted,boolean showArchiveLink) {
        if (!item.structured()) {
            showLegacy(item,onDeleted,showArchiveLink);
            return;
        }
        ListenSession session=item.session();
        SessionIndex index=SessionIndex.build(session,store.list());
        Calendar initial=defaultLookupTime(session,index);
        pickHour=initial.get(Calendar.HOUR_OF_DAY);
        pickMinute=initial.get(Calendar.MINUTE);
        showAuto=index.manualAnchors.isEmpty() && !index.autoAnchors.isEmpty();

        Sheet sheet=new Sheet("监听报告 · "+SoundGate.MODES[session.mode()]);
        LinearLayout p=sheet.panel;

        // 1. Overview card
        LinearLayout overview=card(p,10);
        put(overview,text(session.outcomeLabel()+"  ·  "+Store.stamp(session.requestedMs()),15,INK,true),WRAP,0);
        String window=session.startedMs()>0
            ?Store.stamp(session.startedMs())+" – "+Store.clock(session.startedMs()+Math.max(session.elapsedMs(),session.plannedMs()))
            :"未开始采集";
        body(overview,"计划 "+duration(session.config().durationMin())+"  ·  "+window);
        if (session.startedMs()>0) {
            body(overview,"已采集 "+Store.duration(session.elapsedMs())
                +"  ·  已保存 "+Store.duration(session.savedMs())
                +"  ·  可回放 "+index.segments.size()+" 段");
            body(overview,"手动标记 "+session.manual()+" 次  ·  自动候选 "+session.automatic()+" 次"
                +"  ·  最高估算 "+Math.round(session.maxDb())+"\u00A0dB");
            if (index.missingParts>0) {
                TextView miss=put(overview,text("注意：有 "+index.missingParts+" 段原片已不在本机，无法回放",13,ORANGE,true),WRAP,8);
                miss.setBackground(bg(0xffffead2,8,0));
                pad(miss,10,8);
            }
            if (session.outcome()==ListenSession.Outcome.CRASHED) {
                TextView crash=put(overview,text("异常中断：以下统计基于最后检查点，实际结束时间及计数可能不同。",13,ORANGE,true),WRAP,8);
                crash.setBackground(bg(0xffffead2,8,0));
                pad(crash,10,8);
            }
        } else if (!session.status().isEmpty()) {
            body(overview,session.status());
        }

        // 2. Night low-frequency overview
        if (session.startedMs()>0 && session.minutePeaks().length>0) {
            LinearLayout chartCard=card(p,10);
            put(chartCard,text("整夜概览（按分钟估算峰值，不读原片）",14,INK,true),WRAP,0);
            NightOverview chart=put(chartCard,new NightOverview(a),108,8);
            chart.bind(session,index);
            put(chartCard,text("浅绿：已采集未保存  ·  深绿：已保存  ·  橙：自动候选  ·  红点：手动  ·  灰：中断/未知",11,MUTED,false),WRAP,6);
        }

        // 3. Approximate time lookup
        if (session.startedMs()>0) {
            LinearLayout find=card(p,10);
            put(find,text("按大致时刻查找",14,INK,true),WRAP,0);
            LinearLayout bar=put(find,row(),44,8);
            TextView pick=flex(bar,button(formatTime(pickHour,pickMinute),MINT,DARK,0,15,()->{}),FILL,0);
            TextView locateFeedback=put(find,text("",13,MUTED,false),WRAP,8);
            locateFeedback.setVisibility(View.GONE);
            LinearLayout nearestRow=put(find,col(),WRAP,6);
            nearestRow.setVisibility(View.GONE);
            click(pick,()->new TimePickerDialog(a,(v,h,m)->{
                pickHour=h;
                pickMinute=m;
                pick.setText(formatTime(h,m));
                locateFeedback.setVisibility(View.GONE);
                nearestRow.setVisibility(View.GONE);
            },pickHour,pickMinute,true).show());
            flex(bar,button("定位试听",DARK,WHITE,0,14,()->{
                long wall=index.resolveApproxWallTime(pickHour,pickMinute);
                SessionIndex.LocateResult res=index.locateWallTime(wall);
                nearestRow.removeAllViews();
                nearestRow.setVisibility(View.GONE);
                if (res.status()==SessionIndex.LocateStatus.EXACT_HIT && res.hitSegment()!=null) {
                    sheet.dialog.dismiss();
                    int startMs=(int)Math.max(0,res.hitClipOffsetMs()-3000);
                    a.openSession(session,res.hitSegment().index(),startMs,false);
                    toast(res.message());
                } else {
                    locateFeedback.setVisibility(View.VISIBLE);
                    locateFeedback.setTextColor(ORANGE);
                    locateFeedback.setText(res.message());
                    if (res.status()==SessionIndex.LocateStatus.NOT_SAVED && res.nearestSegment()!=null) {
                        SessionIndex.Segment near=res.nearestSegment();
                        nearestRow.setVisibility(View.VISIBLE);
                        put(nearestRow,button("手动查看最近片段（"+Store.clock(near.clip().start())+"）",
                            MINT,DARK,0,13,()->{
                                sheet.dialog.dismiss();
                                a.openSession(session,near.index(),0,false);
                            }),42,0);
                    }
                }
            }),FILL,8);
        }

        // 4. Marker quick list (manual priority, switchable to auto)
        if (!index.manualAnchors.isEmpty() || !index.autoAnchors.isEmpty()) {
            LinearLayout markersCard=card(p,10);
            LinearLayout anchorBox=col();
            Runnable[] renderAnchors=new Runnable[1];
            renderAnchors[0]=()->{
                anchorBox.removeAllViews();
                LinearLayout tabs=put(anchorBox,row(),40,0);
                flex(tabs,button("手动标记 ("+index.manualAnchors.size()+")",
                    !showAuto?DARK:GRAY,!showAuto?WHITE:INK,0,13,()->{
                        showAuto=false;
                        showAllAnchors=false;
                        renderAnchors[0].run();
                    }),FILL,0);
                flex(tabs,button("自动候选 ("+index.autoAnchors.size()+")",
                    showAuto?ORANGE:GRAY,showAuto?WHITE:INK,0,13,()->{
                        showAuto=true;
                        showAllAnchors=false;
                        renderAnchors[0].run();
                    }),FILL,6);
                List<SessionIndex.Anchor> list=showAuto?index.autoAnchors:index.manualAnchors;
                if (list.isEmpty()) {
                    body(anchorBox,showAuto?"本场无自动候选":"本场无手动标记");
                    return;
                }
                int limit=showAllAnchors?list.size():Math.min(10,list.size());
                for (int i=0;i<limit;i++) {
                    SessionIndex.Anchor anchor=list.get(i);
                    divider(anchorBox,8);
                    LinearLayout line=put(anchorBox,row(),WRAP,6);
                    String label=Store.clock(anchor.wallTimeMs())+" · 第 "+anchor.clip().part()+" 段"
                        +(anchor.kind()==SessionIndex.AnchorKind.AUTO?" · "+Math.round(anchor.peakDb())+"\u00A0dB":"");
                    flex(line,text(label,13,INK,false),FILL,0);
                    add(line,button("试听",DARK,WHITE,0,12,()->{
                        sheet.dialog.dismiss();
                        a.openSession(session,anchor.segmentIndex(),(int)Math.max(0,anchor.clipOffsetMs()-3000),false);
                    }),52,36,0,0,6);
                    TextView stageBtn=add(line,button(store.isStaged(anchor.clip())?"已在材料":"加入材料",
                        MINT,DARK,0,12,()->{}),72,36,0,0,6);
                    click(stageBtn,()->{
                        boolean added=store.toggleStage(anchor.clip());
                        stageBtn.setText(added?"已在材料":"加入材料");
                        toast(added?"已加入材料预选，前往「整理材料」可导出":"已从材料预选移除");
                    });
                }
                if (list.size()>limit) {
                    put(anchorBox,button("展开全部（共 "+list.size()+" 处）",GRAY,DARK,0,13,()->{
                        showAllAnchors=true;
                        renderAnchors[0].run();
                    }),40,8);
                }
            };
            put(markersCard,anchorBox,WRAP,0);
            renderAnchors[0].run();
        }

        // 5. Hourly breakdown
        if (!index.hours.isEmpty()) {
            heading(p,"按小时展开");
            put(p,text("低读数或静音本身不能证明采集失败",12,MUTED,false),WRAP,2);
            LinearLayout hourContainer=put(p,col(),WRAP,6);
            Runnable[] renderHours=new Runnable[1];
            renderHours[0]=()->{
                hourContainer.removeAllViews();
                String startDay=Store.stamp(session.startedMs()).substring(0,10);
                for (SessionIndex.HourRow h:index.hours) {
                    LinearLayout rowCard=card(hourContainer,8);
                    LinearLayout top=put(rowCard,row(),WRAP,0);
                    String day=Store.stamp(h.wallBeginMs()).substring(0,10);
                    String prefix=day.equals(startDay)?"":"次日 ";
                    String title=prefix+Store.clock(h.wallBeginMs()).substring(0,5)+"–"+Store.clock(h.wallEndMs()).substring(0,5);
                    flex(top,text(title,15,INK,true),FILL,0);
                    int badgeColor=h.segments().isEmpty() && h.missingCount()>0?ORANGE:switch (h.state()) {
                        case SAVED -> DARK;
                        case QUIET -> GREEN;
                        case INTERRUPTED -> RED;
                        case UNKNOWN -> MUTED;
                    };
                    TextView pill=add(top,center(h.label(),11,WHITE,true),WRAP,24,0,0,6);
                    pill.setBackground(bg(badgeColor,12,0));
                    pad(pill,8,2);
                    body(rowCard,h.detail()+"  ·  手动 "+h.manual()+" / 自动 "+h.automatic()
                        +(h.peakDb()>0?" · 最高 "+Math.round(h.peakDb())+"\u00A0dB":""));

                    if (expandedHour==h.index()) {
                        if (h.segments().isEmpty()) {
                            SessionIndex.LocateResult res=index.locateHour(h.index());
                            put(rowCard,text(res.message(),13,ORANGE,true),WRAP,8);
                        } else {
                            for (SessionIndex.Segment seg:h.segments()) {
                                divider(rowCard,8);
                                LinearLayout segLine=put(rowCard,row(),WRAP,6);
                                String segTitle="第 "+seg.clip().part()+" 段 · "+Store.clock(seg.clip().start())
                                    +" ("+Store.duration(seg.clip().length())+")";
                                flex(segLine,text(segTitle,13,INK,false),FILL,0);
                                add(segLine,button("试听",DARK,WHITE,0,12,()->{
                                    sheet.dialog.dismiss();
                                    int at=(int)Math.max(0,h.slotBeginMs()-seg.sessionOffsetMs());
                                    a.openSession(session,seg.index(),at,false);
                                }),52,36,0,0,6);
                                TextView stageBtn=add(segLine,button(store.isStaged(seg.clip())?"已在材料":"加入材料",
                                    MINT,DARK,0,12,()->{}),72,36,0,0,6);
                                click(stageBtn,()->{
                                    boolean added=store.toggleStage(seg.clip());
                                    stageBtn.setText(added?"已在材料":"加入材料");
                                    toast(added?"已加入材料预选":"已从材料预选移除");
                                });
                            }
                        }
                    }

                    click(rowCard,()->{
                        if (h.segments().size()==1) {
                            SessionIndex.LocateResult res=index.locateHour(h.index());
                            if (res.status()==SessionIndex.LocateStatus.EXACT_HIT && res.hitSegment()!=null) {
                                sheet.dialog.dismiss();
                                a.openSession(session,res.hitSegment().index(),
                                    (int)Math.max(0,res.hitClipOffsetMs()-3000),false);
                                return;
                            }
                        }
                        expandedHour=expandedHour==h.index()?-1:h.index();
                        renderHours[0].run();
                    });
                }
            };
            renderHours[0].run();
        }

        // 6. Actions
        if (index.segments.size()>=2) {
            put(p,button("跨段导出（选择起止时段）",GREEN,WHITE,0,14,()->{
                sheet.dialog.dismiss();
                a.openSessionSpan(session);
            }),46,14);
        }
        String summaryText=item.text();
        LinearLayout actions=put(p,row(),46,10);
        flex(actions,button("复制报告",MINT,DARK,0,14,()->copy(summaryText)),FILL,0);
        flex(actions,button("导出 TXT",DARK,WHITE,0,14,()->exportTxt(summaryText)),FILL,8);
        if (showArchiveLink) put(p,button("前往本机档案",MINT,DARK,0,14,()->{sheet.dialog.dismiss();a.go(4);}),46,9);
        put(p,button("删除此报告",WHITE,RED,0,14,()->confirm("删除报告？","录音文件和已导出材料不受影响。","删除",()->{
            store.prefs.edit().remove(item.key()).apply();
            sheet.dialog.dismiss();
            if (onDeleted!=null) onDeleted.run();
        })),45,7);
        sheet.show();
    }

    private void showLegacy(ListenLog.Report item,Runnable onDeleted,boolean showArchiveLink) {
        Sheet sheet=new Sheet("监听报告");
        body(sheet.panel,"旧版纯文本报告，不按时间猜测关联原片。");
        body(sheet.panel,item.text()).setTextIsSelectable(true);
        LinearLayout actions=put(sheet.panel,row(),46,14);
        flex(actions,button("复制报告",MINT,DARK,0,14,()->copy(item.text())),FILL,0);
        flex(actions,button("导出 TXT",DARK,WHITE,0,14,()->exportTxt(item.text())),FILL,8);
        if (showArchiveLink) put(sheet.panel,button("前往本机档案",MINT,DARK,0,14,()->{sheet.dialog.dismiss();a.go(4);}),46,9);
        put(sheet.panel,button("删除此报告",WHITE,RED,0,14,()->confirm("删除报告？","录音文件和已导出材料不受影响。","删除",()->{
            store.prefs.edit().remove(item.key()).apply();
            sheet.dialog.dismiss();
            if (onDeleted!=null) onDeleted.run();
        })),45,7);
        sheet.show();
    }

    private void exportTxt(String text) {
        confirm("导出个人监听报告？","保存到公共下载目录，仅包含本次统计和时间，不附录音。请妥善保管。","导出",()->Evidence.IO.execute(()->{
            try {
                String name=Exports.report(a.getContentResolver(),text);
                a.runOnUiThread(()->{ if (!a.isDestroyed()) info("已导出报告","Download/ZaoTing/"+name); });
            } catch (Exception ex) { a.runOnUiThread(()->toast("报告保存失败，请检查剩余空间")); }
        }));
    }

    private static Calendar defaultLookupTime(ListenSession session,SessionIndex index) {
        long ms=session.startedMs();
        if (!index.manualAnchors.isEmpty()) ms=index.manualAnchors.get(0).wallTimeMs();
        else if (!index.autoAnchors.isEmpty()) ms=index.autoAnchors.get(0).wallTimeMs();
        else if (!index.segments.isEmpty()) ms=index.segments.get(0).clip().start();
        Calendar c=Calendar.getInstance();
        if (ms>0) c.setTimeInMillis(ms);
        return c;
    }

    private static String duration(int min) {
        return min%60==0?min/60+" 小时":min+" 分钟";
    }

    private static String formatTime(int h,int m) {
        return String.format(Locale.ROOT,"%02d:%02d",h,m);
    }
}
