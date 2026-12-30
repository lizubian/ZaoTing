package org.zaoting.recorder;

import android.app.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import static org.zaoting.recorder.Journal.Entry;

final class Materials extends Ui {
    Materials(MainActivity a) { super(a); }

    void choose() {
        List<Entry> all=Journal.all(store);
        if (all.isEmpty()) { templates(new ArrayList<>()); return; }
        Set<String> staged=store.staged();
        boolean[] checked=new boolean[all.size()];
        String[] labels=new String[all.size()];
        int preselected=0;
        for (int i=0;i<all.size();i++) {
            Entry e=all.get(i);
            String detail=e.detail();
            labels[i]=Store.stamp(e.time())+"\n"+e.title()+"\n"+detail.substring(0,Math.min(55,detail.length()));
            if (e.clip()!=null && staged.contains(e.clip().file().getName())) {
                checked[i]=true;
                preselected++;
            }
        }
        String title=preselected>0?"已预选 "+preselected+" 项 · 仅勾选与本次有关的记录":"仅勾选与本次有关的记录";
        AlertDialog.Builder builder=new AlertDialog.Builder(a).setTitle(title)
            .setMultiChoiceItems(labels,checked,(d,i,on)->checked[i]=on)
            .setNegativeButton("取消",null).setPositiveButton("选择范本",(d,k)->{
                List<Entry> selected=new ArrayList<>();
                for (int i=all.size()-1;i>=0;i--) if (checked[i]) selected.add(all.get(i));
                templates(selected);
            });
        if (preselected>0) builder.setNeutralButton("清空预选",(d,k)->{
            store.clearStaged();
            choose();
        });
        builder.show();
    }

    private void templates(List<Entry> entries) {
        new AlertDialog.Builder(a).setTitle(entries.isEmpty()?"未选记录 · 使用空白范本":"已选 "+entries.size()+" 项 · 选择用途")
            .setItems(Drafts.NAMES,(d,k)->preview(k,entries)).setNegativeButton("重选材料",(d,k)->choose()).show();
    }

    void preview(int kind,List<Entry> entries) {
        Sheet sheet=new Sheet(Drafts.NAMES[kind]);
        LinearLayout box=sheet.panel;
        body(box,"请补全【】并删除不适用内容。下方修改只用于本次草稿，不会改动档案。关闭后不保留草稿。");
        EditText text=field(box,"可编辑草稿",Drafts.compose(kind,entries),"填写情况",6,Integer.MAX_VALUE);
        LinearLayout tools=put(box,row(),46,12);
        flex(tools,button("复制草稿",DARK,WHITE,0,15,()->copy(text.getText().toString())),FILL,0);
        flex(tools,button("查看虚构示例",MINT,DARK,0,14,
            ()->info("虚构示例 · 请勿直接提交",Drafts.EXAMPLES[kind])),FILL,9);
        if (!entries.isEmpty()) {
            long size=entries.stream().filter(e->e.clip()!=null).mapToLong(e->e.clip().file().length()).sum();
            body(box,"将导出 "+entries.size()+" 条记录的完整内容、目录、草稿及离线打印版。即使从草稿删去文字，原片和手记仍保留。含原片时附 SHA-256 校验清单。");
            TextView pack=put(box,button("导出 ZIP 材料包",GREEN,WHITE,0,15,()->{}),48,13);
            click(pack,()->confirm("确认导出到公共下载目录？",
                "ZIP 未加密，包含所选记录的全部声音、画面、备注和设备信息。请妥善保管，提交前另做脱敏副本。不会自动发送。\n\n原片约 "
                +String.format(Locale.ROOT,"%.1f MB",size/1e6)+"，请保持应用开启。","确认导出",()->{
                    String draft=text.getText().toString();
                    if (draft.trim().isEmpty()) {toast("请先填写草稿");return;}
                    if (store.availableBytes()<size+Store.RESERVE) {toast("剩余空间不足，请先腾出空间");return;}
                    sheet.dialog.setCancelable(false);
                    sheet.dialog.setCanceledOnTouchOutside(false);
                    sheet.close.setEnabled(false);
                    text.setEnabled(false);
                    pack.setEnabled(false);
                    pack.setText("正在整理并核对文件…");
                    Evidence.IO.execute(()->{
                        try {
                            String name=Evidence.save(a.getContentResolver(),entries,draft);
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
                                info("导出未完成","请检查文件和剩余空间。\n"+ex.getMessage());
                            });
                        }
                    });
                }));
        } else body(box,"如需附上原片、时间线和目录，请先记录，再从“档案 → 整理材料”选择。");
        sheet.show();
    }
}
