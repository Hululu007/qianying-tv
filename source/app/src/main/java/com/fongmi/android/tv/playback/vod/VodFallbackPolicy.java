package com.fongmi.android.tv.playback.vod;

import android.text.TextUtils;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;

import java.util.ArrayList;
import java.util.List;

class VodFallbackPolicy {

    private final VodPlaybackController controller;
    private final VodPlaybackState state;
    private final VodPlaybackHost host;
    private final VodDataSource dataSource;

    VodFallbackPolicy(VodPlaybackController controller, VodPlaybackState state, VodPlaybackHost host, VodDataSource dataSource) {
        this.controller = controller;
        this.state = state;
        this.host = host;
        this.dataSource = dataSource;
    }

    void playbackError() {
        fallbackToNextLineOrSource();
    }

    void emptyFlag() {
        fallbackToNextLineOrSource();
    }

    void emptyDetail() {
        fallbackToNextSource(false);
    }

    void manualSwitchSource() {
        fallbackToNextSource(true);
    }

    void search(String keyword, boolean autoFallback) {
        state.setSearchKeyword(keyword);
        state.setAutoFallback(autoFallback);
        state.setSelectFirstSource(autoFallback);
        host.onSearchStarted(keyword);
        dataSource.searchContent(getSearchableSites(), keyword, true);
    }

    void onSearchResult(Result result) {
        List<Vod> items = new ArrayList<>(result.getList());
        items.removeIf(this::mismatch);
        state.setSources(items);
        if (state.isSelectFirstSource() && state.hasSources()) nextSource();
        else host.renderSources(state.getSources());
        if (items.isEmpty()) return;
        host.onSearchResult();
    }

    private void fallbackToNextLineOrSource() {
        if (!host.isSiteChangeable()) return;
        if (fallbackToNextLine()) return;
        fallbackToNextSource(false);
    }

    private boolean fallbackToNextLine() {
        for (int position = state.getFlagPosition() + 1; position < state.getFlags().size(); position++) {
            Flag flag = state.getFlags().get(position);
            if (flag.isBlockedByMissingNewPipe()) continue;
            host.showSwitchLine(flag);
            controller.selectFlag(flag);
            // 2.1.5：selectFlag 里找不到对应剧集时会提前返回（不起播、也不再报错）——以前会永久停在这一条线路不再往下；
            // 现在确认这条线路真的发起了加载才算切成功，否则继续试下一条，全部失败后照常去换其他站点
            if (flag.equals(state.getFlag()) && lineStarted(flag)) return true;
        }
        return false;
    }

    /** 这条线路是否真的发起了播放请求（selectFlag → selectEpisode → requestPlayer 会同步置 pendingRequest）。 */
    private boolean lineStarted(Flag flag) {
        VodPlayRequest pending = state.getPendingRequest();
        if (pending != null) return TextUtils.equals(pending.getFlag(), flag.getFlag());
        VodPlayRequest playing = state.getPlayingRequest();
        return playing != null && TextUtils.equals(playing.getFlag(), flag.getFlag());
    }

    private void fallbackToNextSource(boolean force) {
        if (state.hasSources() && (state.isAutoFallback() || force)) {
            nextSource();
            return;
        }
        // 2.1.5：还有残留 sources 但处于「手动选源」状态（isAutoFallback=false）时，以前这里什么都不做 → 卡住不换站；
        // 现在直接重新搜索其他站点；没有 sources 时本来也走这条
        search(host.getVodName(), true);
    }

    private void nextSource() {
        if (!state.hasSources()) return;
        Vod item = state.removeFirstSource();
        host.renderSources(state.getSources());
        host.showSwitchSource(item);
        state.addFailedId(failedKey(host.getVodKey(), host.getVodId()));
        state.setSelectFirstSource(false);
        controller.fallbackSource(item);
    }

    /** 2.1.5：不同站点的 vod id 经常撞号（CMS 站很多是 1、2、3…），失败/当前判断要带上站点 key。 */
    private static String failedKey(String siteKey, String id) {
        return (siteKey == null ? "" : siteKey) + "|" + (id == null ? "" : id);
    }

    private List<Site> getSearchableSites() {
        List<Site> sites = new ArrayList<>();
        for (Site site : VodConfig.get().getSites()) if (isPass(site)) sites.add(site);
        return sites;
    }

    private boolean isPass(Site item) {
        if (state.isAutoFallback() && !item.isChangeable()) return false;
        return item.isSearchable();
    }

    private boolean mismatch(Vod item) {
        if (host.getVodKey().equals(item.getSiteKey()) && host.getVodId().equals(item.getId())) return true;
        if (state.hasFailedId(failedKey(item.getSiteKey(), item.getId()))) return true;
        // 2.1.5：自动换源以前要求片名「完全相等」（TVBox 各站片名常带后缀/符号差异 → 全被筛掉 → 换不了站），
        // 统一改成和手动搜索一样的「包含关键词」
        return !item.getName().contains(state.getSearchKeyword());
    }
}
