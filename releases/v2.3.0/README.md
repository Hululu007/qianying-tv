# 千映影视 2.3.0 打包说明

## 产物

4 个 APK 由 GitHub Actions「Release」工作流构建、按 ABI 裁剪重签后上传到 GitHub Release 附件（不进 git）：

| 文件 | 说明 |
|---|---|
| QianyingTV-2.3.0-mobile-arm64_v8a.apk | 手机版，arm64-v8a |
| QianyingTV-2.3.0-mobile-armeabi_v7a.apk | 手机版，armeabi-v7a |
| QianyingTV-2.3.0-tv-arm64_v8a.apk | 电视版，arm64-v8a |
| QianyingTV-2.3.0-tv-armeabi_v7a.apk | 电视版，armeabi-v7a |
| SHA256SUMS.txt | 4 个包的 SHA-256 |

`versionCode=2300`、`versionName=2.3.0`；SDK 口径不变：compileSdk 37 / targetSdk 36 / buildTools 37.0.0。

## 2.3.0 改了什么（设置页 UI 改版 + 壁纸刷新 NPE 修复）

### 手机版（`mobile/res/layout/fragment_setting.xml`）
- 顶部三列源概览卡：118dp 高、等宽、间距 11dp、圆角 10dp（`shape_setting_card`）；13dp 类别图标（`ic_setting_card_vod/live/wall`，`?attr/colorPrimary` 着色）+ 12sp 类别名；源名 15sp 粗体居中单行省略；两个 38×38dp 操作按钮，背景 `shape_setting_op_touch`（`layer-list` 四周内缩 4dp 画 30dp 胶囊），两按钮间距 14dp。
- 分组标题：3×14dp `?attr/colorPrimary` 竖条（`shape_setting_bar`）+ 16sp 粗体文字（「播放与界面」「网络与数据」）。
- 分组容器：`shape_setting_card`，内边距 start/end 12dp；行 `minHeight=44dp`、`paddingTop/Bottom=8dp`、去掉 `shape_item`；行间 0.5dp `shape_setting_divider`（左右缩进 12dp）。
- 行序不变：`player → pySource → size → appIcon → themeColor`；`incognito → doh → backup|restore → cache → version`；`about` 独立卡（marginTop 24dp）。`backup`/`restore` 中间加 0.5dp 竖线 `shape_setting_split`。
- `backup`/`restore` 的 paddingStart/End 调整为 0dp：原来叠加 12dp 造成比其它行多缩进一格，现与其它行左右对齐。
- 全部 ID、控件类型、监听未变；`NestedScrollView` 仍 `fillViewport="true"`（首屏自然裁切，关于卡被底栏遮住可上滑）。

### TV 版（`leanback/res/layout/activity_setting.xml`）
- 三张 140dp 源卡 `cardVod` / `cardLive` / `cardWall`：`selector_tv_setting_card`（focus: `black_40` + 1.5dp 白描边）、`focusable=true` / `clickable=false`（只负责大卡焦点与 `←→` 切换）。
- 原 `vod` / `live` / `wall` 下移到卡内「填源按钮」（32dp、`selector_tv_setting_source`、`clickable/focusable=true`，保留点击 / 长按），内含源名（18sp 粗体、单行省略、`focusable=false`，ID 仍为 `vodUrl/liveUrl/wallUrl`）。
- 圆形按钮 44×44dp（`selector_tv_setting_op`，圆角 22dp，间距 28dp，距填源按钮 12dp）。
- 分组标题 4×18dp `#B9F2DC` 竖条 + 18sp 粗体；分组容器 `shape_tv_setting_group`（内边距 24dp）；行改用 `selector_tv_setting_row`（focus: `black_40` + 1.5dp 白描边，无焦点反馈会看不出来）；行间 1dp `shape_tv_setting_divider`。
- `incognito` / `doh` 由并排改为上下两行；`about` 独立卡（marginTop 22dp，`selector_tv_setting_group`）；`restore` 加 `gravity="end"` 与右侧值对齐。
- 23 项 `nextFocus*` 按矩阵填写（`cardVod ↔ cardLive ↔ cardWall` 横向，大卡 `↓ → 填源 → 圆钮 → player → … → about`，填源/圆钮横向越界落相邻大卡）。

### 壁纸刷新 NPE
- `BaseConfig.load(Callback)`：`config` 字段为 null（全新安装 / 未配置过该源）时改用 `getConfig()`（`config == null ? defaultConfig() : config`）。
- 原来 `load(null)` 在 `loadConfig` 里抛 NPE，catch 中又调 `config.getUrl()` 再 NPE（`BaseConfig.java:122`）→ 未配置壁纸源时点 / 长按「刷新壁纸」直接崩溃。

### 验证
- `./gradlew assembleMobileRelease assembleLeanbackRelease` 成功（CI）。
- AVD API 30 x86_64，mobile / leanback debug 实测：手机 38dp 按钮 / 11dp、14dp 间距 / 44dp 行高 / 24dp 关于间距按 uiautomator bounds 核对；TV 焦点逐键按矩阵走查全部通过（初始 `vod`、大卡切换、三级下移、横向出框、`↑` 回退、大卡 OK 无动作、填源按钮 OK 打开订阅配置、长按 OK 打开编辑地址）；点「刷新壁纸」不再崩溃，logcat 无 FATAL。
