package com.systrace.hook.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** 滑块圆钮：白色玻璃球 + 蓝色 rim + 底部柔影 */
final class GlassThumbDrawable extends Drawable {

    private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int size;
    private final boolean night;

    GlassThumbDrawable(int sizePx) {
        size = sizePx;
        night = MainActivity.NIGHT;
        rim.setStyle(Paint.Style.STROKE);
    }

    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }

    @Override
    public void draw(Canvas c) {
        float w = getBounds().width(), h = getBounds().height();
        if (w <= 0 || h <= 0) return;
        float cx = getBounds().left + w * 0.5f, cy = getBounds().top + h * 0.5f;
        float r = Math.min(w, h) * 0.5f - w * 0.08f;
        c.save();
        c.translate(cx, cy + r * 0.28f);
        c.scale(1f, 0.55f);
        shadow.setShader(new RadialGradient(0f, 0f, r * 1.5f,
                new int[]{0x3D000000, 0x14000000, 0x00000000},
                new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(0f, 0f, r * 1.5f, shadow);
        shadow.setShader(null);
        c.restore();

        body.setShader(new LinearGradient(cx, cy - r, cx, cy + r,
                new int[]{0xFFFFFFFF, night ? 0xFFE9EFFA : 0xFFF5F9FF, night ? 0xFFCBD8EC : 0xFFDEE9FA},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, body);
        body.setShader(null);
        rim.setStrokeWidth(r * 0.13f);
        rim.setShader(new LinearGradient(cx - r, cy - r, cx + r, cy + r,
                new int[]{0xCCFFFFFF, 0x66FFFFFF, night ? 0xAA7FB0F5 : 0xAA2563EB},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r - rim.getStrokeWidth() * 0.5f, rim);
        rim.setShader(null);
    }

    @Override public void setAlpha(int a) { }
    @Override public void setColorFilter(ColorFilter cf) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}