package com.systrace.hook.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** 分类胶囊右侧的搜索小球：收起时是液态玻璃圆钮，展开时变蓝显示关闭叉；有生效筛选时带小圆点 */
final class SearchBallView extends View {
    private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final boolean night;
    private boolean expanded;
    private boolean filterActive;

    SearchBallView(Context c) {
        super(c);
        night = MainActivity.NIGHT;
        icon.setStyle(Paint.Style.STROKE);
        icon.setStrokeCap(Paint.Cap.ROUND);
        icon.setStrokeJoin(Paint.Join.ROUND);
        setClickable(true);
        setFocusable(true);
    }

    void setExpanded(boolean e) {
        if (expanded != e) { expanded = e; invalidate(); }
    }

    void setFilterActive(boolean a) {
        if (filterActive != a) { filterActive = a; invalidate(); }
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w * 0.5f, cy = h * 0.5f;
        float r = Math.min(w, h) * 0.5f - dp(2.2f);
        clip.reset();
        clip.addCircle(cx, cy, r, Path.Direction.CW);

        // 底部柔影（让小球浮在页面上，跟底栏胶囊一个语言）
        c.save();
        c.translate(cx, cy + dp(2.4f));
        c.scale(1f, 0.72f);
        shadow.setShader(new RadialGradient(0f, 0f, r * 1.08f,
                new int[]{0x24000000, 0x10000000, 0x00000000},
                new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(0f, 0f, r * 1.08f, shadow);
        shadow.setShader(null);
        c.restore();

        // 玻璃体 / 展开态主色体
        int c1, c2, c3;
        if (expanded) {
            c1 = 0xEE2563EB; c2 = 0xE01D4ED8; c3 = 0xE71E40AF;
            if (night) { c1 = 0xEE2E6FE8; c2 = 0xE01F54C4; c3 = 0xE71B3F98; }
        } else if (night) {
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
                expanded ? new int[]{0x59FFFFFF, 0x1AFFFFFF, 0x00FFFFFF}
                         : (night ? new int[]{0x3DFFFFFF, 0x0FFFFFFF, 0x00FFFFFF}
                                  : new int[]{0x8CFFFFFF, 0x24FFFFFF, 0x00FFFFFF}),
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(clip, shine);
        shine.setShader(null);

        // rim
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(Math.max(dp(1f), r * 0.045f));
        rim.setShader(new LinearGradient(cx - r, cy - r, cx + r, cy + r,
                expanded ? new int[]{0xCCFFFFFF, 0x66FFFFFF, 0x33FFFFFF, 0x66BFDBFE}
                         : (night ? new int[]{0x73FFFFFF, 0x33FFFFFF, 0x14FFFFFF, 0x33CFE2FF}
                                  : new int[]{0xFFFFFFFF, 0xB3FFFFFF, 0x4DFFFFFF, 0x73CFE2FF}),
                new float[]{0f, 0.36f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, rim);
        rim.setShader(null);

        // 图标：收起＝放大镜，展开＝关闭叉
        icon.setColor(expanded ? 0xFFFFFFFF : MainActivity.ACCENT);
        icon.setStrokeWidth(dp(2.25f));
        if (expanded) {
            float d = r * 0.30f;
            c.drawLine(cx - d, cy - d, cx + d, cy + d, icon);
            c.drawLine(cx + d, cy - d, cx - d, cy + d, icon);
        } else {
            float lr = r * 0.30f;
            float lx = cx - r * 0.10f, ly = cy - r * 0.10f;
            c.drawCircle(lx, ly, lr, icon);
            float sx = lx + lr * 0.71f, sy = ly + lr * 0.71f;
            c.drawLine(sx, sy, cx + r * 0.40f, cy + r * 0.40f, icon);
        }

        // 有生效筛选且收起时：右上角小圆点提示
        if (!expanded && filterActive) {
            float dx = cx + r * 0.56f, dy = cy - r * 0.56f, dr = dp(4.4f);
            dot.setColor(0xFFFFFFFF);
            c.drawCircle(dx, dy, dr + dp(1.8f), dot);
            dot.setColor(MainActivity.ACCENT);
            c.drawCircle(dx, dy, dr, dot);
        }
    }
}
