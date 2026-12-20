package com.systrace.hook.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;

/**
 * 弹层背后的实时毛玻璃：把当前页面真实内容录进 RenderNode，
 * 按 Maple 检测同款参数做 GPU 模糊（9dp）+ 饱和度 1.7，再绘制到弹层下方。
 * 不依赖系统窗口模糊（各家 ROM 表现不一致），保证轻透且不出现背景黑字和前景文字叠在一起。
 */
final class DialogBackdropView extends View {
    private final View source;
    private final Paint fallback = new Paint();
    private RenderNode node;
    private int nodeW, nodeH;
    private float blurPx;

    DialogBackdropView(Context c, View source) {
        super(c);
        this.source = source;
        blurPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 9f,
                getResources().getDisplayMetrics());
        setWillNotDraw(false);
    }

    private void ensureNode(int w, int h) {
        if (node != null && nodeW == w && nodeH == h) return;
        node = new RenderNode("systrace_dialog_backdrop");
        nodeW = w;
        nodeH = h;
        node.setPosition(0, 0, w, h);
        node.setClipToBounds(true);
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                ColorMatrix cm = new ColorMatrix();
                cm.setSaturation(1.7f);
                RenderEffect sat = RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(cm));
                RenderEffect blur = RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP);
                node.setRenderEffect(RenderEffect.createChainEffect(sat, blur));
            } catch (Throwable ignored) { }
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (Build.VERSION.SDK_INT < 31 || source == null) {
            fallback.setColor(MainActivity.BG);
            c.drawRect(0, 0, w, h, fallback);
            return;
        }
        boolean recording = false;
        try {
            ensureNode(w, h);
            RecordingCanvas rc = node.beginRecording(w, h);
            recording = true;
            rc.drawColor(MainActivity.BG);
            int[] ls = new int[2];
            int[] lt = new int[2];
            source.getLocationInWindow(ls);
            getLocationInWindow(lt);
            rc.save();
            rc.translate(lt[0] - ls[0], lt[1] - ls[1]);
            source.draw(rc);
            rc.restore();
            node.endRecording();
            recording = false;
            c.drawRenderNode(node);
            return;
        } catch (Throwable t) {
            if (recording) {
                try { node.endRecording(); } catch (Throwable ignored) { }
            }
        }
        fallback.setColor(MainActivity.BG);
        c.drawRect(0, 0, w, h, fallback);
    }
}
