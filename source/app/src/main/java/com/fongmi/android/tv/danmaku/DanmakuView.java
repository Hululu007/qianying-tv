package com.fongmi.android.tv.danmaku;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.View;

import androidx.annotation.Nullable;

import com.fongmi.android.tv.setting.DanmakuSetting;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/**
 * 弹幕渲染层：盖在播放器上，按当前播放位置把弹幕画成滚动 / 顶部 / 底部三种。
 * 不依赖第三方库：所有条目自己排轨道、自己算 x 坐标。
 */
public class DanmakuView extends View {

    private static final int MAX_SCROLL_LINES = 12;
    /** 2.2.0（TASK-05）：顶部 / 底部固定弹幕各自最多 4 条（各独立轨道）。 */
    private static final int FIXED_LINES = 4;
    private static final long FIXED_DURATION_MS = 5000;
    /** 2.2.0（TASK-10）：待发队列上限与过期阈值（超过 3 秒还没发出去就丢）。 */
    private static final int PENDING_LIMIT = 60;
    private static final long PENDING_EXPIRE_MS = 3000;

    /** 2.2.0（TASK-08）：每帧向播放器要当前进度，不依赖进度回调频率。 */
    public interface PositionProvider {
        long getPositionMs();
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random random = new Random();
    private final List<DanmakuItem> items = new ArrayList<>();
    private final List<Active> active = new ArrayList<>();
    private final List<Active> fixed = new ArrayList<>();
    private final List<DanmakuItem> pending = new ArrayList<>();
    private final Active[] tracks = new Active[MAX_SCROLL_LINES];
    private final Handler handler = new Handler(Looper.getMainLooper());
    /** 2.2.0（TASK-11）：渐变色 Shader 缓存（key = 宽度档|颜色1|颜色2）。 */
    private final LruCache<String, Shader> shaderCache = new LruCache<>(64);

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (paused) return;
            long pos = positionProvider == null ? -1 : positionProvider.getPositionMs();
            if (pos >= 0) lastPositionMs = pos;
            invalidate();
            handler.postDelayed(this, frameDelay());
        }
    };

    private int lineHeight;
    private long lastPositionMs;
    private long baseTimeMs;
    private int index;
    private float speedMultiplier = 1f;

    // 2.2.0（TASK-06）：设置缓存（onDraw / frameDelay / addScroll / setupFill 只读字段，不再逐帧调 Prefers）
    private boolean cfgEnabled = true;
    private int cfgTextSizeSp = 18;
    private float cfgLineSpacing = 1f;
    private int cfgAlphaPercent = 100;
    private float cfgSpeed = 0.7f;
    private int cfgArea = 50;
    private int cfgFps = 60;
    private int cfgColorMode = 0;
    private boolean cfgFollowSpeed = true;
    private int cfgFixedColor = 0xFFFFFFFF;
    private int baseTextPx;

    // 2.2.0（TASK-05）：暂停冻结
    private boolean paused;
    private long pausedAt;
    // 2.2.0（TASK-08）：位置提供者
    private PositionProvider positionProvider;

    public DanmakuView(Context context) {
        this(context, null);
    }

    public DanmakuView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        stroke.setStyle(Paint.Style.STROKE);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        setBackgroundColor(Color.TRANSPARENT);
        refreshSettings();
    }

    /** 2.2.0（TASK-06）：重新读取全部弹幕设置（设置面板改动后由 Activity 调用）。 */
    public void refreshSettings() {
        cfgEnabled = DanmakuSetting.isEnabled();
        cfgTextSizeSp = DanmakuSetting.getTextSize();
        cfgLineSpacing = DanmakuSetting.getLineSpacing();
        cfgAlphaPercent = DanmakuSetting.getAlpha();
        cfgSpeed = DanmakuSetting.getSpeed();
        cfgArea = DanmakuSetting.getArea();
        cfgFps = DanmakuSetting.getFps();
        cfgColorMode = DanmakuSetting.getColorMode();
        cfgFollowSpeed = DanmakuSetting.isFollowSpeed();
        cfgFixedColor = DanmakuSetting.getColor();
        baseTextPx = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, cfgTextSizeSp, getResources().getDisplayMetrics());
        paint.setTextSize(baseTextPx);
        stroke.setTextSize(baseTextPx);
        stroke.setStrokeWidth(Math.max(2f, baseTextPx / 10f));
        lineHeight = (int) (baseTextPx * 1.35f * cfgLineSpacing);
        if (cfgColorMode != DanmakuSetting.COLOR_GRADIENT) shaderCache.evictAll();
        invalidate();
    }

    private int frameDelay() {
        return Math.max(8, 1000 / Math.max(15, cfgFps));
    }

    /** 2.2.0（TASK-08）：注入播放进度提供者（每帧读一次，回调太慢也能逐条出弹幕）。 */
    public void setPositionProvider(PositionProvider provider) {
        this.positionProvider = provider;
    }

    /** 2.2.0（TASK-05）：暂停冻结 —— 暂停期间弹幕静止，恢复后整体顺延暂停时长。 */
    public void setPaused(boolean value) {
        if (paused == value) return;
        paused = value;
        if (paused) {
            pausedAt = System.currentTimeMillis();
            handler.removeCallbacks(ticker);
        } else {
            long delta = pausedAt > 0 ? System.currentTimeMillis() - pausedAt : 0;
            pausedAt = 0;
            if (delta > 0) {
                for (Active a : active) a.start += delta;
                for (Active a : fixed) a.start += delta;
            }
            handler.removeCallbacks(ticker);
            if (isAttachedToWindow()) handler.post(ticker);
        }
    }

    public boolean isPaused() {
        return paused;
    }

    /** 动画用的「当前时刻」：暂停时停在暂停那一刻，保证 elapsed 不再增长。 */
    private long animNow() {
        return paused && pausedAt > 0 ? pausedAt : System.currentTimeMillis();
    }

    /** 载入弹幕：替换全部条目并回到开头。 */
    public void setItems(List<DanmakuItem> list) {
        items.clear();
        active.clear();
        fixed.clear();
        pending.clear();
        clearTracks();
        index = 0;
        if (list != null) items.addAll(list);
        invalidate();
    }

    public int getCount() {
        return items.size();
    }

    public void setSpeedMultiplier(float multiplier) {
        this.speedMultiplier = Math.max(0.1f, multiplier);
    }

    /** 跟随播放进度：位置跳变（拖动进度条）时清空并重新对齐。 */
    public void seek(long positionMs) {
        active.clear();
        fixed.clear();
        pending.clear();
        clearTracks();
        baseTimeMs = positionMs;
        lastPositionMs = positionMs;
        index = 0;
        while (index < items.size() && items.get(index).time < positionMs) index++;
        invalidate();
    }

    public void sync(long positionMs) {
        lastPositionMs = positionMs;
    }

    /** 2.2.0（TASK-05）：调用方顺带告知当前是否暂停（暂停时弹幕冻结）。 */
    public void sync(long positionMs, boolean pausedNow) {
        lastPositionMs = positionMs;
        setPaused(pausedNow);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        handler.removeCallbacks(ticker);
        if (!paused) handler.post(ticker);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        handler.removeCallbacks(ticker);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!cfgEnabled) return;
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;
        long now = animNow();
        spawn(now);
        drawScroll(canvas, width);
        drawFixed(canvas, width, height);
    }

    private void clearTracks() {
        for (int i = 0; i < tracks.length; i++) tracks[i] = null;
    }

    private int topAreaPx(int height) {
        return Math.max(lineHeight, (int) (height * (cfgArea / 100f)));
    }

    /** 当前显示区域内可排的滚动轨道数（显示区域越小，轨道越少，弹幕不会越界）。 */
    private int trackCount(int topArea) {
        return Math.max(1, Math.min(MAX_SCROLL_LINES, topArea / Math.max(1, lineHeight)));
    }

    private void spawn(long now) {
        long position = lastPositionMs;
        if (baseTimeMs < 0) baseTimeMs = position;
        // 2.2.0（TASK-10）：每帧拉取预算按待发队列余量动态算（最多 24 条），不再固定 6 条
        int budget = Math.max(1, Math.min(24, PENDING_LIMIT - pending.size()));
        int pulled = 0;
        while (index < items.size() && items.get(index).time <= position && pulled < budget) {
            pending.add(items.get(index++));
            pulled++;
        }
        // 2.2.0（TASK-10）：先丢「超过 3 秒还没发出去」的过期条目，再压上限丢最旧
        long expireBefore = position - PENDING_EXPIRE_MS;
        Iterator<DanmakuItem> cleanup = pending.iterator();
        while (cleanup.hasNext()) if (cleanup.next().time < expireBefore) cleanup.remove();
        while (pending.size() > PENDING_LIMIT) pending.remove(0);
        // 再按轨道空闲情况放出去；放不下的留在队列里等下一帧，绝不叠在一起
        Iterator<DanmakuItem> it = pending.iterator();
        while (it.hasNext()) {
            DanmakuItem item = it.next();
            if (item.isScroll()) {
                if (active.size() >= MAX_SCROLL_LINES) {
                    it.remove();
                    continue;
                }
                if (addScroll(item, now)) it.remove();
                else if (item.time < expireBefore) it.remove();
            } else {
                // 固定弹幕：addFixed 里轨道满了直接丢弃新条目（TASK-05），不再滞留 pending
                addFixed(item, now);
                it.remove();
            }
        }
    }

    /** 找一条空闲轨道放滚动弹幕；没有空闲轨道返回 false（留待下一帧）。 */
    private boolean addScroll(DanmakuItem item, long now) {
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return false;
        int count = trackCount(topAreaPx(height));
        float gap = 28f * getResources().getDisplayMetrics().density;
        int track = -1;
        for (int i = 0; i < count; i++) {
            Active last = tracks[i];
            if (last == null) {
                track = i;
                break;
            }
            long elapsed = now - last.start;
            // 上一条已完全进屏（尾巴离开右边缘 + 间距）→ 这条轨道可用
            float tailX = last.x + last.width;
            if (elapsed > last.duration || tailX + gap <= width) {
                track = i;
                break;
            }
        }
        if (track < 0) return false;
        int textPx = itemTextPx(item);
        paint.setTextSize(textPx);
        Active a = new Active();
        a.item = item;
        a.track = track;
        a.textSize = textPx;
        a.width = paint.measureText(item.text);
        a.x = width;
        a.y = lineHeight * track + lineHeight;
        a.start = now;
        a.color = resolveColor(item.color);
        initGradient(a);
        a.duration = scrollDuration();
        tracks[track] = a;
        active.add(a);
        return true;
    }

    /** 2.2.0（TASK-06）：绘制字号 = 全局字号 × clamp(item.size / 25f, 0.7f, 1.8f)。 */
    private int itemTextPx(DanmakuItem item) {
        float scale = Math.max(0.7f, Math.min(1.8f, item.size / 25f));
        return Math.max(8, Math.round(baseTextPx * scale));
    }

    private long scrollDuration() {
        float speed = cfgSpeed * (cfgFollowSpeed ? speedMultiplier : 1f);
        float base = Math.max(3f, 9f / Math.max(0.3f, speed));
        return (long) (base * 1000);
    }

    /** 渐变模式：每条弹幕在生成时随机一次起终色（不再每帧重随），由 Shader 缓存复用。 */
    private void initGradient(Active a) {
        if (cfgColorMode == DanmakuSetting.COLOR_GRADIENT) {
            a.gradC1 = DanmakuSetting.COLORS[random.nextInt(DanmakuSetting.COLORS.length)];
            a.gradC2 = DanmakuSetting.COLORS[random.nextInt(DanmakuSetting.COLORS.length)];
        }
    }

    /** 2.2.0（TASK-05）：固定弹幕在加入时静态分配轨道（顶部/底部各 4 条），轨道满则丢弃新条目。 */
    private void addFixed(DanmakuItem item, long now) {
        boolean top = item.isTop();
        boolean[] used = new boolean[FIXED_LINES];
        for (Active a : fixed) {
            if (a.pinned && a.track >= 0 && a.track < FIXED_LINES && a.item.isTop() == top) used[a.track] = true;
        }
        int track = -1;
        for (int i = 0; i < FIXED_LINES; i++) {
            if (!used[i]) {
                track = i;
                break;
            }
        }
        if (track < 0) return;
        int textPx = itemTextPx(item);
        Active a = new Active();
        a.item = item;
        a.pinned = true;
        a.track = track;
        a.textSize = textPx;
        a.start = now;
        a.color = resolveColor(item.color);
        initGradient(a);
        a.duration = FIXED_DURATION_MS;
        fixed.add(a);
    }

    private int resolveColor(int original) {
        if (cfgColorMode == DanmakuSetting.COLOR_DEFAULT) return original;
        if (cfgColorMode == DanmakuSetting.COLOR_FIXED) return cfgFixedColor;
        if (cfgColorMode == DanmakuSetting.COLOR_RANDOM) return DanmakuSetting.COLORS[random.nextInt(DanmakuSetting.COLORS.length)];
        return original; // 渐变色在绘制时处理
    }

    private void drawScroll(Canvas canvas, int width) {
        long now = animNow();
        Iterator<Active> it = active.iterator();
        while (it.hasNext()) {
            Active a = it.next();
            long elapsed = now - a.start;
            if (elapsed > a.duration) {
                if (a.track >= 0 && a.track < tracks.length && tracks[a.track] == a) tracks[a.track] = null;
                it.remove();
                continue;
            }
            float progress = (float) elapsed / a.duration;
            float x = width - (width + a.width) * progress;
            a.x = x;
            paint.setTextSize(a.textSize);
            paint.setAlpha(alpha());
            drawItem(canvas, a, x, a.y, a.width);
        }
    }

    /** 2.2.0（TASK-05）：只按 addFixed 时分配好的轨道号画，不再每帧重算 topIndex/bottomIndex。 */
    private void drawFixed(Canvas canvas, int width, int height) {
        long now = animNow();
        Iterator<Active> it = fixed.iterator();
        while (it.hasNext()) {
            Active a = it.next();
            if (now - a.start > a.duration) {
                it.remove();
                continue;
            }
            paint.setTextSize(a.textSize);
            float textWidth = paint.measureText(a.item.text);
            float x = (width - textWidth) / 2f;
            float y = a.item.isTop() ? lineHeight * (a.track + 1) : height - lineHeight * a.track;
            paint.setAlpha(alpha());
            drawItem(canvas, a, x, y, textWidth);
        }
    }

    private void drawItem(Canvas canvas, Active a, float x, float y, float textWidth) {
        setupFill(a, textWidth);
        if (a.gradC1 != 0) {
            // 渐变 Shader 以 x=0 为起点缓存（TASK-11），绘制时平移画布，drawText 坐标与 Shader 保持一致
            canvas.save();
            canvas.translate(x, 0);
            canvas.drawText(a.item.text, 0, y, paint);
            canvas.restore();
        } else {
            canvas.drawText(a.item.text, x, y, paint);
        }
    }

    private void setupFill(Active a, float textWidth) {
        if (cfgColorMode == DanmakuSetting.COLOR_GRADIENT && a.gradC1 != 0) {
            int bucket = Math.max(1, (int) Math.ceil(textWidth / 16f));
            String key = bucket + "|" + a.gradC1 + "|" + a.gradC2;
            Shader shader = shaderCache.get(key);
            if (shader == null) {
                shader = new LinearGradient(0, 0, bucket * 16f, 0, a.gradC1, a.gradC2, Shader.TileMode.CLAMP);
                shaderCache.put(key, shader);
            }
            paint.setShader(shader);
        } else {
            paint.setShader(null);
            paint.setColor(a.color);
        }
        paint.setStrokeWidth(0);
        paint.setStyle(Paint.Style.FILL);
    }

    private int alpha() {
        return Math.round(255f * cfgAlphaPercent / 100f);
    }

    private static class Active {

        private DanmakuItem item;
        private int color;
        private boolean pinned;
        private int track = -1;
        private int textSize;
        private float x;
        private float y;
        private float width;
        private long start;
        private long duration;
        private int gradC1;
        private int gradC2;
    }
}
