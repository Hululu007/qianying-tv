package com.fongmi.android.tv.widget;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;

import com.fongmi.android.tv.R;

/**
 * 开屏退出动画：淡紫灰径向渐变底 + Q 标淡入/呼吸 + 缓慢疏朗圆环扩散，2600ms 后自动结束。
 */
public class SplashExitView extends View {

    private static final float TOTAL_MS = 2600f;
    private static final float FADE_START_MS = 2350f;
    private static final float FADE_MS = 250f;
    private static final float ENTER_MS = 400f;
    private static final float BREATH_PERIOD_MS = 1000f;
    private static final float RING_START_MS = 80f;
    private static final float RING_INTERVAL_MS = 560f;
    private static final float RING_DURATION_MS = 2000f;
    private static final float RING_PEAK_ALPHA = 0.42f;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private ValueAnimator animator;
    private Drawable logo;
    private boolean tv;

    public SplashExitView(@NonNull Context context) {
        this(context, null);
    }

    public SplashExitView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        Drawable d = AppCompatResources.getDrawable(getContext(), R.drawable.ic_splash_logo);
        logo = d == null ? null : d.mutate();
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setColor(Color.parseColor("#A8B8E0"));
        PackageManager pm = getContext().getPackageManager();
        tv = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) || pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f;
        float cy = h / 2f;
        float maxR = (float) Math.hypot(cx, cy);
        bgPaint.setShader(new RadialGradient(cx, cy, maxR, 0xFFDDE3F4, 0xFFEEECF4, Shader.TileMode.CLAMP));
        glowPaint.setShader(new RadialGradient(cx, cy, 1f, new int[]{0x00C7D0F4, 0xA6C7D0F4}, null, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f;
        float cy = h / 2f;
        float r = Math.min(w, h) * 0.17f;
        float t = animator == null ? 0f : (float) animator.getAnimatedValue();
        float fade = t > FADE_START_MS ? Math.max(0f, 1f - (t - FADE_START_MS) / FADE_MS) : 1f;
        float enter = Math.min(1f, t / ENTER_MS);
        float enterEase = ease(enter);
        float breath = t < ENTER_MS ? 0f : 0.5f - 0.5f * (float) Math.cos(2 * Math.PI * (t - ENTER_MS) / BREATH_PERIOD_MS);

        canvas.drawRect(0, 0, w, h, bgPaint);

        // 同频柔光
        float glowR = r * (1.55f + 0.35f * breath);
        glowPaint.setAlpha(clampAlpha(255 * (0.18f + 0.22f * breath) * enterEase * fade));
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(glowR, glowR);
        canvas.drawCircle(0, 0, 1f, glowPaint);
        canvas.restore();

        // 疏朗圆环
        ringPaint.setStrokeWidth((tv ? 3.0f : 2.4f) * getResources().getDisplayMetrics().density);
        for (float s = RING_START_MS; s <= FADE_START_MS; s += RING_INTERVAL_MS) {
            float rp = (t - s) / RING_DURATION_MS;
            if (rp <= 0f || rp >= 1f) continue;
            float rad = r * (1.15f + 1.35f * ease(rp));
            ringPaint.setAlpha(clampAlpha(255 * RING_PEAK_ALPHA * (1f - rp) * fade));
            canvas.drawCircle(cx, cy, rad, ringPaint);
        }

        // Q 标淡入 + 呼吸
        if (logo != null) {
            float size = 2.18f * r;
            float scale = 0.92f + 0.08f * enterEase + 0.05f * breath;
            float half = size * scale / 2f;
            logo.setBounds((int) (cx - half), (int) (cy - half), (int) (cx + half), (int) (cy + half));
            logo.setAlpha(clampAlpha(255 * enterEase * (0.90f + 0.10f * breath) * fade));
            logo.draw(canvas);
        }
    }

    private static int clampAlpha(float value) {
        return (int) Math.max(0f, Math.min(255f, value));
    }

    private static float ease(float t) {
        return 1f - (float) Math.pow(1f - t, 2.64);
    }

    public void start(Runnable onEnd) {
        release();
        animator = ValueAnimator.ofFloat(0f, TOTAL_MS);
        animator.setDuration((long) TOTAL_MS);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> invalidate());
        animator.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator a) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator a) {
                if (!cancelled && onEnd != null) onEnd.run();
            }
        });
        animator.start();
    }

    public void skip() {
        release();
    }

    public void release() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        release();
        super.onDetachedFromWindow();
    }
}
