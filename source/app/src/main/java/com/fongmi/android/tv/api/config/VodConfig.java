package com.fongmi.android.tv.api.config;

import android.text.TextUtils;

import androidx.annotation.Nullable;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.loader.BaseLoader;
import com.fongmi.android.tv.api.node.NodeRuntime;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Depot;
import com.fongmi.android.tv.bean.Parse;
import com.fongmi.android.tv.bean.Rule;
import com.fongmi.android.tv.bean.Service;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.utils.UrlUtil;
import com.fongmi.android.tv.utils.PySourceManager;
import com.github.catvod.bean.Doh;
import com.github.catvod.bean.Header;
import com.github.catvod.bean.Proxy;
import com.github.catvod.runtime.NodeRuntimeApi;
import com.github.catvod.utils.Crypto;
import com.github.catvod.utils.Decoder;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Path;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public class VodConfig extends BaseConfig {

    private static final String TAG = VodConfig.class.getSimpleName();

    /** 2.1.3/2.1.4：本次 load 是否强制联网更新（只由 updateConfig() 置位；普通 load 走本地缓存）。 */
    private volatile boolean forceRefresh;
    /** 2.1.4：最近一次强制更新的结果（给「更新配置」提示用）：是否换上了新内容 / 失败原因。 */
    private volatile boolean lastUpdated;
    private volatile String lastUpdateError = "";
    private Site home;
    private String wall;
    private Parse parse;
    private List<Doh> doh;
    private List<Rule> rules;
    private List<Site> sites;
    private List<String> ads;
    private List<String> flags;
    private List<Parse> parses;

    public static VodConfig get() {
        return Loader.INSTANCE;
    }

    public static int getCid() {
        return get().getConfig().getId();
    }

    public static String getUrl() {
        return get().getConfig().getUrl();
    }

    public static String getDesc() {
        return get().getConfig().getDesc();
    }

    public static int getHomeIndex() {
        return get().getSites().indexOf(get().getHome());
    }

    public static boolean hasParse() {
        return !get().getParses().isEmpty();
    }

    public static void load(Config config, Callback callback) {
        get().clear().config(config).load(callback);
    }

    /** 2.1.3：手动更新猫源（node 配置）——强制联网拉 md5 对比，有变化才下载替换。 */
    public static void updateNode(Config config, Callback callback) {
        updateConfig(config, callback);
    }

    /**
     * 2.1.4：手动「更新配置」——强制联网更新（node 配置拉 md5、http 配置重新拉 JSON 并刷新本地缓存）；
     * 失败时保留本地缓存继续用，lastUpdateError 给出原因。
     */
    public static void updateConfig(Config config, Callback callback) {
        VodConfig instance = get().clear().config(config);
        instance.forceRefresh = true;
        instance.lastUpdated = false;
        instance.lastUpdateError = "";
        instance.load(callback);
    }

    /** 最近一次强制更新是否换上了新内容（node 换 bundle / http 配置 JSON 有变化）。 */
    public boolean wasLastUpdateChanged() {
        return lastUpdated;
    }

    /** 最近一次强制更新失败的原因（空串=没失败；失败时旧缓存仍在使用）。 */
    public String getLastUpdateError() {
        return lastUpdateError;
    }

    public VodConfig init() {
        return config(Config.vod());
    }

    public VodConfig config(Config config) {
        this.config = config;
        return this;
    }

    @Nullable
    public Config getSelectedConfig() {
        return config;
    }

    public Service getService() {
        Config selected = getSelectedConfig();
        return selected == null ? Service.EMPTY : selected.getService();
    }

    public VodConfig clear() {
        return clear(false);
    }

    public void destroy() {
        clear(true);
    }

    private VodConfig clear(boolean exiting) {
        ads = null;
        doh = null;
        home = null;
        wall = null;
        parse = null;
        sites = null;
        flags = null;
        rules = null;
        parses = null;
        if (exiting) BaseLoader.get().destroy();
        else BaseLoader.get().clear();
        RuleConfig.get().invalidate();
        return this;
    }

    @Override
    protected String getTag() {
        return TAG;
    }

    @Override
    protected Config defaultConfig() {
        return Config.vod();
    }

    @Override
    protected void cancelLoad() {
        NodeRuntime.get().cancelLoad();
    }

    @Override
    protected void postEvent() {
        super.postEvent();
        ConfigEvent.vod();
    }

    @Override
    protected void load(Config config) throws Throwable {
        boolean node = NodeRuntime.isConfig(config.getUrl());
        NodeRuntime runtime = NodeRuntime.get();
        if (!node) runtime.clear();
        NodeRuntimeApi.LoadedConfig loaded = null;
        boolean force = forceRefresh;
        forceRefresh = false;
        try {
            String json;
            if (node) {
                loaded = runtime.loadConfig(config.getUrl(), force);
                json = loaded.json();
                if (force) {
                    lastUpdated = runtime.lastUpdated();
                    lastUpdateError = runtime.lastUpdateError();
                }
            } else {
                String url = UrlUtil.convert(config.getUrl());
                String cached = force ? "" : readConfigCache(url);
                if (!TextUtils.isEmpty(cached)) {
                    // 2.1.4 缓存优先：TVBox/http 配置直接用上次保存的 JSON（秒开、离线可用），后台再静默刷新缓存
                    json = cached;
                } else {
                    json = Decoder.getJson(url, TAG);
                    String previous = readConfigCache(url);
                    if (!isDepotJson(json)) writeConfigCache(url, json);
                    if (force) lastUpdated = !TextUtils.equals(previous, json);
                }
            }
            runtime.prune(loaded, Config.getAll(VOD).stream().map(Config::getUrl).toList(), config.getUrl());
            BaseLoader.get().setForceJar(force);
            try {
                checkJson(config, Json.parse(json).getAsJsonObject(), loaded);
            } finally {
                BaseLoader.get().setForceJar(false);
            }
            if (!node && !force && !isDepotJson(json)) refreshConfigCacheQuietly(UrlUtil.convert(config.getUrl()));
        } catch (Throwable e) {
            if (node) runtime.fail(loaded);
            throw e;
        }
    }

    /** 配置 JSON 的本地缓存文件（按 URL md5 命名）；离线也能启动、不用每次冷启动都联网拉 42KB 配置。 */
    private static File configCache(String url) {
        return new File(new File(Path.files(), "config"), Crypto.md5(url) + ".json");
    }

    private static String readConfigCache(String url) {
        try {
            File file = configCache(url);
            if (!file.isFile() || file.length() == 0 || file.length() > 16L * 1024 * 1024) return "";
            try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
                byte[] data = new byte[(int) file.length()];
                int read = 0;
                while (read < data.length) {
                    int n = in.read(data, read, data.length - read);
                    if (n < 0) break;
                    read += n;
                }
                return read == data.length ? new String(data, StandardCharsets.UTF_8) : "";
            }
        } catch (Exception e) {
            return "";
        }
    }

    private static void writeConfigCache(String url, String json) {
        try {
            if (TextUtils.isEmpty(json)) return;
            Path.writeAtomically(configCache(url), json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    /** 懒加载：判断是不是「urls 仓库」型配置（这类不缓存，避免和内层配置递归）。 */
    private static boolean isDepotJson(String json) {
        return json != null && json.contains("\"urls\"") && !json.contains("\"sites\"");
    }

    /** 用了本地缓存后，后台静默拉一次最新 JSON 写回缓存（只写缓存，不打断当前使用）。 */
    private void refreshConfigCacheQuietly(String url) {
        if (TextUtils.isEmpty(url) || !url.startsWith("http")) return;
        com.github.catvod.utils.Task.execute(() -> {
            try {
                String fresh = Decoder.getJson(url, TAG);
                if (isDepotJson(fresh)) return;
                if (!TextUtils.equals(fresh, readConfigCache(url))) writeConfigCache(url, fresh);
            } catch (Throwable ignored) {
            }
        });
    }

    @Override
    protected boolean isLoaded() {
        return !getSites().isEmpty();
    }

    private void checkJson(Config config, JsonObject object, NodeRuntimeApi.LoadedConfig loaded) throws Throwable {
        if (object.has("msg")) throw new Exception(object.get("msg").getAsString());
        if (object.has("urls")) {
            List<Depot> items = Depot.arrayFrom(object.getAsJsonArray("urls").toString());
            if (items.isEmpty()) throw new Exception("Depot urls is empty");
            if (loaded != null) NodeRuntime.get().accept(loaded);
            parseDepot(config, items);
            return;
        }
        parseConfig(config, object);
        if (loaded != null) NodeRuntime.get().accept(loaded);
    }

    private void parseDepot(Config config, List<Depot> items) throws Throwable {
        List<Config> configs = new ArrayList<>();
        for (Depot item : items) configs.add(Config.find(item, VOD));
        load(this.config = configs.get(0));
        Config.delete(config.getUrl());
    }

    private void parseConfig(Config config, JsonObject object) {
        initList(object);
        initLive(config, object);
        initWall(config, object);
        initSite(config, object);
        initParse(config, object);
        config.setLogo(Json.safeString(object, "logo"));
        config.setNotice(Json.safeString(object, "notice"));
        config.setDanmaku(Json.safeString(object, "danmaku"));
        config.setService(Service.objectFrom(object.get("service")));
    }

    private void initList(JsonObject object) {
        setHeaders(Header.arrayFrom(fetchArray(object, "headers")));
        setProxy(Proxy.arrayFrom(fetchArray(object, "proxy")));
        setRules(Rule.arrayFrom(fetchArray(object, "rules")));
        setDoh(Doh.arrayFrom(fetchArray(object, "doh")));
        setFlags(Json.safeListString(object, "flags"));
        setHosts(Json.safeListString(object, "hosts"));
        setAds(Json.safeListString(object, "ads"));
    }

    private void initLive(Config config, JsonObject object) {
        if (Json.isEmpty(object, "lives")) return;
        Config temp = Config.find(config, LIVE).save();
        boolean sync = LiveConfig.get().needSync(config.getUrl());
        if (sync) LiveConfig.get().config(temp.update()).parse(object);
    }

    private void initWall(Config config, JsonObject object) {
        if (Json.isEmpty(object, "wallpaper")) return;
        this.wall = Json.safeString(object, "wallpaper");
        Config temp = Config.find(wall, config.getName(), WALL).save();
        boolean sync = WallConfig.get().needSync(wall);
        if (sync) WallConfig.get().config(temp.update());
    }

    private void initSite(Config config, JsonObject object) {
        String spider = Json.safeString(object, "spider");
        BaseLoader.get().parseJar(spider, true);
        // 用 LinkedHashMap 按 key 去重：Site.hashCode/equals 每次都要 Objects.hash，几百个站点时 distinct() 开销明显
        LinkedHashMap<String, Site> unique = new LinkedHashMap<>();
        for (JsonElement element : Json.safeListElement(object, "sites")) {
            Site site = Site.objectFrom(element, spider);
            unique.putIfAbsent(site.getKey(), site);
        }
        setSites(mergeLocalPy(new ArrayList<>(unique.values())));
        Map<String, Site> items = Site.findAll().stream().collect(Collectors.toMap(Site::getKey, Function.identity()));
        getSites().forEach(site -> site.sync(items.get(site.getKey())));
        setHome(config, getSites().isEmpty() ? new Site() : getSites().stream().filter(item -> item.getKey().equals(config.getHome())).findFirst().orElse(getSites().get(0)), false);
    }

    /** 本地导入的 py 源排在最前面，保证优先被播放器使用。 */
    private static List<Site> mergeLocalPy(List<Site> remote) {
        List<Site> items = new ArrayList<>(PySourceManager.sites());
        items.addAll(remote);
        return items;
    }

    /** 本地 py 源增删后刷新站点列表与首页。 */
    public void refreshLocalPy() {
        List<Site> current = new ArrayList<>(PySourceManager.sites());
        current.addAll(getSites().stream().filter(site -> !PySourceManager.isLocalPy(site)).toList());
        setSites(current);
        setHome(getConfig(), getSites().isEmpty() ? new Site() : getSites().get(0), true);
        ConfigEvent.vod();
        RefreshEvent.home();
    }

    private void initParse(Config config, JsonObject object) {
        setParses(Json.safeListElement(object, "parses").stream().map(Parse::objectFrom).distinct().collect(Collectors.toCollection(ArrayList::new)));
        setParse(config, getParses().isEmpty() ? new Parse() : getParses().stream().filter(item -> item.getName().equals(config.getParse())).findFirst().orElse(getParses().get(0)), false);
    }

    public List<Site> getSites() {
        return sites == null ? Collections.emptyList() : sites;
    }

    private void setSites(List<Site> sites) {
        this.sites = sites;
    }

    public List<Parse> getParses() {
        return parses == null ? Collections.emptyList() : parses;
    }

    private void setParses(List<Parse> parses) {
        if (!parses.isEmpty()) parses.add(0, Parse.god());
        this.parses = parses;
    }

    public List<Doh> getDoh() {
        List<Doh> items = Doh.get(App.get());
        if (doh == null) return items;
        items.removeAll(doh);
        items.addAll(doh);
        return items;
    }

    private void setDoh(List<Doh> doh) {
        this.doh = doh;
    }

    public List<Rule> getRules() {
        return rules == null ? Collections.emptyList() : rules;
    }

    private void setRules(List<Rule> rules) {
        this.rules = rules;
        RuleConfig.get().invalidate();
    }

    public List<Parse> getParses(int type) {
        return getParses().stream().filter(item -> item.getType() == type).toList();
    }

    public List<Parse> getParses(int type, String flag) {
        List<Parse> items = getParses(type);
        List<Parse> filter = items.stream().filter(item -> item.getExt().getFlag().contains(flag)).toList();
        return filter.isEmpty() ? items : filter;
    }

    public List<String> getFlags() {
        return flags == null ? Collections.emptyList() : flags;
    }

    private void setFlags(List<String> flags) {
        this.flags = flags;
    }

    public List<String> getAds() {
        return ads == null ? Collections.emptyList() : ads;
    }

    private void setAds(List<String> ads) {
        this.ads = ads;
        RuleConfig.get().invalidate();
    }

    public Parse getParse() {
        return parse == null ? new Parse() : parse;
    }

    public void setParse(Parse parse) {
        setParse(getConfig(), parse, true);
    }

    public Site getHome() {
        return home == null ? new Site() : home;
    }

    public void setHome(Site site) {
        setHome(getConfig(), site, true);
        RefreshEvent.home();
    }

    public String getWall() {
        return TextUtils.isEmpty(wall) ? "" : wall;
    }

    public Parse getParse(String name) {
        return getParses().stream().filter(item -> item.getName().equals(name)).findFirst().orElse(new Parse());
    }

    public Site getSite(String key) {
        return getSites().stream().filter(item -> item.getKey().equals(key)).findFirst().orElse(new Site());
    }

    private void setParse(Config config, Parse parse, boolean save) {
        this.parse = parse;
        this.parse.setSelected(true);
        config.setParse(parse.getName());
        getParses().forEach(item -> item.setSelected(parse));
        if (save) config.save();
    }

    private void setHome(Config config, Site site, boolean save) {
        home = site;
        home.setSelected(true);
        config.setHome(home.getKey());
        if (save) config.save();
        getSites().forEach(item -> item.setSelected(home));
    }

    private static class Loader {
        static volatile VodConfig INSTANCE = new VodConfig();
    }
}
