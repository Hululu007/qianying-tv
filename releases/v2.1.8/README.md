# 千映影视 2.1.8 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.1.8-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.1.8-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.1.8-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.1.8-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256（`sha256sum -c SHA256SUMS.txt` 可直接校验） |

`versionCode=2108`、`versionName=2.1.8`，签名证书 SHA-256 `2eb43904…6b93e` 不变。SDK 口径不变：**compileSdk 37 / targetSdk 36 / buildTools 37.0.0**。

## 2.1.8 改了什么

### 1. 「检测」输出重写（更清楚）

`DanmakuSettingDialog.testApis()` + `DanmakuApi.pickAndLoadWithDetail()`：

- 第一行：`检测片名：<片名> <集数>`（片名取最近一次自动加载弹幕时的真实片名/集数，没播过为「庆余年」）。
- 每个接口：
  - `正常 · 接口 N → 搜到 M 个候选，下到 K 条弹幕`（K 为 `pickAndLoadWithDetail` 实际下载解析到的条数，和播放时同一套：并发试最多 10 个候选）；
  - `正常 · 接口 N → 搜到 M 个候选，但没下到弹幕：<原因>`（原因：`timeout` / `HTTP xxx for url` / `返回 0 条弹幕` / `超过 20 秒没下载完`）；
  - `无结果 · 接口 N（接口连通，但没搜到这个片名）`；
  - `失败 · 接口 N：<异常>`（域名解析失败、超时、连不上等）。
- 末尾自动采集行：`自动采集：共 M 个候选，下到 K 条弹幕` / `…但没下到弹幕：<原因>` / `自动采集没搜到这个片名的弹幕`。

### 2. 老版本 danmu_api 兼容

- 实测 `https://dmfl.us.ci/87654321`（LogVar 弹幕 API 旧版）：`/api/v2/fongmi/danmaku` 与 `/danmaku` 返回 404，只有 `/api/v2/search/episodes?anime=`（弹弹Play v2 风格）和 `/api/v2/comment/<id>?format=xml`。
- `DanmakuApi.searchGeneric` 在 FongMi 端点都没结果时回退 `searchDanmuApiEpisodes(apiBase(api), name, episode)`：`GET <base>/api/v2/search/episodes?anime=<片名>` → `animes[].episodes[]`（`episodeId` / `episodeTitle`）→ 候选 url = `<base>/api/v2/comment/<episodeId>?format=xml`；按集号（`第N集` / `第N话` / 数字 N）排序，最多 40 个候选。`apiBase()` 会剥掉 `/api/v2/fongmi/danmaku`、`/fongmi/danmaku`、`/api/v2`、`/danmaku` 后缀得到部署根地址（含 token 前缀）。
- `LOAD_TIMEOUT_MS` 12s → 20s（慢速 danmu_api 聚合接口 12s 常超时）。

## 已验证

- `:app:compileMobileDebugJavaWithJavac` / `:app:compileLeanbackDebugJavaWithJavac` 编译通过。
- 本机 curl 实测：`dmfl.us.ci/87654321/api/v2/search/episodes?anime=庆余年` 返回 `animes[].episodes[]`（episodeTitle 形如 `【qq】 第1集`）；`/api/v2/comment/10047?format=xml` 返回 B 站标准 XML（`<d p="0.0,1,25,16777215,...">`，约 600KB，但该站较慢，本次约 40s 才下载完）。
- 真机端到端未验证。
