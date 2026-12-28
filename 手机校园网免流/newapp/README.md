# 校园网免流 · 新版（newapp，WebView 界面）

包名 `cn.campusfree.newui`，versionCode 2 / versionName 2.0（旧版 `cn.campusfree.app` 已移除）。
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
    KeepAlive.java                  # 防踢保活（对齐电脑端）：10min 校内目标发包 + chkstatus 在线检查 + 240s 掉线通知冷却；iface-tools 绕过 VPN 走 wlan0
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

## 2026-12-23 校园网 Wi-Fi 名单支持多条目管理

- 交互（保持原卡片样式）：名单卡「编辑」进入编辑态，逐条列出当前名单（每条带「删除」）；下方输入框 +「添加」新增一条（回车等效）；底部「保存」落盘，「取消」放弃。空名称提示「请输入 Wi-Fi 名称」、忽略大小写重复提示「该 Wi-Fi 已在名单中」、全部删空保存提示「至少保留一个 SSID」；输入框里未点「添加」的名称在保存时自动纳入（重复/空值忽略）。
- 存储（`Prefs.java`）：名单以 JSON 数组存入原 `ssids` 键（兼容旧版逗号/分号/空白分隔文本，读取时自动迁移）；`normalizeSsids` 统一去首尾空白、去空、忽略大小写去重；`foldSsid` 把常见连字符变体（`– — ‐ ‑ ‒ ― − －`）折叠为 ASCII `-`，`matches(list, ssid)` 作为唯一匹配口径（真机实测：名单里是输入法长横线 `CAUC–DORM`、实际 SSID 为 `CAUC-DORM` 也能命中）。
- 判定：`NetState.onCampus` 改用 `Prefs.matches`；前端 `app.js` 新增同口径 `sameSsid/inList/dedupeList`，`judge()`、`isDone(1)`、名单 chips、引导第 1 步均按「任一已添加 SSID、忽略大小写」判定；`Bridge.saveSsids` 解析 JSON 数组、拒绝空名单、日志记录规整后的名单，并立即触发自动连接服务一次重评估。
- 旧版 v1.0（`app/`）曾同步同一套逻辑，随后按用户要求整体移除（源码、旧构建脚本与旧 APK）。
- 验证：`verify-ui.mjs` 37 项 PASS（新增：编辑态打开、空名拦截、添加/删除、重复拦截、JSON 保存、多 SSID 命中、大小写不敏感、连字符变体、全删拦截）；`verify-contract.py` ALL PASS（新增 8 项多名单契约）；APK 重新构建并同步 `dist/` 并 `adb install -r` 装机（保留数据）。
- 产物：`dist/CampusFree-newui-v2.0.apk` 87,250 B（SHA256 `77755378202bab236050b44c5e2c743acea5a2030a60f4765a9944662c763b7b`）。

## 修复 usque 按钮（2026-12-23 新增，2026-12-24 二次重构）

总览页「打开 usque 并连接」下方新增「修复 usque」按钮（`#btnRepair`）。针对 usque 报「HTTP/3 与 HTTP/2 均连接失败」，2026-12-24 结合诊断包与真机复测重构为**以 IPv6 门户绑定为核心、以实际 `warp=on` 验收**的全自动链路：

1. 检查 usque 是否已安装；检查无障碍服务（未开启只标警告、**不阻断**纯网络修复）。若系统 VPN 已存在且 `trace` 实测 `warp=on`，直接判定「当前免流正常，无需重启」返回，不做多余重连（同时规避非 VPN 应用绑定 Wi-Fi socket 被系统 VPN 策略拒绝的问题）。
2. 检查 Wi-Fi 连接与 IPv6 默认路由：**SSID 不在名单只标提示、不阻断**（支持在 `CAUC-WIFI` 等非名单校园 Wi-Fi 直接修复）。结果卡出现「把当前 SSID 加入名单」一键按钮（可选）。
3. **IPv6 出口探测**：socket 绑定到 Wi-Fi Network 连接 usque IPv6 端点 `2606:4700:104::2:443`（失败自动回退普通直连重试一次）。测 443 而非 80——80 返回 302 常是未认证的强制跳转登录页假通。
4. **免密门户 IPv6 联动绑定（自动执行、无需密码、不跳浏览器）**：探测不通时，门户 HTTP 请求优先通过 `wifi Network.openConnection` 绑定到 Wi-Fi（失败回退默认直连）；读取 Dr.COM 门户 `http://192.168.100.200/`（不可达时回退网关地址）的 `uid` / `v6ip` / 是否「注销页」，区分「请求失败」与「账号未登录」：
   - 账号已登录（`v6ip='::'` 或绑定过期）：遍历本机 Wi-Fi 全局 IPv6 候选，请求 `GET <门户>/1.htm?mv6=<IPv6>&url=` 做 IPv4→IPv6 联动认证，校验门户 `v6ip` 已更新并复测 TCP 443 通过即完成，全程不需要账号密码。
   - 账号未登录（门户为登录页）：回退打开门户登录页，提示登录后再点一次修复。
5. **先清理假隧道再做 IPv6 修复 + 自动重连**：不再因为 `vpnActive`（tun0 接口还在）就报「无需修复」；已有 VPN 时先请求 Cloudflare trace 验证 `warp=on`。若接口在但 `warp!=on`（残留/假隧道），**在测 IPv6 之前就先断开它**（否则 IPv6 默认路由指向死 `tun0`，探测包源地址会变成隧道内部地址、直连回退也会走进死隧道），同时临时挂起 `WatchService` 自动拉起（`pausedForRepairUntil`），由无障碍在限时受控窗口内**只点「断开」**确认 `tun0` 消失；然后在纯 Wi-Fi 直连下完成 IPv6 检测/门户免密绑定（候选只取 `wlan*` 地址、排除 `2606:4700:` 隧道段，VPN 存在时不回退默认路由），最后再自动点「连接 / 重试」并自动确认 VPN 授权弹窗。若 14 秒内未能断开残留隧道，则明确提示先去 usque 手动断开，不带着坏隧道硬修。
6. **成功验收**：轮询最多 30 秒，不仅要求隧道接口存在，还要求 `trace` 实际返回 `warp=on` 才报修复成功，随后自动重新检测免流状态。
7. **修复明细卡片**：新增 `#repairWrap` 常驻报告卡（`renderRepair` / `repairCardHTML`），逐步展示每项 `ok / warn / fail` 与原因，不再只靠按钮文字和一闪而过的 Toast；前端超时放宽到 75s。

判定结果为「无法判定」（有 IPv6 默认路由）、或「VPN 已连接但出口 `warp=off`」时，结果卡的建议按钮均改为「修复 usque」（`advice.action='repair'`）。

原生实现：`MainActivity.doRepair` / `probeUsqueV6` / `httpGetOnNetwork` / `discoverPortalBase` / `wifiGlobalIpv6Candidates` / `openPortalUrl` / `emitRepair`，无障碍侧 `AutoClickService.inRepairWindow()`，桥方法 `CF.repairUsque(token)`，回调 `window.__cfRepair(token, {done, ok, msg, steps})`。

## 后台 IPv6 自动放行与假隧道自愈（2026-12-28 新增，`V6Allow.java`）

背景：Wi-Fi 重连或约 24h 后 Android 的临时隐私 IPv6（`scope global temporary`）会换地址。校园网网关只放行已登记的源 IPv6，新地址未放行时 usque 拨号 `2606:4700:104::2:443` 的 H3/H2 均 8s 超时（`ALL_TRANSPORTS_FAILED`），单纯拉起 usque 让无障碍点「重试」会陷入死循环（2026-12-28 14:35–14:39 真机复现）。

实现：`V6Allow.java`（独立后台守护线程 `cf-v6allow`，由常驻前台服务 `WatchService` 启动/驱动，开关 `Prefs.v6allow` 默认开）：

1. **预放行（每 20s 或网络回调 `nudge`）**：仅在校园网名单 SSID（或无 SSID 但有教育网 IPv6 默认路由）且 IPv6 默认路由存在时工作。取当前真实源 IPv6（无 VPN 用绑定 Wi-Fi 的 UDP `connect()` 读 `getLocalAddress()`；有 VPN 用 `curl --interface <wlan> -6 .../cdn-cgi/trace` 且校验 `warp!=on` 取 `ip=`），与 `lastAllowedV6` 不同则先测端点 443，不通且门户账号在线时自动免密 `GET /1.htm?mv6=<IPv6>&url=`（最多试 3 个候选，临时地址优先），复测 443 通过记入 `lastAllowedV6`。同地址失败冷却 90s；已放行地址每 5 分钟复核一次。
2. **门户 HTTP 不踩 VPN EPERM**：`portalHttpGet` 优先走 `curl --interface <iface>`（SO_BINDTODEVICE 走 `ip rule` 无 UID 限制的 oif 规则）访问 `http://192.168.100.200`（自动回退网关门户），绕开 VPN 存在时 Java `wifi.openConnection` 在 `getResponseCode()` 阶段抛 `SocketException: Binding socket ... EPERM` 的问题。无需先断开健康 VPN 即可放行，不跳浏览器。
3. **假隧道自愈**：`tun0` 存在超 20s 且连续 2 次（间隔 ≥12s）trace 非 `warp=on` 时触发（`BUSY` 单飞，`WatchService` 见 `V6Allow.isBusy()` 暂停普通拉起）：设 `pausedForRepairUntil` + `AutoClickService.repairUntil/disconnectRequestUntil` 受控窗口（无障碍只点「断开」），并发 usque 自带 `SHORTCUT_DISCONNECT` intent（`MainActivity` 冷/热启动均处理）→ 轮询最长 18s 确认 `vpnActive=false` → 纯 Wi-Fi 下探测/`mv6` 放行 IPv6 → 发 `SHORTCUT_CONNECT` + 拉起 usque UI → 轮询 28s 以实测 `warp=on` 验收。手动「修复 usque」期间（`pausedForRepairUntil` 未到）后台自动让路。
4. **未连隧道兜底**：`Prefs.auto` 开启下校园网持续 ≥45s 无隧道且距上次自愈冷却（120s）已过，自动先放行 IPv6 再触发 `SHORTCUT_CONNECT` 重连。门户离线仅发 10 分钟冷却通知（渠道 `cf_v6allow`），不弹网页。

真机验证（2026-12-28，`adb install -r` 保留数据与无障碍授权）：
- 完整自愈链路（`cf_v6heal` 强制测试）：从触发断开到重连恢复 `warp=on` 实测 **2.1 秒**（`14:48:54.53` 触发 → 1s 内 usque 断开、受控窗口未误点重试 → IPv6 443 复测通过 → 重连 `warp=on` 出口 `104.28.208.134`）。
- VPN 开启下强制 `mv6` 闭环（`cf_v6bind`）：修复 Java `openConnection` EPERM 后，走 `iface-tools` 精准绑定当前真实临时地址 `2001:da8:a012:389:a741:2e3d:4d94:5df2`，0.4s 内 443 复测通过，且健康隧道保持 `warp=on` 不中断。
- adb 手动触发命令（可选排障）：`adb shell am start --activity-clear-top -n cn.campusfree.newui/.MainActivity --ez cf_v6check true`（检测）、`--ez cf_v6bind true`（强制 mv6 测试）、`--ez cf_v6heal true`（完整自愈）。日志 tag `CampusFree` 过滤 `IPv6 放行`。
- 产物：`newapp/CampusFree-newui-v2.0.apk`（148,690 B，SHA256 `d275670a53892104a8ee7693cec5749e613f7c36a59c82d5531586ae91c8cf51`），已同步 `newapp/` 与 `dist/`。
