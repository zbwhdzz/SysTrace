package com.systrace.hook.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

/** 小号液态玻璃药丸：统一委托给 GlassSurfaceDrawable，与全应用玻璃语言保持一致 */
final class GlassPillDrawable extends Drawable {

    private final GlassSurfaceDrawable inner;

    GlassPillDrawable(float radiusPx, boolean primary, boolean panel) {
        inner = new GlassSurfaceDrawable(radiusPx,
                primary ? GlassSurfaceDrawable.PRIMARY
                        : (panel ? GlassSurfaceDrawable.GLASS : GlassSurfaceDrawable.GLASS),
                MainActivity.NIGHT, false);
    }

    @Override
    public void draw(Canvas c) {
        inner.setBounds(getBounds());
        inner.draw(c);
    }

    @Override public void setAlpha(int a) { inner.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter cf) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}