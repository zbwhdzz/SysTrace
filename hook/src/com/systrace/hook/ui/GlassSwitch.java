package com.systrace.hook.ui;

import android.view.animation.DecelerateInterpolator;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/** 液态玻璃开关：玻璃轨道 + 白色玻璃滑钮，替代系统默认的 Material 开关 */
final class GlassSwitch extends View {

    interface OnCheckedChangeListener {
        void onCheckedChanged(boolean checked);
    }

    private final Paint thumbBody = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final GlassSurfaceDrawable trackOff;
    private final GlassSurfaceDrawable trackOn;
    private final boolean night;
    private boolean checked;
    private float anim;
    private ValueAnimator va;
    private OnCheckedChangeListener listener;

    GlassSwitch(Context c, boolean on) {
        super(c);
        night = MainActivity.NIGHT;
        checked = on;
        anim = on ? 1f : 0f;
        trackOff = new GlassSurfaceDrawable(100f, GlassSurfaceDrawable.GLASS, night, false);
        trackOn = new GlassSurfaceDrawable(100f, GlassSurfaceDrawable.PRIMARY, night, false);
        thumbRim.setStyle(Paint.Style.STROKE);
        setClickable(true);
        setFocusable(true);
    }

    void setOnCheckedChangeListener(OnCheckedChangeListener l) {
        listener = l;
    }

    boolean isChecked() {
        return checked;
    }

    void setChecked(boolean c) {
        if (checked == c) return;
        checked = c;
        animateTo(c ? 1f : 0f);
    }

    private void animateTo(float target) {
        if (va != null) va.cancel();
        va = ValueAnimator.ofFloat(anim, target);
        va.setDuration(220);
        va.setInterpolator(new DecelerateInterpolator(1.8f));
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                anim = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        va.start();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        setMeasuredDimension((int) (resolveSize((int) dp(52), wSpec)), (int) (resolveSize((int) dp(32), hSpec)));
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float inset = dp(2f);
        trackOff.setBounds(0, (int) inset, (int) w, (int) (h - inset));
        trackOn.setBounds(0, (int) inset, (int) w, (int) (h - inset));
        trackOff.setAlpha(255);
        trackOff.draw(c);
        if (anim > 0f) {
            trackOn.setAlpha((int) (255 * Math.min(1f, anim)));
            trackOn.draw(c);
        }

        float r = h * 0.36f;
        float x0 = inset + r + dp(1.5f);
        float x1 = w - inset - r - dp(1.5f);
        float cx = x0 + (x1 - x0) * anim;
        float cy = h * 0.5f;

        // 滑钮下的柔和投影
        c.save();
        c.translate(cx, cy + dp(2.2f));
        c.scale(1f, 0.55f);
        shadow.setShader(new RadialGradient(0f, 0f, r * 1.55f,
                new int[]{0x40000000, 0x18000000, 0x00000000},
                new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(0f, 0f, r * 1.55f, shadow);
        shadow.setShader(null);
        c.restore();

        // 白色玻璃球
        thumbBody.setShader(new LinearGradient(cx, cy - r, cx, cy + r,
                new int[]{0xFFFFFFFF, night ? 0xFFE8EEF9 : 0xFFF4F8FF, night ? 0xFFC9D6EA : 0xFFDCE7F8},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, thumbBody);
        thumbBody.setShader(null);

        thumbRim.setStrokeWidth(dp(1.4f));
        thumbRim.setShader(new LinearGradient(cx - r, cy - r, cx + r, cy + r,
                new int[]{0xCCFFFFFF, 0x66FFFFFF, 0xAA8FB8F0},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r - dp(0.7f), thumbRim);
        thumbRim.setShader(null);
    }

    public void toggle() {
        checked = !checked;
        animateTo(checked ? 1f : 0f);
        if (listener != null) listener.onCheckedChanged(checked);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            animate().scaleX(0.94f).scaleY(0.94f).setDuration(80).start();
            return true;
        }
        if (a == MotionEvent.ACTION_UP) {
            animate().scaleX(1f).scaleY(1f).setDuration(260)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(3f)).start();
            if (e.getX() >= 0 && e.getX() <= getWidth() && e.getY() >= 0 && e.getY() <= getHeight()) {
                performClick();
            }
            return true;
        }
        if (a == MotionEvent.ACTION_CANCEL) {
            animate().scaleX(1f).scaleY(1f).setDuration(180).start();
            return true;
        }
        return super.onTouchEvent(e);
    }

    @Override
    public boolean performClick() {
        toggle();
        return super.performClick();
    }
}