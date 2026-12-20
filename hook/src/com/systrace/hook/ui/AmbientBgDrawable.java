package com.systrace.hook.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** 全屏环境底：柔和冷色光斑铺底，让半透明玻璃表面有颜色可以透、可以糊，不再是一块死白 */
final class AmbientBgDrawable extends Drawable {

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean night;

    AmbientBgDrawable(boolean night) {
        this.night = night;
    }

    @Override
    public void draw(Canvas c) {
        float w = getBounds().width(), h = getBounds().height();
        if (w <= 0 || h <= 0) return;
        c.drawColor(night ? 0xFF0B1118 : 0xFFF2F6FC);
        float big = Math.max(w, h);
        if (night) {
            blob(c, w * 0.88f, h * 0.06f, big * 0.52f, 0x553B6FD8);
            blob(c, w * 0.02f, h * 0.30f, big * 0.55f, 0x40312A78);
            blob(c, w * 0.75f, h * 0.88f, big * 0.50f, 0x402050A0);
            blob(c, w * 0.20f, h * 0.74f, big * 0.45f, 0x331E6E78);
        } else {
            blob(c, w * 0.88f, h * 0.05f, big * 0.52f, 0x552C7BF0);
            blob(c, w * 0.00f, h * 0.32f, big * 0.55f, 0x442EB8C9);
            blob(c, w * 0.72f, h * 0.88f, big * 0.50f, 0x339B7CF5);
            blob(c, w * 0.18f, h * 0.72f, big * 0.45f, 0x2E6EE7D8);
        }
    }

    private void blob(Canvas c, float cx, float cy, float r, int color) {
        int core = color;
        int mid = (color & 0x00FFFFFF) | (((color >>> 24) * 55 / 100) << 24);
        p.setShader(new RadialGradient(cx, cy, r, new int[]{core, mid, 0x00000000},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, p);
        p.setShader(null);
    }

    @Override public void setAlpha(int a) { }
    @Override public void setColorFilter(ColorFilter cf) { }
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}