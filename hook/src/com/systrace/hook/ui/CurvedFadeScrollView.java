package com.systrace.hook.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.util.TypedValue;
import android.widget.HorizontalScrollView;

/**
 * 横向滚动容器：两端按弧形渐隐（中间淡得晚、上下淡得早），
 * 让分组面板里滑到边缘的玻璃按钮像分类栏一样柔和消失，而不是被竖直切断。
 */
final class CurvedFadeScrollView extends HorizontalScrollView {

    private static final int MW = 256, MH = 64;
    private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix maskMatrix = new Matrix();
    private Bitmap mask;
    private BitmapShader maskShader;
    private float fadePx;

    CurvedFadeScrollView(Context ctx) {
        super(ctx);
        setHorizontalScrollBarEnabled(false);
        setFadingEdgeLength(0);
        fadePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 34,
                getResources().getDisplayMetrics());
        maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        rebuildMask(w, h);
    }

    private void rebuildMask(int w, int h) {
        if (w <= 0 || h <= 0) return;
        if (mask != null) mask.recycle();
        int[] px = new int[MW * MH];
        float base = Math.max(0.06f, Math.min(0.13f, fadePx / (float) w));
        for (int y = 0; y < MH; y++) {
            float ny = Math.abs((y + 0.5f) / MH * 2f - 1f);
            float fw = base * (1f + 0.78f * ny * ny); // 上下收得更早 → 弧形边
            for (int x = 0; x < MW; x++) {
                float fx = (x + 0.5f) / MW;
                float tL = fx / fw;
                float tR = (1f - fx) / fw;
                float t = Math.min(1f, Math.min(tL, tR));
                float a = t * t * (3f - 2f * t);
                px[y * MW + x] = ((int) (a * 255f + 0.5f) << 24) | 0x00FFFFFF;
            }
        }
        mask = Bitmap.createBitmap(px, MW, MH, Bitmap.Config.ARGB_8888);
        maskShader = new BitmapShader(mask, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        maskMatrix.reset();
        maskMatrix.setScale(w / (float) MW, h / (float) MH);
        maskShader.setLocalMatrix(maskMatrix);
        maskPaint.setShader(maskShader);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (maskShader == null || w <= 0 || h <= 0) {
            super.dispatchDraw(canvas);
            return;
        }
        boolean left = canScrollHorizontally(-1);
        boolean right = canScrollHorizontally(1);
        if (!left && !right) {
            super.dispatchDraw(canvas);
            return;
        }
        // HorizontalScrollView 在 dispatchDraw 里把画布按 -scrollX 平移过，
        // 所以 saveLayer 要按内容坐标开层，蒙版再平移回视口坐标绘制。
        int sx = getScrollX();
        int save = canvas.saveLayer(sx, 0f, sx + w, h, null);
        super.dispatchDraw(canvas);
        int strip = Math.round(w * 0.24f);
        int c = canvas.save();
        canvas.translate(sx, 0f);
        if (left) {
            int s = canvas.save();
            canvas.clipRect(0, 0, strip, h);
            canvas.drawRect(0, 0, strip, h, maskPaint);
            canvas.restoreToCount(s);
        }
        if (right) {
            int s = canvas.save();
            canvas.clipRect(w - strip, 0, w, h);
            canvas.drawRect(w - strip, 0, w, h, maskPaint);
            canvas.restoreToCount(s);
        }
        canvas.restoreToCount(c);
        canvas.restoreToCount(save);
    }
}
