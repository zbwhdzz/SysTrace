package com.systrace.hook.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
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
import android.view.SoundEffectConstants;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.OverScroller;

/**
 * 日志分类「液态玻璃」标签栏。
 *
 * 移植自 Maple 检测的液态玻璃交互：
 *  - 平时是半透明玻璃胶囊 + 选中态滑动的圆角药丸；
 *  - 长按任意分类后，一颗真实折射的玻璃液滴跟着手指左右滑动，
 *    放大并弯折下方文字，边缘带色散/高光/内阴影；
 *  - 滑到任意分类松手即切换；滑动时把手指拖到胶囊左右边缘会自动滚动。
 *
 * Android 13+ 用 AGSL RuntimeShader + RenderNode 做真实折射与色散，
 * 低版本或硬件加速不可用时退化为放大镜版本，交互一致。
 */
final class LiquidGlassDock extends View {

    interface OnPickListener {
        void onPick(String code);
    }

    interface OnPreviewListener {
        void onPreview(String code, int dir);
        void onPreviewCancel(String code);
    }

    // 以下两段 AGSL 与 Maple 检测的液态玻璃保持同一套算法（反编译自 com.maple.detect）：
    //  1) r() 折光层：圆角矩形/胶囊 SDF，只在距边缘 refractionHeight 的范围内用 circleMap 弯折采样，
    //     内部像素原样保留（不是放大镜），可带深度感和色散；
    //  2) d() 动态高光层：由 uTime 驱动的多层 sin/cos 流场，在玻璃表面形成会流动的 rim/lip/body 彩色高光膜。
    static final String REFRACT_SHADER =
            "uniform shader content;\n" +
            "uniform float2 size;\n" +
            "uniform float cornerRadius;\n" +
            "uniform float refractionHeight;\n" +
            "uniform float refractionAmount;\n" +
            "uniform float depthEffect;\n" +
            "uniform float chromaticAberration;\n" +
            "float sdRoundedRect(float2 coord, float2 halfSize, float radius) {\n" +
            "    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));\n" +
            "    float outside = length(max(cornerCoord, 0.0)) - radius;\n" +
            "    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);\n" +
            "    return outside + inside;\n" +
            "}\n" +
            "float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {\n" +
            "    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));\n" +
            "    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {\n" +
            "        return sign(coord) * normalize(max(cornerCoord, 0.0));\n" +
            "    }\n" +
            "    float gradX = step(cornerCoord.y, cornerCoord.x);\n" +
            "    return sign(coord) * float2(gradX, 1.0 - gradX);\n" +
            "}\n" +
            "float circleMap(float x) {\n" +
            "    return 1.0 - sqrt(1.0 - x * x);\n" +
            "}\n" +
            "half4 main(float2 coord) {\n" +
            "    float2 halfSize = size * 0.5;\n" +
            "    float2 centered = coord - halfSize;\n" +
            "    float radius = min(cornerRadius, min(halfSize.x, halfSize.y));\n" +
            "    float sd = sdRoundedRect(centered, halfSize, radius);\n" +
            "    if (-sd >= refractionHeight) {\n" +
            "        return content.eval(coord);\n" +
            "    }\n" +
            "    sd = min(sd, 0.0);\n" +
            "    float d = circleMap(1.0 - -sd / refractionHeight) * -refractionAmount;\n" +
            "    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));\n" +
            "    float2 grad = normalize(gradSdRoundedRect(centered, halfSize, gradRadius) + depthEffect * normalize(centered + 0.0001));\n" +
            "    float2 refracted = coord + d * grad;\n" +
            "    if (chromaticAberration <= 0.0) {\n" +
            "        return content.eval(refracted);\n" +
            "    }\n" +
            "    float intensity = chromaticAberration * ((centered.x * centered.y) / (halfSize.x * halfSize.y));\n" +
            "    float2 spread = d * grad * intensity;\n" +
            "    half4 red = content.eval(refracted + spread);\n" +
            "    half4 green = content.eval(refracted);\n" +
            "    half4 blue = content.eval(refracted - spread);\n" +
            "    return half4(red.r, green.g, blue.b, (red.a + green.a + blue.a) / 3.0);\n" +
            "}\n";

    static final String HIGHLIGHT_SHADER =
            "uniform float uUnit;\n" +
            "uniform float uTime;\n" +
            "uniform float uStrength;\n" +
            "uniform float uEdge;\n" +
            "uniform float uDark;\n" +
            "uniform float uRim;\n" +
            "layout(color) uniform half4 uPrimary;\n" +
            "layout(color) uniform half4 uSecondary;\n" +
            "half4 main(float2 fragCoord) {\n" +
            "    float2 p = fragCoord / uUnit;\n" +
            "    float t = uTime;\n" +
            "    float s1 = 0.92 * p.y + 0.31 * t;\n" +
            "    float s2 = 0.81 * p.x - 0.27 * t + 1.7;\n" +
            "    float2 q = p + 0.36 * float2(sin(s1), sin(s2));\n" +
            "    float s3 = 1.65 * q.y - 0.23 * t + 2.4;\n" +
            "    float s4 = 1.45 * q.x + 0.25 * t + 0.3;\n" +
            "    float2 r = q + 0.17 * float2(sin(s3), sin(s4));\n" +
            "    float a = 1.05 * r.x + 0.62 * r.y + 0.13 * t;\n" +
            "    float b = -0.48 * r.x + 1.25 * r.y - 0.11 * t + 1.2;\n" +
            "    float f = 0.55 * sin(a) + 0.45 * sin(b);\n" +
            "    float ca = 0.55 * cos(a);\n" +
            "    float cb = 0.45 * cos(b);\n" +
            "    float2 gr = float2(ca * 1.05 - cb * 0.48, ca * 0.62 + cb * 1.25);\n" +
            "    float2 gq = float2(gr.x + gr.y * 0.2465 * cos(s4), gr.x * 0.2805 * cos(s3) + gr.y);\n" +
            "    float2 g = float2(gq.x + gq.y * 0.2916 * cos(s2), gq.x * 0.3312 * cos(s1) + gq.y);\n" +
            "    float gl = max(length(g), 0.12);\n" +
            "    float d = (f - 0.18) * uUnit / gl;\n" +
            "    float rim = exp(-(d * d) / (uRim * uRim));\n" +
            "    float lipD = (d - 3.2 * uRim) / (2.2 * uRim);\n" +
            "    float lip = exp(-lipD * lipD);\n" +
            "    float body = clamp(0.5 + d / (12.0 * uRim), 0.0, 1.0);\n" +
            "    float depth = clamp(d / (0.6 * uUnit), 0.0, 1.0);\n" +
            "    float2 n = -g / gl;\n" +
            "    float lit = clamp(n.x * -0.45 + n.y * -0.89, -1.0, 1.0);\n" +
            "    float litP = max(lit, 0.0);\n" +
            "    float litN = max(-lit, 0.0);\n" +
            "    float3 tint = mix(float3(uPrimary.rgb), float3(uSecondary.rgb), 0.55);\n" +
            "    float3 rimColor = mix(float3(1.0), float3(uSecondary.rgb), 0.45 * uDark);\n" +
            "    float k = uStrength;\n" +
            "    float aBody = k * mix(0.050 * body + 0.025 * depth, 0.030 * body + 0.020 * depth, uDark);\n" +
            "    float aRim = k * uEdge * rim * mix(0.22 + 0.45 * litP, 0.07 + 0.16 * litP, uDark);\n" +
            "    float aLip = k * uEdge * lip * litN * mix(0.20, 0.06, uDark);\n" +
            "    float aShade = k * uEdge * rim * litN * 0.06 * (1.0 - uDark);\n" +
            "    float3 col = tint * aBody;\n" +
            "    float alpha = aBody;\n" +
            "    col = float3(uPrimary.rgb) * 0.6 * aShade + col * (1.0 - aShade);\n" +
            "    alpha = aShade + alpha * (1.0 - aShade);\n" +
            "    col = rimColor * aLip + col * (1.0 - aLip);\n" +
            "    alpha = aLip + alpha * (1.0 - aLip);\n" +
            "    col = rimColor * aRim + col * (1.0 - aRim);\n" +
            "    alpha = aRim + alpha * (1.0 - aRim);\n" +
            "    float dither = (fract(52.9829189 * fract(dot(fragCoord, float2(0.06711056, 0.00583715)))) - 0.5) * (2.0 / 255.0);\n" +
            "    alpha = clamp(alpha + dither, 0.0, 1.0);\n" +
            "    col = min(clamp(col + dither, 0.0, 1.0), float3(alpha));\n" +
            "    return half4(half3(col), half(alpha));\n" +
            "}\n";

    private static final int MODE_NONE = 0;
    private static final int MODE_PENDING = 1;
    private static final int MODE_DRAG = 2;
    private static final int MODE_LENS = 3;

    private final String[] codes;
    private final String[] labels;
    private final float d;
    private OnPickListener pickListener;
    private OnPreviewListener previewListener;

    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outerStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint darkArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fallbackPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);

    private final Path pillPath = new Path();
    private final RectF pillRect = new RectF();
    private final RectF ovalRect = new RectF();
    private final Matrix fallbackMatrix = new Matrix();

    private Shader ambientShaderA, ambientShaderB;
    private Shader pillFillShader;
    private Shader sheenShader;

    private final int[] itemWidths;
    private final int[] itemLefts;
    private int innerPad, gap, itemH, pillH, cy;
    private int pillL, pillR, pillTop, pillBottom;
    private int totalW, maxScroll;
    private int scrollOffset;
    private int selIndex;
    private float selPos;
    private ValueAnimator selAnim;
    private boolean laidOut;

    private final OverScroller scroller;
    private VelocityTracker velocityTracker;
    private final int touchSlop;
    private int mode = MODE_NONE;
    private float downX, downY, lastX, lastY;
    private final Runnable longPressRunnable = new Runnable() {
        @Override public void run() {
            if (mode == MODE_PENDING) startLens();
        }
    };

    // 液滴镜头：椭圆（蓝色选中药丸长按后展开而成）
    private final int lensRx;
    private final int lensRy;
    private float lensX;
    private float lensRxCur;
    private float lensRyCur;
    private float lensMorph = 1f;
    private float lensAlpha = 1f;
    private long liquidStart;
    private boolean lensActive;
    private int lensTarget = -1;
    private int lensMask = 0;
    private int autoDir;
    private ValueAnimator lensInAnim, lensExitAnim;
    private Bitmap snap;
    private Canvas snapCanvas;
    private GlLens glLens;
    private boolean glFailed;

    private final Runnable liquidTick = new Runnable() {
        @Override public void run() {
            if (lensActive) {
                invalidate();
                postOnAnimation(this);
            }
        }
    };

    private final Runnable autoScrollRunnable = new Runnable() {
        @Override public void run() {
            if (mode != MODE_LENS || autoDir == 0 || maxScroll <= 0) return;
            int step = Math.round(3.4f * d);
            int before = scrollOffset;
            scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset + autoDir * step));
            if (scrollOffset != before) {
                updateLensTarget(true);
                syncLensMask();
                refreshSnapshot();
                invalidate();
                postOnAnimation(this);
            }
        }
    };

    LiquidGlassDock(Context c, String[] codes, String[] names, String selectedCode) {
        super(c);
        this.codes = codes;
        this.labels = names;
        d = c.getResources().getDisplayMetrics().density;
        itemWidths = new int[codes.length];
        itemLefts = new int[codes.length];
        innerPad = Math.round(6f * d);
        gap = Math.round(2f * d);
        itemH = Math.round(38f * d);
        pillH = Math.round(50f * d);
        lensRx = Math.round(48f * d);
        lensRy = Math.round(34f * d);

        setWillNotDraw(false);
        setClickable(true);
        setFocusable(true);
        setContentDescription("日志分类，长按并左右滑动可看到液态玻璃放大镜并切换分类");

        textPaint.setTextSize(sp(12.5f));
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setTextAlign(Paint.Align.CENTER);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(Math.max(1f, d));
        outerStroke.setStyle(Paint.Style.STROKE);
        outerStroke.setStrokeWidth(Math.max(1f, d));
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(1.35f * d);
        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setStrokeWidth(2.1f * d);
        specPaint.setStyle(Paint.Style.FILL);
        darkArcPaint.setStyle(Paint.Style.STROKE);
        darkArcPaint.setStrokeCap(Paint.Cap.ROUND);
        darkArcPaint.setStrokeWidth(1.7f * d);
        darkArcPaint.setColor(0x30000000);
        highPaint.setStyle(Paint.Style.STROKE);
        highPaint.setStrokeWidth(1.2f * d);
        tintPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setStyle(Paint.Style.FILL);
        fillPaint.setStyle(Paint.Style.FILL);

        touchSlop = ViewConfiguration.get(c).getScaledTouchSlop();
        scroller = new OverScroller(c);

        if (Build.VERSION.SDK_INT >= 33) {
            try {
                glLens = new GlLens(REFRACT_SHADER, HIGHLIGHT_SHADER);
            } catch (Throwable t) {
                android.util.Log.e("SysTraceGlass", "construct failed", t);
                glLens = null;
            }
        }
        selIndex = Math.max(0, indexOf(selectedCode));
        selPos = selIndex;

        // 镜头高光、阴影、边缘渐变（坐标原点=镜头中心）
        rimPaint.setShader(new LinearGradient(-lensRx, -lensRy, lensRx, lensRy,
                new int[]{0xF2FFFFFF, 0x70FFFFFF, 0x1FFFFFFF, 0x99D3E2FF},
                new float[]{0f, 0.34f, 0.68f, 1f}, Shader.TileMode.CLAMP));
        arcPaint.setColor(0xE6FFFFFF);
        sheenShader = new RadialGradient(-lensRx * 0.33f, -lensRy * 0.38f, lensRx * 0.62f,
                new int[]{0x66FFFFFF, 0x1FFFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        fallbackPaint.setAntiAlias(true);
    }

    void setOnPickListener(OnPickListener l) {
        pickListener = l;
    }

    void setOnPreviewListener(OnPreviewListener l) {
        previewListener = l;
    }

    void setSelectedCat(String code) {
        int idx = indexOf(code);
        if (idx < 0) return;
        if (idx != selIndex) selectIndex(idx, true);
    }

    private int indexOf(String code) {
        if (code == null) return 0;
        for (int i = 0; i < codes.length; i++) {
            if (code.equals(codes[i])) return i;
        }
        return 0;
    }

    private boolean night() {
        return (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    private float sp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v,
                getResources().getDisplayMetrics());
    }

    private int dp(float v) {
        return Math.round(v * d);
    }

    private static int withAlpha(int color, int a) {
        return (color & 0x00FFFFFF) | ((Math.max(0, Math.min(255, a))) << 24);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        int wantH = dp(78);
        setMeasuredDimension(w, resolveSize(wantH, heightSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        pillL = dp(10);
        pillR = w - dp(10);
        pillTop = dp(14);
        pillBottom = pillTop + pillH;
        cy = (pillTop + pillBottom) / 2;
        pillRect.set(pillL, pillTop, pillR, pillBottom);
        pillPath.reset();
        float rad = pillH * 0.5f;
        pillPath.addRoundRect(pillRect, rad, rad, Path.Direction.CW);

        // 标签宽度
        int x = 0;
        for (int i = 0; i < labels.length; i++) {
            int tw = Math.round(textPaint.measureText(labels[i]));
            itemWidths[i] = Math.max(dp(54), tw + dp(28));
            itemLefts[i] = x;
            x += itemWidths[i] + gap;
        }
        totalW = Math.max(0, x - gap) + innerPad * 2;
        maxScroll = Math.max(0, totalW - (pillR - pillL));
        scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset));
        laidOut = w > 0;

        ambientShaderA = new RadialGradient(w * 0.24f, cy, w * 0.50f,
                new int[]{withAlpha(MainActivity.ACCENT, night() ? 44 : 24), 0x00000000},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP);
        ambientShaderB = new RadialGradient(w * 0.78f, cy, w * 0.45f,
                new int[]{withAlpha(0xFF9B7BFF, night() ? 46 : 26), 0x00000000},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP);
        int cTop = night() ? 0xD1262D36 : 0xEFFFFFFF;
        int cMid = night() ? 0xC61E242C : 0xD9F6F9FF;
        int cBot = night() ? 0xB0181D24 : 0xC2EDF2FB;
        pillFillShader = new LinearGradient(0, pillTop, 0, pillBottom,
                new int[]{cTop, cMid, cBot}, new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);

        if (snap != null) {
            snap.recycle();
            snap = null;
            snapCanvas = null;
        }
        if (selAnim == null) {
            ensureVisible(selIndex, false);
        }
        invalidate();
    }

    private float itemCenterInView(int idx, float fracIndex) {
        return pillL + innerPad + itemLefts[idx] + itemWidths[idx] * 0.5f - scrollOffset;
    }

    private float selectedCenterX(float pos) {
        int i0 = Math.max(0, Math.min(labels.length - 1, (int) Math.floor(pos)));
        int i1 = Math.max(0, Math.min(labels.length - 1, i0 + 1));
        float f = pos - i0;
        float x0 = pillL + innerPad + itemLefts[i0] + itemWidths[i0] * 0.5f - scrollOffset;
        float x1 = pillL + innerPad + itemLefts[i1] + itemWidths[i1] * 0.5f - scrollOffset;
        return x0 + (x1 - x0) * f;
    }

    private float selectedWidth(float pos) {
        int i0 = Math.max(0, Math.min(labels.length - 1, (int) Math.floor(pos)));
        int i1 = Math.max(0, Math.min(labels.length - 1, i0 + 1));
        float f = pos - i0;
        return itemWidths[i0] + (itemWidths[i1] - itemWidths[i0]) * f;
    }

    private void drawGlow(Canvas c, Shader sh, int w, int h) {
        if (sh == null) return;
        fillPaint.setShader(sh);
        c.drawRect(0, 0, w, h, fillPaint);
        fillPaint.setShader(null);
    }

    /** 画分类栏本体（正常绘制和镜头快照共用，保证镜头里折射的就是眼前所见） */
    private void drawDockContent(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        // 只画胶囊内部：分类栏缩窄给右侧搜索小球让位后，矩形底色不能露在外面
        int outerSave = c.save();
        c.clipPath(pillPath);
        c.drawColor(MainActivity.BG);
        drawGlow(c, ambientShaderA, w, h);
        drawGlow(c, ambientShaderB, w, h);

        // 玻璃胶囊底
        fillPaint.setShader(pillFillShader);
        c.drawPath(pillPath, fillPaint);
        fillPaint.setShader(null);
        strokePaint.setColor(night() ? 0x665B6878 : 0xFFDCE5F2);
        c.drawPath(pillPath, strokePaint);
        // 顶部内高光
        highPaint.setColor(night() ? 0x30FFFFFF : 0xB8FFFFFF);
        float inset = pillH * 0.5f;
        c.drawLine(pillL + inset, pillTop + 1.3f * d, pillR - inset, pillTop + 1.3f * d, highPaint);

        c.save();
        c.clipPath(pillPath);

        // 选中药丸（可滑动过渡）；长按时药丸本体变成上面的椭圆玻璃，不再原地保留一个
        if (!lensActive) {
            float cx = selectedCenterX(selPos);
            float sw = selectedWidth(selPos) - dp(4);
            float sl = cx - sw * 0.5f;
            RectF sel = new RectF(sl, cy - itemH * 0.5f + dp(1), sl + sw, cy + itemH * 0.5f + dp(1));
            fillPaint.setColor(withAlpha(MainActivity.ACCENT, night() ? 38 : 24));
            c.drawRoundRect(sel, sel.height() * 0.5f, sel.height() * 0.5f, fillPaint);
            fillPaint.setColor(MainActivity.TONAL);
            sel.offset(0, -dp(1));
            c.drawRoundRect(sel, sel.height() * 0.5f, sel.height() * 0.5f, fillPaint);
            strokePaint.setColor(withAlpha(MainActivity.ACCENT, night() ? 70 : 46));
            c.drawRoundRect(sel, sel.height() * 0.5f, sel.height() * 0.5f, strokePaint);
        }

        // 分类文字
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = cy - (fm.ascent + fm.descent) * 0.5f - dp(0.4f);
        for (int i = 0; i < labels.length; i++) {
            float l = pillL + innerPad + itemLefts[i] - scrollOffset;
            float r = l + itemWidths[i];
            if (r < pillL - dp(8) || l > pillR + dp(8)) continue;
            boolean on = lensActive
                    ? ((lensMask & (1 << i)) != 0)
                    : (i == selIndex);
            if (on) {
                textPaint.setColor(lensActive ? MainActivity.ACCENT : MainActivity.ON_TONAL);
            } else {
                textPaint.setColor(withAlpha(MainActivity.TXT, 0xBA));
            }
            c.drawText(labels[i], (l + r) * 0.5f, baseline, textPaint);
        }

        // 左右边缘淡出，滚动时提示两侧还有内容
        c.restore();
        c.restoreToCount(outerSave);
    }

    private void drawLens(Canvas c) {
        if (!lensActive || snap == null) return;
        float cx = lensX;
        float cyy = cy;
        float rx = Math.max(dp(10), lensRxCur);
        float ry = Math.max(dp(10), lensRyCur);
        float a = lensAlpha;

        // 镜头下方柔和投影：径向渐变在椭圆边界前已衰减到 0，避免出现第二层“膜”
        c.save();
        c.translate(cx, cyy + dp(4));
        float sr = rx * 1.14f;
        shadowPaint.setShader(new RadialGradient(0f, 0f, sr,
                night() ? new int[]{0x88000000, 0x55000000, 0x24000000, 0x00000000}
                        : new int[]{0x52000000, 0x30000000, 0x16000000, 0x00000000},
                new float[]{0f, 0.54f, 0.80f, 1f}, Shader.TileMode.CLAMP));
        shadowPaint.setAlpha(Math.round(255f * a));
        c.clipRect(-sr, 0f, sr, sr);
        c.drawRect(-sr, 0f, sr, sr, shadowPaint);
        shadowPaint.setShader(null);
        shadowPaint.setAlpha(255);
        c.restore();

        // Maple 折射层 + 动态高光层（圆角胶囊）
        int save = c.save();
        if (glLens != null && !glFailed && c.isHardwareAccelerated()) {
            try {
                drawGlLens(c, cx, cyy, rx, ry, a);
            } catch (Throwable t) {
                android.util.Log.e("SysTraceGlass", "draw failed", t);
                glFailed = true;
                drawFallbackLens(c, cx, cyy, rx, ry, a);
            }
        } else {
            drawFallbackLens(c, cx, cyy, rx, ry, a);
        }
        c.restoreToCount(save);

    }

    private void drawGlLens(Canvas c, float cx, float cyy, float rx, float ry, float alpha) {
        int rxI = Math.max(2, Math.round(rx)), ryI = Math.max(2, Math.round(ry));
        int left = Math.round(cx) - rxI;
        int top = Math.round(cyy) - ryI;
        float morph = Math.max(0f, Math.min(1f, lensMorph));
        float elapsed = (SystemClock.uptimeMillis() - liquidStart) / 1000f;
        boolean dark = night();
        int primary = MainActivity.ACCENT;
        int secondary = 0xFF8B5CF6;
        glLens.draw(c, snap, left, top, rxI, ryI, alpha, morph, elapsed,
                primary, secondary, dark, d);
    }

    private void drawFallbackLens(Canvas c, float cx, float cyy, float rx, float ry, float alpha) {
        ovalRect.set(cx - rx, cyy - ry, cx + rx, cyy + ry);
        Path cp = new Path();
        cp.addRoundRect(ovalRect, ry, ry, Path.Direction.CW);
        c.save();
        c.clipPath(cp);
        fallbackMatrix.reset();
        fallbackMatrix.setTranslate(-(cx - rx), -(cyy - ry));
        fallbackMatrix.postScale(1.18f, 1.18f, cx, cyy);
        fallbackPaint.setAlpha((int) (255 * alpha));
        c.drawBitmap(snap, fallbackMatrix, fallbackPaint);
        fallbackPaint.setAlpha(255);
        tintPaint.setShader(new RadialGradient(cx, cyy, Math.max(rx, ry),
                new int[]{0x00FFFFFF, 0x10FFFFFF, 0x280B2448},
                new float[]{0f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        tintPaint.setAlpha((int) (255 * alpha));
        c.drawRoundRect(ovalRect, ry, ry, tintPaint);
        tintPaint.setShader(null);
        tintPaint.setAlpha(255);
        c.restore();
    }

    private void refreshSnapshot() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (snap == null || snap.isRecycled() || snap.getWidth() != w || snap.getHeight() != h) {
            if (snap != null && !snap.isRecycled()) snap.recycle();
            snap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            snapCanvas = new Canvas(snap);
        }
        drawDockContent(snapCanvas);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (getWidth() <= 0) return;
        drawDockContent(canvas);
        if (lensActive) drawLens(canvas);
    }

    private void selectIndex(int idx, boolean animate) {
        idx = Math.max(0, Math.min(labels.length - 1, idx));
        if (idx == selIndex && selPos == idx) {
            invalidate();
            return;
        }
        selIndex = idx;
        if (selAnim != null) selAnim.cancel();
        if (animate && laidOut) {
            selAnim = ValueAnimator.ofFloat(selPos, (float) idx);
            selAnim.setDuration(300);
            selAnim.setInterpolator(new OvershootInterpolator(1.15f));
            selAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    selPos = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            selAnim.start();
            ensureVisible(idx, true);
        } else {
            selPos = idx;
            ensureVisible(idx, false);
        }
        invalidate();
    }

    private void ensureVisible(int idx, boolean smooth) {
        if (!laidOut || maxScroll <= 0) return;
        int visibleW = pillR - pillL;
        float itemC = innerPad + itemLefts[idx] + itemWidths[idx] * 0.5f;
        float itemL = itemC - itemWidths[idx] * 0.5f;
        float itemR = itemC + itemWidths[idx] * 0.5f;
        float lo = scrollOffset + dp(14), hi = scrollOffset + visibleW - dp(14);
        if (itemL >= lo && itemR <= hi) return;
        int target = Math.max(0, Math.min(maxScroll, Math.round(itemC - visibleW * 0.5f)));
        if (target == scrollOffset) return;
        if (smooth) {
            scroller.startScroll(scrollOffset, 0, target - scrollOffset, 0, 280);
            postInvalidateOnAnimation();
        } else {
            scrollOffset = target;
            invalidate();
        }
    }

    private int itemAtContentX(float contentX) {
        float cx = contentX - innerPad;
        int best = 0;
        float bestDist = Float.MAX_VALUE;
        for (int i = 0; i < labels.length; i++) {
            float l = itemLefts[i];
            float r = l + itemWidths[i];
            if (cx >= l && cx <= r) return i;
            float c = (l + r) * 0.5f;
            float dd = Math.abs(cx - c);
            if (dd < bestDist) {
                bestDist = dd;
                best = i;
            }
        }
        return best;
    }

    private int itemAtViewX(float viewX) {
        return itemAtContentX(viewX + scrollOffset - pillL);
    }

    // ---------------- 触摸手势 ----------------

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled() || getWidth() <= 0) return false;
        int action = e.getActionMasked();
        float x = e.getX(), y = e.getY();

        switch (action) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                scroller.forceFinished(true);
                removeCallbacks(longPressRunnable);
                stopAutoScroll();
                if (lensExitAnim != null && lensExitAnim.isRunning()) lensExitAnim.cancel();
                lensActive = false;
                mode = MODE_PENDING;
                downX = lastX = x;
                downY = lastY = y;
                if (velocityTracker == null) velocityTracker = VelocityTracker.obtain();
                velocityTracker.clear();
                velocityTracker.addMovement(e);
                postDelayed(longPressRunnable, 360);
                return true;

            case MotionEvent.ACTION_MOVE:
                if (velocityTracker != null) velocityTracker.addMovement(e);
                float dx = x - lastX;
                float dy = y - lastY;
                if (mode == MODE_PENDING) {
                    float tx = x - downX, ty = y - downY;
                    if (Math.abs(tx) > touchSlop || Math.abs(ty) > touchSlop) {
                        removeCallbacks(longPressRunnable);
                        if (Math.abs(ty) > Math.abs(tx) && Math.abs(ty) > touchSlop) {
                            // 垂直方向不是本控件的手势，交给外层列表接管滚动
                            mode = MODE_NONE;
                            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                            return true;
                        }
                        mode = MODE_DRAG;
                        lastX = x;
                        return true;
                    }
                } else if (mode == MODE_DRAG) {
                    scrollOffset = Math.max(0, Math.min(maxScroll, Math.round(scrollOffset - dx)));
                    lastX = x;
                    lastY = y;
                    invalidate();
                } else if (mode == MODE_LENS) {
                    float minX = pillL + lensRx;
                    float maxX = pillR - lensRx;
                    if (maxX < minX) { minX = maxX = (pillL + pillR) * 0.5f; }
                    lensX = Math.max(minX, Math.min(maxX, x));
                    lastX = x;
                    lastY = y;
                    updateLensTarget(true);
                    syncLensMask();
                    updateAutoScroll(x);
                    invalidate();
                }
                return true;

            case MotionEvent.ACTION_UP:
                removeCallbacks(longPressRunnable);
                if (velocityTracker != null) velocityTracker.addMovement(e);
                if (mode == MODE_PENDING) {
                    int idx = itemAtViewX(x);
                    playSoundEffect(SoundEffectConstants.CLICK);
                    pick(idx, true);
                } else if (mode == MODE_DRAG) {
                    if (velocityTracker != null) {
                        velocityTracker.computeCurrentVelocity(1000);
                        float vx = velocityTracker.getXVelocity();
                        if (Math.abs(vx) > dp(70)) {
                            scroller.fling(scrollOffset, 0, (int) -vx, 0, 0, maxScroll, 0, 0);
                            postInvalidateOnAnimation();
                        }
                    }
                } else if (mode == MODE_LENS) {
                    finishLens(true);
                }
                if (velocityTracker != null) velocityTracker.recycle();
                velocityTracker = null;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;

            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPressRunnable);
                stopAutoScroll();
                if (mode == MODE_LENS) finishLens(false);
                if (velocityTracker != null) velocityTracker.recycle();
                velocityTracker = null;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                mode = MODE_NONE;
                return true;

            default:
                return super.onTouchEvent(e);
        }
    }

    private void pick(int idx, boolean animate) {
        selectIndex(idx, animate);
        if (pickListener != null) pickListener.onPick(codes[selIndex]);
    }

    private void startLens() {
        if (!laidOut) return;
        mode = MODE_LENS;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        lensActive = true;                 // 先进入镜态，快照里不再画原来的蓝色药丸
        liquidStart = SystemClock.uptimeMillis();
        removeCallbacks(liquidTick);
        postOnAnimation(liquidTick);
        refreshSnapshot();
        float selCx = selectedCenterX(selPos);
        float selHalf = Math.max(dp(18), (selectedWidth(selPos) - dp(4)) * 0.5f);
        boolean onSelected = Math.abs(downX - selCx) <= selHalf + dp(8);
        float minX = pillL + lensRx, maxX = pillR - lensRx;
        if (maxX < minX) { minX = maxX = (pillL + pillR) * 0.5f; }
        float startX = onSelected ? selCx : downX;
        lensX = Math.max(minX, Math.min(maxX, startX));
        lensRxCur = onSelected ? selHalf : dp(28);
        lensRyCur = itemH * 0.5f;
        lensMorph = 0f;
        lensAlpha = 1f;
        lensTarget = -1;
        lensMask = 0;
        updateLensTarget(false);
        syncLensMask();
        if (lensExitAnim != null) lensExitAnim.cancel();
        if (lensInAnim != null) lensInAnim.cancel();
        final float fromRx = lensRxCur, fromRy = lensRyCur;
        lensInAnim = ValueAnimator.ofFloat(0f, 1f);
        lensInAnim.setDuration(280);
        lensInAnim.setInterpolator(new OvershootInterpolator(1.18f));
        lensInAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                float v = (Float) a.getAnimatedValue();
                lensMorph = Math.max(0f, Math.min(1f, v));
                lensRxCur = fromRx + (lensRx - fromRx) * v;
                lensRyCur = fromRy + (lensRy - fromRy) * v;
                syncLensMask();
                invalidate();
            }
        });
        lensInAnim.start();
        updateAutoScroll(downX);
        invalidate();
    }

    /** 玻璃镜片覆盖范围内（主透区，不含最外折射边）的所有分类都会高亮变蓝 */
    private int computeLensMask() {
        if (!lensActive) return 0;
        float rx = Math.max(dp(10), lensRxCur);
        float range = rx * 0.82f;
        int mask = 0;
        for (int i = 0; i < labels.length; i++) {
            float ctr = pillL + innerPad + itemLefts[i] + itemWidths[i] * 0.5f - scrollOffset;
            if (Math.abs(ctr - lensX) <= range) mask |= (1 << i);
        }
        return mask;
    }

    private void syncLensMask() {
        int m = computeLensMask();
        if (m != lensMask) {
            lensMask = m;
            refreshSnapshot();
        }
    }

    private void updateLensTarget(boolean haptic) {
        float contentX = lensX + scrollOffset - pillL;
        int idx = itemAtContentX(contentX);
        if (idx != lensTarget) {
            int old = lensTarget;
            lensTarget = idx;
            if (haptic) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            if (lensActive) refreshSnapshot();
            if (lensActive && previewListener != null && idx >= 0 && idx < codes.length) {
                int dir = old >= 0 ? (idx > old ? 1 : -1) : (idx >= selIndex ? 1 : -1);
                previewListener.onPreview(codes[idx], dir);
            }
        }
    }

    private void updateAutoScroll(float x) {
        int dir = 0;
        float edge = 24f * d;
        if (x < pillL + lensRx + edge && scrollOffset > 0) dir = -1;
        else if (x > pillR - lensRx - edge && scrollOffset < maxScroll) dir = 1;
        autoDir = dir;
        removeCallbacks(autoScrollRunnable);
        if (dir != 0) postOnAnimation(autoScrollRunnable);
    }

    private void stopAutoScroll() {
        autoDir = 0;
        removeCallbacks(autoScrollRunnable);
    }

    private void finishLens(boolean commit) {
        stopAutoScroll();
        mode = MODE_NONE;
        if (lensInAnim != null) { lensInAnim.cancel(); lensInAnim = null; }
        final int target = commit ? (lensTarget >= 0 ? lensTarget : selIndex) : selIndex;
        if (!commit) { lensTarget = selIndex; refreshSnapshot(); }
        float endCx = lensX, endRx = lensRxCur, endRy = lensRyCur;
        if (target >= 0 && target < labels.length) {
            float ctr = pillL + innerPad + itemLefts[target] + itemWidths[target] * 0.5f - scrollOffset;
            endRx = Math.max(dp(18), (itemWidths[target] - dp(4)) * 0.5f);
            endRy = itemH * 0.5f;
            float lim = Math.min(endRx, lensRx);
            float lo = pillL + lim, hi = pillR - lim;
            if (hi < lo) { lo = hi = (pillL + pillR) * 0.5f; }
            endCx = Math.max(lo, Math.min(hi, ctr));
        }
        final float startX = lensX, startRx = lensRxCur, startRy = lensRyCur, startMorph = lensMorph;
        final float fEndCx = endCx, fEndRx = endRx, fEndRy = endRy;
        if (lensExitAnim != null) lensExitAnim.cancel();
        lensExitAnim = ValueAnimator.ofFloat(0f, 1f);
        lensExitAnim.setDuration(commit ? 210 : 170);
        lensExitAnim.setInterpolator(new DecelerateInterpolator(1.7f));
        lensExitAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                float v = (Float) a.getAnimatedValue();
                lensX = startX + (fEndCx - startX) * v;
                lensRxCur = startRx + (fEndRx - startRx) * v;
                lensRyCur = startRy + (fEndRy - startRy) * v;
                lensMorph = startMorph * (1f - v);
                syncLensMask();
                invalidate();
            }
        });
        lensExitAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                lensActive = false;
                lensMask = 0;
                lensMorph = 1f;
                removeCallbacks(liquidTick);
                invalidate();
            }
        });
        lensExitAnim.start();
        if (commit && target >= 0 && target < labels.length) {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            pick(target, true);
        } else if (!commit && previewListener != null) {
            previewListener.onPreviewCancel(codes[selIndex]);
        }
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            int nx = Math.max(0, Math.min(maxScroll, scroller.getCurrX()));
            if (nx != scrollOffset) {
                scrollOffset = nx;
                if (mode == MODE_LENS) {
                    refreshSnapshot();
                    updateLensTarget(true);
                }
                invalidate();
            }
            if (!scroller.isFinished()) postInvalidateOnAnimation();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(longPressRunnable);
        removeCallbacks(liquidTick);
        stopAutoScroll();
        if (selAnim != null) { selAnim.cancel(); selAnim = null; }
        if (lensInAnim != null) { lensInAnim.cancel(); lensInAnim = null; }
        if (lensExitAnim != null) { lensExitAnim.cancel(); lensExitAnim = null; }
        if (snap != null && !snap.isRecycled()) {
            snap.recycle();
            snap = null;
            snapCanvas = null;
        }
    }

    /** API 33+：Maple 同款 AGSL 胶囊折射 + 白霜玻璃膜 + 流动高光，RenderNode 合成。 */
    private static final class GlLens {
        final RuntimeShader refract;
        final RuntimeShader liquid;
        final RenderNode contentNode;
        final Path clip = new Path();
        final RectF rimRect = new RectF();
        final Paint filmPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint sweepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint rimStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint specPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        GlLens(String refractAgs, String liquidAgs) {
            refract = new RuntimeShader(refractAgs);
            liquid = new RuntimeShader(liquidAgs);
            contentNode = new RenderNode("systrace_glass_refract");
            contentNode.setClipToBounds(false);
            rimStroke.setStyle(Paint.Style.STROKE);
            specPaint.setStyle(Paint.Style.FILL);
            sweepPaint.setStyle(Paint.Style.FILL);
        }

        void draw(Canvas c, Bitmap snap, int left, int top, int rx, int ry, float alpha,
                  float morph, float elapsedSec, int primary, int secondary,
                  boolean dark, float density) {
            int w = rx * 2, h = ry * 2;
            // 1) 折射：content = 分类栏快照，节点坐标系对齐镜片左上角
            contentNode.setPosition(0, 0, w, h);
            RecordingCanvas rc = contentNode.beginRecording(w, h);
            rc.drawBitmap(snap, -left, -top, null);
            contentNode.endRecording();

            float dpRefr = 24f * density;
            float full = Math.min(dpRefr, Math.min(rx, ry) * 0.88f);
            float rh = full + (dpRefr - full) * Math.max(0f, Math.min(1f, morph));
            float ra = rh;
            refract.setFloatUniform("size", (float) w, (float) h);
            refract.setFloatUniform("cornerRadius", (float) ry);
            refract.setFloatUniform("refractionHeight", rh);
            refract.setFloatUniform("refractionAmount", ra);
            refract.setFloatUniform("depthEffect", 0f);
            refract.setFloatUniform("chromaticAberration", 0f);
            contentNode.setRenderEffect(RenderEffect.createRuntimeShaderEffect(refract, "content"));

            // 2) Maple 流场高光膜：uTime 起始落在有发光轮廓的相位，拖动前几秒有流动光斑
            float uTime = 97.45f + elapsedSec * 0.55f;
            liquid.setFloatUniform("uUnit", 174f * density);
            liquid.setFloatUniform("uTime", uTime);
            liquid.setFloatUniform("uStrength", 0.32f);
            liquid.setFloatUniform("uEdge", 1.0f);
            liquid.setFloatUniform("uDark", dark ? 1f : 0f);
            liquid.setFloatUniform("uRim", 1.5f * density);
            liquid.setColorUniform("uPrimary", primary);
            liquid.setColorUniform("uSecondary", secondary);

            // 胶囊裁剪
            c.save();
            c.translate(left, top);
            clip.reset();
            clip.addRoundRect(0f, 0f, w, h, ry, ry, Path.Direction.CW);
            c.clipPath(clip);

            // ① 折射快照
            contentNode.setAlpha(alpha);
            c.drawRenderNode(contentNode);

            // ② 白霜冷玻璃体膜：通透的冰蓝白，而非实心蓝药丸
            filmPaint.setShader(new LinearGradient(0f, 0f, w, h,
                    new int[]{0xA6FFFFFF, 0x80FFFFFF, 0x6EF7FAFF, 0x70EDF4FF},
                    new float[]{0f, 0.34f, 0.72f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0f, 0f, w, h, filmPaint);
            filmPaint.setShader(null);

            // ③ Maple 动态高光 shader（发光 rim/lip）
            highlightPaint.setShader(liquid);
            highlightPaint.setAlpha(Math.round(255f * alpha));
            c.drawRect(0f, 0f, w, h, highlightPaint);
            highlightPaint.setShader(null);

            // ④ 左上角静态柔光斑（玻璃高光）
            specPaint.setShader(new RadialGradient(w * 0.30f, h * 0.18f, rx * 0.60f,
                    new int[]{0x66FFFFFF, 0x1FFFFFFF, 0x00FFFFFF},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
            c.drawOval(w * 0.04f, -h * 0.42f, w * 0.66f, h * 0.58f, specPaint);
            specPaint.setShader(null);

            // ⑤ 两道斜向流动的玻璃光带（随时间滑过胶囊）
            float p1 = (elapsedSec * 0.155f) % 1f;
            float p2 = (p1 + 0.5f) % 1f;
            c.save();
            c.rotate(-22f, w * 0.5f, h * 0.5f);
            drawSweep(c, w, h, p1, 0.26f, 0x40FFFFFF);
            drawSweep(c, w, h, p2, 0.16f, 0x26FFFFFF);
            c.restore();

            // ⑥ 玻璃边缘 rim：左上亮白弧 → 右下冷蓝，勾出胶囊边框
            float inset = 0.6f * density;
            rimRect.set(inset, inset, w - inset, h - inset);
            rimStroke.setStrokeWidth(1.05f * density);
            rimStroke.setShader(new LinearGradient(0f, 0f, w, h,
                    new int[]{0xD9FFFFFF, 0x70FFFFFF, 0x14FFFFFF, 0x3DCFE2FF},
                    new float[]{0f, 0.3f, 0.68f, 1f}, Shader.TileMode.CLAMP));
            c.drawRoundRect(rimRect, ry - inset, ry - inset, rimStroke);
            rimStroke.setShader(null);

            c.restore();
        }

        private void drawSweep(Canvas c, int w, int h, float phase, float halfW, int color) {
            float span = w * 1.6f;
            float scx = -w * 0.55f + phase * span;
            float hw = halfW * w;
            // 高光带左侧拖一条冷色折射暗带，白玻璃底上也能看出光带在流动
            sweepPaint.setShader(new LinearGradient(scx - hw * 1.18f, 0f, scx + hw * 0.12f, 0f,
                    new int[]{0x004468B0, 0x1A4468B0, 0x004468B0},
                    new float[]{0f, 0.56f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(-w, -h * 2f, w * 2f, h * 3f, sweepPaint);
            int inner = (color & 0x00FFFFFF) | (((color >>> 24) * 3 / 4) << 24);
            sweepPaint.setShader(new LinearGradient(scx - hw, 0f, scx + hw, 0f,
                    new int[]{0x00FFFFFF, inner, 0x00FFFFFF},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(-w, -h * 2f, w * 2f, h * 3f, sweepPaint);
            sweepPaint.setShader(null);
        }
    }
}
