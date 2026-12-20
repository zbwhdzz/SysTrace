package com.systrace.hook.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/** 24 小时双端时间条：液态玻璃凹槽轨道 + 蓝色玻璃已选区 + 白色玻璃旋钮；a>b 表示跨天 */
final class TimeBar extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tx = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final GlassSurfaceDrawable track;
    private final RectF rf = new RectF();
    private final float d;
    private final boolean night;
    private int a = 0, b = 23;
    private int drag = -1;
    private Runnable onChange;

    TimeBar(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        night = MainActivity.NIGHT;
        tx.setTextSize(9 * d);
        tx.setTextAlign(Paint.Align.CENTER);
        track = new GlassSurfaceDrawable(100f, GlassSurfaceDrawable.INPUT, night, false);
    }

    void setRange(int x, int y) {
        a = Math.max(0, Math.min(23, x));
        b = Math.max(0, Math.min(23, y));
        invalidate();
    }

    int a() { return a; }

    int b() { return b; }

    void setOnChange(Runnable r) { onChange = r; }

    private float pad() { return 16 * d; }

    private float ty() { return getHeight() * 0.40f; }

    private float xOf(int h) { return pad() + (getWidth() - 2 * pad()) * h / 23f; }

    private void drawRange(Canvas c, float x1, float x2, float y) {
        if (x2 - x1 < 1f) return;
        rf.set(x1, y - 5 * d, x2, y + 5 * d);
        float r = 5 * d;
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0, y - 5 * d, 0, y + 5 * d,
                new int[]{0xFF7CB6FF, 0xFF2563EB, night ? 0xFF1B45B0 : 0xFF1D4ED8},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(rf, r, r, p);
        p.setShader(null);
        // 顶部高光
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.2f * d);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(0x66FFFFFF);
        c.drawLine(x1 + r, y - 2.4f * d, x2 - r, y - 2.4f * d, p);
        p.setStyle(Paint.Style.FILL);
    }

    @Override
    protected void onDraw(Canvas c) {
        float y = ty(), pa = pad(), right = getWidth() - pa;
        // 玻璃凹槽轨道
        track.setBounds((int) pa, (int) (y - 5 * d), (int) right, (int) (y + 5 * d));
        track.draw(c);

        if (a <= b) {
            drawRange(c, xOf(a), xOf(b), y);
        } else {                                   // 跨天：22 点 → 次日 6 点
            drawRange(c, xOf(a), right, y);
            drawRange(c, pa, xOf(b), y);
        }

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(2 * d);
        for (int h = 0; h <= 23; h++) {
            boolean big = h % 6 == 0;
            p.setColor(big ? MainActivity.DIM : (night ? 0x66FFFFFF : 0x55809AB8));
            float x = xOf(h);
            c.drawLine(x, y + 8 * d, x, y + (big ? 15 : 12) * d, p);
        }
        tx.setColor(MainActivity.DIM);
        for (int h = 0; h <= 23; h += 6) {
            c.drawText(String.format(Locale.US, "%02d", h), xOf(h), y + 28 * d, tx);
        }
        c.drawText("23", xOf(23), y + 28 * d, tx);

        for (int i = 0; i < 2; i++) {
            float x = xOf(i == 0 ? a : b);
            boolean act = drag == i;
            float r = (act ? 11.5f : 9.5f) * d;
            // 底部柔影
            c.save();
            c.translate(x, y + r * 0.32f);
            c.scale(1f, 0.55f);
            shadow.setShader(new RadialGradient(0f, 0f, r * 1.6f,
                    new int[]{0x40000000, 0x14000000, 0x00000000},
                    new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(0f, 0f, r * 1.6f, shadow);
            shadow.setShader(null);
            c.restore();

            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(x, y - r, x, y + r,
                    new int[]{0xFFFFFFFF, night ? 0xFFE9EFFA : 0xFFF5F9FF, night ? 0xFFCBD8EC : 0xFFDEE9FA},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, p);
            p.setShader(null);

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth((act ? 2.8f : 2.2f) * d);
            p.setColor(act ? MainActivity.ACCENT : (night ? 0xFF7FB0F5 : 0xFF2563EB));
            c.drawCircle(x, y, r - p.getStrokeWidth() * 0.5f, p);
            // 中心蓝点
            p.setStyle(Paint.Style.FILL);
            p.setColor(act ? MainActivity.ACCENT : 0xCC2563EB);
            c.drawCircle(x, y, (act ? 3.2f : 2.4f) * d, p);
            // 左上高光
            p.setColor(0x99FFFFFF);
            c.drawCircle(x - r * 0.32f, y - r * 0.34f, r * 0.16f, p);
        }
        p.setStyle(Paint.Style.FILL);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (getWidth() <= 0) return false;
        float x = e.getX();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                float da = Math.abs(x - xOf(a)), db = Math.abs(x - xOf(b));
                drag = da <= db ? 0 : 1;
                if (Math.min(da, db) > 26 * d) {
                    move(x);
                    drag = Math.abs(x - xOf(a)) <= Math.abs(x - xOf(b)) ? 0 : 1;
                }
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                move(x);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                drag = -1;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                invalidate();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    private void move(float x) {
        int h = Math.round((x - pad()) / Math.max(1f, getWidth() - 2 * pad()) * 23f);
        h = Math.max(0, Math.min(23, h));
        if (drag == 0) a = h;                      // 允许拖过头，a > b 就是跨天
        else if (drag == 1) b = h;
        if (onChange != null) onChange.run();
        invalidate();
    }
}