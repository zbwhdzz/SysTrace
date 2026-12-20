package com.systrace.hook.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * 全应用统一的液态玻璃底板：半透明玻璃体 + 左上柔光 + 白色高光描边 + 底部冷色折射边。
 * 替代旧版纯色圆角（Material 胶囊/白卡片），让顶部、列表、输入框、按钮、弹层都保持同一套质感。
 */
final class GlassSurfaceDrawable extends Drawable {

    static final int GLASS = 0;      // 普通玻璃（按钮 / 卡片 / 面板）
    static final int PRIMARY = 1;    // 主操作（蓝色玻璃）
    static final int TONAL = 2;      // 选中 / 提示（淡蓝玻璃）
    static final int SELECTED = 3;   // 勾选态（更亮的蓝玻璃）
    static final int INPUT = 4;      // 凹陷输入框（内阴影）
    static final int DANGER = 5;     // 危险 / 取消标记（淡红玻璃）
    static final int SHEET = 6;      // 底部弹层（更通透，配合窗口背景模糊）
    static final int SUBTLE = 7;     // 弹层内部次级列表项（薄玻璃）

    private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint inner = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final float radius;
    private final int variant;
    private final boolean night;
    private final boolean topOnly;
    private int alpha = 255;
    private int intrinsicW = -1, intrinsicH = -1;

    GlassSurfaceDrawable(float radiusPx, int variant, boolean night, boolean topOnly) {
        this.radius = radiusPx;
        this.variant = variant;
        this.night = night;
        this.topOnly = topOnly;
        rim.setStyle(Paint.Style.STROKE);
        edge.setStyle(Paint.Style.STROKE);
        inner.setStyle(Paint.Style.FILL);
    }

    /** SeekBar 轨道这类需要固定高度的场景 */
    void setIntrinsicSize(int w, int h) {
        intrinsicW = w;
        intrinsicH = h;
    }

    @Override public int getIntrinsicWidth() { return intrinsicW; }
    @Override public int getIntrinsicHeight() { return intrinsicH; }

    private static int mulA(int color, int a) {
        return (color & 0x00FFFFFF) | (((color >>> 24) * a / 255) << 24);
    }

    @Override
    public void draw(Canvas c) {
        rect.set(getBounds());
        float w = rect.width(), h = rect.height();
        if (w <= 0 || h <= 0) return;
        float r = Math.min(radius, Math.min(w, h) * 0.5f);
        if (r < 0) r = 0;
        path.reset();
        if (topOnly) {
            path.addRoundRect(rect, new float[]{r, r, r, r, 0, 0, 0, 0}, Path.Direction.CW);
        } else {
            path.addRoundRect(rect, r, r, Path.Direction.CW);
        }

        int c1, c2, c3;
        int[] rimC;
        int edgeC, shineA, shineB;
        int innerShadow = 0;
        switch (variant) {
            case PRIMARY:
                if (night) { c1 = 0xEE2E6FE8; c2 = 0xE01F54C4; c3 = 0xE71B3F98; }
                else { c1 = 0xE62563EB; c2 = 0xD61D4ED8; c3 = 0xE01E40AF; }
                rimC = new int[]{0xE6FFFFFF, 0x80FFFFFF, 0x40FFFFFF, 0x66BFDBFE};
                edgeC = 0x66BFDBFE;
                shineA = 0x59; shineB = 0x1A;
                break;
            case TONAL:
            case SELECTED:
                if (night) {
                    c1 = variant == SELECTED ? 0xD92A5AA0 : 0xCC234A80;
                    c2 = variant == SELECTED ? 0xB5224B8E : 0xA61D3D6C;
                    c3 = variant == SELECTED ? 0xC21F4484 : 0xB51A3660;
                    rimC = new int[]{0xB3FFFFFF, 0x73FFFFFF, 0x33FFFFFF, 0x8080B4FF};
                    edgeC = 0x663B82F6;
                    shineA = 0x5C; shineB = 0x1A;
                } else {
                    c1 = variant == SELECTED ? 0xF0D8E8FF : 0xE6DCEBFF;
                    c2 = variant == SELECTED ? 0xD6C9E1FF : 0xC7D5E8FF;
                    c3 = variant == SELECTED ? 0xE2BAD4FF : 0xD6C4DBFF;
                    rimC = new int[]{0xFFFFFFFF, 0xD9FFFFFF, 0x73FFFFFF, 0xA680B4FF};
                    edgeC = 0x552563EB;
                    shineA = 0x8C; shineB = 0x24;
                }
                break;
            case INPUT:
                if (night) {
                    c1 = 0x99263244; c2 = 0xAA1E2A39; c3 = 0xB01C2634;
                    rimC = new int[]{0x4DFFFFFF, 0x33FFFFFF, 0x1FFFFFFF, 0x334C7BC4};
                    edgeC = 0x33000000;
                    shineA = 0x22; shineB = 0x0A;
                    innerShadow = 0x38000000;
                } else {
                    c1 = 0xB3FFFFFF; c2 = 0x8CE3ECF9; c3 = 0x99D7E4F6;
                    rimC = new int[]{0xCCFFFFFF, 0x99FFFFFF, 0x4DFFFFFF, 0x66B8CFF0};
                    edgeC = 0x1F1B3A6B;
                    shineA = 0x4D; shineB = 0x14;
                    innerShadow = 0x1A0B1C3A;
                }
                break;
            case DANGER:
                if (night) {
                    c1 = 0xCC5A2A2A; c2 = 0xA6482222; c3 = 0xB54A2424;
                    rimC = new int[]{0x99FFFFFF, 0x66FFFFFF, 0x2EFFFFFF, 0x66FF9E94};
                    edgeC = 0x55FF8A80;
                    shineA = 0x4D; shineB = 0x14;
                } else {
                    c1 = 0xE6FFE9E7; c2 = 0xC7FFDCD8; c3 = 0xD6FFCDC8;
                    rimC = new int[]{0xFFFFFFFF, 0xCCFFFFFF, 0x66FFFFFF, 0x99FFB4AB};
                    edgeC = 0x44D93025;
                    shineA = 0x80; shineB = 0x24;
                }
                break;
            case SHEET:
                if (night) {
                    c1 = 0xC21C2634; c2 = 0xA6172130; c3 = 0xB2192332;
                    rimC = new int[]{0x80FFFFFF, 0x4DFFFFFF, 0x24FFFFFF, 0x40CFE2FF};
                    edgeC = 0x403B82F6;
                    shineA = 0x33; shineB = 0x10;
                } else {
                    c1 = 0xC6FFFFFF; c2 = 0xA8F4F8FF; c3 = 0xB4E9F0FF;
                    rimC = new int[]{0xFFFFFFFF, 0xB8FFFFFF, 0x5CFFFFFF, 0x66B9D4FF};
                    edgeC = 0x332563EB;
                    shineA = 0x80; shineB = 0x22;
                }
                break;
            case SUBTLE:
                if (night) {
                    c1 = 0x24FFFFFF; c2 = 0x12FFFFFF; c3 = 0x1AFFFFFF;
                    rimC = new int[]{0x4DFFFFFF, 0x24FFFFFF, 0x0FFFFFFF, 0x303B82F6};
                    edgeC = 0x2A3B82F6;
                    shineA = 0x24; shineB = 0x0A;
                } else {
                    c1 = 0x80FFFFFF; c2 = 0x4DF6FAFF; c3 = 0x52E8F1FF;
                    rimC = new int[]{0xCCFFFFFF, 0x80FFFFFF, 0x33FFFFFF, 0x55CFE2FF};
                    edgeC = 0x222563EB;
                    shineA = 0x66; shineB = 0x1A;
                }
                break;
            case GLASS:
            default:
                c1 = night ? 0x5CFFFFFF : 0xE6FFFFFF;
                c2 = night ? 0x2EFFFFFF : 0xB8F6FAFF;
                c3 = night ? 0x4DFFFFFF : 0xB4E8F1FF;
                rimC = night ? new int[]{0x73FFFFFF, 0x33FFFFFF, 0x14FFFFFF, 0x33CFE2FF}
                        : new int[]{0xFFFFFFFF, 0xCCFFFFFF, 0x66FFFFFF, 0x8CCFE2FF};
                edgeC = night ? 0x403B82F6 : 0x332563EB;
                shineA = night ? 0x3D : 0x99; shineB = night ? 0x0F : 0x2E;
                break;
        }

        int a = alpha;
        if (a != 255) {
            c1 = mulA(c1, a); c2 = mulA(c2, a); c3 = mulA(c3, a);
        }
        body.setShader(new LinearGradient(rect.left, rect.top, rect.left, rect.bottom,
                new int[]{c1, c2, c3}, new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(path, body);
        body.setShader(null);

        // 左上柔光
        float rad = Math.max(w, h);
        int sh1 = night ? 0x3DFFFFFF : 0xFFFFFF;
        shine.setShader(new RadialGradient(rect.left + w * 0.26f, rect.top + h * 0.08f, rad * 0.78f,
                new int[]{mulA(sh1, shineA), mulA(sh1, shineB), 0x00FFFFFF},
                new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(path, shine);
        shine.setShader(null);

        // 输入框顶部内阴影，做出“凹进去”的玻璃槽
        if (innerShadow != 0) {
            c.save();
            c.clipPath(path);
            inner.setShader(new LinearGradient(rect.left, rect.top, rect.left,
                    rect.top + Math.min(h * 0.55f, h), new int[]{innerShadow, 0x00000000},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(rect, inner);
            inner.setShader(null);
            c.restore();
        }

        // 白色 rim：左上最亮，右下透出冷蓝
        rim.setStrokeWidth(Math.max(2f, Math.min(h * 0.024f, 5f)));
        rim.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                rimC, new float[]{0f, 0.36f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(path, rim);
        rim.setShader(null);

        // 底部内侧冷色折射边
        edge.setStrokeWidth(Math.max(1.6f, Math.min(h * 0.016f, 3.5f)));
        edge.setColor(mulA(edgeC, a));
        c.save();
        c.clipPath(path);
        c.drawPath(path, edge);
        c.restore();
    }

    @Override public void setAlpha(int a) { alpha = a; invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter cf) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}