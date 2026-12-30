# 千映影视 2.3.4 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.3.4-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.3.4-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.3.4-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.3.4-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256 |

`versionCode=2304`、`versionName=2.3.4`；SDK 口径不变：compileSdk 37 / targetSdk 36 / buildTools 37.0.0。

## 2.3.4 新增：手机端一键推送到 TV

### 手机端
- 设置页工具栏在「Connect」旁新增「推送到 TV」按钮（`menu_setting.xml` 新增 `devicePush`，图标 `ic_sync_upload`）；原「Connect / 连接手机网页端」不变。
- 点按钮弹多选对话框（`ConfigPushDialog.pick`）：
  1. 点播源（含点播地址列表）
  2. 直播源（含直播地址列表）
  3. PY 源（不含隐私分组）
  4. 弹幕接口
  5. 壁纸接口列表
- 确定 → 设备列表（`ConfigPushDialog extends DeviceDialog`，复用 `ScanTask` 扫描）→ 点设备：
  `POST http://<tv-ip>/action?do=sync&mode=1&type=config`，form 字段：
  `device`（本机 Device）、`configs`（点播 Config 列表 + 当前配置）、`lives`（直播 Config 列表 + 当前）、`walls`（壁纸 Config 列表）、`py`（普通组 .py：name + code 文本）、`danmaku`（`name` + `url` 列表）。
  Config 只带 url/name/logo/home/parse（**不带 json 缓存**）。
- 发送成功提示「已发送，请在 TV 上确认接收」。

### TV 端（`Action.receiveSync` → `PushSync`）
- 收到后弹 `GlassAlertBuilder` 确认框：显示来源手机名 + 各项数量；点「确定」才写入，「取消」不写。
- 写入各自列表（只写列表，不切换当前配置，不动历史/收藏）：
  - 点播 → `Config` type 0；直播 → type 1；壁纸 → type 2：按 url upsert，**同地址直接覆盖** name/logo/home/parse，`json` 清空（TV 重新拉配置缓存）；
  - PY → `files/py` + 可见 `TV/py`（同名覆盖），随后 `PySourceManager.apply()`；
  - 弹幕 → 同地址替换名称、没有的追加，`saveApiList` + `notifyApiChanged()`。

### 实测
AVD API 30（leanback debug + adb forward 其 Nano 9978 端口）：
- POST 推送包（点播 2 / 直播 1 / PY 1 / 弹幕 1 / 壁纸 1）→ TV 弹确认框，数量正确 → 点 OK → `Config` 表新增 type 0/1/2 各条（已有其它壁纸配置保留）、`files/py/my_spider.py`、`danmaku_api_list` 末尾追加「我的弹幕|…」；
- 二次推送同名/同地址 → 点播名称+logo 覆盖、py 内容覆盖、弹幕名称替换且不重复；
- 手机端：设置页出现「Push to TV」按钮，点开 5 项多选（默认全选），确定后进入设备扫描列表，无崩溃。
