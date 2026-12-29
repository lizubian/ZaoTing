package org.zaoting.recorder;

import android.content.Context;
import android.graphics.*;
import android.view.View;

final class Art {
    static final class Icon extends View {
        final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        final String name;
        final Path path=new Path();
        public Icon(Context c) { this(c,"wave",Ui.GREEN); }
        Icon(Context context,String name,int color) {
            super(context);
            this.name=name;
            pen.setColor(color);
            pen.setStrokeWidth(1.85f);
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeJoin(Paint.Join.ROUND);
        }
        void line(Canvas c,float... points) {
            path.reset();
            path.moveTo(points[0],points[1]);
            for (int i=2;i<points.length;i+=2) path.lineTo(points[i],points[i+1]);
            c.drawPath(path,pen);
        }
        @Override protected void onDraw(Canvas c) {
            float scale=Math.min(Math.min(getHeight(),getWidth())/26f, getResources().getDisplayMetrics().density);
            c.translate(getWidth()*.5f-12*scale,getHeight()*.5f-12*scale);
            c.scale(scale,scale);
            switch (name) {
                case "wave" -> {
                    pen.setStrokeWidth(2.4f);
                    line(c,2,11,2,14); line(c,6.5f,7,6.5f,17); line(c,11,3,11,21);
                    line(c,15.5f,8,15.5f,18); line(c,20,12,20,15); c.drawPoint(21,4,pen);
                }
                case "folder" -> {
                    c.drawRoundRect(2,7,22,20,3,3,pen);
                    line(c,3,7,3,4,10,4,13,7); line(c,9,12,15,12);
                }
                case "guide" -> {
                    c.drawCircle(12,12,9.4f,pen);
                    line(c,7,17,10,10,17,7,14,14,7,17);
                }
                case "tune" -> {
                    line(c,3,7,6,7); line(c,12,7,21,7); c.drawCircle(9,7,2.7f,pen);
                    line(c,3,17,12,17); line(c,18,17,21,17); c.drawCircle(15,17,2.7f,pen);
                }
                case "edit" -> {
                    line(c,4,20,5,15,17,3,21,7,9,19,4,20);
                    line(c,14,6,18,10); line(c,14,20,21,20);
                }
                case "chat" -> {
                    c.drawRoundRect(2,3,22,18,6,6,pen);
                    line(c,7,18,6,22,12,18); line(c,8,10,16,10);
                }
                case "film" -> {
                    c.drawRoundRect(2,5,16,19,3,3,pen);
                    line(c,16,10,22,6,22,18,16,14);
                }
                case "back" -> line(c,15,5,8,12,15,19);
                case "next" -> line(c,9,6,15,12,9,18);
                case "lock" -> {
                    c.drawRoundRect(5,10,19,21,3,3,pen);
                    c.drawArc(8,3,16,16,180,180,false,pen); line(c,12,15,12,16);
                }
            }
        }
    }

    /** Decorative contour lines, independent of the microphone. */
    static final class Contours extends View {
        private final Path path=new Path();
        private final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
        Contours(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            float w=getWidth(),h=getHeight();

            brush.setStyle(Paint.Style.FILL);
            brush.setColor(Ui.LIME);
            c.drawCircle(w*.82f,h*.215f,h*.067f,brush);
            c.scale(w/350,h/226);
            brush.setStyle(Paint.Style.STROKE);
            brush.setStrokeWidth(1.05f);
            for (int i=0;i<29;i++) {
                path.reset();
                path.moveTo(-10,110+i*4);
                path.cubicTo(92,98+i*4,101,195+i*1.1f,177,117+i*3.6f);
                path.cubicTo(253,39+i*6.1f,270,151+i*2.4f,366,60+i*6);
                brush.setColor(Ui.LIME);
                brush.setAlpha(190-i*5);
                c.drawPath(path,brush);
            }
        }
    }
}
