# 千映影视 2.1.9 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.1.9-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.1.9-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.1.9-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.1.9-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256（`sha256sum -c SHA256SUMS.txt` 可直接校验） |

`versionCode=2109`、`versionName=2.1.9`，签名证书 SHA-256 `2eb43904…6b93e` 不变。SDK 口径不变：**compileSdk 37 / targetSdk 36 / buildTools 37.0.0**。

## 2.1.9 改了什么

**弹幕搜索/下载超时统一放宽到 1 分钟**（`danmaku/DanmakuApi`）：

| 常量 | 旧 | 新 | 作用 |
|---|---|---|---|
| `SEARCH_TIMEOUT_MS` | 8s | 60s | 搜索接口 GET/POST、老版 danmu_api 回退 `search/episodes`、弹弹Play 搜索、`searchApisParallel` 并发总等待 |
| `LOAD_TIMEOUT_MS` | 20s | 60s | 弹幕内容下载（http / seg.so / 弹弹Play comment）、`pickAndLoadWithDetail` 候选并发总等待（超时文案自动显示「超过 60 秒没下载完」） |

OkHttp 客户端 `connectTimeout/readTimeout/writeTimeout` 同步为 60s。目的：慢速弹幕 API（如 dmfl.us.ci 这类聚合服务器约 30~40s 才回一包 600KB XML）能等到结果，不再 8~20s 就判超时。

## 已验证

- `:app:compileMobileDebugJavaWithJavac` / `:app:compileLeanbackDebugJavaWithJavac` 编译通过。
- 真机端到端未验证。
