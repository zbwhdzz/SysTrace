package com.systrace.hook.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;

/**
 * 悬浮液态玻璃快捷栏：浮在日志列表之上的椭圆玻璃胶囊，GPU 实时模糊下方滚过的内容，
 * 内含 4 个高频操作：采集（暂停/恢复）、回放、源：实时/全量、导出。
 * 内部再套一层会跟随手指/点击滑动的玻璃药丸，和整颗胶囊保持同一套液态玻璃质感。
 */
final class FloatingGlassDock extends View {

    interface OnActionListener {
        void onAction(int index);
    }

    static final int ACT_COLLECT = 0;
    static final int ACT_REPLAY = 1;
    static final int ACT_SRC = 2;
    static final int ACT_EXPORT = 3;

    private static final String[] LABELS = {"采集", "回放", "源：实时", "导出"};
    private boolean sourceFull;

    void setSourceFull(boolean full) {
        if (sourceFull != full) {
            sourceFull = full;
            invalidate();
        }
    }

    private String labelFor(int i) {
        if (i == ACT_SRC && sourceFull) return "源：全量";
        return LABELS[i];
    }

    private OnActionListener listener;
    private View backdrop;
    private boolean collectPaused;
    private boolean paused;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint liquidPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path capPath = new Path();
    private final Path pillPath = new Path();
    private final RectF capRect = new RectF();
    private final RectF pillRect = new RectF();
    private final RectF slotRect = new RectF();

    // GPU 实时背景模糊（API 31+）
    private RenderNode blurNode;
    private RenderEffect blurEffect;
    private RuntimeShader refractShader;
    private RuntimeShader highlightShader;
    private boolean refractReady;
    private final long liquidStart = SystemClock.uptimeMillis();
    private boolean hwFailed;
    private boolean snapDirty = true;
    private float blurRadiusPx;

    // 内部玻璃药丸：0..3 连续位置，点击/拖动会滑过去
    private float indicatorPos = 0f;
    private int activeSlot = 0;
    private ValueAnimator indAnim;
    private int pressedSlot = -1;
    private float downX, downY;
    private boolean dragging;
    private float pressK;
    private ValueAnimator pressAnim;

    FloatingGlassDock(Context ctx) {
        super(ctx);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        blurRadiusPx = dp(2.4f);
    }

    void setOnActionListener(OnActionListener l) {
        listener = l;
    }

    void setBackdrop(View v) {
        backdrop = v;
        snapDirty = true;
        invalidate();
    }

    void setCollectState(boolean stopped, boolean refreshPaused) {
        if (collectPaused == stopped && paused == refreshPaused) return;
        collectPaused = stopped;
        paused = refreshPaused;
        invalidate();
    }

    void refreshBackdrop() {
        snapDirty = true;
        invalidate();
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        int cw = Math.min(w - (int) dp(36), (int) dp(336));
        if (cw < (int) dp(200)) cw = Math.max((int) dp(120), w - (int) dp(16));
        int ch = (int) dp(62);
        int bottom = (int) dp(14);
        float left = (w - cw) * 0.5f;
        float top = h - bottom - ch;
        capRect.set(left, top, left + cw, top + ch);
        capPath.reset();
        capPath.addRoundRect(capRect, ch * 0.5f, ch * 0.5f, Path.Direction.CW);
        snapDirty = true;
    }

    private void ensureBlurNode(int w, int h) {
        if (blurNode != null && blurNode.getWidth() == w && blurNode.getHeight() == h) return;
        blurNode = new RenderNode("systrace_glass_backdrop");
        blurNode.setPosition(0, 0, w, h);
        blurNode.setClipToBounds(true);
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                ColorMatrix cm = new ColorMatrix();
                cm.setSaturation(1.3f);
                RenderEffect sat = RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(cm));
                RenderEffect blur = RenderEffect.createBlurEffect(blurRadiusPx, blurRadiusPx,
                        Shader.TileMode.CLAMP);
                RenderEffect base = RenderEffect.createChainEffect(sat, blur);
                // 移植 Maple 检测同款 AGSL 胶囊折射：边缘把下方黑色字迹弯折、黏连在玻璃边上
                if (Build.VERSION.SDK_INT >= 33) {
                    try {
                        if (refractShader == null) {
                            refractShader = new RuntimeShader(LiquidGlassDock.REFRACT_SHADER);
                        }
                        if (highlightShader == null) {
                            highlightShader = new RuntimeShader(LiquidGlassDock.HIGHLIGHT_SHADER);
                        }
                        float minHalf = Math.min(w, h) * 0.5f;
                        float full = Math.min(dp(18), minHalf * 0.86f);
                        refractShader.setFloatUniform("size", (float) w, (float) h);
                        refractShader.setFloatUniform("cornerRadius", h * 0.5f);
                        refractShader.setFloatUniform("refractionHeight", full);
                        refractShader.setFloatUniform("refractionAmount", full * 0.94f);
                        refractShader.setFloatUniform("depthEffect", 0f);
                        refractShader.setFloatUniform("chromaticAberration", 0f);
                        RenderEffect refractFx = RenderEffect.createRuntimeShaderEffect(refractShader, "content");
                        blurEffect = RenderEffect.createChainEffect(refractFx, base);
                        refractReady = true;
                    } catch (Throwable t) {
                        refractReady = false;
                    }
                }
                if (!refractReady) blurEffect = base;
                blurNode.setRenderEffect(blurEffect);
            } catch (Throwable t) {
                hwFailed = true;
            }
        } else {
            hwFailed = true;
        }
    }

    /** 把胶囊后面的真实列表内容录进 RenderNode 并做 GPU 高斯模糊 + 饱和度提升，随滚动逐帧跟手 */
    private boolean drawBackdropHw(Canvas c) {
        if (hwFailed || backdrop == null || Build.VERSION.SDK_INT < 31) return false;
        int w = Math.max(1, Math.round(capRect.width()));
        int h = Math.max(1, Math.round(capRect.height()));
        ensureBlurNode(w, h);
        if (blurNode == null) return false;
        int[] locB = new int[2];
        int[] locT = new int[2];
        backdrop.getLocationInWindow(locB);
        getLocationInWindow(locT);
        float sx = capRect.left - (locB[0] - locT[0]);
        float sy = capRect.top - (locB[1] - locT[1]);
        try {
            RecordingCanvas rc = blurNode.beginRecording(w, h);
            rc.drawColor(MainActivity.BG);
            rc.save();
            rc.translate(-sx, -sy);
            backdrop.draw(rc);
            rc.restore();
            blurNode.endRecording();
            c.save();
            c.clipPath(capPath);
            c.translate(capRect.left, capRect.top);
            c.drawRenderNode(blurNode);
            c.restore();
            snapDirty = false;
            return true;
        } catch (Throwable t) {
            hwFailed = true;
            try { blurNode.endRecording(); } catch (Throwable ignored) { }
            return false;
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        final float w = getWidth(), h = getHeight();
        if (capRect.width() <= 0) return;
        final float cx = capRect.centerX();
        final float cy = capRect.centerY();
        final float rx = capRect.width() * 0.5f;
        final float ry = capRect.height() * 0.5f;
        final boolean night = MainActivity.NIGHT;

        // 整颗胶囊按下时极轻微的压缩感
        float scale = 1f - 0.012f * pressK;
        if (scale != 1f) {
            c.save();
            c.scale(scale, scale, cx, cy);
        }

        // 1) 立体投影：贴着外沿的一圈极淡环境光晕 + 压在底边的接触影 + 向下渐隐的环境影
        //    全部自然衰减到 0，不靠裁剪，不会在顶上糊一圈黑晕，也不会在底部被硬切
        // 1b) 底部环境影：向下 16dp 内渐隐到 0，不超出 dock 视图底边
        c.save();
        c.translate(cx, capRect.bottom - dp(2));
        float sr1 = rx * 0.98f;
        c.scale(1f, dp(16) / sr1);
        shadowPaint.setShader(new RadialGradient(0f, 0f, sr1,
                night ? new int[]{0x5C000000, 0x3D000000, 0x14000000, 0x00000000}
                        : new int[]{0x2E000000, 0x1F000000, 0x0A000000, 0x00000000},
                new float[]{0f, 0.52f, 0.82f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(0f, 0f, sr1, shadowPaint);
        c.restore();
        // 1c) 接触影：贴底边短而集中
        c.save();
        c.translate(cx, capRect.bottom - dp(1.5f));
        float sr2 = rx * 0.82f;
        c.scale(1f, dp(6) / sr2);
        shadowPaint.setShader(new RadialGradient(0f, 0f, sr2,
                night ? new int[]{0x73000000, 0x3D000000, 0x00000000}
                        : new int[]{0x33000000, 0x1A000000, 0x00000000},
                new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(0f, 0f, sr2, shadowPaint);
        c.restore();
        shadowPaint.setShader(null);

        // 2) 实时 GPU 模糊的下方内容（低版本/异常时退化为半透明磨砂）
        boolean blurred = drawBackdropHw(c);
        if (!blurred) {
            c.save();
            c.clipPath(capPath);
            fillPaint.setShader(new LinearGradient(0f, capRect.top, 0f, capRect.bottom,
                    night ? new int[]{0x80131926, 0x66131926, 0x73101A2C}
                            : new int[]{0xB3F7FAFF, 0x99F7FAFF, 0xA6EEF5FF},
                    null, Shader.TileMode.CLAMP));
            c.drawRect(capRect, fillPaint);
            fillPaint.setShader(null);
            c.restore();
        }

        // 3) 外层玻璃：通透白霜 + 顶部柔光 + 斜向扫光
        c.save();
        c.clipPath(capPath);
        fillPaint.setShader(new LinearGradient(0f, capRect.top, 0f, capRect.bottom,
                night ? new int[]{0x24131926, 0x0A131926, 0x18101A2C}
                        : new int[]{0x12FFFFFF, 0x03FFFFFF, 0x0BF1F7FF},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(capRect, fillPaint);
        fillPaint.setShader(new RadialGradient(cx, capRect.top + ry * 0.12f, rx * 1.05f,
                night ? new int[]{0x1FFFFFFF, 0x06FFFFFF, 0x00FFFFFF}
                        : new int[]{0x3DFFFFFF, 0x0CFFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(capRect, fillPaint);
        fillPaint.setShader(new LinearGradient(capRect.left, capRect.top, capRect.right, capRect.bottom,
                new int[]{0x00FFFFFF, 0x24FFFFFF, 0x00FFFFFF},
                new float[]{0.16f, 0.36f, 0.58f}, Shader.TileMode.CLAMP));
        c.drawRect(capRect, fillPaint);
        fillPaint.setShader(null);
        c.restore();

        // 3b) Maple 流场高光膜：随滚动/触摸/滑动药丸时在玻璃表面流动的反光
        if (refractReady && highlightShader != null && Build.VERSION.SDK_INT >= 33) {
            try {
                float density = getResources().getDisplayMetrics().density;
                float elapsed = (SystemClock.uptimeMillis() - liquidStart) / 1000f;
                highlightShader.setFloatUniform("uUnit", 174f * density);
                highlightShader.setFloatUniform("uTime", 97.45f + elapsed * 0.55f);
                highlightShader.setFloatUniform("uStrength", 0.30f);
                highlightShader.setFloatUniform("uEdge", 1.0f);
                highlightShader.setFloatUniform("uDark", night ? 1f : 0f);
                highlightShader.setFloatUniform("uRim", 1.5f * density);
                highlightShader.setColorUniform("uPrimary", MainActivity.ACCENT);
                highlightShader.setColorUniform("uSecondary", 0xFF8B5CF6);
                liquidPaint.setShader(highlightShader);
                c.save();
                c.clipPath(capPath);
                c.drawRect(capRect, liquidPaint);
                c.restore();
                liquidPaint.setShader(null);
            } catch (Throwable ignored) { }
        }

        // 4) 白色 rim 描边（外沿一圈玻璃厚度）
        c.save();
        c.clipPath(capPath);
        float inset = dp(0.7f);
        RectF rim = new RectF(capRect.left + inset, capRect.top + inset,
                capRect.right - inset, capRect.bottom - inset);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(dp(1.2f));
        strokePaint.setShader(new LinearGradient(capRect.left, capRect.top, capRect.right, capRect.bottom,
                night ? new int[]{0x8CFFFFFF, 0x38FFFFFF, 0x1AFFFFFF, 0x40CFE2FF}
                        : new int[]{0xF2FFFFFF, 0xA6FFFFFF, 0x33FFFFFF, 0x55CFE2FF},
                new float[]{0f, 0.36f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(rim, rim.height() * 0.5f, rim.height() * 0.5f, strokePaint);
        strokePaint.setShader(null);
        c.restore();

        // 5) 内层玻璃药丸：会随点击/拖动在 4 格之间滑过去
        float pad = dp(6);
        float innerL = capRect.left + pad;
        float slotW = (capRect.width() - pad * 2) / LABELS.length;
        drawInnerPill(c, innerL, slotW, pad, night);

        // 6) 四个格子的图标 + 文字
        int nearest = Math.round(indicatorPos);
        for (int i = 0; i < LABELS.length; i++) {
            float l = innerL + i * slotW;
            slotRect.set(l, capRect.top + pad, l + slotW - dp(2), capRect.bottom - pad);
            boolean selected = i == nearest;
            int color;
            if (i == ACT_COLLECT) {
                if (collectPaused) color = 0xFF16A34A;
                else if (paused) color = 0xFFD97706;
                else color = MainActivity.ACCENT;
            } else if (selected) {
                color = MainActivity.ACCENT;
            } else {
                color = night ? 0xFFD7E0EE : 0xFF516074;
            }
            float scx = slotRect.centerX();
            float iconCy = slotRect.top + slotRect.height() * 0.36f;
            drawIcon(c, i, scx, iconCy, color);
            textPaint.setColor(color);
            textPaint.setTextSize(dp(10.2f));
            float baseY = slotRect.bottom - dp(9.5f);
            String label = labelFor(i);
            if (i == ACT_COLLECT) {
                if (collectPaused) label = "恢复";
                else if (paused) label = "继续";
            }
            c.drawText(label, scx, baseY, textPaint);
        }

        if (scale != 1f) c.restore();
    }

    /** 内层药丸：半透明乳白玻璃 + 白色 rim + 顶部高光 + 底部冷色折射边 */
    private void drawInnerPill(Canvas c, float innerL, float slotW, float pad, boolean night) {
        float pillW = slotW - dp(2.5f);
        float pillH = capRect.height() - pad * 2;
        float left = innerL + indicatorPos * slotW;
        pillRect.set(left, capRect.top + pad, left + pillW, capRect.bottom - pad);
        float rad = pillH * 0.5f;

        c.save();
        c.clipPath(capPath);

        // 药丸投影：只在胶囊内部，轻轻把药丸托起来
        c.save();
        c.translate(pillRect.centerX(), pillRect.centerY() + dp(1.5f));
        c.scale(1f, 0.55f);
        float sr = pillRect.width() * 0.56f;
        shadowPaint.setShader(new RadialGradient(0f, 0f, sr,
                new int[]{0x26000000, 0x14000000, 0x00000000},
                new float[]{0f, 0.64f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(0f, 0f, sr, shadowPaint);
        shadowPaint.setShader(null);
        c.restore();

        // 玻璃体
        pillPath.reset();
        pillPath.addRoundRect(pillRect, rad, rad, Path.Direction.CW);
        fillPaint.setShader(new LinearGradient(0f, pillRect.top, 0f, pillRect.bottom,
                night ? new int[]{0x33FFFFFF, 0x10FFFFFF, 0x24FFFFFF}
                        : new int[]{0x44FFFFFF, 0x14FFFFFF, 0x2AE8F2FF},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(pillPath, fillPaint);

        // 左上柔光斑
        fillPaint.setShader(new RadialGradient(pillRect.left + pillRect.width() * 0.28f,
                pillRect.top + pillRect.height() * 0.16f, pillRect.width() * 0.7f,
                new int[]{0x4DFFFFFF, 0x14FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(pillPath, fillPaint);
        fillPaint.setShader(null);

        // 白色玻璃边
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(dp(1.25f));
        strokePaint.setShader(new LinearGradient(pillRect.left, pillRect.top, pillRect.right, pillRect.bottom,
                new int[]{0xFFFFFFFF, 0x99FFFFFF, 0x40FFFFFF, 0x66D7E9FF},
                new float[]{0f, 0.35f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(pillPath, strokePaint);
        strokePaint.setShader(null);
        // 底部内侧一条冷色折射边
        strokePaint.setStrokeWidth(dp(0.8f));
        strokePaint.setColor(night ? 0x403B82F6 : 0x332563EB);
        c.save();
        c.clipPath(pillPath);
        c.drawRoundRect(pillRect, rad, rad, strokePaint);
        c.restore();

        c.restore();
    }

    private void drawIcon(Canvas c, int idx, float cx, float cy, int color) {
        iconPaint.setColor(color);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeWidth(dp(2.1f));
        if (idx == ACT_COLLECT) {
            boolean running = !collectPaused && !paused;
            if (running) {
                iconPaint.setStyle(Paint.Style.FILL);
                float bw = dp(2.7f), bh = dp(11f);
                RectF r1 = new RectF(cx - dp(4.4f), cy - bh / 2, cx - dp(4.4f) + bw, cy + bh / 2);
                RectF r2 = new RectF(cx + dp(1.7f), cy - bh / 2, cx + dp(1.7f) + bw, cy + bh / 2);
                c.drawRoundRect(r1, bw / 2, bw / 2, iconPaint);
                c.drawRoundRect(r2, bw / 2, bw / 2, iconPaint);
            } else {
                Path p = new Path();
                p.moveTo(cx - dp(4.2f), cy - dp(5.8f));
                p.lineTo(cx + dp(6.2f), cy);
                p.lineTo(cx - dp(4.2f), cy + dp(5.8f));
                p.close();
                iconPaint.setStyle(Paint.Style.FILL);
                iconPaint.setStrokeJoin(Paint.Join.ROUND);
                iconPaint.setStrokeWidth(dp(2f));
                c.drawPath(p, iconPaint);
            }
        } else if (idx == ACT_REPLAY) {
            // 回放：逆时针环形箭头，中间带播放三角
            float R = dp(8.6f);
            RectF oval = new RectF(cx - R, cy - R, cx + R, cy + R);
            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setStrokeCap(Paint.Cap.ROUND);
            c.drawArc(oval, -55f, 285f, false, iconPaint);
            // 箭头落在起始端（右上），指向顺时针回卷
            double a0 = Math.toRadians(-55);
            float ax = cx + (float) (Math.cos(a0) * R);
            float ay = cy + (float) (Math.sin(a0) * R);
            c.drawLine(ax, ay, ax + dp(1.2f), ay - dp(4.6f), iconPaint);
            c.drawLine(ax, ay, ax + dp(4.8f), ay + dp(0.4f), iconPaint);
            Path tri = new Path();
            tri.moveTo(cx - dp(2.4f), cy - dp(3.4f));
            tri.lineTo(cx + dp(3.8f), cy);
            tri.lineTo(cx - dp(2.4f), cy + dp(3.4f));
            tri.close();
            iconPaint.setStyle(Paint.Style.FILL);
            c.drawPath(tri, iconPaint);
        } else if (idx == ACT_SRC) {
            // 源：实时信号（中心点 + 左右扩散弧）
            iconPaint.setStyle(Paint.Style.FILL);
            c.drawCircle(cx, cy, dp(2.6f), iconPaint);
            iconPaint.setStyle(Paint.Style.STROKE);
            iconPaint.setStrokeCap(Paint.Cap.ROUND);
            for (int k = 0; k < 2; k++) {
                float rr = dp(6.4f) + k * dp(3.6f);
                RectF oval = new RectF(cx - rr, cy - rr, cx + rr, cy + rr);
                c.drawArc(oval, -48f, 96f, false, iconPaint);
                c.drawArc(oval, 132f, 96f, false, iconPaint);
            }
        } else {
            iconPaint.setStyle(Paint.Style.STROKE);
            float bx = dp(8f), by = dp(7.5f);
            Path tray = new Path();
            tray.moveTo(cx - bx, cy + dp(1.2f));
            tray.lineTo(cx - bx, cy + by - dp(1.5f));
            tray.quadTo(cx - bx, cy + by, cx - bx + dp(1.6f), cy + by);
            tray.lineTo(cx + bx - dp(1.6f), cy + by);
            tray.quadTo(cx + bx, cy + by, cx + bx, cy + by - dp(1.5f));
            tray.lineTo(cx + bx, cy + dp(1.2f));
            c.drawPath(tray, iconPaint);
            c.drawLine(cx, cy + dp(3.2f), cx, cy - dp(8.2f), iconPaint);
            c.drawLine(cx - dp(4.2f), cy - dp(4f), cx, cy - dp(8.4f), iconPaint);
            c.drawLine(cx + dp(4.2f), cy - dp(4f), cx, cy - dp(8.4f), iconPaint);
        }
    }

    private int hitIndex(float x, float y) {
        if (!capRect.contains(x, y)) return -1;
        float pad = dp(6);
        float innerL = capRect.left + pad;
        float slotW = (capRect.width() - pad * 2) / LABELS.length;
        int i = (int) ((x - innerL) / slotW);
        if (i < 0 || i >= LABELS.length) return -1;
        return i;
    }

    /** 根据手指 x 算出连续的药丸位置（0..3），让药丸跟手滑 */
    private float posForX(float x) {
        float pad = dp(6);
        float innerL = capRect.left + pad;
        float slotW = (capRect.width() - pad * 2) / LABELS.length;
        float p = (x - innerL) / slotW - 0.5f;
        return Math.max(0f, Math.min(LABELS.length - 1f, p));
    }

    private void animateIndicator(final float target, long dur, boolean overshoot) {
        if (indAnim != null) indAnim.cancel();
        indAnim = ValueAnimator.ofFloat(indicatorPos, target);
        indAnim.setDuration(dur);
        indAnim.setInterpolator(overshoot
                ? new PathInterpolator(0.2f, 0f, 0.1f, 1.15f)
                : new DecelerateInterpolator(1.6f));
        indAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                indicatorPos = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        indAnim.start();
    }

    private void animatePress(final float target) {
        if (pressAnim != null) pressAnim.cancel();
        pressAnim = ValueAnimator.ofFloat(pressK, target);
        pressAnim.setDuration(target > pressK ? 90 : 260);
        pressAnim.setInterpolator(target > pressK ? new DecelerateInterpolator()
                : new OvershootInterpolator(1.8f));
        pressAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                pressK = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        pressAnim.start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                int hit = hitIndex(e.getX(), e.getY());
                if (hit < 0) return false;
                pressedSlot = hit;
                dragging = true;
                downX = e.getX();
                downY = e.getY();
                if (indAnim != null) indAnim.cancel();
                animateIndicator(hit, 220, true);
                animatePress(1f);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!dragging) return false;
                if (Math.abs(e.getY() - downY) > dp(34) && hitIndex(e.getX(), e.getY()) < 0) {
                    pressedSlot = -1;
                    dragging = false;
                    animateIndicator(activeSlot, 220, true);
                    animatePress(0f);
                    return true;
                }
                if (indAnim != null) indAnim.cancel();
                float p = posForX(e.getX());
                indicatorPos = p;
                int near = Math.round(p);
                pressedSlot = near;
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP: {
                int hit = hitIndex(e.getX(), e.getY());
                dragging = false;
                animatePress(0f);
                if (hit >= 0) {
                    activeSlot = hit;
                    indicatorPos = Math.round(indicatorPos);
                    animateIndicator(hit, 200, true);
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    if (listener != null) listener.onAction(hit);
                } else {
                    animateIndicator(activeSlot, 220, true);
                }
                pressedSlot = -1;
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                dragging = false;
                pressedSlot = -1;
                animateIndicator(activeSlot, 220, true);
                animatePress(0f);
                return true;
            }
        }
        return super.onTouchEvent(e);
    }
}
