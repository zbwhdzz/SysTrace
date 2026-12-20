package com.systrace.hook.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** 齿轮图标：圆润 8 齿 + 镂空轴孔，按下缩一下，固定大小，不怕被文字抢走点击 */
final class GearView extends View {
    private static final int TEETH = 8;
    private static final int SAMPLES = 192;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final int color;
    private final boolean hole;
    private final float frac;

    GearView(Context c, int color, boolean hole) {
        this(c, color, hole, 1f);
    }

    GearView(Context c, int color, boolean hole, float frac) {
        super(c);
        this.color = color;
        this.hole = hole;
        this.frac = frac;
        Motion.press(this);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = Math.min(getWidth(), getHeight()) * frac;
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float ro = w * 0.47f;       // 齿顶半径
        float rb = w * 0.345f;      // 齿根半径
        float rh = w * 0.155f;      // 镂空轴孔半径

        double step = 2 * Math.PI / TEETH;
        // 每个齿的角向占位：齿顶平台半宽 + 两侧平滑过渡带
        double flat = 0.105 * step;
        double flank = 0.105 * step;

        path.reset();
        path.setFillType(Path.FillType.EVEN_ODD);
        boolean first = true;
        for (int i = 0; i < SAMPLES; i++) {
            double a = -Math.PI / 2 + (i * 2 * Math.PI / SAMPLES);
            // 落到 [-step/2, step/2] 的齿周期坐标，0 为齿中心
            double m = (a + Math.PI / 2) % step;
            if (m < 0) m += step;
            if (m > step / 2) m -= step;
            double ad = Math.abs(m);
            double u = (ad - flat) / flank;    // 0=齿顶平台边缘，1=齿根
            double r;
            if (u <= 0) {
                r = ro;
            } else if (u >= 1) {
                r = rb;
            } else {
                double s = u * u * (3 - 2 * u); // smoothstep
                r = ro + (rb - ro) * s;
            }
            float x = (float) (cx + Math.cos(a) * r);
            float y = (float) (cy + Math.sin(a) * r);
            if (first) { path.moveTo(x, y); first = false; }
            else path.lineTo(x, y);
        }
        path.close();
        // 轴孔用反向圆还是同向圆都行，EVEN_ODD 直接镂空，透明底也能透出玻璃
        path.addCircle(cx, cy, rh, Path.Direction.CCW);

        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawPath(path, p);
    }
}