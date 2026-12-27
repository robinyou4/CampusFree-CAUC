# 校园网免流（Android 自动化助手）

包名 `cn.campusfree.app`，v1.0，单 APK（约 57 KB，自签名）。把 PC 端 V2.0 的免流链路搬到手机：连上校园网（有 IPv6 的 SSID，如 `CAUC-DORM`）后，自动开启走校园 IPv6 的 WARP（MASQUE）隧道，无需手动配置。

## 它做了什么（与 PC 端 V2.0 的对应）

| PC 端 V2.0 | 手机端 CampusFree |
|---|---|
| Cloudflare WARP 客户端（MASQUE，端点走 IPv6） | 复用 `usque-app`（已安装的 MASQUE 引擎，端点 `[2606:4700:104::2]:443`） |
| IPv6 锁定工具：防火墙 Block 物理公网 IPv4、删物理 IPv4 默认路由、保 `::/0` | Android VpnService 全局接管（`0.0.0.0/0`、`::/0` → `tun0`，内网 throw 直连），WARP 外层 socket 由系统绑定到 Wi-Fi 的 IPv6 |
| 校验 IPv6 默认 ≥1 才锁定 | 只在「物理 Wi-Fi 有 IPv6 默认路由 + SSID 在名单」时才触发；无 IPv6 的 SSID（如 `@Ruijie-sCA38`）不触发 |
| 计划任务 watchdog 守护 | 前台服务 `WatchService` 监听网络变化 + 自动拉起 usque + 无障碍 `AutoClickService` 自动点 MIUI「启动应用」确认页的「始终允许」、usque「连接」和系统 VPN「确定」 |
| 手工设置 usque 三格（端点/端口/SNI） | **首次使用设置向导**（主界面顶部橙色卡片，首次打开自动显示；完成后收起，可用「首次设置向导」按钮重开）：给出 usque → 设置 → 高级网络设置 → 端点（自定义/手动输入）的 7 项参数并提供「复制 usque 参数」「打开 usque」「我已按上表设好 usque」；usque 是 release 版且数据目录私有，本 App 不能直接写入它的设置，所以是“向导带做一次 + 记录已确认”。参数：端点选择「自定义」、IPv4 `162.159.198.2`、IPv6 `2606:4700:104::2`（usque 默认是 `103::2`，必须改）、端口 `443`、SNI `speed.cloudflare.com`、端点 IP 偏好「仅 IPv6」（默认“自动”，最关键）、传输「自动」（2026-12-22 验证通过的配置）。保存后断开再手动连接一次才生效（冷变更）；连接成功后外层只走 IPv6 |

## 安装

1. `dist/CampusFree-v1.0.apk`（本 App）+ `dist/usque-v0.4.0-android-arm64-v8a.apk`（若手机还没装 usque）。顺序：先 usque，再 CampusFree。
2. 首次打开 App：允许「位置信息」（读 Wi-Fi 名称用）与「通知」。主界面顶部会出现 **「首次使用设置向导」** 卡片——按下面第 6 条把 usque 设好。若 `dist/` 里的本 App 已更新但手机还是旧版，用 `adb install -r dist\CampusFree-v1.0.apk` 覆盖安装即可（不清除权限与无障碍）。

## 一次性设置（App 内按顺序点）

1. **授权定位** → 允许；并在系统里打开“位置信息”，否则读不到 SSID。
2. **无障碍自动点击** → 系统无障碍列表里开启「校园网免流 · 自动连接」。
3. **允许后台弹出**（必须）→ 允许「显示在其他应用上层」；小米还要在 应用信息 → 权限 → 后台弹出界面 里允许。否则每次后台拉起 usque 都会弹「启动应用」确认页，点过一次「始终允许」也只对当次生效，随后会被系统 `Abort background activity starts` 拦截。不想手动点可用 adb：`adb shell cmd appops set cn.campusfree.app 10023 allow`（已在 Xiaomi 14 Pro Max 实测：`MIUIOP(10023): allow` 后拉起 usque 不再弹确认页、不 Abort）。
4. 保持「自动模式」开关为开（默认开，开机自启）。
5. 点击 **系统 VPN 设置** → usque 右侧齿轮 → **不要**开启「始终开启的 VPN」「屏蔽未使用 VPN 的所有连接」（开了以后不连 usque 时手机没网，连门户认证页都打不开；免流不依赖这两项）。
6. **设置 usque（首次使用向导）**：点向导卡片里的「打开 usque」→ usque 底部「设置」→「高级网络设置」→ 端点选择点「自定义」→ 选「手动输入」，按下列 7 项填/核对（可先点「复制 usque 参数」存到剪贴板）：
   - 端点选择：自定义（不能用“自动选择 / 内置预设 / 端点订阅”）
   - 端点 IPv4：`162.159.198.2`
   - 端点 IPv6：`2606:4700:104::2`（usque 默认 `2606:4700:103::2`，要改成 `104::2`）
   - 端口：`443`
   - SNI：`speed.cloudflare.com`
   - 端点 IP 偏好：**仅 IPv6**（默认“自动”，最关键；仅 IPv6 = 外层只走 IPv6，连不上也不会回退 IPv4）
   - 传输协议：自动
   然后点底部「应用修改」，出现“已保存，下次手动连接生效”即成功；先断开 usque（若已连着），再手动点一次「连接」让新端点生效。回到本 App 点「我已按上表设好 usque」，向导收起，此后交给自动模式。
7. 在应用信息 → 省电策略里选「无限制」，允许自启动（防 MIUI 杀监听服务）；并把 App 加入系统电池优化白名单：`adb shell cmd deviceidle whitelist +cn.campusfree.app`（已执行，`dumpsys deviceidle whitelist` 里为 `user,cn.campusfree.app,10121`）。
8. 不要对「校园网免流」点「强行停止」：MIUI 会同时清空它的无障碍服务（`secure` 里 `enabled_accessibility_services=null`、`accessibility_enabled=0`，adb 无权写回），自动点击会失效；重新到 设置 → 更多设置 → 无障碍 → 已下载的应用 里打开「校园网免流 · 自动连接」即可。无障碍被系统关闭时 App 不发通知（请以主界面「无障碍自动点击: 已开启/未开启」为准；也可用主界面「首次设置向导」按钮重看步骤）。

## 使用

**首次使用**做一遍上面「一次性设置」；其中第 6 条（usque 端点自定义 + 仅 IPv6）就写在主界面顶部的「首次使用设置向导」里。**之后每次**：连上 `CAUC-DORM`（需完成校园网认证）→ App 检测到「校园网条件满足 && 隧道未连接」→ 自动拉起 usque（MIUI 若弹「启动应用」确认页，无障碍自动点「始终允许」）→ 自动点 usque 的「连接」按钮（圆形电源按钮；「等待连接」只是按钮下方的状态文字）→ 系统 VPN 授权弹窗自动点「确定」→ `tun0` 建立。状态栏通知与主界面实时显示各项状态。点「自检 warp 状态」看到 `warp=on` 即生效。

> 注意
> - 离开校园网（切到手机流量 / 其他 Wi-Fi）不会自动开隧道；若已开着请手动断开 usque，避免走蜂窝。
> - 没有 IPv6 的 Wi-Fi（`@Ruijie-sCA38`）不触发；建议忘记该网络。
> - 校园网计费以学校账单为准：本 App 保证“公网 IPv4 不走物理网卡、隧道外层只走校园 IPv6”。
> - **手机 IPv6 会“有路由但不通”**：Dr.COM 门户把 IPv6 权限绑在认证时设备的 IPv6 地址（隐私临时地址会变），账号在别处重登/注销后当前设备的 IPv6 会被网关丢包（`ip -6 route` 正常、能 ping6 网关，但公网 IPv6 全超时）。此时 usque 连接必然失败：在手机浏览器打开 `http://192.168.100.200` 注销并重新登录（或在网关把访问 IPv6 的 TCP 302 重定向到 `http://192.168.100.200/1.htm?mv6=<本机IPv6>&url=` 时打开该页做 IPv4→IPv6 联动认证，无需密码）即可恢复，恢复后再让 App 自动连接。
> - **门户显示“注销页/在线”但 IPv6 仍不通**：看门户页面脚本里的 `v46m=..;v4ip='<本机IPv4>';v6ip='...'`——`v6ip='::'` 就是本段会话没绑 IPv6（手机 IPv6 100% 丢包）。在手机端可直接 `curl -4 --interface wlan0 'http://192.168.100.200/1.htm?mv6=<本机临时IPv6>&url='` 做联动认证，成功后该字段变成 `v46m=4;v6ip='<该IPv6>'`，ping6 公网恢复；注意 Wi-Fi 重连后临时 IPv6 地址会变，需要重新绑一次（或直接重新登录门户）。
> - **usque 异常停止后残留死隧道**（现象：Wi-Fi 已连、门户页能开，但所有 App 都没网/一直“断”）：usque 的 `:vpn` 进程崩了但 tun fd 未释放时，`ip rule` 里会残留 `uidrange 0-99999 lookup 104x`、`ip route show table 104x` 有 `default dev tun0`，所有 App 流量被黑洞进死 `tun0`（adb shell 的 `ping`/`curl` 也走它，测外网会全部“100% packet loss time=0ms”）。清理：`adb shell am force-stop io.github.georgexie2333.usque`（或开关 Wi-Fi/重启），确认 `ip rule | grep 104` 为 0、`tun0` 消失后 IPv4 立即恢复，再让自动模式重新拉起 usque。

## 目录

```
CampusFree/
  app/AndroidManifest.xml
  app/res/...                        # strings / 无障碍配置 / 图标（vector）
  app/java/cn/campusfree/app/
    MainActivity.java                # 三 Tab 主界面（总览/引导/日志，按 preview/campusfree-redesign.html 重做）：Hero 卡 + judge() 五分支判定 + 7 步引导（步 5 琥珀向导卡）+ 日志页
    WatchService.java                # 前台服务：NetworkCallback 监听 + 12s 重评估 → 条件判定 → 拉起 usque（12s 节流、4 次一轮、60s 冷却）
    AutoClickService.java            # 无障碍：确认页「始终允许」/ usque「连接」/ 系统 VPN「确定」；getWindows 遍历 + 手势点击兜底
    NetState.java / Prefs.java / LogBuf.java / BootReceiver.java
  build.ps1                          # 无 Gradle 构建：aapt2 → javac → d8 → zipalign → apksigner
  CampusFree-v1.0.apk                # 构建产物（由 build.ps1 生成，dist/ 下为副本）
  dist/                              # 安装包 + usque APK 副本（含新版 CampusFree-newui-v2.0.apk）
  campusfree.keystore                # 自签名 keystore（不公开，不要提交）
  preview/campusfree-redesign.html   # 改版交互预览稿（设计/文案基线）
  newapp/                            # 新版（WebView 界面，独立包名 cn.campusfree.newui，详见 newapp/README.md）
    assets/www/                      # index.html + style.css + app.js（内联 SVG 图标精灵）
    java/cn/campusfree/newui/        # MainActivity(CF 桥) + WatchService + AutoClickService + ...
    tools/                           # verify-contract.py / verify-ui.mjs / verify-device.mjs + shots/
    build.ps1                        # 构建脚本 → newapp/CampusFree-newui-v2.0.apk
```

构建：`powershell -File CampusFree\build.ps1`（依赖本机 `D:\Android\Sdk` build-tools 35.0.0、android-35、JDK 17+）。

## 验收记录

- 2026-12-21 22:56 手机端（Xiaomi 14 Pro）手工连接 usque 后实测：`tun0` 建立、usque 唯一外连为 `[2606:4700:104::2]:443` 的 IPv6 TCP、IPv4 外层 socket 0 条、trace `warp=on`、8MB 下载期间蜂窝网卡增量为 0（见 `../mobile-warp/README.md`）。
- 2026-12-21 23:26 / 23:28 自动链路真机实测（两轮，`adb shell am force-stop io.github.georgexie2333.usque` 模拟 usque 被杀/掉线）：
  - 23:26:25.676 监听服务检测 `ssid=CAUC-DORM ipv6=有 vpn=false campus=true` → 拉起 usque；23:26:28.231 无障碍点击 usque「等待连接」；23:26:33 VpnService Established；23:26:34 状态转 vpn=true。
  - 23:28:23.031 检测 → 23:28:23.035 拉起（MIUI 的「后台弹出界面确认页」ConfirmStartActivity 出现约 2 秒后自动放行）→ 23:28:24.848 无障碍点击「等待连接」→ 23:28:36.842 状态 vpn=true；随后 trace `warp=on`、出口 `2a09:bac1:19a0:20::17:32b` HKG，外层为 udp6 未连接 socket（QUIC/UDP 443 over IPv6）。
  - 注：息屏（Dozing）状态下后台拉起界面会被 Android 拦截 → 自动开启只在亮屏/解锁后生效。
  - 注：MIUI 首次连接 usque 时的系统 VPN 授权弹窗需人工点一次「确定」；之后重连不再弹。AutoClickService 对 `com.android.vpndialogs` 的自动点「确定」为兜底路径，尚未遇到实际弹窗。
  - 注：无障碍点击命中的 usque 节点文本为「等待连接」（Flutter 语义树）——**2026-12-22 已更正**：截图确认 usque v0.4.0 主界面按钮文案是「连接」（圆形电源按钮），「等待连接」是按钮下方的状态文字；该词已从匹配词表移除，只点「连接 / Connect / 点击连接 / 重试 / Retry」且要求节点自身或祖先可点击。
- 2026-12-22 00:59 ~ 01:06 自动链路复测与修复（Xiaomi 14 Pro Max，亮屏桌面，`am force-stop usque` 触发）：
  - 00:59:50 拉起 usque 时 MIUI 弹「启动应用」确认页。其 AccessibilityEvent 类名是 `miuix.appcompat.app.AlertDialog`（不是 ConfirmStartActivity），且 0.7~2 秒即销毁；此前后台拉起时活动窗口仍是桌面。修复：对 `miui.securitycenter` 按内容特征（文本含「想要打开/想要启动」）识别确认页，`getWindows()` 遍历找目标包名 root，优先点「始终允许」，`ACTION_CLICK` 失败时 `dispatchGesture` 按坐标点（已加 `canPerformGestures`）。实测 00:59:50.412（拉起后约 0.37s）点到「始终允许」。
  - 00:59:50.750 点「等待连接」是状态文字（见上更正），随后 usque 界面被该误点退出；01:00:02 起后续后台拉起全部被 MIUI 拦截：`MIUILOG- Permission Denied Activity` + `Abort background activity starts from 10121`，确认页上的「始终允许」只对当次有效。
  - 01:05 执行 `adb shell cmd appops set cn.campusfree.app 10023 allow`（`MIUIOP(10023)` = MIUI「后台弹出界面」）后，01:05:37 拉起 usque 无确认页、无 Abort、直接进入前台（`mCurrentFocus=io.github.georgexie2333.usque/.MainActivity`）——权限问题解决。
  - 01:03 对 CampusFree 执行 `am force-stop` 会让 MIUI 清空无障碍（`enabled_accessibility_services=null`、`accessibility_enabled=0`，adb shell 无 `WRITE_SECURE_SETTINGS` 写不回），自动点击失效；见上文一次性设置第 7 条。
  - 01:13 用户重新开启无障碍后复测（新 APK 已安装）：
    - 01:14:59.648 状态下 `ssid=CAUC-DORM ipv6=有 vpn=false campus=true auto=true` → 01:14:59.652 拉起 usque → 01:15:00.036 无障碍点中 usque 连接按钮 → 01:15:01.540 状态 `vpn=true`，`tun0` 建立（`172.16.0.2/32`、`2606:4700:110:8677:e76b:8d3c:f130:a907/128`）。
    - 01:15:55 纯后台场景（在桌面 → `am force-stop usque`，VPN 断开）：01:15:55.755 状态 `vpn=false` → 01:15:55.762 拉起（第 1 次）→ 01:15:56.125 自动点中 usque 连接按钮（约 0.36s）→ 01:15:58.566 状态 `vpn=true`，`tun0` 重建。全程无确认页、无 `Abort background activity starts`、无 `MIUILOG- Permission Denied`（10023 授权 + 无障碍生效）。
    - usque 连接按钮节点在 Flutter 语义树里是合并文本 `连接状态: 未连接\n连接`（末行为「连接」）；匹配规则为「取最后一行精确等于 连接 / Connect / 点击连接 / 重试 / Retry 且节点自身或祖先 clickable」，`未连接`、`等待连接` 等状态文字不再命中。日志中的 label 会带原始换行。
  - 外层验证（两次隧道均测）：经 usque 本地 SOCKS5 `127.0.0.1:1080` 取 `https://www.cloudflare.com/cdn-cgi/trace` → `warp=on`、`colo=HKG`、`ip=104.28.240.135 / 104.28.240.136`；`/proc/net/tcp6|udp6|tcp|udp` 中 uid 10099 只有本地监听（`127.0.0.1:1080`、`127.0.0.1:8080`）和 1 个 `udp6` 未连接 socket（state 07），无任何 IPv4 外层 socket；经代理下载 5MB：`Udp6OutDatagrams +892`、`Udp6InDatagrams +5542`、`Ip6OutOctets +222294`，`/proc/net/snmp` 的 UDP4 计数完全不变（22987 / 10217）→ 外层为 QUIC/UDP over IPv6（与 23:28 一致；本轮落到 UDP6 而非 TCP6）。
- 2026-12-22 01:19 抗“无障碍被系统关闭”：`WatchService` 增加 `a11ySettingOn()`（读 `Secure.ENABLED_ACCESSIBILITY_SERVICES` + `ACCESSIBILITY_ENABLED`）与通知提醒（渠道 `cf_alert`、id 2002；点击跳 `Settings.ACTION_ACCESSIBILITY_SETTINGS`，恢复后自动取消）；并把 CampusFree 加入 Doze 白名单 `cmd deviceidle whitelist +cn.campusfree.app` → `user,cn.campusfree.app,10121`。新 APK 安装后复查：`adb install -r` 不会清无障碍（`enabled_accessibility_services` 仍为 `cn.campusfree.app/.AutoClickService`、`accessibility_enabled=1`），无障碍重新绑定（`capabilities=33`），01:19:28 状态 `ssid=CAUC-DORM ipv6=有 vpn=true campus=true auto=true a11y=true`，未误发提醒通知（`cf_alert` 仅有渠道定义、无活动通知），VPN 未受安装影响（`tun0` 在、trace `warp=on ip=104.28.240.136 colo=HKG`）。提醒功能在“校园网 + 自动模式 + 系统设置里已无本服务”时触发（本轮未手动关无障碍实测该分支，按代码路径核对）。（**该提醒功能与 `cf_alert` 渠道已于 01:22 按用户要求移除**）
- 2026-12-22 01:22 按用户要求移除无障碍被关闭提醒：删除 `WatchService` 的 `a11ySettingOn/showA11yAlert/cancelA11yAlert`、`cf_alert` 渠道创建与 `a11y=` 状态字段，仅保留 `ensureChannel()` 里一次性的 `deleteNotificationChannel("cf_alert")` 清残留。重新构建安装（57,968 B）后复核：编译产物无上述方法；通知渠道 `cf_alert` 已 `mDeleted=true`（`mDeletedTimeMs=1797873738217`），活动提醒通知 0 条；前台通知内容 `隧道已连接 ✓ CAUC-DORM`，状态 `a11y` 诊断字段已去掉；无障碍仍为 `cn.campusfree.app/.AutoClickService` 且已绑定（`capabilities=33`）；`tun0` 仍在、trace `warp=on ip=104.28.240.136 colo=HKG`；Doze 白名单保留（`user,cn.campusfree.app,10121`）。
- 2026-12-22 02:10 ~ 02:13 首次使用设置向导（usque 端点自定义 + 仅 IPv6）：
  - 结论：usque v0.4.0 是 release 版（`flags=0x0`）、非 debuggable、`shared_prefs` 私有（`/data/data/io.github.georgexie2333.usque/` 拒绝访问、`run-as` 报 not debuggable、无 `su`），其端点/场景保存在 SharedPreferences 键 `profiles_v1`（JSON，`endpoint_selection`/`endpoint_v4`/`endpoint_v6`/`ip_policy` 等字段，见 usque 源码 `lib/models/app_models.dart`、`lib/state/app_controller.dart`），且 Manifest 无自定义 deep link、`UsqueVpnService` 不导出 → CampusFree 无法直接写入 usque 设置，只能做“向导带做一次 + 记录已确认”。
  - 默认值核对（usque 源码 `app_models.dart`）：`defaultEndpointIpv4=162.159.198.2`、`defaultEndpointIpv6=2606:4700:103::2`、端口 `443`、SNI `speed.cloudflare.com`；因此首次设置真正要改的只有：端点选择「自动选择→自定义（手动输入）」、端点 IPv6 `103::2→104::2`、端点 IP 偏好「自动→仅 IPv6」，其余保持默认。
  - 实现：`MainActivity` 新增首次设置向导卡片（`Prefs.setupDone` 默认 false 时显示在主界面顶部；已完成则收起，可用「首次设置向导（usque 端点自定义 + 仅 IPv6）」按钮重开），内容为 4 步 + 7 项参数，按钮「复制 usque 参数」（写入剪贴板）、「打开 usque」、「我已按上表设好 usque」（置位 `setup_done`）；`refresh()` 同步显示/隐藏并把「系统 VPN 设置」状态行与「系统 VPN 设置」按钮提示改为**两项保持关闭**（与 README 第 5 条一致，修正旧的“建议打开”矛盾文案）；`helpText()` 重排为 8 步（第 5 步指向向导）。`Prefs` 增加 `setupDone/setSetupDone`。
  - 构建：`build.ps1` 通过，产物 62,064 B，dex 中可见「首次使用设置向导」「2606:4700:104::2」「仅 IPv6」；首版（62,064 B）`adb install -r` 成功（`Success`，未清无障碍）。随后 USB 断开（先 `offline` 后无设备），最后一版（含按钮换行调整）与真机界面截图验证未能完成，待 USB 重连后 `adb install -r dist\CampusFree-v1.0.apk` 并与截图核对。
- 2026-12-22 02:15 ~ 02:23 排障“usque 又断了”（Xiaomi 14 Pro Max，CAUC-DORM）：
  - 02:15 现场：无 `TRANSPORT_VPN` 网络；usque 通知「网络服务因错误已停止」；`tun0` 残留（172.16.0.2 / 2606:4700:110:8677:...）；进一步发现 **adb shell 自己被残留路由劫持**：`ip route get 223.5.5.5` → `dev tun0 table 1042 src 172.16.0.2 uid 2000`，`ip rule` 有 `13000: ... uidrange 0-99999 lookup 1042`，表 1042 `default dev tun0` —— usque `:vpn` 进程（pid 31959）异常停掉后 tun fd 未释放，netd 把 uid 0-99999 全黑洞进死 tun0，表现就是“Wi‑Fi/门户能开但整机断网、usque 一连就断”。
  - 门户 `http://192.168.100.200/` 返回「注销页」但 `v46m=0;v4ip='10.11.135.70';v6ip='::'` → 本段会话 IPv6 未绑定；02:19 重连 Wi‑Fi 后 Android 临时 IPv6 从 `...:e740:ec66:ff8c:2c6b` 换成 `...:545f:ae55:b274:b645`（隐私地址轮换）。
  - 清理：`am force-stop io.github.georgexie2333.usque` → 规则 1042 为 0、表空、tun0 消失；`ping 223.5.5.5` 0% 丢包（IPv4 恢复）。用户 02:19 已在门户登录成功（IPv4 通）。
  - 联动认证：`curl -4 --interface wlan0 'http://192.168.100.200/1.htm?mv6=2001:da8:a012:389:545f:ae55:b274:b645&url='` → 门户变为 `v46m=4;v6ip='2001:da8:a012:389:545f:ae55:b274:b645'`；随即 `ping6 2400:3200::1`、`2606:4700:104::2`、`2606:4700:4700::1111` 全部 0% 丢包（IPv6 恢复）。
  - 02:22:11~02:22:47 自动模式拉起了 4 次 usque（日志 `usque 事件到达但找不到窗口节点 active=com.android.systemui`）后 60s 冷却：此时手机息屏锁屏（`mWakefulness=Dozing`、`mDreamingLockscreen=true`，`mCurrentFocus=NotificationShade`），usque 只有 UI 进程（12330）、无 `:vpn` 进程，VPN 未建立。待亮屏解锁后自动模式（冷却到点）或手动点连接即可。
- 2026-12-22 02:50 ~ 02:56 对照实测「显示在其他应用上层」与「后台弹出界面」是否必要（小米 HyperOS，亮屏桌面，10023=allow 不变）：
  - 把 `cn.campusfree.app` 的 `SYSTEM_ALERT_WINDOW` 临时设为 `default` 后：02:50:48 自动拉起被拒（`MIUILOG- Permission Denied Activity` + `Abort background activity starts from 10121`）；02:53:01、02:53:14 复测仍被 Abort；02:56:01 另一份包 `cn.campusfree.newui` 同样未授权时拉起，MIUI 直接弹「启动应用」确认页，靠无障碍点「始终允许」才放行。期间 02:51:00 成功一次是用户刚打开 CampusFree（前台宽限期）。
  - 结论：两项都必要——`SYSTEM_ALERT_WINDOW`（显示在其他应用上层）过 AOSP 后台启动 Activity 限制，`MIUIOP 10023`（后台弹出界面）过 MIUI 安全中心那一道；两项都 allow 时后台拉起无确认页、无 Abort（01:05~01:15、02:24~02:50 已实测）。`appops set ... allow` 直接改模式对 MIUI 拦截判定未即时生效，建议用系统设置页开关授权。
  - 02:56 权限已恢复，usque 重新连上：通知「已通过 H2 连接」、`tun0` 在、规则表 104x 存在、02:56:05 状态 `vpn=true`。
- 2026-12-22 03:02 最终版 APK（62,064 B，SHA256 前缀 44A2BE15，含首次设置向导与按钮布局调整）已 `adb install -r` 装机成功（`Success`，未清无障碍）；打开主界面截图核对（`../_shot_wiz2.png`）：状态面板全绿（WARP 隧道 已连接 ✓、无障碍已开启 ✓、后台弹出界面 已允许 ✓、监听服务运行中 ✓）、「系统 VPN 设置 : 两项开关保持关闭（见向导）」新文案生效、全宽按钮「首次设置向导（usque 端点自定义 + 仅 IPv6）」正常；向导卡片因 `setup_done=true`（02:12:50 已确认）按设计收起，点该按钮可重开。同机另装有 `cn.campusfree.newui`（另一会话的 UI 版本，勿混淆）。
- 2026-12-22 03:20 ~ 03:33 按 `preview/campusfree-redesign.html` 演示稿重做主界面（用户指令「我之前的演示的html呢，按那个做」）：
  - 结构：单 Activity 三 Tab（总览/引导/日志）+ 底部导航，全程序化 View（无 XML 布局），设计系统照搬演示稿（品牌 `#2563EB→#0EA5E9` 渐变、墨色三阶、底 `#EEF2F8`、Hero 深色渐变 `#0A1734→#0D2148→#0B3459`）；新增 24 个线性 vector 图标（`app/res/drawable/ic_i_*.xml`，从演示稿 SVG symbol 转写）。
  - 总览：Hero 卡（状态 pill + 轨道环动画 OrbitView + 标题/描述 + Wi-Fi/IPv6/隧道三指标实时）、「检测免流状态」主按钮（真 fetchTrace，430/880ms 两阶段展示 + 完成判定）、「打开 usque 并连接」（拉起后 1.5s 轮询 `vpnActive`，隧道建立自动复检）、判定结果卡（空态/检测中/五分支结果 + 三项 checks + 建议按钮 connect/reconnect/retry/guide1/disconnect，`judge()` 文案照搬演示稿）、准备进度卡（PrepRingView 环形进度 7 步，isDone 映射真实状态：1=SSID 在名单、2=定位权限、3=无障碍已连、4=悬浮窗权限、5=setup_done、6=自动模式、7=上次判定 active）、自动模式开关卡、校园网名单 chips/编辑卡。
  - 引导：7 步 stepper（可点跳）+ 步卡（icon/STEP xx/07/标题/待完成-已完成 pill/why/tip/状态行/动作按钮跳真实系统设置），步 5 为琥珀向导卡（4 步操作 + 7 项参数表 + 复制/打开/我已按上表设好，复用 `USQUE_PARAMS` 与 `Prefs.setupDone`）；上一步/下一步（下一步自动标记第 5/6 步）；底部维护入口（电池白名单/系统 VPN 设置/重开向导）。
  - 日志：LogBuf 解析行（时间 + 级别 pill [信息/完成/警告/错误，关键词分类] + 消息）+ 条数 + 复制按钮 + 服务运行中圆点。
  - 构建：`build.ps1` 通过，产物 121,177 B（新图标 + 新 UI）；`adb install -r` 成功（未清无障碍）。总览页截图核对通过（`../_shot_newui_home2.png`）：Hero 渐变/三指标（CAUC-DORM · 有 · 已连接）/主按钮渐变/空态卡/准备 5/7（下一步：开启无障碍自动点击）/自动模式开，与演示稿一致。引导/日志页截图因 MIUI 拒绝 adb 模拟点击（`input tap` SecurityException，需开发者选项开启「USB 调试（安全设置）」）暂未截取，代码路径与总览页共用渲染管线。
  - 教训：PowerShell `Set-Content -Encoding UTF8` 写文件带 BOM 会让 javac 报「非法字符 \ufeff」——改用 `[IO.File]::WriteAllText` 无 BOM UTF8；另外垂直 LinearLayout 中 `WRAP_CONTENT + weight=1f` 会把子项拉伸占满剩余高度（首轮 Hero 卡被撑爆），垂直容器 weight 一律 0。
- 2026-12-22 03:35 ~ 04:00 UI 精修与截图闭环（用户指令「做到和那个html一模一样」）：
  - 尺寸根因：用户反馈「大小完全不对」——MainActivity 全部文字用 `setTextSize(COMPLEX_UNIT_SP)`，会被 MIUI 系统字体缩放（fontScale）放大；而演示稿 CSS px 不受任何系统缩放。核实演示稿手机壳 `.phone` 宽 413px 含 10px padding → 屏幕内容 393px，与真机逻辑宽（1080px / density 2.75 = 393dp）**1px = 1dp 严格对应**。修复：5 处 `setTextSize` 全部改 `COMPLEX_UNIT_DIP`，字号按 CSS 全表校准（hero h2 25、page-head h1 23、btn-check 15、btn-ghost 12.6、hero-pill 11.5、hero-metrics 12.8/10.3、result-title 18、result-desc 12.6、prep/row-copy 13.6/11.5、g-count 24/10.6、.tab 10.4、log 10.4/11.4、step-eyebrow 10、step-state 10.6、chip 12、more-card 12 等，共 34 处）。
  - 其他修复：① `launchMode=singleTop` 下重复 `am start` 走 `onNewIntent`，补读 `cf_tab` extra 切页（绕开 MIUI 禁 adb 点击的截图通道）；② 根布局加状态栏/导航栏 insets padding（`status_bar_height`/`navigation_bar_height`），header 不再压进系统状态栏；③ tabbar 文字与图标水平错位（显式 `LinearLayout.LayoutParams + gravity CENTER_HORIZONTAL` 修复）；④ 日志行时间列宽 0（`mpMargins(0,…)` 无 weight → 文字被压没，改 `WRAP_CONTENT`）；⑤ 步 3 isDone 改 `a11yEnabled()`（读 `ENABLED_ACCESSIBILITY_SERVICES` 含本包名；原 `AutoClickService.connected` 是事件级标志，锁屏后误报未完成）；⑥ prep 副标题单行省略；⑦ 日志渲染剥离「ok：/警告：」级别前缀字样。
  - 期间发现无障碍服务 `cn.campusfree.app` 被 MIUI 收回（`enabled_accessibility_services` 仅剩 `cn.campusfree.newui`），`settings put secure` 因 WRITE_SECURE_SETTINGS 被拒 → 步 3 显示数字、准备 5/7 是**真实状态**；用户在系统设置重开无障碍后 UI 自动亮起。
  - v6 验收截图：总览 `../_shot_v6_home.png`（Hero 25/12.2 + 三指标 + 双按钮 15/12.6 + 空态卡 18/12.6 + prep 13.6/11.5 单行省略 + 自动模式 13.6/11.5 + tabbar 10.4，与演示稿比例一致）、引导 `../_shot_v5_guide.png`（page-head 23/12.2、g-count 24/10.6、7 步 stepper、步卡 eyebrow/标题/why/状态行、导航按钮、维护入口）。日志页 `../_shot_v4_logs.png`（时间列等宽 + 级别 pill + 复制）。最终产物 121,9xx B，`adb install -r` 成功。

## 新版（newapp / WebView 界面）2026-12-22 12:00 ~ 12:12 收尾

- 对象：`newapp/`（包名 `cn.campusfree.newui`，v2.0，与旧版并存）。前端 `assets/www/{index.html,style.css,app.js}`，后端 `java/cn/campusfree/newui/*`（`CF` JS 桥 + `WatchService` / `AutoClickService` / `NetState` / `Prefs` / `LogBuf` / `BootReceiver`）。详见 `newapp/README.md`。
- 修复：
  1. **图标全空白**：`index.html` / `app.js` 引用了 24 个 `<use href="#i-*">`，但页面从未定义对应 `<symbol>`（只在预览稿里）→ 把 24 个 symbol 内联进 `index.html`。
  2. `Bridge.state().a11y` 由事件级 `AutoClickService.connected` 改为优先读 `ENABLED_ACCESSIBILITY_SERVICES`（与旧版一致，避免延迟绑定/锁屏后误报未开启）。
  3. 检测超时对齐：Java connect/read 8s+8s（> 前端 12s 兜底）→ 5s+5s；前端兜底 12s → 15s。
  4. 定位开关判断 Android 9+ 改用 `LocationManager.isLocationEnabled()`；日志页 meta / 自动模式副标题按 `auto && watching` 真实状态显示（运行中/启动中/未运行）。
  5. `WatchService.onDestroy` 清理延迟回调；WebView 销毁与异步回调加保护；新增 `cf_tab`（0/1/2 切页，供 adb 验证）与 `cf_debug`（显式 adb 传参才开 WebView 调试，正常启动复位关闭）。
  6. 第 4 步提示文案删除“可用 adb 一步到位：appops set … 10023 allow”（对手机用户不可执行），只保留「应用信息 → 权限 → 后台弹出界面」路径；预览稿同步修改。
- 验证：
  - `python newapp/tools/verify-contract.py`：全部 PASS（9 个 JS→原生方法、8 个原生 action、5 个建议动作、13 个 state 字段、24 个图标 symbol、超时 5s+5s<15s）。
  - `node newapp/tools/verify-ui.mjs`：27 项 PASS、0 运行时异常（图标解析+绘制、7 步引导/向导、5 种判定分支、隧道建立自动复检、名单编辑、日志/复制、维护入口、`__cfTab`、360px 无横向溢出），截图 `newapp/tools/shots/01..07_*.png`。
  - 真机（Xiaomi 14 Pro Max，CAUC-DORM，usque 隧道在线）`verify-device.mjs`：真实桥状态 `ssid=CAUC-DORM ipv6=true vpn=true auto=true watching=true a11y=true overlay=false setupDone=true`；实际点击检测 → trace `warp=on · 2a09:bac5:1f49:372d::57f:5f（LAX）`（出口 IPv6 每次连接会变） → 「免流已生效」并写入 `自检开始/自检结果` 日志；引导 7 步状态与真实权限一致；装机后无障碍保持、`WatchService` 前台运行、无 WebView 调试 socket 残留（`device_home/guide/logs/real_check2/final_home.png`）。
  - 产物：`newapp/CampusFree-newui-v2.0.apk` 78,644 B（SHA256 `4d63d687064c80019447e52a…`），已 `adb install -r` 装机；`dist/` 已同步 `CampusFree-newui-v2.0.apk` 与最新 `CampusFree-v1.0.apk`（121,177 B，SHA256 `e07337cb572569cad718…`）。
- 遗留：真机 `overlay=false`（`cn.campusfree.newui` 未授“显示在其他应用上层”），属真实权限状态，界面按 5/7 如实显示；旧版 `app/` 本轮未改动。

### 2026-12-22 13:05 界面与文案精简（13 项，用户选定 O1/O2/O3/G1/G2/G3/W2/L1/L2/N2/N4/N5/D4）

- 总览：删除「尚未检测」空态卡（O1）；自动模式副标题改「已开启 · 自动连接服务运行中 / 启动中… / 已关闭 · 需手动连接 usque」（O2）；名单副标题改「仅名单内且 IPv6 可用的校园网会触发自动连接」（O3）。
- 引导：步骤 2/3/4 的 why/tip 重写（G1/G2/G3/N5，删去 adb 相关）；第 5 步向导参数表 7 行 → 3 行（端点选择/端点 IPv6/端点 IP 偏好）+ 一行「其余保持默认：端点 IPv4 162.159.198.2 · 端口 443 · SNI speed.cloudflare.com · 传输协议 自动」（W2），剪贴板仍复制完整 7 项；第 7 步底部按钮改「返回总览」且仅切回总览，不自动触发检测（D4）。
- 判定：unknown（IPv6 在名单内但 trace 失败）去掉 `retry` 建议按钮及分发分支（D4）。
- 日志：删除页头副标题（L1）；meta 文案统一「服务运行中 / 服务启动中 / 服务未运行」（L2）。
- 原生：`wizardCopyParams` toast 改「已复制 usque 参数」（N2）；`WatchService` 初始通知改「自动连接服务运行中：连上校园网后自动开启隧道」（N4）。
- 验证：`verify-ui.mjs` 28 项 PASS、0 运行时异常；`verify-contract.py` ALL PASS；APK 内 `assets/www/{app.js,index.html}` 与源码 SHA256 一致；真机（Xiaomi 14 Pro Max，CAUC-DORM）`verify-device.mjs` 实跑两轮：轮 1 隧道断开 →「免流未生效」+ connect 建议；轮 2 隧道在线但 trace DNS 解析失败 →「无法判定」且 advBtn=null（D4 生效）；步骤 2/3/4/7 新文案、步骤 7「返回总览」仅切页、日志 meta「服务运行中」、图标 24 symbol 无未解析引用均通过。真机 `setup_done=true`，W2 的 3 行渲染由 headless 回归 04.wizardStep 验证。验证后 `cf_debug=false` 复位、devtools socket 为 0、无障碍保持。
- 产物：`newapp/CampusFree-newui-v2.0.apk` 78,644 B（SHA256 `f0b5994302a7618dfbdf1f17e31c0fd762bd6a5db32b4bf2bd696f934df0a691`），已 `adb install -r` 装机并同步 `dist/`。未选中项（W1/W3、L3、N1/N3、G4–G6、D1–D3/D5–D11 等）保持原样。

### 2026-12-22 13:53 无障碍失效防护（B 项）

- 根因（真机日志）：HyperOS 4 最近任务上滑清理 = `SwipeUpClean` force-stop（13:28:37 `ProcessSceneCleaner: SwipeUpClean: force-stop pkgName=cn.campusfree.newui` → `Force stopping …`），系统随即清空 `accessibility_enabled` 与 `enabled_accessibility_services`；应用信息里「结束运行/强行停止」同理。普通应用无 `WRITE_SECURE_SETTINGS`，不能自动重开开关。
- 改动：`app.js` 步骤 3 tip 增加「也勿在最近任务里上滑划掉本应用（都会清空无障碍）」；`flags` 增 `a11yBound`，步骤 3 状态三态（未开启 / 已开启 · 等待系统绑定 / 已开启 · 自动点击就绪）；`MainActivity.a11yEnabled()` 改为读 `ACCESSIBILITY_ENABLED == 1` 并用 `ComponentName.unflattenFromString` 精确匹配本服务（兼容系统写入的 `cn.campusfree.newui/.AutoClickService` 短格式）；`Bridge.state()` 增 `a11yBound`（`AutoClickService.connected`）；`onResume`/`onPause` 注册/注销 `AccessibilityStateChangeListener`，总开关变化立即 `syncUi()`。
- 验证：`verify-ui.mjs` 29 项 PASS（新增 `02c.a11yBoundState`）、`verify-contract.py` ALL PASS（新增总开关/精确匹配/`a11yBound` 三项检查）；真机装机后 `CF.state()` 返回 `a11y=true, a11yBound=true`，引导第 3 步状态行「无障碍服务：已开启 · 自动点击就绪」，tip 为新文案，页面无 adb/appops；`settings` 为 `1` / `cn.campusfree.newui/.AutoClickService`，`dumpsys accessibility` 显示本服务已绑定。验证后 `cf_debug=false` 复位、devtools socket 0。本轮真机检测时 Wi-Fi 已断开（`ssid=""`），判定为「免流未生效」+「查看第 1 步引导」，属真实环境。
- 产物：`newapp/CampusFree-newui-v2.0.apk` 82,740 B（SHA256 `64712ea6179b710002e3fc2c283654aaae68215236278f9fa5ca9fd9b589bec9`），已 `adb install -r` 装机并同步 `dist/`。

### 2026-12-22 16:20 应用图标改版（Android 自适应图标）

- 需求：用户要求「手机上换个 Logo，好看一点的」。远程生图连接未接入，改用本地矢量绘制；三套方向预览在 `preview/logo-options.html`（电光轨道［推荐］/ 自由之环 / 双面电光），落地「电光轨道」。
- 图形：108dp 画布 / viewport 108，主体落在中央 66dp 安全区。背景 = 深蓝 `#0A2264` → 电光蓝 `#1557F0` → 电青 `#0FB6DC` 对角渐变 + 左上径向柔光（`#6B9BDCFF`→透明）；前景 = 白色圆角闪电（约 39×53 居中）+ 开口轨道弧（圆心 54,54，r=31，stroke 2.3，圆头，缺口朝右上约 60°）+ 缺口处在线光点（r=2.7）。
- 工程（`app/` 旧版与 `newapp/` 新版同步改动）：
  - 新增 `res/drawable/ic_launcher_bg.xml`（vector + `<aapt:attr>` 内联 linear/radial 渐变）、`res/drawable/ic_launcher_fg.xml`（弧 + 光点 + 闪电，透明底）。
  - 新增 `res/mipmap-anydpi-v26/ic_launcher.xml` 与 `ic_launcher_round.xml`：`<adaptive-icon>` 的 background / foreground / monochrome（复用前景层）。
  - 删除旧 `res/drawable/ic_launcher.xml`；Manifest 改 `android:icon="@mipmap/ic_launcher"` + `android:roundIcon="@mipmap/ic_launcher_round"`。
  - `res/drawable/ic_notify.xml` 换成同一闪电轮廓（group `scale 0.42` + `translate -10.68`，24dp 内居中）。
- 构建与校验：两包 `build.ps1` 均通过；`CampusFree-v1.0.apk` 125,687 B（SHA256 `eb3bd096ff1c5659bfc1943d478f972a2c0e14c893e4de51…`）、`newapp/CampusFree-newui-v2.0.apk` 87,250 B（SHA256 `b05d64029c8ea03b797d3ce65dec7c5872670859e21a7d3e…`），已同步 `dist/`。`aapt2 dump badging` 两包均 `application-icon-160: res/mipmap-anydpi-v26/ic_launcher.xml`；`dump xmltree` 确认 `<adaptive-icon>` 三层与渐变子资源（`$ic_launcher_bg__0/1`）、前景弧与闪电 path 已编译入包。
- 装机：16:21 两台包 `adb install -r` 成功（保留数据/无障碍）。装机后首张桌面截图（`../_shot_icon_home.png`）仍显示旧缓存图标（MIUI 桌面缓存未即时刷新）；`am force-stop com.miui.home` 重启桌面后前台被系统切回 bilibili，未再截到桌面，新图标真机外观待用户回桌面确认。
- 未做：真机新图标截图核对；若用户改选「自由之环」或「双面电光」，按同一 `ic_launcher_bg/fg` 结构替换即可。

### 2026-12-23 校园网 Wi-Fi 名单支持多条目管理

- 需求：名单支持新增 / 删除 / 保存多个校园网 Wi-Fi 名称，避免重复或空名称，连接任一已添加 WiFi 时正确应用免流判断，界面与交互尽量保持原样。
- 新版 v2.0（`newapp/`）：`Prefs` 新增 `normalizeSsids`（trim、去空、忽略大小写去重）与 `parseSsidsText`（JSON 数组优先，兼容旧逗号分隔文本），`saveSsids` 写 JSON 数组到原 `ssids` 键；新增 `matches(list, ssid)`，`NetState.onCampus` 统一调用；`Bridge.saveSsids` 接收 JSON、拒绝空名单、立即触发 `WatchService` 重评估。前端 `index.html` 名单编辑区改为「条目列表（每条带删除）+ 输入框与添加 + 保存」，`app.js` 新增 `addSsid/removeSsid/renderEditList` 与 `sameSsid/inList/dedupeList`，`judge()`、`isDone`、chips、引导步状态均改为忽略大小写匹配任一已添加 SSID；`style.css` 补充编辑区样式。
- 旧版 v1.0（`app/`）：`Prefs/NetState` 同步规范化与匹配口径；`MainActivity` 编辑态改为逐条列表（删除）+ 输入框与「添加」+ 保存/取消，保存逻辑同新版。
- 验证：`verify-ui.mjs` 36 项 PASS、0 运行时异常（新增 7 项覆盖编辑态/空名/添加删除/重复/JSON 保存/多 SSID 命中/大小写/全删拦截；截图 `newapp/tools/shots/01b_home_editlist.png`）；`verify-contract.py` ALL PASS（新增 7 项多名单契约）；`newapp/build.ps1` 与 `build.ps1` 构建通过。产物：`dist/CampusFree-newui-v2.0.apk` 87,250 B（SHA256 `77755378202bab236050b44c5e2c743acea5a2030a60f4765a9944662c763b7b`）、`dist/CampusFree-v1.0.apk` 129,783 B（SHA256 `102c0c461b06668fa1ea1d6a5fa53d29d281bc00d702eaaa41f188690b84cb87`）。

### 2026-12-23 旧版 v1.0 移除与真机更新

- 按用户要求删除旧版：`app/` 源码、旧构建脚本 `build.ps1`、旧构建目录 `build/`、`dist/CampusFree-v1.0.apk(.idsig)`，以及根目录旧构建残留 `build/`、`CampusFree-v1.0.apk(.idsig)`；根 README、手机端 README、`AI_PROMPT.md`、`newapp/README.md` 同步去掉旧版条目，仅保留 v2.0（`cn.campusfree.newui`）。
- 手机端：卸载旧包 `cn.campusfree.app`，`adb install -r` 覆盖更新 `dist/CampusFree-newui-v2.0.apk`（保留应用数据）。
- 装机后实测发现用户名单存的是输入法长横线（`CAUC–DORM` / `CAUC–WIFI`，U+2013），与实际 SSID `CAUC-DORM`（ASCII `-`）不匹配导致判「不构成免流」→ 前后端新增 `foldSsid` 连字符变体折叠，重新构建（SHA256 `77755378…`）并再次 `adb install -r`；真机日志 `campus=true`，名单 chips 命中。注意：MIUI 上覆盖安装后无障碍服务被系统清空（`accessibility_enabled=0`），需用户到 系统设置 → 无障碍 重新开启。

### 2026-12-23 15:30 usque 故障修复 + 「修复 usque」按钮（v2.0 重装）

- 故障定位：小米 23116PN5BC / Android 17 连 CAUC-DORM 后被系统判为 captive portal（`currentCaptivePortalDetected`），默认网络落到移动数据；门户 `chkstatus` 显示账号在线但 `v6ip="::"`（只授权 IPv4），而 usque 端点为仅 IPv6 `2606:4700:104::2` → 报「HTTP/3 与 HTTP/2 均连接失败」；此前 ping6 通是走了移动数据 IPv6 的假阳性。
- 修复操作（手机 shell）：`curl --interface wlan0` 访问门户（默认路由在移动数据时普通 curl 超时）；`svc wifi disable/enable` 重连后 Wi-Fi 变 IS_VALIDATED 成为默认网络；门户 `GET http://192.168.100.142/drcom/login?...DDDDD/upass...&v6ip=<本机 IPv6>&wlan_user_ipv6=<本机 IPv6>`（IPv6 由 `http://[2001:da8:a012:ff10::e]/drcom/getipv6` 取得；注销 `GET /drcom/logout`），重新登录后门户 `v6ip` 绑定手机 IPv6，ping6 端点恢复。
- 新功能：总览页新增「修复 usque」按钮（`#btnRepair`）；原生 `doRepair` 诊断链路（安装 → 已连 → 无障碍 → 校园网环境 → 绑定 Wi-Fi 探测 IPv6 端点 → 自动开自动模式 → 重启拉起 usque → 等隧道 ≤12s → 回调解锁），不通时自动打开门户 `http://192.168.100.200/` 引导重新认证；`judge()` 的无法判定建议按钮改为「修复 usque」；新增 `openPortal` action、`KILL_BACKGROUND_PROCESSES` 权限、`CF.repairUsque` 桥方法、`window.__cfRepair` 回调。
- 验证：`verify-contract.py` ALL PASS（新增 8 项）；`verify-ui.mjs` 全 PASS（新增 25b/25c/25c2/25d/25e，更新 19.unknown）；真机截图确认按钮显示正常。
- 产物：`dist/CampusFree-newui-v2.0.apk` 95,442 B（SHA256 `1f4d778d92e5c3ae1ae929e9f78f52ea9081ff7837dcb5342cbd1ed5c9238115`），已 `adb install -r` 装机（数据保留）。
- 待办：覆盖安装后 MIUI 清空无障碍服务，需用户在 系统设置 → 无障碍 重新开启「校园网免流新版 · 自动连接」，再点「修复 usque」验证一键连接；或打开 usque 手动点「连接」。

### 2026-12-24 CAUC-WIFI usque「HTTP/3 与 HTTP/2 均连接失败」诊断与修复重构

- **诊断包取证**（手机 `/sdcard/Download/usque-diagnostics*.zip` 拉到 PC `D:/CampusFreeDiag_20261224`）：`connection-timeline.json` 显示 H3 与 H2 均只尝试 `address_family: ipv6`（`ip_policy=ipv6Only`），H3 `socket_connected` 4ms（UDP connect 仅本地建链不代表可达）后 8s `H3_HANDSHAKE_TIMEOUT`，H2 在 8s 时 `H2_TCP_CONNECT_FAILED`（TCP 443 连接超时）→ `ALL_TRANSPORTS_FAILED`。`platform-health.json` 中 `vpn_service_state="running"` 与 `native_runtime_state="stopped"`、`tun_fd_valid=false` 并存，证明 usque 前台 VPN 服务存活 ≠ 隧道工作正常。
- **真机根因复测**：当时门户根页 `http://192.168.100.200/` 显示 `<title>注销页</title>`（IPv4 已登录 `uid='240340038'`），但 `v46m=0; v4ip='10.11.135.70'; v6ip='::'` —— IPv6 未绑定进会话；绑定 `wlan0` 对 `[2606:4700:104::2]:443` TCP connect 5s 超时、直连 `https://www.cloudflare.com/cdn-cgi/trace` 失败。注意 IPv6 隐私临时地址会随 Wi-Fi 漫游/RA 轮换（实测十余分钟内从 `…:88f:…` 变为 `…:455:2f89:290a:5`），绑定一次后地址变了就会失效。
- **免密联动认证验证**：对 `http://192.168.100.200/1.htm?mv6=2001:da8:a012:389:455:2f89:290a:5&url=` 发起绑定（curl `--interface wlan0`），门户 `.200` 立即变为 `v46m=4; v6ip='2001:da8:a012:389:455:2f89:290a:5'`，TCP 443 在 **0.096s** 连通（curl 裸 IP TLS 返回码 60 为证书域名校验问题，TCP/TLS 握手均已通）。注意门户状态以 `.200` 为准，`192.168.100.142` 根页会返回旧视图 `v6ip='::'`。另 `http://[2001:da8:a012:ff10::e]/drcom/getipv6` 实测返回 400 URL not found，故改用 `LinkProperties` 枚举本机全局 IPv6 并逐一绑定+443 复测。
- **原「修复 usque」四个缺陷与修复**：
  1) `vpnActive` 为真直接报「无需修复」且重连等待只看 `vpnActive`（实测手机曾 `tun0` 存在、`VPN CONNECTED` 但 trace `warp=off` / `ip=221.238.4.143`）→ 改为必须用 `fetchTraceJson` 验证 `warp=on`；假隧道通过 `AutoClickService` 受控窗口点「断开」后再点「连接/重试」。
  2) SSID 不在名单硬中止修复 → 改为标 `warn` 照常修复；报告卡提供一键「把当前 SSID 加入名单」（`CF.saveSsids`）。
  3) `AutoClickService` 被 `vpnActive` 与 `onCampus` 拦截，不点 usque 报错页的「重试」（词表本就有 `重试/Retry`）→ 新增 `repairUntil`（限时修复窗口）与 `disconnectRequestUntil`（受控断开窗口），窗口内忽略名单/vpnActive 拦截且仍只点精确白名单按钮，收尾恢复严格规则。
  4) IPv6 不通只打开 `192.168.100.200/`（已登录时显示注销页让用户无所适从）+ `killBackgroundProcesses` 杀不掉前台 `:vpn` 服务 → 改为 `wifi Network.openConnection` 发请求自动做免密 `1.htm?mv6=` 联动绑定（账号未登录才回退打开登录页），无障碍不开启也不阻断纯 IPv6 修复。
- **前端与测试**：新增 `#repairWrap` 常驻修复报告卡（逐步骤 `ok/warn/fail` 明细）；`judge()` 对「无法判定（有 IPv6）」及「VPN 在但 `warp=off`」建议统一指向 `repair`；前端修复超时调至 75s。`verify-contract.py` 新增/更新契约 ALL PASS；`verify-ui.mjs` 全 PASS（更新 19/25c/25d/25e，新增 25f 非名单 SSID 加入名单用例）。
- **真机测试反馈后的二次补丁**（均已编入最终包）：
  - 修复在最开头增加**健康隧道优先确认**：`NetState.vpnActive(this)` 且 `fetchTraceJson(2500, 3000)` 返回 `warp=on` 时直接报「WARP 隧道 ok · 当前免流正常，无需重启」并返回，不再继续做底层 Wi-Fi socket 绑定探测。
  - 原因：实测 usque VPN 运行期间，本应用（非 VPN 自身 UID）调用 `wifi.bindSocket(s)` 与 `wifi Network.openConnection` 会被 VPN 路由策略瞬间拒绝（抛异常），首版曾因此在隧道健康时误报「IPv6 探测失败」并把请求失败（`html == null`）当成「门户未登录」去打开登录页。现已区分 `html == null`（网络请求失败，报 `lastHttpErr`）与 HTML 非登录状态（未登录）。
  - `probeUsqueV6` 在 Wi-Fi 绑定失败时回退普通 `Socket` 直连重试；`httpGetOnNetwork` 经 `openConnSafe` 回退默认 `URL.openConnection()`（usque tun 路由对 `192.168.0.0/16` 为直连）；`lastProbeErr`/`lastHttpErr` 记录真实异常并写入步骤文本与 `LogBuf`。
- 最终产物：`dist/CampusFree-newui-v2.0.apk` 与 `newapp/CampusFree-newui-v2.0.apk`（107,730 B，SHA256 `52ad97f494795d243363ebd8e50dcae1a6bcf702af2b3ba5de9037f3b723d7c3`）。构建注意：需复制到纯英文临时目录（`D:\cf_build_tmp`）构建后拷回，避免 PowerShell 中文脚本路径 GBK 错码与 aapt2 非 ASCII 路径失败。
- **装机脚本与 HyperOS 限制**（`D:\Install-CampusFree-Fix.cmd` / `.ps1`）：
  - 初版脚本执行 `settings put secure accessibility_enabled 1` 抛 `SecurityException: WRITE_SECURE_SETTINGS`，且仅凭服务在列表里就打印绿色「无障碍已恢复」。实测 `pm grant ... WRITE_SECURE_SETTINGS` 同样报 `GRANT_RUNTIME_PERMISSIONS` 拒绝（需用户在开发者选项开启「USB 调试（安全设置）」），ADB shell 无法写 `secure` 表，也无法 `input tap`（无 `INJECT_EVENTS`）。
  - HyperOS 对覆盖安装或 `am force-stop cn.campusfree.newui` 可能清空本应用无障碍授权（`accessibility_enabled=0`、`enabled_accessibility_services` 不含本服务），只能由用户在「设置 → 无障碍」手动开启（含 5 秒风险确认倒计时）。**切勿为调试对本应用执行 `am force-stop`**（force-stop usque 不影响本应用无障碍）。
  - 脚本已移除全部 `settings put secure` 命令，改为同时校验 `accessibility_enabled=1` 且 `enabled_accessibility_services` 包含本服务：满足才打印绿色成功；否则打印黄色提示并自动打开无障碍设置页引导手动开启。
- **真机验证结论**：
  - 测试 A（健康隧道点击修复）：报告卡绿色「已修复 · 当前隧道已正常工作（warp=on）」，输出 `隧道出口已实测 warp=on（出口 104.28.240.136），当前免流正常，无需重启`，结果卡「免流已生效」，截图 `D:\CampusFreeDiag_20261224\phone_repair_testA.png`。
  - 最终版安装后实测 `adb install -r` 返回 `Success` 且**未清空无障碍**（`accessibility_enabled=1`、`dumpsys accessibility` 显示 `Bound services` 含本服务）。
  - 最终版修复按钮实测：杀掉 usque 后系统很快以 `io.github.georgexie2333.usque.CONTROL` 自动重拉 `:vpn` 并自恢复 `warp=on`（未靠 CampusFree 介入即自愈），此时点「修复 usque」走健康隧道确认分支，报告卡「已修复」、结果卡「免流已生效」（`warp=on · 出口 104.28.240.135`）。

### 2026-12-24 18:42–18:54 第三次修复失败根因与「先断假 VPN 再修 IPv6」定案

- **现场取证**（用户反馈「手机修复又失败了」）：18:37–18:39 Wi-Fi 在 `CAUC-DORM` ↔ `CAUC-WIFI` 间切换，IPv4 由 `10.11.135.70` 变为 `10.11.22.148`、IPv6 临时地址轮换。残留 `tun0` 接口存在但出口 `warp=不可达`。连续三次点修复均在「门户 IPv6 绑定」步骤报 fail。
- **真正根因（日志铁证）**：旧流程顺序错误——在**死隧道 `tun0` 还没断开**时就去测 IPv6 443 和做门户 `mv6=` 绑定：
  - Android 路由表 `table 1055` 中 IPv6 `default dev tun0`。App 探测 socket 的本地源地址被内核选成了 `tun0` 的地址 `2606:4700:110:8677:...`（报错原文 `failed to connect to /2606:4700:104::2 ... from /2606:4700:110:8677:...`），包被送进死隧道内部，永远超时。
  - 直连回退 socket 与 HTTP 默认连接回退在 VPN 仍在时同样走 `tun0`；候选 IPv6 列表也拿到了 `2606:4700:110:...`（WARP 隧道内部地址），把它通过 `1.htm?mv6=` 写进了门户会话的 `v6ip`（portal 里被写成 `v6ip='2606:4700:110:...'`），物理 Wi-Fi 的真实地址 `2001:da8:a012:389:4c85:...` 根本没被有效利用。
  - 与此同时 shell 执行 `curl -6 --interface wlan0 https://[2606:4700:104::2]/` **0.11s 即连通（exit=60 仅裸 IP TLS 域名校验问题）**，证明物理 Wi-Fi 的 IPv6 出口本身一直是通的，唯一障碍是残留死 `tun0`！
  - 另有两个并发干扰：`Prefs.auto=true` 时 `WatchService` 在 12s 轮询里会自动拉起 usque 抢跑；`AutoClickService` 在受控断开窗口内找不到「断开」按钮时会落入 `CONNECT_WORDS` 分支误点「连接」把隧道又拉起来。
- **修复内容**：
  1) `doRepair` 把「断开非健康 VPN（tun0 在但 warp!=on）」**前置到第一次 `probeUsqueV6` 之前**：设 `disconnectRequestUntil` 由无障碍只点「断开」，最多等约 14s 确认 `vpnActive=false`（tun0 消失）后再测 IPv6 与绑门户；14s 仍未断开则切回本应用显示报告卡，明确指引用户去 usque 手动点一次「断开」，不再带着坏隧道硬修。
  2) `probeUsqueV6` 直连回退与 `openConnSafe` 默认连接回退均改为**仅在 `!vpnActive` 时执行**（VPN 存在时不回退到默认路由）。
  3) `wifiGlobalIpv6Candidates` 双重来源（`LinkProperties` 接口名须为 `wlan*` 或 null，另加 `NetworkInterface` 遍历 `wlan*` 网卡地址），明确排除 `fe80:` 与 Cloudflare/WARP `2606:4700:` 前缀；门户返回 `nowV6` 若仍以 `2606:4700:` 开头也判无效。
  4) `WatchService` 新增 `pausedForRepairUntil`，`doRepair` 开始与 `finally` 设置/清零，修复期间后台服务不抢跑拉起 usque（结束后自动恢复）。
  5) `AutoClickService` 在 `disconnectRequestUntil` 有效窗口内**只匹配 `DISCONNECT_WORDS`**，找不到「断开」按钮时只记诊断日志并 return，绝不点「连接/重试」。
  6) `verify-contract.py` 新增 5 项针对上述顺序/过滤/防抢跑的契约断言（全 PASS），`verify-ui.mjs` 全 PASS。
- **构建与真机验证**：新 APK 111,826 B，SHA256 `d74c48d7d8e34616b0baeb3d7d2db59a96f150cd9c36ae1f7cff54247fae33f2`，同步 `dist/` 与 `newapp/`。`adb install -r` 成功且**未清无障碍**。在真实「tun0 存在但 warp 不可达」故障状态下点击修复：12.5s 时 `tun0` 消失、纯 Wi-Fi 下 IPv6 443 探测立即变可达、22.5s 隧道重建、25.0s 报告卡全绿「已修复 · IPv6 出口与 WARP 隧道均已恢复（warp=on）」，结果卡「免流已生效（出口 104.28.240.135）」。截图 `D:\CampusFreeDiag_20261224\phone_repair_fixed.png`。测试后 `cf_debug=false` 复位、forward 已清理。

### 2026-12-27 手机版新增「防踢保活」（对齐电脑端保活工具）

- **需求**：把电脑版 `防踢保活工具`（防 Dr.COM 约 30 分钟无 IPv4 转发流量踢下线）移植到手机 App，而不是只做电脑版的看门狗脚本（Android 无 root 不能跑 SYSTEM 守护）。
- **机制对齐电脑端 `campus_keepalive.py`**：默认间隔 10 分钟（`INTERVAL_MS=600_000`，对应电脑端 `keepalive_config.json` 的 `interval_sec=600`）；校内免费目标 `202.113.32.6` / `202.113.32.50`；查询 `http://192.168.100.200/drcom/chkstatus`（必须带 `callback=cb`，裸路径返回 400 URL no found）解析 JSONP 判断 `result==1 && uid 非空`；首次离线间隔 2~2.5s 复查确认；掉线通知冷却 240s（持久化在 `Prefs` `ka_last_alert_ts`）。不存储账号密码，掉线发 `cf_keepalive` 渠道通知（id 2010），点击 `ACTION_VIEW` 打开门户登录页。
- **独立开关与常驻策略**：新增 `Prefs.keepalive`（默认 true）、Bridge `toggleKeepalive(boolean)` / `keepaliveNow()`，`state()` 输出 `kaOn/kaRunning/kaActive/kaLastTs/kaLastOk/kaMsg/kaPortal/kaNextInSec`。服务运行条件改为 `Prefs.auto || Prefs.keepalive`（关掉自动模式仍可保留防踢保活），`BootReceiver` 同条件开机自启。循环由独立 daemon 线程 + `synchronized(LOCK).wait()` + `generation` 代际控制，支持 `triggerNow()` 立即唤醒，`WatchService` 网络回调 `nudge()` 60s 节流。仅在名单内 SSID（`Prefs.matches`）工作，不要求 IPv6 默认路由；非名单 SSID 或热点立即休眠（SSID 读不到时仅在有教育网 IPv6 前缀时工作，防误连热点误发包）。
- **路由绕坑（真机实测铁证，后续维护必读）**：
  - 首版按常规思路 `wifi.bindSocket` + `bindProcessToNetwork(wifi)`：在 usque VPN 连接期间，真机（小米 23116PN5BC / HyperOS）`wifi.bindSocket` 全部抛 `SocketException: Binding socket to network 287 failed: EPERM (Operation not permitted)`，`bindProcessToNetwork(wifi)` 返回 `false`（不是抛异常）。这是 Android 防止普通 App 绕过 VPN 泄露真实 IP 的机制。
  - 此时 `ip rule` 只给少数被 VPN 排除/单独放行的 UID（`10129` GMS、`10327`、`10436`、`1010129` 等）高优先级查 `wlan0` 表（1023）的规则；本应用（uid 10172）未绑定 socket 命中 `13000 uidrange 0-99999 lookup 1150` 走 `tun0`（HTTP 源地址实测变成 `172.16.0.2`）。而访问 `192.168.100.200` 因 table 1150 的 `throw 192.168.0.0/16` 跳出后落到空表 97 会报 `SocketException`（后一次又因路由状态正常）。
  - **最终可行方案 `iface-tools`**：利用系统策略路由里**无 UID 限制**的 `oif` 规则（如 `17000: from all iif lo oif wlan0 lookup 1023`，实测 `ip route get 202.113.32.6 oif wlan0` → `dev wlan0 table 1023 src 10.11.22.148`），通过 `ProcessBuilder` 调用系统 `/system/bin/ping -I <iface>` 与 `/system/bin/curl --interface <iface>`（二进制内部 `SO_BINDTODEVICE`，不走 Java `bindSocket` 的 netd 检查），App `untrusted_app` 域实测允许执行。
  - 校内服务器禁 ping 不回 ICMP；`202.113.32.50:80` 从物理网卡直连 49ms 快速拒绝（http_code=000）；而 **`curl --interface wlan0 http://www.cauc.edu.cn/` 实测 `code=301`、握手 0.18s、下载 161B**（真实双向 TCP 流量）。故 `iface-tools` 每轮发 2 目标各 3 个 ICMP + 2 次官网 HTTP GET + curl 查 `chkstatus`；子进程输出重定向到 `cacheDir` 临时文件并 `waitFor(timeoutMs)` 超时强杀，杜绝管道挂死。Java 侧 `wifi-bind` / `proc-bind` 路径保留（无 VPN 或系统允许时优先用）。
- **前端**：总览页「自动模式」下新增「防踢保活」row-card（复用 `i-shield` symbol，`symbols` 仍为 24，不破坏图标契约断言），含 `#swKeepalive` 开关、`#btnKaNow`「立即保活」按钮与 `#kaSub` 状态文案（工作态显示上次保活时间与门户在线状态/下次倒计时，休眠态显示休眠说明）。`state.ka` 纳入轮询签名 `sig`。
- **验证与产物**：`verify-contract.py` 全 PASS（新增 8 项保活契约）；`verify-ui.mjs` 全 PASS（新增 25g–25j 覆盖初始开启/关闭开关禁用按钮/立即保活刷新/离开名单休眠文案与横向溢出）。APK 128,210 B，SHA256 `84aeda21b5b9cf89195e1a705c644f187df7610ff4c94681a5aac00cb079803d`，已同步 `newapp/` 与 `dist/` 并 `adb install -r` 装机（数据保留，`enabled_accessibility_services` 未被改动）。真机 logcat 实测：`防踢保活：发 0.5KB/收 0.3KB · 门户在线 · 用时 3730ms · 路由=iface-tools flow=23520005`（`flow` 未增长）；uiautomator 读取到 `#kaSub` 文本「已开启 · 上次 22:43 门户在线 · 10 分钟后再保活」。
