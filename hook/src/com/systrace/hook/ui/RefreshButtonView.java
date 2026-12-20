package com.systrace.hook.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** 搜索小球下方的刷新圆钮：与搜索球同款液态玻璃，点击时箭头轻转一圈 */
final class RefreshButtonView extends View {
    private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final Path arrow = new Path();
    private final RectF oval = new RectF();
    private float angle;
    private ValueAnimator spinAnim;

    RefreshButtonView(Context c) {
        super(c);
        icon.setStyle(Paint.Style.STROKE);
        icon.setStrokeCap(Paint.Cap.ROUND);
        icon.setStrokeJoin(Paint.Join.ROUND);
        setClickable(true);
        setFocusable(true);
        setContentDescription("刷新");
    }

    void spin() {
        if (spinAnim != null) spinAnim.cancel();
        spinAnim = ValueAnimator.ofFloat(0f, 360f);
        spinAnim.setDuration(460);
        spinAnim.setInterpolator(new DecelerateInterpolator(1.8f));
        spinAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                angle = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        spinAnim.start();
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (spinAnim != null) { spinAnim.cancel(); spinAnim = null; }
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        boolean night = MainActivity.NIGHT;
        float cx = w * 0.5f, cy = h * 0.5f;
        float r = Math.min(w, h) * 0.5f - dp(2.2f);
        clip.reset();
        clip.addCircle(cx, cy, r, Path.Direction.CW);

        // 底部柔影，和搜索球、底栏胶囊保持同一层浮起语言
        c.save();
        c.translate(cx, cy + dp(2.2f));
        c.scale(1f, 0.72f);
        shadow.setShader(new RadialGradient(0f, 0f, r * 1.08f,
                new int[]{0x22000000, 0x0E000000, 0x00000000},
                new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(0f, 0f, r * 1.08f, shadow);
        shadow.setShader(null);
        c.restore();

        // 玻璃体
        int c1, c2, c3;
        if (night) {
            c1 = 0x5CFFFFFF; c2 = 0x2EFFFFFF; c3 = 0x4DFFFFFF;
        } else {
            c1 = 0xD9FFFFFF; c2 = 0x8CF6FAFF; c3 = 0xB8E8F2FF;
        }
        body.setShader(new LinearGradient(cx, cy - r, cx, cy + r,
                new int[]{c1, c2, c3}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(clip, body);
        body.setShader(null);

        // 左上柔光
        shine.setShader(new RadialGradient(cx - r * 0.36f, cy - r * 0.48f, r * 1.35f,
                night ? new int[]{0x3DFFFFFF, 0x0FFFFFFF, 0x00FFFFFF}
                      : new int[]{0x8CFFFFFF, 0x24FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(clip, shine);
        shine.setShader(null);

        // rim
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(Math.max(dp(1f), r * 0.045f));
        rim.setShader(new LinearGradient(cx - r, cy - r, cx + r, cy + r,
                night ? new int[]{0x73FFFFFF, 0x33FFFFFF, 0x14FFFFFF, 0x33CFE2FF}
                      : new int[]{0xFFFFFFFF, 0xB3FFFFFF, 0x4DFFFFFF, 0x73CFE2FF},
                new float[]{0f, 0.36f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, rim);
        rim.setShader(null);

        // 刷新图标：缺口在右上、箭头落在顶端的顺时针圆弧
        icon.setColor(MainActivity.ACCENT);
        icon.setStrokeWidth(dp(2.1f));
        float ir = r * 0.30f;
        oval.set(cx - ir, cy - ir, cx + ir, cy + ir);
        c.save();
        c.rotate(angle, cx, cy);
        c.drawArc(oval, -30f, 300f, false, icon);
        float ex = cx, ey = cy - ir;
        float head = ir * 0.62f;
        arrow.reset();
        arrow.moveTo(ex + head * 0.86f, ey);
        arrow.lineTo(ex - head * 0.12f, ey - head * 0.62f);
        arrow.lineTo(ex - head * 0.12f, ey + head * 0.62f);
        arrow.close();
        icon.setStyle(Paint.Style.FILL);
        c.drawPath(arrow, icon);
        icon.setStyle(Paint.Style.STROKE);
        c.restore();
    }
}