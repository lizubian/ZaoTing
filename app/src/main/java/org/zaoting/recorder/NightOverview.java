package org.zaoting.recorder;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Low-frequency per-minute overview built solely from report summaries and segment offsets. */
final class NightOverview extends View {
    private static final long MINUTE_MS=60_000L;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private int[] peaks;
    private boolean[] saved,auto,manual;
    private int totalMinutes,elapsedMinutes;
    private String startLabel="",endLabel="";

    NightOverview(Context c) { super(c); }

    void bind(ListenSession session,SessionIndex index) {
        peaks=session.minutePeaks();
        long span=Math.max(session.plannedMs(),Math.max(session.elapsedMs(),index.windowEndMs));
        totalMinutes=Math.max(1,(int)((span+MINUTE_MS-1)/MINUTE_MS));
        elapsedMinutes=(int)Math.min(totalMinutes,(session.elapsedMs()+MINUTE_MS-1)/MINUTE_MS);
        saved=new boolean[totalMinutes];
        auto=new boolean[totalMinutes];
        manual=new boolean[totalMinutes];
        for (SessionIndex.Segment seg:index.segments) {
            int from=(int)Math.max(0,seg.sessionOffsetMs()/MINUTE_MS);
            int to=(int)Math.min(totalMinutes-1,Math.max(from,(seg.sessionEndMs()-1)/MINUTE_MS));
            for (int m=from;m<=to;m++) saved[m]=true;
        }
        for (SessionIndex.Anchor anchor:index.autoAnchors) {
            int m=(int)(anchor.sessionOffsetMs()/MINUTE_MS);
            if (m>=0 && m<totalMinutes) auto[m]=true;
        }
        for (SessionIndex.Anchor anchor:index.manualAnchors) {
            int m=(int)(anchor.sessionOffsetMs()/MINUTE_MS);
            if (m>=0 && m<totalMinutes) manual[m]=true;
        }
        startLabel=session.startedMs()>0?Store.clock(session.startedMs()).substring(0,5):"";
        endLabel=session.startedMs()>0?Store.clock(session.startedMs()+span).substring(0,5):"";
        setContentDescription("整夜监听概览，共 "+totalMinutes+" 分钟");
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (totalMinutes<=0) return;
        float d=getResources().getDisplayMetrics().density;
        float top=10*d,height=Math.max(1,getHeight()-30*d),width=Math.max(1,getWidth());
        float bottom=top+height;
        float slot=width/totalMinutes;
        float barW=Math.max(1,slot*(totalMinutes>120?1f:0.82f));

        // Background shading for time beyond confirmed capture elapsed.
        if (elapsedMinutes<totalMinutes) {
            paint.setColor(Ui.GRAY);
            canvas.drawRect(elapsedMinutes*slot,top,width,bottom,paint);
        }
        paint.setColor(Ui.LINE);
        canvas.drawLine(0,bottom,width,bottom,paint);

        int count=peaks==null?0:peaks.length;
        for (int m=0;m<totalMinutes;m++) {
            int level=m<count?peaks[m]:0;
            float x=m*slot;
            if (m>=elapsedMinutes && !saved[m]) continue;
            float barH=level>0?Math.max(2*d,Math.min(120,level)*height/120f):(saved[m]?6*d:2*d);
            float y=bottom-barH;
            if (auto[m]) paint.setColor(Ui.ORANGE);
            else if (saved[m]) paint.setColor(Ui.DARK);
            else paint.setColor(0x88166758);
            canvas.drawRect(x,y,x+barW,bottom,paint);
            if (manual[m]) {
                paint.setColor(Ui.RED);
                canvas.drawCircle(x+barW*0.5f,Math.max(4*d,y-4*d),Math.max(2.2f*d,Math.min(3.2f*d,slot)),paint);
            }
        }

        paint.setColor(Ui.MUTED);
        paint.setTextSize(11*d);
        paint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(startLabel,0,getHeight()-4*d,paint);
        paint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(endLabel,width,getHeight()-4*d,paint);
    }
}
