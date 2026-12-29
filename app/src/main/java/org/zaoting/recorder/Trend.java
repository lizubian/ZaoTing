package org.zaoting.recorder;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Each bar represents one complete second. Empty time before monitoring is left blank. */
final class Trend extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private SoundGate.History.Point[] data;
    public Trend(Context c) { super(c); }
    void update(SoundGate.History.Point[] points) {
        data=points;
        invalidate();
    }
    @Override protected void onDraw(Canvas canvas) {
        float d=getResources().getDisplayMetrics().density;
        float width=getWidth()-34*d,h=getHeight()-34*d,top=10*d;
        paint.setTextSize(11*d);
        paint.setTextAlign(Paint.Align.LEFT);
        for (int db=0;db<=120;db+=40) {
            float y=top+h*(1-db/120f);
            paint.setColor(Ui.LINE);
            canvas.drawLine(0,y,width,y,paint);
            paint.setColor(Ui.MUTED);
            canvas.drawText(Integer.toString(db),width+6*d,y+4*d,paint);
        }
        paint.setColor(Ui.MUTED);
        canvas.drawText("60 秒前",0,getHeight()-3*d,paint);
        paint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("现在",width,getHeight()-3*d,paint);
        if (data==null) return;
        float dx=width/60;
        for (int i=0;i<data.length;i++) {
            SoundGate.History.Point p=data[i];
            float x=width-(data.length-i)*dx;
            float y=top+h-Math.max(1,Math.min(120,p.level())*h/120);
            paint.setColor(p.auto()?Ui.ORANGE:Ui.GREEN);
            canvas.drawRoundRect(x,y,x+dx*.75f,top+h,dx*.3f,dx*.3f,paint);
            if (p.manual()) {
                paint.setColor(Ui.RED);
                canvas.drawCircle(x+dx*.38f,y-4*d,2.7f*d,paint);
            }
        }
    }
}
