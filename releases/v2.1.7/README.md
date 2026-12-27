# 千映影视 2.1.7 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.1.7-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.1.7-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.1.7-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.1.7-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256（`sha256sum -c SHA256SUMS.txt` 可直接校验） |

`versionCode=2107`、`versionName=2.1.7`，签名证书 SHA-256 `2eb43904…6b93e` 不变。SDK 口径不变：**compileSdk 37 / targetSdk 36 / buildTools 37.0.0**。

## 2.1.7 改了什么：接入 danmu_api（LogVar 弹幕 API 服务器）

读了 `huangxd-/danmu_api`（3.8k star，FongMi 生态常用的弹幕聚合服务器）：

- 兼容弹弹Play 规范，并提供 **FongMi 专用接口**：`GET|POST /api/v2/fongmi/danmaku?name={name}&episode={episode}` → 返回 `[{name, url}]`；`url` 形如 `<apiBase>/api/v2/comment/<episodeId>?format=xml`（B站标准 XML，8 字段 `p`）。
- 兼容写法：`/danmaku`、`/danmaku/api/v2/fongmi/danmaku`，以及在 FongMi 自定义弹幕 API 里**直接填部署根地址**（`http://192.168.1.7:9321`）、带 token 的地址（`http://192.168.1.7:9321/87654321`，默认 token 87654321 可省略）、`.../api/v2`。
- 请求参数：GET query 或 POST（form-urlencoded / JSON）都支持 `name` + `episode`。

### 本工程的改动（`danmaku/DanmakuApi.java`）

- `searchGeneric()` 拆成 `candidateEndpoints()` + `searchEndpoint()`：
  - 先按用户填的地址原样请求（行为不变）；
  - 空结果再试 FongMi 兼容端点：`.../api/v2/fongmi/danmaku` 原样用；`.../api/v2` 补 `/fongmi/danmaku`；`.../danmaku` 补 `/api/v2/fongmi/danmaku`；根地址 / 带 token 地址补 `/api/v2/fongmi/danmaku`；带 `{name}`/`{episode}` 或 `?` 的不追加。
  - 响应 `[{name,url}]` 由 `parseList` 解析（数组 + name/url 已支持）；`url` 的 XML 由 `DanmakuParser.parseBytes` 的 XML 分支解析 —— 搜索 → 下载 → 解析全链路可用。
  - 「检测」按钮走 `searchApi → searchGeneric`，填 danmu_api 地址也能检测。
- `DanmakuSettingDialog`「添加」输入框提示更新为：`例如 https://example.com/dm?name={name}&episode={episode} 或 danmu_api 部署地址 http://192.168.1.7:9321/87654321`（默认 token 87654321 可不带）。

## 已验证

- `:app:compileMobileDebugJavaWithJavac` / `:app:compileLeanbackDebugJavaWithJavac` 编译通过。
- danmu_api 响应格式（`fongmi-api.js`：`[{name, url}]`、comment URL `?format=xml`、参数解析支持表单 POST）为读源码确认；真机端到端未验证（未在本机起 danmu_api 实例）。
