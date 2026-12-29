package com.fongmi.android.tv.widget;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;

import androidx.core.splashscreen.SplashScreen;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 把系统启动屏的退出动画换成 {@link SplashExitView}：隐藏系统图标视图，打上自定义动画，
 * 2600ms 播完自动移除覆盖层，点击 / 任意按键可立即跳过。
 */
public final class SplashExit {

    private SplashExit() {
    }

    public static void attach(SplashScreen splash, Activity activity) {
        if (splash == null || activity == null) return;
        splash.setOnExitAnimationListener(provider -> {
            View root = provider.getView();
            View icon = provider.getIconView();
            if (icon != null) icon.setVisibility(View.GONE);
            if (!(root instanceof ViewGroup)) {
                provider.remove();
                return;
            }
            SplashExitView view = new SplashExitView(activity);
            ((ViewGroup) root).addView(view, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            AtomicBoolean done = new AtomicBoolean(false);
            Runnable finishNow = () -> {
                if (!done.compareAndSet(false, true)) return;
                view.release();
                if (!activity.isDestroyed()) provider.remove();
            };
            view.start(finishNow);
            root.setOnClickListener(v -> finishNow.run());
            root.setOnKeyListener((v, keyCode, event) -> {
                finishNow.run();
                return true;
            });
            root.setFocusable(true);
            root.setFocusableInTouchMode(true);
            root.requestFocus();
        });
    }
}
