package com.fongmi.android.tv;

import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.ui.dialog.VersionUpdateDialog;
import com.fongmi.android.tv.utils.FileUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.github.catvod.net.Download;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.Prefers;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 版本刷新：点设置页版本号 → 从 GitHub 仓库 JTYAD/qianying-tv 的 Releases 检查是否有新版本。
 * 有更新 → 弹「发现新版本」卡片（忽略 / 下载新版本）；无更新 → 提示已是最新版本。
 *
 * 下载优化（国内直连 GitHub 慢、易失败）：
 *  - 多线程分片：Download.threads(4) + 独立 OkHttp 客户端（连接 15s / 读取 60s，比默认 30s 更耐抖）；
 *  - 镜像测速择优：直连 + 多个 GitHub 加速镜像并发探活（Range 0-0），选最快的那条；
 *  - 失败重试：某条线路失败自动换下一条（最多 3 条），支持断点续传（Download 自带 .part）；
 *  - 完整性校验：下完对 Release 附件的 sha256 digest 校验，不一致删掉重下。
 */
public final class VersionUpdater {

    public static final String REPO = "JTYAD/qianying-tv";
    private static final String API_LATEST = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String API_LIST = "https://api.github.com/repos/" + REPO + "/releases?per_page=10";
    private static final String IGNORED_KEY = "version_ignored";
    /** 后台静默检测到的新版本号（有值就在设置页版本行显示红点）。 */
    private static final String LATEST_KEY = "version_latest";
    /** GitHub 下载加速镜像前缀（拼在原地址前）；2.2.2 去掉早就打不开的 mirror.ghproxy.com。 */
    private static final String[] MIRRORS = {
            "https://ghfast.top/",
            "https://gh-proxy.com/",
            "https://ghproxy.net/",
            "https://ghproxy.io/",
    };
    /** 网页兜底用的地址前缀（Releases API 打不开/被限流时走 github.com 网页，镜像也能代理这两个页面）。 */
    private static final String[] HTML_BASES = {
            "https://github.com/",
            "https://ghfast.top/https://github.com/",
            "https://ghproxy.net/https://github.com/",
    };
    private static final int THREADS = 4;
    /** 2.2.2：测速探针最多读 256KB / 3.5 秒（比 1 字节 TTFB 探活更能代表真实速度）。 */
    private static final int PROBE_BYTES = 256 * 1024;
    private static final long PROBE_BUDGET_MS = 3500;
    /** 2.2.2：换线看门狗 —— 跑满 12 秒平均速度还不到 80KB/s 就换下一条（还有备选线路时）。 */
    private static final long SLOW_WINDOW_MS = 12000;
    private static final long SLOW_SPEED_BYTES = 80 * 1024;

    private static final VersionUpdater INSTANCE = new VersionUpdater();

    private boolean checking;
    private boolean downloading;
    private JSONObject release;
    private String newVersion;
    private String downloadUrl;
    private long downloadSize;
    private String digest;
    private File target;
    private Download download;
    private VersionUpdateDialog dialog;
    private int progress;
    private int attempt;
    /** 2.2.2：每次开线路自增，旧线路的迟到回调靠它作废（换线/超时/新一轮下载混在一起时不乱）。 */
    private volatile int attemptSeq;
    private volatile long attemptStartedAt;
    private volatile boolean switching;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private VersionUpdater() {
    }

    public static VersionUpdater get() {
        return INSTANCE;
    }

    /** 设置页版本号点击入口：检查更新并弹出结果。 */
    public void check(FragmentActivity activity) {
        if (activity == null) return;
        if (downloading && dialog != null) return;
        if (checking) {
            Notify.show(R.string.version_checking);
            return;
        }
        checking = true;
        Notify.show(R.string.version_checking);
        new Thread(() -> {
            try {
                JSONObject found = findNewerRelease();
                checking = false;
                if (found == null) {
                    Prefers.put(LATEST_KEY, "");
                    App.post(() -> {
                        Notify.show(R.string.version_no_update);
                        notifyDot();
                    });
                    return;
                }
                prepare(found);
                Prefers.put(LATEST_KEY, newVersion);
                App.post(() -> {
                    showDialog(activity);
                    notifyDot();
                });
            } catch (Exception e) {
                checking = false;
                final String reason = e.getMessage() == null ? e.toString() : e.getMessage();
                App.post(() -> Notify.show(ResUtil.getString(R.string.version_check_failed, reason)));
            }
        }).start();
    }

    /**
     * 拉 Releases 找比当前 versionName 新的最新一条（带本机对应 ABI 的 APK 附件）。
     * 2.2.2：① 先打 GitHub API 的 latest（匿名只有 60 次/小时，共享出口 IP 常被 403 限流 → 403 不再空转重试）；
     * ② API 打不开就走网页兜底：releases/latest 的 302 Location 给出最新 tag，再读 releases/expanded_assets/<tag>
     * 拿到附件名 / 大小 / sha256（这两个页面镜像也代理，直连不通时可经 ghfast.top、ghproxy.net 取）；
     * ③ 最后才试 API 列表；三条路都没拿到数据就抛异常（上层提示「检查更新失败」），不再误报「已是最新版本」。
     */
    private JSONObject findNewerRelease() throws Exception {
        String current = BuildConfig.VERSION_NAME;
        boolean reached = false;
        // ① API latest
        for (int i = 0; i < 2; i++) {
            try {
                String text = apiText(API_LATEST);
                if (!TextUtils.isEmpty(text) && text.trim().startsWith("{")) {
                    reached = true;
                    JSONObject latest = new JSONObject(text);
                    JSONObject picked = pickNewer(new JSONArray().put(latest), current);
                    if (picked != null) return picked;
                    // latest 就是当前版本（或更旧）→ 已是最新版本，不用再问别人
                    if (!isNewer(latest.optString("tag_name", ""), current)) return null;
                    // latest 更新但附件里没有本机 ABI 的 APK → 继续从网页/列表里找
                    break;
                }
            } catch (Exception e) {
                if (isRateLimited(e)) break;
            }
        }
        // ② 网页兜底
        JSONObject html = releaseFromHtml();
        if (html != null) {
            reached = true;
            JSONObject picked = pickNewer(new JSONArray().put(html), current);
            if (picked != null) return picked;
            if (!isNewer(html.optString("tag_name", ""), current)) return null;
        }
        // ③ API 列表
        for (int i = 0; i < 2; i++) {
            try {
                String listText = apiText(API_LIST);
                if (!TextUtils.isEmpty(listText) && listText.trim().startsWith("[")) return pickNewer(new JSONArray(listText), current);
            } catch (Exception e) {
                if (isRateLimited(e)) break;
            }
        }
        if (reached) return null;
        throw new java.io.IOException("连不上 GitHub");
    }

    private JSONObject pickNewer(JSONArray array, String current) {
        JSONObject best = null;
        for (int i = 0; i < array.length(); i++) {
            JSONObject rel = array.optJSONObject(i);
            if (rel == null || rel.optBoolean("draft") || rel.optBoolean("prerelease")) continue;
            String tag = rel.optString("tag_name", "");
            if (TextUtils.isEmpty(tag) || !isNewer(tag, current)) continue;
            JSONObject asset = findAsset(rel);
            if (asset == null) continue;
            if (best == null || isNewer(tag, best.optString("tag_name", ""))) best = rel;
        }
        return best;
    }

    /** 403 匿名限流 / 404 / 422：重试也没用，直接换下一条路。 */
    private boolean isRateLimited(Exception e) {
        String msg = String.valueOf(e.getMessage());
        return msg.contains("403") || msg.contains("404") || msg.contains("422");
    }

    /** 网页兜底：从 releases/latest 的 302 拿 tag，再读 expanded_assets 片段（附件名 / 大小 / sha256 都在里面）。 */
    private JSONObject releaseFromHtml() {
        for (String base : HTML_BASES) {
            String tag = latestTagFromHtml(base);
            if (TextUtils.isEmpty(tag)) continue;
            JSONArray assets = assetsFromHtml(base, tag);
            if (assets.length() == 0) continue;
            try {
                JSONObject rel = new JSONObject();
                rel.put("tag_name", tag);
                rel.put("assets", assets);
                return rel;
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private String latestTagFromHtml(String base) {
        try {
            Request request = new Request.Builder().url(base + REPO + "/releases/latest").header("User-Agent", "QianyingTV").build();
            // noRedirect：要的就是 302 的 Location（.../releases/tag/vX.Y.Z）
            try (Response response = OkHttp.noRedirect(10000).newCall(request).execute()) {
                String location = response.header("Location", "");
                Matcher matcher = Pattern.compile("releases/tag/([^/?#]+)").matcher(location);
                if (matcher.find()) return matcher.group(1);
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private JSONArray assetsFromHtml(String base, String tag) {
        JSONArray assets = new JSONArray();
        try {
            Request request = new Request.Builder().url(base + REPO + "/releases/expanded_assets/" + tag).header("User-Agent", "QianyingTV").build();
            OkHttpClient client = OkHttp.client().newBuilder()
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(12, TimeUnit.SECONDS)
                    .build();
            try (Response response = client.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) return assets;
                String html = response.body().string();
                Set<String> seen = new HashSet<>();
                // 每个附件在独立的 <li> 里：href、sha256、大小都在同一块里，按块解析不会串到下一个附件
                for (String chunk : html.split("<li")) {
                    Matcher matcher = Pattern.compile("href=\"([^\"]*?/releases/download/[^/\"]+/([^/\"]+))\"").matcher(chunk);
                    if (!matcher.find()) continue;
                    String path = matcher.group(1), name = matcher.group(2);
                    if (!seen.add(name)) continue;
                    JSONObject asset = new JSONObject();
                    asset.put("name", name);
                    asset.put("state", "uploaded");
                    asset.put("browser_download_url", "https://github.com" + path);
                    Matcher digest = Pattern.compile("sha256:([0-9a-f]{64})").matcher(chunk);
                    if (digest.find()) asset.put("digest", "sha256:" + digest.group(1));
                    Matcher size = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(KB|MB|GB)").matcher(chunk);
                    if (size.find()) {
                        double value = Double.parseDouble(size.group(1));
                        String unit = size.group(2);
                        long bytes = (long) (value * ("GB".equals(unit) ? 1024L * 1024 * 1024 : "MB".equals(unit) ? 1024L * 1024 : 1024L));
                        asset.put("size", bytes);
                    }
                    assets.put(asset);
                }
            }
        } catch (Exception ignored) {
        }
        return assets;
    }

    private String apiText(String url) throws Exception {
        OkHttpClient client = OkHttp.client().newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .build();
        Request request = new Request.Builder().url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "QianyingTV")
                .build();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) throw new IllegalStateException("HTTP " + response.code());
            return response.body().string();
        }
    }

    private JSONObject findAsset(JSONObject rel) {
        JSONArray assets = rel.optJSONArray("assets");
        if (assets == null) return null;
        String abi = com.github.catvod.utils.PackageAbi.get().replace('-', '_');
        String flavor = "leanback".equals(BuildConfig.FLAVOR) ? "tv" : "mobile";
        String suffix = "-" + flavor + "-" + abi + ".apk";
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String name = asset.optString("name", "");
            if (name.endsWith(suffix) && "uploaded".equals(asset.optString("state", "uploaded"))) return asset;
        }
        return null;
    }

    private static boolean isNewer(String candidate, String current) {
        int[] a = version(candidate), b = version(current);
        if (a == null || b == null) return false;
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? a[i] : 0, y = i < b.length ? b[i] : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    private static int[] version(String tag) {
        if (tag == null) return null;
        String[] parts = (tag.startsWith("v") ? tag.substring(1) : tag).trim().split("\\.", -1);
        if (parts.length == 0 || parts.length > 4) return null;
        int[] out = new int[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) {
                if (!parts[i].matches("[0-9]+")) return null;
                out[i] = Integer.parseInt(parts[i]);
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return out;
    }

    private void prepare(JSONObject rel) {
        release = rel;
        newVersion = rel.optString("tag_name", "").replaceFirst("^v", "");
        JSONObject asset = findAsset(rel);
        if (asset == null) throw new IllegalStateException("No matching asset");
        downloadUrl = asset.optString("browser_download_url", "");
        downloadSize = asset.optLong("size", 0);
        String d = asset.isNull("digest") ? "" : asset.optString("digest", "");
        digest = d.startsWith("sha256:") ? d.substring(7) : "";
    }

    private void showDialog(FragmentActivity activity) {
        if (activity.isFinishing() || activity.isDestroyed() || activity.getSupportFragmentManager().isStateSaved()) return;
        if (dialog != null && dialog.isAdded()) return;
        List<String> notes = notes();
        dialog = VersionUpdateDialog.create(newVersion, notes, new VersionUpdateDialog.Callback() {
            @Override
            public void onIgnore() {
                Prefers.put(IGNORED_KEY, newVersion);
                dialog = null;
                notifyDot();
            }

            @Override
            public void onDownload() {
                startDownload();
            }
        });
        dialog.show(activity.getSupportFragmentManager(), "version_update");
    }

    private List<String> notes() {
        List<String> list = new ArrayList<>();
        String body = release == null ? "" : release.optString("body", "");
        // 只要每段的概要行（CHANGELOG 里 **加粗** 的那一句）：整篇正文塞进弹窗会把「忽略 / 下载」按钮顶出屏幕
        for (String line : body.split("\r?\n")) {
            String text = line.trim();
            if (text.isEmpty() || text.contains("Full Changelog")) continue;
            boolean title = text.startsWith("**");
            text = cleanNote(text);
            if (text.isEmpty() || !title) continue;
            if (text.length() > 64) text = text.substring(0, 64) + "…";
            list.add(text);
            if (list.size() >= 6) break;
        }
        if (list.isEmpty()) {
            // 没有加粗概要行（老格式正文）：退回取前几行，同样截断
            for (String line : body.split("\r?\n")) {
                String text = cleanNote(line.trim());
                if (text.isEmpty() || text.contains("Full Changelog")) continue;
                if (text.length() > 64) text = text.substring(0, 64) + "…";
                list.add(text);
                if (list.size() >= 6) break;
            }
        }
        return list;
    }

    /** 去掉 markdown 记号（# 标题、- 列表、** 加粗、` 代码、行首残留的 *）。 */
    private static String cleanNote(String raw) {
        String text = raw.replace("**", "").replace("`", "").trim();
        text = text.replaceFirst("^#{1,6}\\s*", "");
        text = text.replaceFirst("^[-*+]\\s*", "");
        while (text.startsWith("*")) text = text.substring(1).trim();
        return text;
    }

    /** 静默检测：不弹提示，只更新「有新版本」标记，供设置页版本行红点用。 */
    public void checkSilently() {
        if (checking || downloading) return;
        if (System.currentTimeMillis() - lastSilent < 30 * 60 * 1000L) return;
        lastSilent = System.currentTimeMillis();
        new Thread(() -> {
            try {
                JSONObject found = findNewerRelease();
                if (found == null) {
                    if (!Prefers.getString(LATEST_KEY, "").isEmpty()) Prefers.put(LATEST_KEY, "");
                } else {
                    String tag = found.optString("tag_name", "").replaceFirst("^v", "");
                    if (!tag.isEmpty() && !tag.equals(Prefers.getString(LATEST_KEY, ""))) Prefers.put(LATEST_KEY, tag);
                }
                App.post(this::notifyDot);
            } catch (Exception ignored) {
            }
        }).start();
    }

    /** 后台检测到的新版本号（空串表示无新版）。忽略过的版本不算。 */
    public String getLatestVersion() {
        String tag = Prefers.getString(LATEST_KEY, "");
        if (TextUtils.isEmpty(tag)) return "";
        if (tag.equals(Prefers.getString(IGNORED_KEY, ""))) return "";
        return tag;
    }

    public boolean hasUpdate() {
        return !getLatestVersion().isEmpty();
    }

    private long lastSilent;

    /** 状态变化后通知界面刷新红点。 */
    private void notifyDot() {
        org.greenrobot.eventbus.EventBus.getDefault().post(new VersionDotEvent());
    }

    /** 简单事件：版本行红点该刷新了。 */
    public static class VersionDotEvent {
    }

    public boolean isDownloading() {
        return downloading;
    }

    public int progress() {
        return progress;
    }

    private void startDownload() {
        if (downloading || TextUtils.isEmpty(downloadUrl)) return;
        downloading = true;
        attempt = 0;
        progress = 0;
        new Thread(() -> {
            try {
                File dir = new File(Path.cache(), "version");
                if (!dir.exists()) dir.mkdirs();
                target = new File(dir, "QianyingTV-" + newVersion + "-" + BuildConfig.FLAVOR + ".apk");
                // 上次下完但没装（或校验通过）的文件直接复用
                if (target.isFile() && downloadSize > 0 && target.length() == downloadSize && verify(target)) {
                    App.post(() -> onDownloaded(target));
                    return;
                }
                List<String> urls = pickUrls();
                startAttempt(urls);
            } catch (Exception e) {
                downloading = false;
                App.post(() -> Notify.show(e.getMessage() == null ? e.toString() : e.getMessage()));
            }
        }).start();
    }

    /**
     * 2.2.2：按「实测下载速度」给线路排名（直连 + 各镜像），不再按 1 字节探活的耗时排名 ——
     * TTFB 快的镜像吞吐可能很惨（实测 ghproxy.net 12KB/s、gh-proxy.com 162KB/s、直连 530KB/s），
     * 以前一旦按 TTFB 选中慢镜像就会慢到底。
     */
    private List<String> pickUrls() {
        List<String> candidates = new ArrayList<>();
        candidates.add(downloadUrl);
        for (String mirror : MIRRORS) candidates.add(mirror + downloadUrl);
        Map<String, Long> speeds = new ConcurrentHashMap<>();
        OkHttpClient probeClient = OkHttp.client().newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build();
        List<Thread> probes = new ArrayList<>();
        for (String url : candidates) {
            Thread thread = new Thread(() -> {
                long speed = measureSpeed(probeClient, url);
                if (speed > 0) speeds.put(url, speed);
            });
            probes.add(thread);
            thread.start();
        }
        for (Thread thread : probes) {
            try {
                thread.join(8000);
            } catch (InterruptedException ignored) {
            }
        }
        List<String> sorted = new ArrayList<>(speeds.keySet());
        sorted.sort((a, b) -> Long.compare(speeds.get(b), speeds.get(a)));
        // 没量出速度的（探活失败 / 超时）排最后当兜底：前面全不行时才轮到
        for (String url : candidates) if (!sorted.contains(url)) sorted.add(url);
        return sorted;
    }

    /** 真实下一小段（最多 256KB、最多 3.5 秒）算吞吐（字节/秒）；从收到第一个字节开始计时，扣掉握手/重定向。 */
    private long measureSpeed(OkHttpClient client, String url) {
        Call call = client.newCall(new Request.Builder().url(url)
                .header("Range", "bytes=0-" + (PROBE_BYTES - 1))
                .header("User-Agent", "QianyingTV").build());
        long start = System.nanoTime(), first = 0;
        try (Response response = call.execute()) {
            if (!response.isSuccessful() || response.body() == null) return 0;
            byte[] buffer = new byte[8192];
            long bytes = 0;
            try (InputStream input = response.body().byteStream()) {
                while (bytes < PROBE_BYTES) {
                    int read = input.read(buffer);
                    if (read == -1) break;
                    if (first == 0) first = System.nanoTime();
                    bytes += read;
                    if ((System.nanoTime() - start) / 1_000_000L >= PROBE_BUDGET_MS) break;
                }
            }
            if (first == 0 || bytes == 0) return 0;
            long ms = Math.max(1, (System.nanoTime() - first) / 1_000_000L);
            return bytes * 1000L / ms;
        } catch (Exception e) {
            return 0;
        }
    }

    private void startAttempt(List<String> urls) {
        if (!downloading) return;
        if (attempt >= urls.size()) {
            downloading = false;
            App.post(() -> {
                if (dialog != null) dialog.setFailed(ResUtil.getString(R.string.version_download_failed, "all mirrors failed"));
                Notify.show(ResUtil.getString(R.string.version_download_failed, "all mirrors failed"));
            });
            return;
        }
        String url = urls.get(attempt);
        attempt++;
        final int token = ++attemptSeq;
        attemptStartedAt = System.currentTimeMillis();
        if (target.isFile() && downloadSize > 0 && target.length() != downloadSize) {
            // 断点文件长度不对就清掉重来（Download 自己也有 .part 续传）
            //noinspection ResultOfMethodCallIgnored
            target.delete();
        }
        OkHttpClient client = OkHttp.client().newBuilder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .build();
        Download current = Download.create(url, target);
        if (downloadSize > 0) current.size(downloadSize);
        current.threads(THREADS);
        download = current;
        // 2.2.2：自定义客户端（15s 连接 / 60s 读取）只有 start(factory, callback) 这条路径才生效
        // （以前 factory(client) + start(callback) 走的是默认 OkHttp.client()，超时还是 30s）
        current.start(client, new Download.Callback() {
            @Override
            public void progress(int p) {
                if (token != attemptSeq) return;
                progress = p;
                App.post(() -> {
                    if (dialog != null && token == attemptSeq) dialog.setProgress(p);
                });
            }

            @Override
            public void progress(long total, long downloaded, long speed) {
                if (token != attemptSeq) return;
                watchSpeed(token, urls, downloaded);
            }

            @Override
            public void success(File file) {
                if (token != attemptSeq) return;
                if (downloadSize > 0 && file.length() != downloadSize) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                    App.post(() -> {
                        if (token == attemptSeq) startAttempt(urls);
                    });
                    return;
                }
                if (!verify(file)) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                    App.post(() -> {
                        if (token == attemptSeq) startAttempt(urls);
                    });
                    return;
                }
                App.post(() -> onDownloaded(file));
            }

            @Override
            public void error(String msg) {
                App.post(() -> {
                    if (token == attemptSeq) startAttempt(urls);
                });
            }
        });
        scheduleWatch(token, urls);
    }

    /** 2.2.2 看门狗：每 5 秒查一次（进度回调只在有数据时来，整个卡住时靠这个兜底）——
     * 跑满 12 秒平均速度还不到 80KB/s 且还有备选线路，就取消这条、换下一条。 */
    private void scheduleWatch(int token, List<String> urls) {
        handler.postDelayed(() -> {
            if (token != attemptSeq || !downloading) return;
            // 总大小未知（网页兜底没拿到 size 时）就不按百分比估字节，交给 progress(long…) 的真字节数判断
            if (downloadSize > 0) watchSpeed(token, urls, downloadSize * progress / 100);
            if (token == attemptSeq) scheduleWatch(token, urls);
        }, 5000);
    }

    private void watchSpeed(int token, List<String> urls, long downloaded) {
        if (token != attemptSeq || switching || !downloading) return;
        if (attempt >= urls.size()) return;                    // 没有备选线路了，慢也只能下完
        long elapsed = System.currentTimeMillis() - attemptStartedAt;
        if (elapsed < SLOW_WINDOW_MS) return;                 // 起步 12 秒（握手/首包）不判
        long avg = downloaded / Math.max(1, elapsed / 1000);
        if (avg >= SLOW_SPEED_BYTES) return;
        switching = true;
        attemptSeq++;                                         // 让这条线路的迟到回调全部作废
        Download old = download;
        download = null;
        if (old != null) old.cancel();
        App.post(() -> {
            switching = false;
            if (downloading) startAttempt(urls);
        });
    }

    /** 对 Release 的 sha256 digest 校验（没有 digest 时跳过）。 */
    private boolean verify(File file) {
        if (TextUtils.isEmpty(digest) || file == null || !file.isFile()) return true;
        try (InputStream in = new FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) md.update(buffer, 0, read);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return digest.equalsIgnoreCase(sb.toString());
        } catch (Exception e) {
            return true;
        }
    }

    private void onDownloaded(File file) {
        downloading = false;
        progress = 100;
        if (dialog != null) dialog.setReady();
        try {
            FileUtil.openFile(file);
        } catch (Exception e) {
            Notify.show(e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    public void detach() {
        dialog = null;
    }
}
