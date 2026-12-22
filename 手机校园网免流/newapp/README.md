# 校园网免流 · 新版（newapp，WebView 界面）

包名 `cn.campusfree.newui`，versionCode 2 / versionName 2.0，与旧版 `cn.campusfree.app` 独立并存。
界面为内嵌 `assets/www/`（HTML + CSS + JS，移植自 `preview/campusfree-redesign.html` 的三 Tab 改版稿），
通过 `CF` JS 桥调用原生能力；网络判定、自动拉起 usque、无障碍自动点击等业务逻辑与旧版一致。

## 目录

```
newapp/
  AndroidManifest.xml               # 独立包名 cn.campusfree.newui；前台服务 specialUse / 无障碍 / 开机广播
  assets/www/
    index.html                      # 三 Tab 页面 + 内联 SVG 图标精灵（24 个 symbol）
    style.css                       # 改版设计系统（与预览稿一致）
    app.js                          # 渲染、判定 judge()、CF 桥调用、轮询同步
  java/cn/campusfree/newui/
    MainActivity.java               # WebView 容器 + Bridge（@JavascriptInterface）+ trace 检测 + 系统设置跳转
    WatchService.java               # 自动连接服务：网络回调 + 12s 重评估 → 拉起 usque（12s 节流 / 4 次 / 60s 冷却）
    AutoClickService.java           # 无障碍：MIUI 确认页「始终允许」/ usque「连接」/ 系统 VPN「确定」
    NetState.java / Prefs.java / LogBuf.java / BootReceiver.java
  res/                              # strings / 无障碍配置 / 图标
  tools/
    verify-contract.py              # 前后端契约静态核对（JS 调用 ↔ Java 桥/action/state/图标）
    verify-ui.mjs                   # headless Chrome 前端回归（29 项，桩替换 CF）
    verify-device.mjs               # 真机 WebView CDP 端到端验证（需 adb forward，见下）
    shots/                          # 验证截图（headless + 真机）
  build.ps1                         # aapt2 → javac → d8 → zipalign → apksigner（无 Gradle）
  CampusFree-newui-v2.0.apk         # 构建产物（dist/ 下有副本）
```

## 构建 / 安装

```powershell
powershell -File newapp\build.ps1          # 产物 newapp\CampusFree-newui-v2.0.apk
adb install -r newapp\CampusFree-newui-v2.0.apk
```

依赖：`D:\Android\Sdk` build-tools 35.0.0、android-35、JDK 17+、Python（zip 打包）、keystore `campusfree.keystore`。

## 本次收尾修复（2026-12-22）

1. **图标不显示（根因）**：`index.html` / `app.js` 里所有 `<use href="#i-*">` 引用的 24 个 SVG `<symbol>`
   从未在页面中定义（旧版只在 `preview/campusfree-redesign.html` 的 sprite 里），导致所有图标空白。
   已将 24 个 symbol 内联到 `index.html` 的 `<body>` 顶部。
2. **无障碍状态误报**：`Bridge.state()` 原用 `AutoClickService.connected`（事件级标志），改为优先读取系统
   `ENABLED_ACCESSIBILITY_SERVICES` 是否含本包名（读不到时回退 `connected`），与旧版修复对齐。
3. **检测超时不一致**：原生 connect 8s + read 8s（最长 16s）大于前端 12s 兜底，会先报“请求超时”。
   原生改为 connect 5s + read 5s（最长约 10s），前端兜底 12s → 15s，提示「请求超时（15s）」。
4. **定位开关判断**：Android 9+ 改用 `LocationManager.isLocationEnabled()`，低版本回退 `LOCATION_MODE`。
5. **状态文案与真实状态对齐**：日志页 meta 与自动模式副标题改为按 `auto && watching` 显示
   「运行中 / 启动中 / 未运行」（原来固定显示“运行中”）。
6. **健壮性 / 可测性**：`WatchService.onDestroy` 移除待执行回调；WebView 销毁后回调与 JS 注入加保护并移除桥；
   支持 `am start … --ei cf_tab 0|1|2` 切页；`--ez cf_debug true` 临时开启 WebView 调试（正常启动复位关闭）。
7. **第 4 步提示文案**：删除「可用 adb 一步到位：appops set cn.campusfree.newui 10023 allow」（普通手机用户无法执行），只保留「小米还要在 应用信息 → 权限 → 后台弹出界面 中允许。」；`preview/campusfree-redesign.html` 同步删除。
8. **产物同步**：重新构建 APK 并装机；`dist/` 同步旧版最终 APK（121,177 B）与新版 APK（78,644 B）。

## 2026-12-22 界面与文案精简（13 项，用户选定）

| 项 | 位置 | 改动 |
|---|---|---|
| O1 | 总览 · 检测结果区 | 删除「尚未检测」空态卡（`emptyHTML()` 及 `.empty-result*` 样式）；无结果时结果区留空，Hero 默认描述保留「验证流量是否经校园 IPv6 隧道发出。」 |
| O2 | 总览 · 自动模式副标题 | 改为 `已开启 · 自动连接服务运行中` / `已开启 · 自动连接服务启动中…` / `已关闭 · 需手动连接 usque` |
| O3 | 总览 · 名单卡副标题 | 改为「仅名单内且 IPv6 可用的校园网会触发自动连接」 |
| G1 | 引导 · 第 2 步 | why「用于读取当前 Wi-Fi 名称，判断是否在校园网名单内。」；tip「已授权仍读不到 Wi-Fi 名称时，请检查系统“位置信息”开关。」 |
| G2 | 引导 · 第 3 步 | why「用于自动点击 usque 的「连接」、MIUI 授权确认页和系统 VPN 弹窗。」；tip「小米机型：勿对本应用点「强行停止」（会清空无障碍）；失效时到 系统设置 → 无障碍 重新开启。」 |
| G3 | 引导 · 第 4 步 | why「两项都允许后，应用在后台才能直接拉起 usque，不再弹「启动应用」确认页或被系统拦截。」 |
| W2 | 引导 · 第 5 步向导 | 参数表 7 行精简为 3 行（端点选择 自定义（手动输入）/ 端点 IPv6 `2606:4700:104::2` / 端点 IP 偏好 仅 IPv6），其余 4 项收进一行灰色「其余保持默认：端点 IPv4 162.159.198.2 · 端口 443 · SNI speed.cloudflare.com · 传输协议 自动」；引导语改「按下表修改 3 项」；剪贴板仍复制完整 7 项 `USQUE_PARAMS` |
| L1 | 日志 · 页头 | 删除副标题「状态变更、自动操作与检测记录」 |
| L2 | 日志 · meta | 文案统一为「服务运行中 / 服务启动中 / 服务未运行」 |
| N2 | 原生 `wizardCopyParams` toast | 改为「已复制 usque 参数」 |
| N4 | 原生 `WatchService` 初始通知 | 改为「自动连接服务运行中：连上校园网后自动开启隧道」 |
| N5 | 引导 · 第 4 步 tip | 改为「① 点下方按钮允许「显示在其他应用上层」；② 小米机型还需在「应用信息 → 权限 → 后台弹出界面」中允许。」 |
| D4 | 判定 · unknown 分支 / 第 7 步 | unknown（IPv6 在名单内但 trace 失败）去掉 `action:'retry'` 建议按钮（文案已要求去重新检测），`ADVICE_LABEL`/`actionIcon`/`onAdviceClick` 同步删除 retry；第 7 步底部按钮文案改为「返回总览」且 `onNext()` 仅切回总览，不再自动触发检测（检测由卡片内「立即检测免流状态」/「重新检测」或重检按钮发起） |

未选中的项目（W1/W3、L3、N1/N3、G4–G6、D1–D3/D5–D11 等）保持原样。

## 2026-12-22 13:53 无障碍失效防护（B 项）

背景：HyperOS 4 上「最近任务上滑划掉应用卡片」会执行 `SwipeUpClean` 的 force-stop，系统随即清空 `enabled_accessibility_services` / `accessibility_enabled`；应用信息里的「强行停止」同理（真机 13:28:37 日志已核实）。普通应用无 `WRITE_SECURE_SETTINGS`，无法自动重开开关，只能把提示、检测与引导做准。

1. `assets/www/app.js`
   - 步骤 3 `tip` 增加「也勿在最近任务里上滑划掉本应用（会清空无障碍）」，与「勿点强行停止」并列。
   - `state.flags` 新增 `a11yBound`（来自原生 `CF.state().a11yBound`，即 `AutoClickService.connected`）；
     步骤 3 状态分三态：`无障碍服务：未开启` / `无障碍服务：已开启 · 等待系统绑定` / `无障碍服务：已开启 · 自动点击就绪`。
2. `java/.../MainActivity.java`
   - `a11yEnabled()` 改为读 `ACCESSIBILITY_ENABLED == 1` 且用 `ComponentName.unflattenFromString` 精确匹配本服务
     （系统写入可能为短格式 `cn.campusfree.newui/.AutoClickService`，真机已实测兼容；原 `contains(packageName)` 过宽）。
   - `Bridge.state()` 新增 `a11yBound`（`AutoClickService.connected`），前端用于区分「已开启但未绑定」。
   - `onResume` 注册 / `onPause` 注销 `AccessibilityManager.AccessibilityStateChangeListener`，无障碍总开关变化时立即 `syncUi()`
     （单个服务开关切换与从系统设置返回由 `onResume` + 前端 1s 轮询兜底）。
3. 测试：`verify-ui.mjs` 桩补 `a11yBound`，更新步骤 3 tip 断言并新增 `02c.a11yBoundState`（等待绑定 → 就绪两态）；
   `verify-contract.py` 增补 `ACCESSIBILITY_ENABLED`、精确 `ComponentName`、`a11yBound` 三项检查。

验证：`verify-ui.mjs` **29 项 PASS**、0 运行时异常；`verify-contract.py` `ALL CONTRACT CHECKS PASS`；
真机（Xiaomi 14 Pro Max，装机后）：`CF.state()` 返回 `a11y=true, a11yBound=true`，引导第 3 步显示 5 步已完成、状态行「无障碍服务：已开启 · 自动点击就绪」，
步骤 3 tip 为新文案，页面无 adb/appops 字样；`ACCESSIBILITY_ENABLED=1`、enabled 列表 `cn.campusfree.newui/.AutoClickService`、`dumpsys accessibility` 显示本服务已绑定。
产物：APK 82,740 B（SHA256 `64712ea6179b710002e3fc2c283654aaae68215236278f9fa5ca9fd9b589bec9`，已同步 `dist/`）。

## 验证

```bash
python newapp/tools/verify-contract.py     # 全部 PASS
node   newapp/tools/verify-ui.mjs          # 29 项 PASS、0 运行时异常
# 真机端到端（可选）：
#   adb shell am start -n cn.campusfree.newui/.MainActivity --ez cf_debug true
#   adb forward tcp:9222 localabstract:webview_devtools_remote_$(adb shell pidof cn.campusfree.newui)
#   node newapp/tools/verify-device.mjs
```

- 前端回归：29 项 PASS、0 运行时异常。含 02.initState（新 heroDesc/autoSub/ssidHint/日志 meta、结果区为空且无空态卡）、
  02b.stepCopyOptimized（步骤 2/3/4 新 why/tip、全区无 adb/appops 字样）、02c.a11yBoundState（已开启未绑定/已连接两态状态行）、04.wizardStep（3 行参数 + “其余保持默认”行 + 3 个按钮）、
  11/13/16（自动模式/日志/服务状态新文案）、19.unknown（adv-btn 为 null、主按钮“重新检测”）、23b.step7NextOnlyReturns
  （步骤 7 点“返回总览”仅切页、不发起检测）；图标解析+绘制、7 步引导、5 种判定分支、隧道建立自动复检、名单编辑、日志/复制、
  维护入口、`__cfTab` 切页、360px 无横向溢出均覆盖。
- 契约核对：`verify-contract.py` ALL PASS（9 个 JS→原生方法、8 个原生 action、`advice_actions` = connect/reconnect/disconnect/guide1 与
  `onAdviceClick` 分发一致、14 个 state 字段（含 `a11yBound`）、24 个图标 symbol、超时 5s+5s < 15s；无障碍检查含 `ACCESSIBILITY_ENABLED`、精确 `ComponentName`、`a11yBound`）。
- 真机（Xiaomi 14 Pro Max，CAUC-DORM，装机后 `adb install -r`）：`verify-device.mjs` 实跑两轮——
  - 轮 1（usque 隧道断开中）：真实桥 `ssid=CAUC-DORM ipv6=true vpn=false usque=true auto=true watching=true a11y=true overlay=true setupDone=true`；
    点击「重新检测」→「免流未生效」，建议 connect + 「打开 usque 并连接」按钮，日志写入 `自检开始` / `自检结果：warp=off …`。
  - 轮 2（隧道已连、Cloudflare trace DNS 解析失败）：判「无法判定」，提示重新认证 IPv6，advBtn=null（D4 去掉“重新检测”建议按钮生效）。
  - 引导 7 步新文案（步骤 2/3/4 why/tip、步骤 7「返回总览」且点击后仅回总览、`btnCheck` 仍“重新检测”、未进入检测态）、
    日志 meta「服务运行中」、24 个图标 symbol 无未解析引用、页面无 adb/appops 字样均逐项核对通过。
  - 说明：真机 `setup_done=true`（已完成向导），第 5 步只显示“已按上表设好 usque”；W2 的 3 行参数表渲染由 `verify-ui.mjs` 的
    04.wizardStep 在 headless Chrome 中验证，且已核对 APK 内 `assets/www/{app.js,index.html}` 与源码 SHA256 一致。
  - 验证后 `--ez cf_debug false` 复位，`webview_devtools` socket 数 0，无障碍 `cn.campusfree.newui/.AutoClickService` 仍开启。
- 产物：`newapp/CampusFree-newui-v2.0.apk` 78,644 B（SHA256 `f0b5994302a7618dfbdf1f17e31c0fd762bd6a5db32b4bf2bd696f934df0a691`），
  `dist/CampusFree-newui-v2.0.apk(.idsig)` 已同步；`verify-ui` 输出 `newapp/tools/verify-ui.out.json`，真机输出 `newapp/tools/device-out.json`。

- 未选中优化项（W1/W3、L3、N1/N3、G4–G6、D1–D3/D5–D11 等）未改动。
