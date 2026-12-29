package com.fongmi.android.tv.widget;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;
import android.view.WindowInsets;
import android.view.animation.LinearInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;

import com.fongmi.android.tv.R;

/**
 * 开屏退出动画：淡紫灰径向渐变底 + Q 标呼吸 + 缓慢疏朗圆环扩散，2600ms 后自动结束。
 * 底图 / 柔光 / Q 标都预先画进 Bitmap，每帧只做 drawBitmap + 圆环 drawCircle，避免每帧算渐变 shader 掉帧。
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
    private static final float GLOW_PEAK_ALPHA = 0.65f;
    private static final int BG_SCALE = 4;
    private static final int GLOW_SIZE = 128;
    private static final String TITLE = "千映影视";
    private static final float TITLE_START_MS = 450f;
    private static final float TITLE_RISE_MS = 500f;
    private static final float TITLE_SPACING_FROM = 0.32f;
    private static final float TITLE_SPACING_TO = 0.18f;

    private final Paint bgPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint logoPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bgDst = new RectF();
    private final RectF glowDst = new RectF();
    private final RectF logoDst = new RectF();

    private ValueAnimator animator;
    private Bitmap bgBitmap;
    private Bitmap glowBitmap;
    private Bitmap logoBitmap;
    private float cx, cy, r, logoBase;
    private float ringStroke;
    private float density, fontSize, titleX, titleTop, titleRise;
    private boolean tv;

    public SplashExitView(@NonNull Context context) {
        this(context, null);
    }

    public SplashExitView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setColor(Color.parseColor("#A8B8E0"));
        PackageManager pm = getContext().getPackageManager();
        tv = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) || pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION);
        density = getResources().getDisplayMetrics().density;
        ringStroke = (tv ? 3.0f : 2.4f) * density;
        textPaint.setColor(Color.parseColor("#6B7699"));
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        cx = w / 2f;
        cy = h / 2f;
        r = Math.min(w, h) * 0.17f;
        logoBase = 2.18f * r;
        bgDst.set(0, 0, w, h);
        fontSize = 0.32f * r;
        titleX = cx + 0.18f * r;
        titleRise = 10f * density;
        titleTop = computeTitleTop(h, getRootWindowInsets());
        textPaint.setTextSize(fontSize);
        ringPaint.setStrokeWidth(ringStroke);
        buildBackground(w, h);
        buildGlow();
        buildLogo();
    }

    private float computeTitleTop(float h, WindowInsets insets) {
        if (tv) return cy + 1.37f * r;
        float navBottom = 0f;
        if (insets != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                navBottom = insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom;
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                navBottom = insets.getSystemWindowInsetBottom();
            }
        }
        float bottomInset = Math.max(0.075f * h, navBottom + 12f * density);
        return h - bottomInset - 1.25f * fontSize;
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        if (!tv && insets != null && getHeight() > 0) titleTop = computeTitleTop(getHeight(), insets);
        return super.onApplyWindowInsets(insets);
    }

    private void buildBackground(int w, int h) {
        int bw = Math.max(1, w / BG_SCALE);
        int bh = Math.max(1, h / BG_SCALE);
        bgBitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bgBitmap);
        Paint paint = new Paint(Paint.DITHER_FLAG);
        paint.setShader(new RadialGradient(bw / 2f, bh / 2f, (float) Math.hypot(bw / 2f, bh / 2f), 0xFFDDE3F4, 0xFFEEECF4, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, bw, bh, paint);
    }

    private void buildGlow() {
        glowBitmap = Bitmap.createBitmap(GLOW_SIZE, GLOW_SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(glowBitmap);
        float half = GLOW_SIZE / 2f;
        Paint paint = new Paint(Paint.DITHER_FLAG);
        int peak = (int) (255 * GLOW_PEAK_ALPHA);
        paint.setShader(new RadialGradient(half, half, half, (peak << 24) | 0xC7D0F4, 0x00C7D0F4, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, GLOW_SIZE, GLOW_SIZE, paint);
    }

    private void buildLogo() {
        Drawable d = AppCompatResources.getDrawable(getContext(), R.drawable.ic_splash_q);
        if (d == null) return;
        int size = Math.max(1, (int) Math.ceil(logoBase * 1.06f));
        logoBitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(logoBitmap);
        d.setBounds(0, 0, size, size);
        d.setAlpha(255);
        d.draw(canvas);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0 || bgBitmap == null) return;
        float t = animator == null ? 0f : (float) animator.getAnimatedValue();
        float fade = t > FADE_START_MS ? Math.max(0f, 1f - (t - FADE_START_MS) / FADE_MS) : 1f;
        float enter = Math.min(1f, t / ENTER_MS);
        float enterEase = ease(enter);
        float breath = t < ENTER_MS ? 0f : 0.5f - 0.5f * (float) Math.cos(2 * Math.PI * (t - ENTER_MS) / BREATH_PERIOD_MS);

        canvas.drawBitmap(bgBitmap, null, bgDst, bgPaint);

        // 同频柔光（中心实、边缘淡）
        if (glowBitmap != null) {
            float glowR = r * (1.55f + 0.35f * breath);
            glowDst.set(cx - glowR, cy - glowR, cx + glowR, cy + glowR);
            glowPaint.setAlpha(clampAlpha(255 * (0.18f + 0.22f * breath) * enterEase * fade));
            canvas.drawBitmap(glowBitmap, null, glowDst, glowPaint);
        }

        // 疏朗圆环
        for (float s = RING_START_MS; s <= FADE_START_MS; s += RING_INTERVAL_MS) {
            float rp = (t - s) / RING_DURATION_MS;
            if (rp <= 0f || rp >= 1f) continue;
            float rad = r * (1.15f + 1.35f * ease(rp));
            ringPaint.setAlpha(clampAlpha(255 * RING_PEAK_ALPHA * (1f - rp) * fade));
            canvas.drawCircle(cx, cy, rad, ringPaint);
        }

        // Q 标：系统启动屏已显示完整 Q，这里直接接着呼吸（不再从 0 淡入，避免 Q 闪一下）
        if (logoBitmap != null) {
            float half = logoBase * (1.00f + 0.05f * breath) / 2f;
            logoDst.set(cx - half, cy - half, cx + half, cy + half);
            logoPaint.setAlpha(clampAlpha(255 * (0.90f + 0.10f * breath) * fade));
            canvas.drawBitmap(logoBitmap, null, logoDst, logoPaint);
        }

        // 软件名「千映影视」：450–950ms 淡入 + 上浮 10dp + 字距 0.32em→0.18em 收拢，之后随呼吸起伏
        float tp = Math.min(1f, Math.max(0f, (t - TITLE_START_MS) / TITLE_RISE_MS));
        float te = ease(tp);
        int titleAlpha = clampAlpha(255 * te * (0.88f + 0.12f * breath) * fade);
        if (titleAlpha > 0) {
            textPaint.setLetterSpacing(TITLE_SPACING_FROM - (TITLE_SPACING_FROM - TITLE_SPACING_TO) * te);
            textPaint.setAlpha(titleAlpha);
            float baselineY = titleTop + (1f - te) * titleRise - textPaint.getFontMetrics().ascent;
            canvas.drawText(TITLE, titleX, baselineY, textPaint);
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
