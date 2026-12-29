package io.github.yuxioyr.scanferry;

import android.content.Context;
import android.graphics.*;
import android.view.*;

final class ZoomImage extends View {
    private Bitmap image;
    private final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
    private final ScaleGestureDetector scale;
    private final GestureDetector gesture;
    private float zoom=1,x=0,y=0;
    ZoomImage(Context context) {
        super(context);
        scale=new ScaleGestureDetector(context,new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                resize(zoom*d.getScaleFactor(),d.getFocusX(),d.getFocusY());
                return true;
            }
        });
        gesture=new GestureDetector(context,new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) {return true;}
            @Override public boolean onDoubleTap(MotionEvent e) {
                resize(zoom>1 ? 1 : 2.5f,e.getX(),e.getY()); return true;
            }
            @Override public boolean onScroll(MotionEvent start,MotionEvent end,float dx,float dy) {
                if(!scale.isInProgress()) { x-=dx; y-=dy; invalidate(); }
                return true;
            }
        });
    }
    void show(Bitmap page) {
        if(image!=null) image.recycle();
        image=page; zoom=1; x=y=0; invalidate();
    }
    private void resize(float z,float fx,float fy) {
        float next=Math.min(6,Math.max(1,z));
        x+=(x-fx+getWidth()/2f)*(next/zoom-1);
        y+=(y-fy+getHeight()/2f)*(next/zoom-1);
        zoom=next; invalidate();
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        scale.onTouchEvent(e); gesture.onTouchEvent(e); return true;
    }
    @Override protected void onDraw(Canvas canvas) {
        if(image==null) return;
        float w=getWidth(),h=getHeight();
        float ratio=Math.min(w/image.getWidth(),h/image.getHeight())*zoom;
        float a=image.getWidth()*ratio/2,b=image.getHeight()*ratio/2;
        float dx=Math.max(0,a-w/2),dy=Math.max(0,b-h/2);
        x=Math.min(dx,Math.max(-dx,x)); y=Math.min(dy,Math.max(-dy,y));
        canvas.translate(w/2+x,h/2+y);
        canvas.drawBitmap(image,null,new RectF(-a,-b,a,b),paint);
    }
}
