package com.fongmi.android.tv.server.process;

import android.app.Activity;
import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Device;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.ui.dialog.GlassAlertBuilder;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.PySourceManager;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * TV 端接收手机「一键推送同步」的内容：点播源（含地址列表）/ PY 源（普通组）/ 弹幕接口 / 壁纸接口列表。
 * 先弹确认框，用户点确定后才写入各自列表（不切换当前配置）；同地址（同名文件/同接口地址）直接覆盖。
 */
final class PushSync {

    private final List<Config> configs = new ArrayList<>();
    private final List<Config> lives = new ArrayList<>();
    private final List<Config> walls = new ArrayList<>();
    private final List<PyFile> py = new ArrayList<>();
    private final List<DanmakuSetting.ApiItem> danmaku = new ArrayList<>();

    private static class PyFile {
        String name;
        String code;
    }

    static void receive(Map<String, String> params) {
        PushSync sync = parse(params);
        if (sync.isEmpty()) return;
        String from = name(params.get("device"));
        App.post(() -> sync.confirm(from));
    }

    private static String name(String device) {
        try {
            Device item = Device.objectFrom(device);
            String value = item == null ? "" : item.getDisplayName();
            return TextUtils.isEmpty(value) ? "?" : value;
        } catch (Exception e) {
            return "?";
        }
    }

    private static PushSync parse(Map<String, String> params) {
        PushSync sync = new PushSync();
        try {
            if (params.get("configs") != null) for (Config item : Config.arrayFrom(params.get("configs"))) if (item != null && !TextUtils.isEmpty(item.getUrl())) sync.configs.add(item);
        } catch (Exception ignored) {
        }
        try {
            if (params.get("lives") != null) for (Config item : Config.arrayFrom(params.get("lives"))) if (item != null && !TextUtils.isEmpty(item.getUrl())) sync.lives.add(item);
        } catch (Exception ignored) {
        }
        try {
            if (params.get("walls") != null) for (Config item : Config.arrayFrom(params.get("walls"))) if (item != null && !TextUtils.isEmpty(item.getUrl())) sync.walls.add(item);
        } catch (Exception ignored) {
        }
        try {
            if (params.get("py") != null) {
                List<PyFile> list = App.gson().fromJson(params.get("py"), new TypeToken<List<PyFile>>() {
                }.getType());
                if (list != null) for (PyFile item : list) if (item != null && !TextUtils.isEmpty(item.name) && item.code != null) sync.py.add(item);
            }
        } catch (Exception ignored) {
        }
        try {
            if (params.get("danmaku") != null) {
                List<DanmakuSetting.ApiItem> list = App.gson().fromJson(params.get("danmaku"), new TypeToken<List<DanmakuSetting.ApiItem>>() {
                }.getType());
                if (list != null) for (DanmakuSetting.ApiItem item : list) if (item != null && !TextUtils.isEmpty(item.url)) sync.danmaku.add(item);
            }
        } catch (Exception ignored) {
        }
        return sync;
    }

    private boolean isEmpty() {
        return configs.isEmpty() && lives.isEmpty() && walls.isEmpty() && py.isEmpty() && danmaku.isEmpty();
    }

    private void confirm(String from) {
        Activity activity = App.activity();
        if (activity == null || activity.isFinishing()) return;
        String message = activity.getString(R.string.push_receive_message, from, configs.size(), py.size(), danmaku.size(), walls.size(), lives.size());
        new GlassAlertBuilder(activity).setTitle(R.string.push_receive_title).setMessage(message)
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.dialog_positive, (dialog, which) -> apply())
                .show();
    }

    private void apply() {
        for (Config item : configs) upsert(item, 0);
        for (Config item : lives) upsert(item, 1);
        for (Config item : walls) upsert(item, 2);
        for (PyFile item : py) writePy(item);
        if (!py.isEmpty()) PySourceManager.apply();
        mergeDanmaku();
        Notify.show(R.string.push_receive_done);
    }

    /** 同地址直接覆盖（自定义名/logo/home/parse 用手机端推过来的）；不带 json 缓存 → 清掉旧缓存让 TV 自己重新拉。 */
    private static void upsert(Config src, int type) {
        if (src == null || TextUtils.isEmpty(src.getUrl())) return;
        Config item = Config.find(src.getUrl(), type);
        item.setType(type);
        if (!TextUtils.isEmpty(src.getName())) item.setName(src.getName());
        if (!TextUtils.isEmpty(src.getLogo())) item.setLogo(src.getLogo());
        if (!TextUtils.isEmpty(src.getHome())) item.setHome(src.getHome());
        if (!TextUtils.isEmpty(src.getParse())) item.setParse(src.getParse());
        item.setJson(null);
        if (item.getTime() == 0) item.setTime(System.currentTimeMillis());
        item.save();
    }

    private static void writePy(PyFile item) {
        try {
            String name = sanitize(item.name);
            if (TextUtils.isEmpty(name)) return;
            byte[] data = item.code.getBytes(StandardCharsets.UTF_8);
            // 可见目录先写、私有目录后写：PySourceManager 同步可见目录时按「目标不比源旧」跳过，不会来回覆盖
            write(new File(PySourceManager.visibleDir(), name), data);
            write(new File(PySourceManager.dir(), name), data);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void write(File file, byte[] data) throws Exception {
        File parent = file.getParentFile();
        if (parent != null) parent.mkdirs();
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(data);
        }
    }

    private static String sanitize(String name) {
        if (TextUtils.isEmpty(name)) return null;
        int separator = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (separator >= 0) name = name.substring(separator + 1);
        name = name.replace('\0', '_');
        if (!name.toLowerCase(Locale.ROOT).endsWith(".py")) name = name + ".py";
        if (name.equals(".py")) return null;
        return name;
    }

    /** 同地址覆盖名称，没有的追加；保存后通知打开的弹幕设置面板刷新。 */
    private void mergeDanmaku() {
        if (danmaku.isEmpty()) return;
        List<DanmakuSetting.ApiItem> list = new ArrayList<>(DanmakuSetting.getApiList());
        for (DanmakuSetting.ApiItem item : danmaku) {
            String url = item.url.trim();
            String name = item.name == null ? "" : item.name.trim();
            boolean found = false;
            for (int i = 0; i < list.size(); i++) {
                if (url.equals(list.get(i).url)) {
                    list.set(i, new DanmakuSetting.ApiItem(name, url));
                    found = true;
                    break;
                }
            }
            if (!found) list.add(new DanmakuSetting.ApiItem(name, url));
        }
        DanmakuSetting.saveApiList(list);
        DanmakuSetting.notifyApiChanged();
    }
}
