package com.huangenxu.tvx;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** Scales the approved dark background and violet edge lighting to the TV viewport. */
final class TvBackdrop extends Drawable {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path curve=new Path();
    private Shader background,glow,rim;

    @Override protected void onBoundsChange(Rect bounds){
        float w=bounds.width(),h=bounds.height();
        if(w<=0||h<=0)return;
        background=new LinearGradient(0,0,w,h,0xff080511,0xff11061f,Shader.TileMode.CLAMP);
        glow=new RadialGradient(w*.81f,h*.94f,w*.52f,
            new int[]{0xff4c117d,0xff1d0937,0x00100720},new float[]{0,.53f,1},Shader.TileMode.CLAMP);
        rim=new LinearGradient(0,h,w,h,new int[]{0x00693db1,0xff6e22c2,0x20693db1,0xffaf5fff},
            new float[]{0,.21f,.63f,1},Shader.TileMode.CLAMP);
        curve.reset();curve.moveTo(0,h*.79f);
        curve.cubicTo(w*.27f,h*1.01f,w*.52f,h*1.13f,w*.77f,h*.87f);
        curve.cubicTo(w*.88f,h*.77f,w*.94f,h*.69f,w,h*.67f);
    }

    @Override public void draw(Canvas canvas){
        Rect bounds=getBounds();
        int save=canvas.save();
        canvas.translate(bounds.left,bounds.top);
        paint.setStyle(Paint.Style.FILL);paint.setShader(background);
        canvas.drawRect(0,0,bounds.width(),bounds.height(),paint);
        paint.setShader(glow);canvas.drawRect(0,0,bounds.width(),bounds.height(),paint);
        paint.setStyle(Paint.Style.STROKE);paint.setShader(rim);
        paint.setStrokeWidth(2);canvas.drawPath(curve,paint);
        canvas.restoreToCount(save);
    }

    @Override public void setAlpha(int alpha){}
    @Override public void setColorFilter(ColorFilter filter){}
    @Override public int getOpacity(){return PixelFormat.OPAQUE;}
}
