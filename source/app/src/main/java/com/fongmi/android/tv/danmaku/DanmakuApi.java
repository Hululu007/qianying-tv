package com.fongmi.android.tv.danmaku;

import android.text.TextUtils;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.github.catvod.net.OkHttp;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 弹幕来源查询（内置自动策略，界面不再提供类型选择）：
 *  - 优先用搜索接口（GET/POST，返回 [{name,url}]，用户可在设置里填）
 *  - 拿不到结果时自动回落弹弹Play v2（/api/v2/search/episodes + /api/v2/comment）
 */
public final class DanmakuApi {

    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final MediaType FORM = MediaType.parse("application/x-www-form-urlencoded");

    /** 2.1.6：弹幕搜索/下载并发池（全场共用，6 线程够；daemon 不拖住进程退出）。 */
    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(6, r -> {
        Thread thread = new Thread(r, "danmaku-net");
        thread.setDaemon(true);
        return thread;
    });
    /** 2.1.9：弹幕相关请求全部放宽到 1 分钟（慢速 danmu_api 聚合接口 20s 仍不够）。 */
    private static final long SEARCH_TIMEOUT_MS = 60000;
    /** 下载弹幕内容单次请求超时。 */
    private static final long LOAD_TIMEOUT_MS = 60000;
    /** 2.1.10：拿到第一个非空结果后，再给其他接口一点时间（并发接口返回时间不一样，合并候选才有得挑）。 */
    private static final long SEARCH_GRACE_MS = 4000;

    private DanmakuApi() {
    }

    /**
     * 2.1.10：弹幕请求要跟随重定向。OkHttp.client(false, …) 是「不跟重定向」的客户端，
     * 不少弹幕站 http:// → https:// 用 301，以前直接报 "HTTP 301 for http://…"。
     */
    private static OkHttpClient netClient(long timeout) {
        return OkHttp.client(false, timeout).newBuilder().followRedirects(true).followSslRedirects(true).build();
    }

    /**
     * 搜索弹幕来源：
     *  - 自动采集开（DanmakuSetting.isAuto()）：先按用户填写的搜索接口逐个试，再用内置弹弹Play v2 兜底；
     *  - 自动采集关：只用用户填写的搜索接口（按列表顺序），没有接口就返回空。
     * 返回的 Danmaku 里 name 是名称、url 是弹幕文件地址。
     */
    public static List<Danmaku> search(String name, String episode) throws IOException {
        if (TextUtils.isEmpty(name)) return new ArrayList<>();
        // 集数备注不能整句当集数丢给接口：TV 首次 READY 时 history 往往还没到，episode 为空；
        // 手机 history 先到，episode 是「更新至12集」这类备注整句，接口按 episode 一筛就全没了
        // → 同一个视频表现为 TV 有弹幕、手机「没有找到当前视频的弹幕源」。
        // 上游写法：片名/集数先繁转简再丢给接口（手机系统是繁体时标题常是繁体，接口多半只认简体）
        try {
            String s = com.github.catvod.utils.Trans.t2s(name);
            if (!TextUtils.isEmpty(s)) name = s;
        } catch (Throwable ignored) {
        }
        String ep = cleanEpisode(episode);
        try {
            String s = com.github.catvod.utils.Trans.t2s(ep);
            if (s != null) ep = s;
        } catch (Throwable ignored) {
        }
        // 2.1.6：接口 × 片名变体 × 带不带集数 全部并发发出，谁先返回非空用谁（以前串行 for，慢接口会把整条链拖住）
        List<String> keywords = nameVariants(name);
        List<Danmaku> items = searchApisParallel(collectApis(), keywords, ep);
        if (items.isEmpty() && DanmakuSetting.isAuto()) {
            for (String keyword : keywords) {
                try {
                    addAll(items, searchDandan(keyword, ep));
                } catch (Exception ignored) {
                }
                if (!items.isEmpty()) break;
            }
        }
        return items;
    }

    private static List<Danmaku> searchApisParallel(List<String> apis, List<String> keywords, String ep) {
        if (apis.isEmpty() || keywords.isEmpty()) return new ArrayList<>();
        CompletionService<List<Danmaku>> completion = new ExecutorCompletionService<>(EXECUTOR);
        List<Future<List<Danmaku>>> futures = new ArrayList<>();
        for (String keyword : keywords) {
            for (String api : apis) {
                futures.add(completion.submit(() -> searchGeneric(api, keyword, "")));
                if (!ep.isEmpty()) futures.add(completion.submit(() -> searchGeneric(api, keyword, ep)));
            }
        }
        List<List<Danmaku>> groups = new ArrayList<>();
        long deadline = System.currentTimeMillis() + SEARCH_TIMEOUT_MS;
        long graceEnd = 0;
        try {
            for (int i = 0; i < futures.size(); i++) {
                long now = System.currentTimeMillis();
                long until = graceEnd > 0 ? Math.min(deadline, graceEnd) : deadline;
                long remain = until - now;
                if (remain <= 0) break;
                Future<List<Danmaku>> done = completion.poll(remain, TimeUnit.MILLISECONDS);
                if (done == null) break;
                List<Danmaku> result;
                try {
                    result = done.get();
                } catch (Exception e) {
                    continue;
                }
                if (result == null || result.isEmpty()) continue;
                groups.add(result);
                if (graceEnd == 0) graceEnd = System.currentTimeMillis() + SEARCH_GRACE_MS;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        for (Future<List<Danmaku>> future : futures) future.cancel(true);
        return interleave(groups);
    }

    /**
     * 2.1.10：把各接口的候选合并起来（原来拿到第一个非空就 break：若那个接口的候选下载全失败——比如 301/超时，
     * 其它接口本来能用的候选根本没机会被试）。按接口轮流取（第 1 条各接口、第 2 条各接口…），按 url 去重，最多 10 条
     * （pickAndLoad 并发试的条数上限）。
     */
    private static List<Danmaku> interleave(List<List<Danmaku>> groups) {
        List<Danmaku> merged = new ArrayList<>();
        if (groups.isEmpty()) return merged;
        java.util.Set<String> seen = new java.util.HashSet<>();
        int max = 0;
        for (List<Danmaku> group : groups) max = Math.max(max, group.size());
        outer:
        for (int i = 0; i < max; i++) {
            for (List<Danmaku> group : groups) {
                if (i >= group.size()) continue;
                Danmaku item = group.get(i);
                if (item == null || item.isEmpty()) continue;
                if (!seen.add(item.getUrl())) continue;
                merged.add(item);
                if (merged.size() >= 10) break outer;
            }
        }
        return merged;
    }

    /** 片名的几种搜索写法：原名、去掉「No.1 / 热播#1 / 1.」这类榜单前缀的名字，以及本地文件名风格标题清洗出来的片名。 */
    private static List<String> nameVariants(String name) {
        List<String> list = new ArrayList<>();
        if (TextUtils.isEmpty(name)) return list;
        addVariant(list, name);
        String stripped = name.replaceFirst("^\\s*(No\\.\\s*\\d+|热播\\s*#?\\s*\\d+|#?\\s*\\d+|\\d+\\.)\\s*[:：.、\\-]?\\s*", "").trim();
        addVariant(list, stripped);
        // 2.1.10：本地文件/文件名风格标题（如「地心游记 Journey.to.the.Center.of.the.Earth.1959.1080p.DSNP.WEB-DL.H264.DDP5.1 · 7.9G · MKV」）
        // 拆出更干净的片名变体，否则整串丢给接口全搜不到
        for (String base : new ArrayList<>(list)) {
            String head = base;
            int dot = head.indexOf(" · ");
            if (dot > 0) head = head.substring(0, dot).trim();
            addVariant(list, head);
            // 去掉英文 dot-separated 文件名部分（"Journey.to.the.Center.of.the.Earth.1959.1080p…"）→ 剩下的中文片名
            String noFile = head.replaceFirst("\\s+[A-Za-z0-9][A-Za-z0-9.\\-\\[\\]()_]*\\.[A-Za-z0-9._\\-]+.*$", "").trim();
            addVariant(list, noFile);
            // 去掉清晰度/编码/大小等 tag，得到更干净的名字
            String clean = base.replaceAll("(?i)\\b(1080p|720p|2160p|4k|web-?dl|webrip|bluray|bdrip|hdtv|remux|h\\.?26[45]|hevc|x26[45]|ddp?\\d(\\.\\d)?|ac3|aac|dts|hdr|10bit|60fps|dsnp)\\b", " ")
                    .replaceAll("[\\s._\\-·|]+", " ").trim();
            addVariant(list, clean);
        }
        return list;
    }

    private static void addVariant(List<String> list, String value) {
        if (value == null) return;
        String text = value.trim();
        if (text.isEmpty()) return;
        if (!list.contains(text)) list.add(text);
    }

    private static void addAll(List<Danmaku> target, List<Danmaku> items) {
        if (items == null) return;
        for (Danmaku item : items) if (item != null && !item.isEmpty() && !target.contains(item)) target.add(item);
    }

    /** 只留「第1集」「12」这种干净集数；更新至xx集 / 已完结 / HD 等整句备注一律当空。 */
    private static String cleanEpisode(String episode) {
        if (TextUtils.isEmpty(episode)) return "";
        String ep = episode.trim();
        if (ep.isEmpty() || ep.length() > 6) return "";
        if (ep.matches(".*(更新|完结|共|全集|集数|正片|预告|花絮|HD|TC|TS|BD).*")) return "";
        return ep;
    }

    /**
     * 所有候选搜索接口：用户填写的接口列表 + 旧单条接口 + 配置（vod config）里的 danmaku 字段，按序去重。
     * 以前是「用户接口列表非空就不用配置里的 danmaku」——一旦设备上残留了一个失效的旧接口，
     * 配置里那个本来可用的接口就永远轮不到，表现就是「TV 有弹幕、手机没有」。
     */
    private static List<String> collectApis() {
        List<String> apis = new ArrayList<>();
        for (DanmakuSetting.ApiItem item : DanmakuSetting.getApiList()) addApi(apis, item.url);
        addApi(apis, DanmakuSetting.getApi());
        try {
            addApi(apis, VodConfig.get().getConfig().getDanmaku());
        } catch (Exception ignored) {
        }
        return apis;
    }

    private static void addApi(List<String> apis, String url) {
        if (TextUtils.isEmpty(url)) return;
        String value = url.trim();
        // 输入框的示例占位地址（example.com）不算真实接口，别让它挡住后面可用的
        if (value.isEmpty() || value.contains("example.com")) return;
        if (!apis.contains(value)) apis.add(value);
    }

    /** 检测用：只用这一条用户填写的搜索接口查一次，异常直接抛给调用方显示原因。 */
    public static List<Danmaku> searchApi(String api, String name, String episode) throws IOException {
        if (TextUtils.isEmpty(api)) return new ArrayList<>();
        return searchGeneric(api, name, episode);
    }

    /** 通用搜索接口：网址带 {name}/{episode} 时用 GET，否则 POST 表单；返回 [{name,url}]。 */
    private static List<Danmaku> searchGeneric(String api, String name, String episode) throws IOException {
        // 2.1.7：一个接口地址可能先按原样请求没结果，再试它的 FongMi 兼容端点（danmu_api / LogVar 部署地址）
        for (String endpoint : candidateEndpoints(api)) {
            List<Danmaku> items = searchEndpoint(endpoint, name, episode);
            if (!items.isEmpty()) return items;
        }
        // 2.1.8：老版本 danmu_api（如 dmfl.us.ci 之类只有弹弹Play 兼容接口）没有 /api/v2/fongmi/danmaku，
        // 退回它的 GET /api/v2/search/episodes?anime= + /api/v2/comment/<id>?format=xml
        if (!TextUtils.isEmpty(api) && !api.contains("{") && !api.contains("?")) {
            String base = apiBase(api);
            if (!base.isEmpty()) return searchDanmuApiEpisodes(base, name, episode);
        }
        return new ArrayList<>();
    }

    /** 去掉 danmu_api 地址末尾的 FongMi 端点后缀，得到部署根地址（含 token 前缀）。 */
    private static String apiBase(String api) {
        String value = api.trim();
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        for (String suffix : new String[]{"/api/v2/fongmi/danmaku", "/fongmi/danmaku", "/api/v2", "/danmaku"}) {
            if (value.endsWith(suffix)) {
                value = value.substring(0, value.length() - suffix.length());
                break;
            }
        }
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return value;
    }

    /**
     * 2.1.8：弹弹Play v2 兼容搜索，用于没有 /api/v2/fongmi/danmaku 的老版本 danmu_api。
     * GET <base>/api/v2/search/episodes?anime=<name> -> animes[].episodes[] -> url = <base>/api/v2/comment/<episodeId>?format=xml
     * 返回的候选按「集数匹配度」排序（集名含 第N集 / 数字 N 的排前面）。
     */
    private static List<Danmaku> searchDanmuApiEpisodes(String base, String name, String episode) {
        List<Danmaku> matched = new ArrayList<>();
        List<Danmaku> others = new ArrayList<>();
        try {
            OkHttpClient client = netClient(SEARCH_TIMEOUT_MS);
            String url = base + "/api/v2/search/episodes?anime=" + encode(name);
            Request request = new Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").get().build();
            try (Response response = client.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) return new ArrayList<>();
                JSONArray animes = new JSONObject(response.body().string()).optJSONArray("animes");
                if (animes == null) return new ArrayList<>();
                String digits = episodeDigits(episode);
                int total = 0;
                for (int i = 0; i < animes.length() && total < 40; i++) {
                    JSONObject anime = animes.optJSONObject(i);
                    if (anime == null) continue;
                    String animeTitle = anime.optString("animeTitle", "");
                    JSONArray eps = anime.optJSONArray("episodes");
                    if (eps == null) continue;
                    for (int j = 0; j < eps.length() && total < 40; j++) {
                        JSONObject ep = eps.optJSONObject(j);
                        if (ep == null) continue;
                        String id = ep.optString("episodeId", "");
                        if (TextUtils.isEmpty(id)) continue;
                        String epTitle = ep.optString("episodeTitle", "");
                        Danmaku item = Danmaku.from((animeTitle + " " + epTitle).trim(), base + "/api/v2/comment/" + encode(id) + "?format=xml");
                        boolean hit = !digits.isEmpty() && (epTitle.contains("第" + digits + "集") || epTitle.contains("第" + digits + "话") || epTitle.matches(".*(?<![0-9])0*" + digits + "(?![0-9]).*"));
                        if (hit) matched.add(item);
                        else others.add(item);
                        total++;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        List<Danmaku> result = new ArrayList<>(matched);
        result.addAll(others);
        return result;
    }

    /** 从「第12集」「12」「EP12」这类文本里取集号数字，取不到返回空串。 */
    private static String episodeDigits(String episode) {
        if (TextUtils.isEmpty(episode)) return "";
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("(\\d{1,4})").matcher(episode);
        if (!matcher.find()) return "";
        String digits = matcher.group(1);
        while (digits.length() > 1 && digits.startsWith("0")) digits = digits.substring(1);
        return digits;
    }

    /**
     * 2.1.7：支持 danmu_api（huangxd-/danmu_api，LogVar 弹幕 API 服务器）部署地址直接当弹幕接口用。
     * 它兼容弹弹Play 接口规范并提供 FongMi 专用接口 GET|POST /api/v2/fongmi/danmaku?name=&episode=
     * （返回 [{name,url}]，url 是 .../api/v2/comment/<id>?format=xml，本工程 parseList + DanmakuParser XML 都能吃）。
     * 用户在弹幕接口里填 http://ip:9321 、http://ip:9321/<token> 、.../danmaku 、.../api/v2 、
     * .../api/v2/fongmi/danmaku 都能被归一化到正确的端点。
     */
    private static List<String> candidateEndpoints(String api) {
        List<String> endpoints = new ArrayList<>();
        if (TextUtils.isEmpty(api)) return endpoints;
        String value = api.trim();
        endpoints.add(value);
        if (value.contains("{name}") || value.contains("{episode}") || value.contains("?")) return endpoints;
        String base = value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
        if (base.isEmpty()) return endpoints;
        String danmuApi;
        if (base.endsWith("/api/v2/fongmi/danmaku")) danmuApi = base;
        else if (base.endsWith("/api/v2")) danmuApi = base + "/fongmi/danmaku";
        else if (base.endsWith("/danmaku")) danmuApi = base + "/api/v2/fongmi/danmaku";
        else danmuApi = base + "/api/v2/fongmi/danmaku";
        if (!endpoints.contains(danmuApi)) endpoints.add(danmuApi);
        return endpoints;
    }

    private static List<Danmaku> searchEndpoint(String api, String name, String episode) throws IOException {
        List<Danmaku> items = new ArrayList<>();
        OkHttpClient client = netClient(SEARCH_TIMEOUT_MS);
        Request request;
        String n = encode(name);
        String e = encode(episode == null ? "" : episode);
        String base;
        if (api.contains("{name}") || api.contains("{episode}")) {
            String url = api.replace("{name}", n).replace("{episode}", e);
            request = new Request.Builder().url(url).get().build();
        } else {
            RequestBody body = RequestBody.create("name=" + n + "&episode=" + e, FORM);
            request = new Request.Builder().url(api).post(body).build();
        }
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) return items;
            base = response.request().url().toString();
            String text = response.body() == null ? "" : response.body().string();
            items.addAll(parseList(text, base));
        }
        return items;
    }

    /** 搜索接口返回的 url 可能是相对路径（/dm/xxx.xml），按搜索接口自身地址补全。 */
    private static String absolute(String url, String base) {
        if (TextUtils.isEmpty(url)) return "";
        String value = url.trim();
        if (value.startsWith("http://") || value.startsWith("https://") || value.contains("://")) return value;
        try {
            okhttp3.HttpUrl b = okhttp3.HttpUrl.parse(base);
            if (b == null) return value;
            okhttp3.HttpUrl r = b.resolve(value);
            return r == null ? value : r.toString();
        } catch (Exception e) {
            return value;
        }
    }

    /** 解析搜索响应：[{name,url}] 或 {data|list|danmaku|comments:[...]}（数组/对象两种都吃）。 */
    private static List<Danmaku> parseList(String text, String base) {
        List<Danmaku> items = new ArrayList<>();
        if (TextUtils.isEmpty(text)) return items;
        try {
            String trimmed = text.trim();
            JSONArray array = null;
            if (trimmed.startsWith("[")) {
                array = new JSONArray(trimmed);
            } else {
                JSONObject root = new JSONObject(trimmed);
                array = root.optJSONArray("data");
                if (array == null) array = root.optJSONArray("list");
                if (array == null) array = root.optJSONArray("danmaku");
                if (array == null) array = root.optJSONArray("danmakus");
                if (array == null) array = root.optJSONArray("comments");
                if (array == null) array = root.optJSONArray("result");
                if (array == null) {
                    JSONObject data = root.optJSONObject("data");
                    if (data != null) {
                        array = data.optJSONArray("list");
                        if (array == null) array = data.optJSONArray("data");
                        if (array == null) array = data.optJSONArray("comments");
                        if (array == null) array = data.optJSONArray("danmaku");
                    }
                }
            }
            if (array == null) return items;
            for (int i = 0; i < array.length(); i++) {
                Object raw = array.opt(i);
                if (raw instanceof String) {
                    String url = absolute((String) raw, base);
                    if (!TextUtils.isEmpty(url)) items.add(Danmaku.from(url, url));
                    continue;
                }
                JSONObject o = array.optJSONObject(i);
                if (o == null) continue;
                String url = o.optString("url", "");
                if (TextUtils.isEmpty(url)) url = o.optString("link", "");
                if (TextUtils.isEmpty(url)) url = o.optString("file", "");
                if (TextUtils.isEmpty(url)) url = o.optString("src", "");
                if (TextUtils.isEmpty(url)) url = o.optString("id", "");
                if (TextUtils.isEmpty(url) || !looksLikeUrl(url)) continue;
                String name = o.optString("name", o.optString("title", o.optString("label", url)));
                items.add(Danmaku.from(name, absolute(url, base)));
            }
        } catch (Exception ignored) {
        }
        return items;
    }

    /** 只接受 http(s) 或 dandanplay:// 这类能下弹幕的地址，别把纯数字 id 当地址。 */
    private static boolean looksLikeUrl(String value) {
        if (TextUtils.isEmpty(value)) return false;
        return value.startsWith("http://") || value.startsWith("https://") || value.startsWith("//")
                || value.startsWith("/") || value.startsWith("dandanplay://")
                || value.endsWith(".xml") || value.endsWith(".json") || value.endsWith(".txt");
    }

    /** 弹弹Play v2：/api/v2/search/episodes -> 取第一季第一集 -> /api/v2/comment/{episodeId}。 */
    private static List<Danmaku> searchDandan(String name, String episode) throws IOException {
        List<Danmaku> items = new ArrayList<>();
        OkHttpClient client = netClient(SEARCH_TIMEOUT_MS);
        String id = DanmakuSetting.getDandanAppId();
        String secret = DanmakuSetting.getDandanSecret();
        Request request = new Request.Builder().url("https://api.dandanplay.net/api/v2/search/episodes?anime=" + encode(name))
                .header("X-AppId", id).header("X-Signature", sign(id, secret)).get().build();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) return items;
            String text = response.body() == null ? "" : response.body().string();
            try {
                JSONArray animes = new JSONObject(text).optJSONArray("animes");
                if (animes == null) return items;
                for (int i = 0; i < animes.length(); i++) {
                    JSONObject anime = animes.optJSONObject(i);
                    if (anime == null) continue;
                    String animeTitle = anime.optString("animeTitle", "");
                    JSONArray eps = anime.optJSONArray("episodes");
                    if (eps == null) continue;
                    for (int j = 0; j < eps.length(); j++) {
                        JSONObject ep = eps.optJSONObject(j);
                        if (ep == null) continue;
                        String epTitle = ep.optString("episodeTitle", "");
                        String epId = ep.optString("episodeId", "");
                        if (TextUtils.isEmpty(epId)) continue;
                        String label = animeTitle + (TextUtils.isEmpty(epTitle) ? "" : " " + epTitle);
                        items.add(Danmaku.from(label, "dandanplay://" + epId));
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return items;
    }

    /**
     * 从搜索结果里挑出「真能下到弹幕」的那一条：逐条 load，返回第一个非空列表。
     * 之前只看 list.get(0)，只要第一条源返回空（占位地址、失效站、空弹幕）就永远 0 条。
     */
    public static List<DanmakuItem> pickAndLoad(List<Danmaku> candidates) {
        return pickAndLoadWithDetail(candidates).items;
    }

    /** 2.1.8：pickAndLoad 的详细结果（给「检测」用：下到几条、命中的候选、没下到时具体原因）。 */
    public static final class PickResult {
        public final List<DanmakuItem> items;
        public final String source;
        public final String error;
        public final int candidates;

        PickResult(List<DanmakuItem> items, String source, String error, int candidates) {
            this.items = items;
            this.source = source;
            this.error = error;
            this.candidates = candidates;
        }
    }

    /** 与播放时同一套：候选源并行下载，谁先拿到非空弹幕用谁；失败原因写进 PickResult.error。 */
    public static PickResult pickAndLoadWithDetail(List<Danmaku> candidates) {
        List<Danmaku> list = new ArrayList<>();
        if (candidates != null) {
            for (Danmaku item : candidates) {
                if (item == null || item.isEmpty()) continue;
                list.add(item);
                if (list.size() >= 10) break;
            }
        }
        if (list.isEmpty()) return new PickResult(new ArrayList<>(), "", "没有候选源", 0);
        CompletionService<Object[]> completion = new ExecutorCompletionService<>(EXECUTOR);
        List<Future<Object[]>> futures = new ArrayList<>();
        for (Danmaku item : list) {
            futures.add(completion.submit(() -> new Object[]{item, load(item.getUrl())}));
        }
        long deadline = System.currentTimeMillis() + LOAD_TIMEOUT_MS;
        String lastError = "";
        try {
            for (int i = 0; i < futures.size(); i++) {
                long remain = deadline - System.currentTimeMillis();
                if (remain <= 0) {
                    lastError = "超过 " + (LOAD_TIMEOUT_MS / 1000) + " 秒没下载完";
                    break;
                }
                Future<Object[]> done = completion.poll(remain, TimeUnit.MILLISECONDS);
                if (done == null) {
                    lastError = "超过 " + (LOAD_TIMEOUT_MS / 1000) + " 秒没下载完";
                    break;
                }
                Object[] result;
                try {
                    result = done.get();
                } catch (Exception e) {
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    if (cause.getMessage() != null && !cause.getMessage().isEmpty()) lastError = cause.getMessage();
                    continue;
                }
                if (result == null) continue;
                @SuppressWarnings("unchecked") List<DanmakuItem> items = (List<DanmakuItem>) result[1];
                if (items != null && !items.isEmpty()) {
                    return new PickResult(items, ((Danmaku) result[0]).getName(), "", list.size());
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        for (Future<Object[]> future : futures) future.cancel(true);
        if (lastError.isEmpty()) lastError = "返回 0 条弹幕";
        return new PickResult(new ArrayList<>(), "", lastError, list.size());
    }

    /** 下载并解析弹幕内容（支持 dandanplay://episodeId 与 http；文本 XML/JSON/TXT 与二进制 seg 都吃）。 */
    public static List<DanmakuItem> load(String url) throws IOException {
        if (TextUtils.isEmpty(url)) return new ArrayList<>();
        if (url.startsWith("dandanplay://")) return loadDandan(url.substring("dandanplay://".length()));
        return DanmakuParser.parseBytes(fetchBytes(url));
    }

    /** 取弹幕原始字节（可能是 XML/JSON 文本，也可能是 B 站 seg.so 的 protobuf 二进制）。 */
    private static byte[] fetchBytes(String url) throws IOException {
        if (!url.startsWith("http")) throw new IOException("Unsupported danmaku url: " + url);
        OkHttpClient client = netClient(LOAD_TIMEOUT_MS);
        Request request = new Request.Builder().url(url).header("User-Agent", "Mozilla/5.0")
                .header("Referer", "https://www.bilibili.com/").get().build();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) throw new IOException("HTTP " + response.code() + " for " + url);
            return response.body() == null ? new byte[0] : response.body().bytes();
        }
    }

    private static List<DanmakuItem> loadDandan(String episodeId) throws IOException {
        OkHttpClient client = netClient(LOAD_TIMEOUT_MS);
        String id = DanmakuSetting.getDandanAppId();
        String secret = DanmakuSetting.getDandanSecret();
        Request request = new Request.Builder().url("https://api.dandanplay.net/api/v2/comment/" + episodeId + "?withRelated=true")
                .header("X-AppId", id).header("X-Signature", sign(id, secret)).get().build();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) return new ArrayList<>();
            byte[] data = response.body() == null ? new byte[0] : response.body().bytes();
            return DanmakuParser.parseBytes(data);
        }
    }

    private static String sign(String appId, String secret) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            long ts = System.currentTimeMillis() / 1000;
            byte[] digest = md.digest((appId + ts + secret).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
