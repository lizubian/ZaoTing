package org.zaoting.recorder;

import android.app.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import static org.zaoting.recorder.Journal.Entry;

final class Materials extends Ui {
    private static final int[] RANGE_DAYS={0,3,7,30};
    private static final String[] RANGE_LABELS={"全部日期","近 3 天","近 7 天","近 30 天"};

    Materials(MainActivity a) { super(a); }

    void choose() {
        List<Entry> all=Journal.all(store);
        if (all.isEmpty()) { templates(new ArrayList<>()); return; }
        Map<String,String> matters=store.matters();
        List<String> matterChoices=new ArrayList<>();
        matterChoices.add("全部事项");
        matterChoices.addAll(store.allMatters());

        Set<String> checkedKeys=new LinkedHashSet<>(store.staged());
        final int[] rangeIdx={0};
        final int[] matterIdx={0};
        final boolean[] manualOnly={false};

        Sheet sheet=new Sheet("筛选与预览时间线");
        LinearLayout p=sheet.panel;
        body(p,"先按日期、事项或手动标记筛选同一事项，再预览时间线并选择导出范围。");

        LinearLayout filters=put(p,row(),42,8);
        TextView rangeBtn=flex(filters,button(RANGE_LABELS[0],MINT,DARK,0,13,()->{}),FILL,0);
        TextView matterBtn=flex(filters,button(matterChoices.get(0),MINT,DARK,0,13,()->{}),FILL,6);
        CheckBox manualCheck=put(p,new CheckBox(a),44,4);
        manualCheck.setText("仅看含手动标记的原片（保留手记串联）");
        manualCheck.setTextColor(INK);

        LinearLayout bulkRow=put(p,row(),38,4);
        TextView selectAllBtn=flex(bulkRow,button("全选当前",GRAY,DARK,0,12,()->{}),FILL,0);
        TextView clearBtn=flex(bulkRow,button("清空勾选",GRAY,DARK,0,12,()->{}),FILL,6);

        LinearLayout previewCard=put(p,col(),WRAP,8);
        previewCard.setBackground(bg(PAPER,12,LINE));
        pad(previewCard,12,10);
        put(previewCard,text("一页时间线预览（当前勾选）",13,DARK,true),WRAP,0);
        TextView timelineView=put(previewCard,text("",12,MUTED,false),WRAP,5);
        timelineView.setLineSpacing(dp(2),1.08f);

        LinearLayout itemsBox=put(p,col(),WRAP,8);
        TextView nextBtn=put(p,button("下一步：选择沟通范本",DARK,WHITE,0,15,()->{}),46,12);

        List<Entry> currentFiltered=new ArrayList<>();
        Runnable refreshPreview=()->{
            List<Entry> selected=new ArrayList<>();
            for (Entry e:currentFiltered) if (checkedKeys.contains(e.key())) selected.add(e);
            selected.sort(Comparator.comparingLong(Entry::time));
            timelineView.setText(selected.isEmpty()?"尚未勾选记录，继续可查看空白范本。"
                :CasePack.timelineText(selected,matters,true));
            nextBtn.setText(selected.isEmpty()?"跳过勾选，查看空白范本":"下一步：选择范本（已选 "+selected.size()+" 项）");
        };

        Runnable[] render=new Runnable[1];
        render[0]=()->{
            long now=System.currentTimeMillis();
            long from=RANGE_DAYS[rangeIdx[0]]==0?0:now-RANGE_DAYS[rangeIdx[0]]*86_400_000L;
            String m=matterIdx[0]==0?"":matterChoices.get(matterIdx[0]);
            currentFiltered.clear();
            currentFiltered.addAll(CasePack.filter(all,matters,new CasePack.Filter(from,0,manualOnly[0],m)));
            itemsBox.removeAllViews();
            if (currentFiltered.isEmpty()) {
                body(itemsBox,"当前筛选条件下没有记录，请放宽日期或事项条件。");
            } else {
                for (Entry e:currentFiltered) {
                    CheckBox cb=put(itemsBox,new CheckBox(a),WRAP,4);
                    String tag=matters.getOrDefault(e.key(),"");
                    String matterLine=tag.isEmpty()?"":"\n事项："+tag;
                    String detailLine=e.detail().isEmpty()?"":"\n"+e.detail().substring(0,Math.min(50,e.detail().length()));
                    cb.setText(a.getString(R.string.material_item_label,Store.stamp(e.time()),e.title(),matterLine,detailLine));
                    cb.setTextColor(INK);
                    cb.setTextSize(12);
                    cb.setChecked(checkedKeys.contains(e.key()));
                    cb.setOnCheckedChangeListener((v,on)->{
                        if (on) checkedKeys.add(e.key());
                        else checkedKeys.remove(e.key());
                        refreshPreview.run();
                    });
                }
            }
            refreshPreview.run();
        };

        click(rangeBtn,()->new AlertDialog.Builder(a).setTitle("日期范围").setItems(RANGE_LABELS,(d,i)->{
            rangeIdx[0]=i;
            rangeBtn.setText(RANGE_LABELS[i]);
            render[0].run();
        }).show());
        click(matterBtn,()->new AlertDialog.Builder(a).setTitle("按事项筛选")
            .setItems(matterChoices.toArray(new String[0]),(d,i)->{
                matterIdx[0]=i;
                matterBtn.setText(matterChoices.get(i));
                render[0].run();
            }).show());
        manualCheck.setOnCheckedChangeListener((v,on)->{
            manualOnly[0]=on;
            render[0].run();
        });
        click(selectAllBtn,()->{
            for (Entry e:currentFiltered) checkedKeys.add(e.key());
            render[0].run();
        });
        click(clearBtn,()->{
            checkedKeys.clear();
            store.clearStaged();
            render[0].run();
        });
        click(nextBtn,()->{
            List<Entry> selected=new ArrayList<>();
            for (Entry e:currentFiltered) if (checkedKeys.contains(e.key())) selected.add(e);
            selected.sort(Comparator.comparingLong(Entry::time));
            sheet.dialog.dismiss();
            templates(selected);
        });
        render[0].run();
        sheet.show();
    }

    private void templates(List<Entry> entries) {
        new AlertDialog.Builder(a).setTitle(entries.isEmpty()?"未选记录 · 使用空白范本":"已选 "+entries.size()+" 项 · 选择用途")
            .setItems(Drafts.NAMES,(d,k)->preview(k,entries)).setNegativeButton("重选材料",(d,k)->choose()).show();
    }

    void preview(int kind,List<Entry> entries) {
        Sheet sheet=new Sheet(Drafts.NAMES[kind]);
        LinearLayout box=sheet.panel;
        if (entries.isEmpty()) {
            body(box,"请补全【】并删除不适用内容。下方修改只用于本次草稿，不会改动档案。关闭后不保留草稿。");
            EditText text=field(box,"可编辑草稿",Drafts.compose(kind,entries,true),"填写情况",6,Integer.MAX_VALUE);
            LinearLayout tools=put(box,row(),46,12);
            flex(tools,button("复制草稿",DARK,WHITE,0,15,()->copy(text.getText().toString())),FILL,0);
            flex(tools,button("查看虚构示例",MINT,DARK,0,14,
                ()->info("虚构示例 · 请勿直接提交",Drafts.EXAMPLES[kind])),FILL,9);
            body(box,"如需附上原片、时间线和目录，请先记录，再从“档案 → 整理材料”选择。");
            sheet.show();
            return;
        }

        Map<String,String> matters=store.matters();
        boolean hasWavMarks=entries.stream().anyMatch(e->e.clip()!=null && e.clip().audio() && !e.clip().marks().isEmpty());
        final CasePack.ExportMode[] mode={hasWavMarks?CasePack.ExportMode.KEY_EXCERPTS:CasePack.ExportMode.TIMELINE_ONLY};
        final boolean[] includeLoc={true};

        body(box,"请补全【】并删除不适用内容。关闭窗口不保留草稿，不会自动发送。");
        CheckBox locCheck=put(box,new CheckBox(a),44,4);
        locCheck.setText("包含地点备注（关闭可减少无关地点披露）");
        locCheck.setTextColor(INK);
        locCheck.setChecked(true);

        EditText text=field(box,"可编辑草稿",Drafts.compose(kind,entries,true),"填写情况",6,Integer.MAX_VALUE);
        LinearLayout tools=put(box,row(),46,12);
        flex(tools,button("复制草稿",DARK,WHITE,0,15,()->copy(text.getText().toString())),FILL,0);
        flex(tools,button("查看虚构示例",MINT,DARK,0,14,
            ()->info("虚构示例 · 请勿直接提交",Drafts.EXAMPLES[kind])),FILL,9);

        put(box,text("导出内容范围（最小化披露）",13,INK,true),WRAP,14);
        LinearLayout modeRow=put(box,row(),42,6);
        TextView[] modeBtns=new TextView[3];
        CasePack.ExportMode[] modes=CasePack.ExportMode.values();

        CheckBox fullConfirm=put(box,new CheckBox(a),WRAP,6);
        fullConfirm.setText(R.string.confirm_full_originals);
        fullConfirm.setTextColor(RED);
        fullConfirm.setTextSize(12);

        LinearLayout disclosure=put(box,col(),WRAP,8);
        disclosure.setBackground(bg(PAPER,12,LINE));
        pad(disclosure,12,10);
        put(disclosure,text("导出前披露核对",13,DARK,true),WRAP,0);
        TextView disclosureText=put(disclosure,text("",12,MUTED,false),WRAP,5);
        disclosureText.setLineSpacing(dp(2),1.08f);

        TextView pack=put(box,button("导出 ZIP 材料包",GREEN,WHITE,0,15,()->{}),48,13);

        Runnable refreshDisclosure=()->{
            for (int i=0;i<3;i++) {
                boolean on=modes[i]==mode[0];
                modeBtns[i].setBackground(bg(on?DARK:GRAY,13,0));
                modeBtns[i].setTextColor(on?WHITE:INK);
            }
            fullConfirm.setVisibility(mode[0]==CasePack.ExportMode.FULL_ORIGINALS?View.VISIBLE:View.GONE);
            CasePack.ExportPreview prev=CasePack.preview(entries,mode[0],includeLoc[0]);
            StringBuilder info=new StringBuilder();
            info.append("模式：").append(prev.mode().label)
                .append("  ·  手记 ").append(prev.noteCount()).append(" 条")
                .append("  ·  重点片段 ").append(prev.excerptCount()).append(" 个")
                .append("  ·  完整原片 ").append(prev.originalCount()).append(" 个")
                .append("\n预计媒体体积：").append(String.format(Locale.ROOT,"%.2f MB",prev.estimatedBytes()/1e6))
                .append("\n将披露地点备注：").append(prev.locations().isEmpty()?"不包含":String.join("、",prev.locations()))
                .append("\nZIP 内文件：").append(String.join("、",prev.files()));
            for (String w:prev.warnings()) info.append("\n· ").append(w);
            disclosureText.setText(info.toString());
        };

        for (int i=0;i<3;i++) {
            int idx=i;
            modeBtns[i]=flex(modeRow,button(modes[i].label,GRAY,INK,0,13,()->{
                mode[0]=modes[idx];
                fullConfirm.setChecked(false);
                refreshDisclosure.run();
            }),FILL,i==0?0:6);
        }
        locCheck.setOnCheckedChangeListener((v,on)->{
            includeLoc[0]=on;
            text.setText(Drafts.compose(kind,entries,on));
            refreshDisclosure.run();
        });
        refreshDisclosure.run();

        click(pack,()->{
            CasePack.ExportMode chosen=mode[0];
            boolean withLoc=includeLoc[0];
            if (chosen==CasePack.ExportMode.FULL_ORIGINALS && !fullConfirm.isChecked()) {
                toast("请先勾选确认附带完整原片文件");
                return;
            }
            CasePack.ExportPreview prev=CasePack.preview(entries,chosen,withLoc);
            String confirmMsg="ZIP 未加密，将保存到 Download/ZaoTing，不会自动发送。\n\n"
                +"模式："+chosen.label+"（预计媒体 "+String.format(Locale.ROOT,"%.2f MB",prev.estimatedBytes()/1e6)+"）\n"
                +"地点备注："+(prev.locations().isEmpty()?"不包含":String.join("、",prev.locations()))+"\n"
                +"文件数："+prev.files().size()+" 个";
            confirm("确认导出到公共下载目录？",confirmMsg,"确认导出",()->{
                String draft=text.getText().toString();
                if (draft.trim().isEmpty()) { toast("请先填写草稿"); return; }
                if (store.availableBytes()<prev.estimatedBytes()+Store.RESERVE) { toast("剩余空间不足，请先腾出空间"); return; }
                sheet.dialog.setCancelable(false);
                sheet.dialog.setCanceledOnTouchOutside(false);
                sheet.close.setEnabled(false);
                text.setEnabled(false);
                pack.setEnabled(false);
                pack.setText("正在整理并核对文件…");
                Evidence.IO.execute(()->{
                    try {
                        String name=Evidence.saveCase(a.getContentResolver(),entries,matters,chosen,withLoc,draft);
                        a.runOnUiThread(()->{
                            if (a.isDestroyed()) return;
                            sheet.dialog.dismiss();
                            info("材料包已保存","系统文件管理器 → 下载 → ZaoTing\n"+name+"\n\n解压后，用浏览器打开“打印版.html”即可打印。请另存原片和校验值。");
                        });
                    } catch (Exception ex) {
                        a.runOnUiThread(()->{
                            if (a.isDestroyed()) return;
                            sheet.dialog.setCancelable(true);
                            sheet.close.setEnabled(true);
                            text.setEnabled(true);
                            pack.setEnabled(true);
                            pack.setText(R.string.retry_zip);
                            info("导出未完成","已中止导出并保留所有原件。\n"+ex.getMessage());
                        });
                    }
                });
            });
        });
        sheet.show();
    }
}
