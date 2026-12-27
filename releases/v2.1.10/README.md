# 千映影视 2.1.10 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.1.10-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.1.10-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.1.10-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.1.10-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256（`sha256sum -c SHA256SUMS.txt` 可直接校验） |

`versionCode=2110`、`versionName=2.1.10`，签名证书 SHA-256 `2eb43904…6b93e` 不变。SDK 口径不变：**compileSdk 37 / targetSdk 36 / buildTools 37.0.0**。

## 2.1.10 改了什么

### 1. 弹幕请求跟随重定向（`DanmakuApi.netClient`）

`OkHttp.client(false, timeout)` 是「不跟重定向」的客户端；不少弹幕站 `http://…/api/v2/comment/x?format=xml` 返回 `301 → https://…`，直接报 `HTTP 301 for http://…`。新增 `netClient(timeout)`：`OkHttp.client(false, timeout).newBuilder().followRedirects(true).followSslRedirects(true).build()`，5 处（`searchDanmuApiEpisodes`、`searchEndpoint`、`searchDandan`、`fetchBytes`、`loadDandan`）全换。

### 2. 多接口候选合并（`searchApisParallel` + `interleave`）

原来「第一个非空结果就 `break`」：截图中检测显示「接口 3 下到 2229 条弹幕」，但实际播放时自动采集拿到的是接口 4（taotu）的 4 个候选 → 全部 301 → 0 条 → 不显示。现在：

- 拿到第一个非空结果后再等 `SEARCH_GRACE_MS`（4 秒）把其他接口的结果也收进来；
- `interleave()` 按「各接口轮流取第 1 条、第 2 条…」交错合并、按 url 去重、最多 10 条（= `pickAndLoad` 并发试的上限）。

### 3. 「未找到当前视频弹幕源」只在手动时提示（两端 `VideoActivity.autoLoadDanmaku`）

自动加载（视频刚打开/元数据回调）失败时不再弹提示（之前会立刻弹「未找到当前视频弹幕源」很误导）；只有手动「搜索弹幕 / 重新加载弹幕」（`manual=true`）才弹「未找到」或异常信息。

### 4. 文件名风格片名清洗（`nameVariants`）

对「地心游记 Journey.to.the.Center.of.the.Earth.1959.1080p.DSNP.WEB-DL.H264.DDP5.1 · 7.9G · MKV」这种标题，额外生成搜索变体：

- 去掉 ` · ` 之后的尾部备注；
- 去掉英文 dot 文件名（`\s+[A-Za-z0-9][A-Za-z0-9.\-\[\]()_]*\.[A-Za-z0-9._\-]+.*$`）→「地心游记」；
- 去掉 1080p/720p/WEB-DL/H264/HEVC/DDP5.1/AC3/AAC/DTS/HDR/DSNP/MKV 等 tag。

所有变体一起并发搜，搜得中率更高。

## 已验证

- `:app:compileMobileDebugJavaWithJavac` / `:app:compileLeanbackDebugJavaWithJavac` 编译通过。
- 本机 curl 实测 `http://dm.223521.xyz/6996/api/v2/comment/2774931?format=xml` → `301 Location: https://dm.223521.xyz/...`，https 200（768 KB XML）。
- 真机端到端未验证。
