package com.systrace.hook.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ListView;

import com.systrace.hook.R;

/**
 * Material 动效：按压回弹、圆角涟漪、列表逐项展开、容器变换。
 * 容器变换参数对齐 MaterialContainerTransform：300ms、cubic-bezier(0.4,0,0.2,1)、
 * 32% 黑色蒙层、容器内容钉在容器上边缘并随容器尺寸缩放、内容交叉淡入淡出。
 */
final class Motion {

    private static final Interpolator STD = new PathInterpolator(0.4f, 0f, 0.2f, 1f);
    private static final int MORPH_DUR = 300;
    private static final float SCRIM_A = 0.06f;

    private Motion() {
    }

    /** 按下缩到 0.86（90ms），松开 Overshoot 回弹（430ms） */
    static void press(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        view.animate().scaleX(0.86f).scaleY(0.86f)
                                .setDuration(90).setInterpolator(STD).start();
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        view.animate().scaleX(1f).scaleY(1f)
                                .setDuration(430)
                                .setInterpolator(new OvershootInterpolator(5.5f)).start();
                        break;
                    default:
                        break;
                }
                return false;
            }
        });
    }

    /** 圆角涟漪：content 与 mask 用同一圆角，波纹不会溢出胶囊 */
    static Drawable ripple(GradientDrawable content, int rippleColor, float radiusDpPx) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(radiusDpPx);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    static int rippleColor(int onColor) {
        return (onColor & 0x00FFFFFF) | 0x2E000000;
    }

    /** 底部面板：自下而上滑入（Material sheet 320ms） */
    static void sheetIn(final android.app.Dialog d) {
        Object c = d.getWindow() == null ? null : d.getWindow().getDecorView().getTag();
        if (c instanceof DragSheet) ((DragSheet) c).playIn();
    }

    /** 底部面板：向下滑出 */
    static void sheetOut(final android.app.Dialog d) {
        Object c = d.getWindow() == null ? null : d.getWindow().getDecorView().getTag();
        if (c instanceof DragSheet) ((DragSheet) c).playOut();
        else d.dismiss();
    }

    /**
     * 底部面板容器：整块顶部（横条 + 左右 + 上下留白）都能按住下拉，
     * 内容已滚到顶时面板任意处也能下拉。
     * 全部用 raw 坐标计算位移，避免按自身坐标系取值导致的面板抖动 / 重影。
     */
    static final class DragSheet extends android.widget.LinearLayout {
        private final android.app.Dialog dlg;
        private View scroll;
        private View scrim;
        private float downRawY, downRawX, startTy;
        private boolean dragging, allow, tapHandle;
        private final int slop;
        private float band;
        private boolean inBand;

        DragSheet(Context c, android.app.Dialog d) {
            super(c);
            dlg = d;
            slop = android.view.ViewConfiguration.get(c).getScaledTouchSlop();
            band = dpPx(c, 150);
        }

        void setScroll(View v) {
            scroll = v;
        }

        void setScrim(View v) {
            scrim = v;
        }

        private float h() {
            return getHeight() > 0 ? getHeight() : dpPx(getContext(), 120);
        }

        private void scrimAlpha(float f) {
            if (scrim != null) {
                float a = f < 0f ? 0f : (f > 1f ? 1f : f);
                scrim.setAlpha(SCRIM_A * a);
            }
        }

        void playIn() {
            if (getHeight() > 0) {
                setTranslationY(h());
                scrimAlpha(0f);
            }
            post(new Runnable() {
                @Override
                public void run() {
                    setTranslationY(h());
                    scrimAlpha(0f);
                    animate().translationY(0f).setDuration(300).setInterpolator(STD).start();
                    if (scrim != null) {
                        scrim.animate().alpha(SCRIM_A).setDuration(300).setInterpolator(STD).start();
                    }
                }
            });
        }

        void playOut() {
            animate().translationY(h()).setDuration(220).setInterpolator(STD)
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            dlg.dismiss();
                        }
                    }).start();
            if (scrim != null) scrim.animate().alpha(0f).setDuration(220).start();
        }

        private void begin(MotionEvent e) {
            downRawY = e.getRawY();
            downRawX = e.getRawX();
            startTy = getTranslationY();
            dragging = false;
            inBand = e.getY() < band;
            tapHandle = e.getY() < dpPx(getContext(), 54);
            allow = canStart();
        }

        /** 只有按压在头部热区、面板已在位移、或内部滚动体已在顶部时才允许拖拽收起 */
        private boolean canStart() {
            if (inBand || startTy > 0f) return true;
            return scroll == null || !scroll.canScrollVertically(-1);
        }

        private void move(MotionEvent e) {
            float dy = e.getRawY() - downRawY;
            if (!dragging) {
                if (!canStart()) return;
                float dx = Math.abs(e.getRawX() - downRawX);
                if (dy <= slop || dy <= dx * 1.2f) return;
                dragging = true;
            }
            float ty = startTy + dy;
            if (ty < 0f) ty = 0f;
            setTranslationY(ty);
            scrimAlpha(1f - ty / h());
        }

        private void end() {
            if (!dragging) {
                if (tapHandle) playOut();
                return;
            }
            dragging = false;
            if (getTranslationY() > h() * 0.18f) {
                playOut();
            } else {
                animBack();
            }
        }

        private void animBack() {
            animate().translationY(0f).setDuration(240).setInterpolator(STD).start();
            if (scrim != null) scrim.animate().alpha(SCRIM_A).setDuration(240).setInterpolator(STD).start();
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    begin(e);
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (!dragging) {
                        if (!canStart()) return false;
                        float dy = e.getRawY() - downRawY;
                        float dx = Math.abs(e.getRawX() - downRawX);
                        if (dy > slop && dy > dx * 1.2f) {
                            dragging = true;
                            move(e);
                            return true;
                        }
                    }
                    return dragging;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    return false;
                default:
                    return false;
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    begin(e);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    move(e);
                    return true;
                case MotionEvent.ACTION_UP:
                    end();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (dragging) {
                        dragging = false;
                        animBack();
                    }
                    return true;
                default:
                    return true;
            }
        }
    }

    /** 递归找第一个纵向滚动体（ScrollView / ListView），用于让内容先滚再谈收起 */
    static View findScrollable(View v) {
        if (v instanceof android.widget.ScrollView || v instanceof ListView) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View f = findScrollable(g.getChildAt(i));
                if (f != null) return f;
            }
        }
        return null;
    }

    static float dpPx(Context c, float dp) {
        return dp * c.getResources().getDisplayMetrics().density;
    }

    /** 展开清单时逐项上浮淡入 */
    static void listIn(ListView lv, Context c) {
        lv.setLayoutAnimation(AnimationUtils.loadLayoutAnimation(c, R.anim.sys_layout));
    }

}
