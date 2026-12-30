package org.zaoting.recorder;

import android.app.*;
import android.widget.*;
import java.util.*;
import static org.zaoting.recorder.Journal.*;

final class Notebook extends Ui {
    Notebook(MainActivity a) { super(a); }

    void edit(String initial,Note existing,Runnable refresh) {
        boolean contact=CONTACT.equals(initial);
        Sheet sheet=new Sheet(contact?"记录沟通":existing==null?"补记事件":"事件手记");
        LinearLayout p=sheet.panel;
        Calendar date=Calendar.getInstance();
        if (existing!=null) date.setTimeInMillis(existing.time());
        date.set(Calendar.SECOND,0);
        date.set(Calendar.MILLISECOND,0);
        body(p,contact?"按实际情况记录，另存回执原件和工单截图。":"只写亲历事实。未确认声源时，可写“听到连续撞击，来源待核”。");
        CheckBox repeat=null;
        if (!contact) {
            repeat=put(p,new CheckBox(a),46,5);
            repeat.setText("此事在沟通处理后再次发生");
            repeat.setChecked(AGAIN.equals(initial));
        }
        CheckBox recurrence=repeat;
        put(p,text(contact?"沟通时间":"发生时间",13,INK,true),WRAP,10);
        LinearLayout r=put(p,row(),46,6);
        TextView day=flex(r,button("",MINT,DARK,0,15,()->{}),FILL,0);
        TextView hour=flex(r,button("",MINT,DARK,0,15,()->{}),FILL,8);
        Runnable update=()->{
            String value=Store.stamp(date.getTimeInMillis());
            day.setText(value.substring(0,10));
            hour.setText(value.substring(11,16));
        };
        update.run();
        click(day,()->new DatePickerDialog(a,(d,y,m,v)->{
            date.set(y,m,v);
            update.run();
        },date.get(Calendar.YEAR),date.get(Calendar.MONTH),date.get(Calendar.DAY_OF_MONTH)).show());
        click(hour,()->new TimePickerDialog(a,(d,h,m)->{
            date.set(Calendar.HOUR_OF_DAY,h);
            date.set(Calendar.MINUTE,m);
            update.run();
        },date.get(Calendar.HOUR_OF_DAY),date.get(Calendar.MINUTE),true).show());
        EditText where=field(p,contact?"沟通对象或受理单位":"听到声音的地点",
            existing==null?"":existing.where(),contact?"如 物业值班室、12345":"如 家中卧室",1,80);
        EditText detail=field(p,contact?"反映内容、处理经过及答复":"声音特征、频次及持续时间",
            existing==null?"":existing.detail(),contact?"谁采取了什么措施，约定何时回复":"描述实际听到的声音与起止时间",3,1800);
        EditText result=field(p,contact?"工单号、回执及跟进计划":"对生活、工作或学习的影响",
            existing==null?"":existing.result(),contact?"未收到回执可留空":"如 被惊醒两次，关窗后仍可听到",2,800);
        EditText matterField=field(p,"所属事项（选填，用于多晚归类）",
            existing==null?"":store.matter(existing.id()),"如 卧室夜间撞击",1,24);
        put(p,button("保存手记",DARK,WHITE,0,15,()->{
            String place=where.getText().toString().trim(),content=detail.getText().toString().trim();
            if (place.isEmpty()) { where.setError(contact?"请填写沟通对象":"请填写地点"); return; }
            if (content.isEmpty()) { detail.setError("请填写具体经过"); return; }
            long now=System.currentTimeMillis();
            if (date.getTimeInMillis()>now) { toast("发生时间不能晚于现在"); return; }
            String kind=contact?CONTACT:recurrence.isChecked()?AGAIN:INCIDENT;
            String id=existing==null?"note:"+UUID.randomUUID():existing.id();
            Journal.save(store,new Note(id,date.getTimeInMillis(),now,kind,place,content,result.getText().toString().trim()));
            store.setMatter(id,matterField.getText().toString());
            sheet.dialog.dismiss();
            refresh.run();
            toast("已保存到本机档案");
        }),48,15);
        if (existing!=null) put(p,button("删除手记",WHITE,RED,LINE,14,()->confirm("删除此手记？","无法恢复，已导出的材料不受影响。","删除",()->{
            store.prefs.edit().remove(existing.id()).apply();
            store.setMatter(existing.id(),"");
            sheet.dialog.dismiss();
            refresh.run();
        })),46,9);
        sheet.show();
    }
}
