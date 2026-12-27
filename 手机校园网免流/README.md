# 校园网免流 · CampusFree

> 手机端校园网免流自动化助手：连上校园 Wi‑Fi 后自动建立只走校园 IPv6 的 WARP（MASQUE）隧道，把公网 IPv4 流量安全地放在隧道里走，不经过物理网卡的 IPv4 出口。

Android 原生应用（无 Gradle，`aapt2 → javac → d8 → apksigner` 直构）：

| 版本 | 包名 | 界面 | 安装包 | 源码 |
|---|---|---|---|---|
| **v2.0** | `cn.campusfree.newui` | WebView 三 Tab（总览 / 引导 / 日志） | [`dist/CampusFree-newui-v2.0.apk`](dist/CampusFree-newui-v2.0.apk) | [`newapp/`](newapp/) |

## 功能

- **自动连接**：监听 Wi‑Fi 与网络状态；条件满足（校园 Wi‑Fi 名单 + IPv6 默认路由 + 隧道未连接）时自动拉起 [usque](https://github.com/georgexie2333/usque) 并点「连接」。
- **无障碍自动点击**：处理小米 HyperOS 的「启动应用」确认页、usque 的「连接」按钮、系统 VPN 授权「确定」。
- **状态判定**：同时满足「校园网环境 + WARP 隧道已连接 + Cloudflare trace 返回 `warp=on`」才判「免流已生效」，否则明确指出卡在哪一环（未生效 / 不构成免流 / 无法判定 / 状态不一致）。
- **防踢保活（对齐电脑端）**：默认开启，每 10 分钟向校内免费目标发送几 KB 报文维持门户会话（解决约 30 分钟无 IPv4 转发流量被踢下线的问题），并检查门户在线状态、掉线冷却提醒；总览页有独立开关与「立即保活」按钮。
- **7 步上手引导**：Wi‑Fi → 定位 → 无障碍 → 后台弹出 → usque 参数向导 → 自动模式 → 检测确认。
- **可观测**：主界面实时状态、前台服务通知、应用内日志；`newapp/tools/` 提供契约核对、前端回归、真机 CDP 端到端验证脚本。

## 工作原理

```
校园 Wi‑Fi（有教育网 IPv6 前缀，默认路由可用）
        │  外层：IPv6 / 443
        ▼
   usque（MASQUE / WARP 客户端，端点仅 IPv6）
        │  虚拟网卡 tun0，接管 0.0.0.0/0 与 ::/0（内网段 throw 直连）
        ▼
  CampusFree WatchService：条件判断 → 自动拉起 / 保持隧道
  CampusFree AutoClickService：无障碍点击系统与 usque 弹窗
        ▼
 Cloudflare trace：warp=on → 判定「免流已生效」
```

只有「物理 Wi‑Fi 有 IPv6 默认路由 + SSID 在名单」时才会触发；没有 IPv6 的 Wi‑Fi 不会拉起隧道。usque 的端点/偏好由「首次使用设置向导」引导手动设置一遍（usque 为 release 版且数据私有，本应用无法代写其配置）。

## 安装与使用

1. 先安装 [usque](https://github.com/georgexie2333/usque)（Android arm64，v0.4.0），再安装本应用：下载 [`dist/CampusFree-newui-v2.0.apk`](dist/CampusFree-newui-v2.0.apk) 传到手机安装。
2. 首次打开按主界面的 **7 步引导** 逐项开启：
   - 位置信息权限与系统定位（读 Wi‑Fi 名称）
   - 无障碍服务「校园网免流 · 自动连接」
   - 「显示在其他应用上层」+ 小米「后台弹出界面」权限
   - usque 参数向导：端点选「自定义 / 手动输入」、IPv6 填 `2606:4700:104::2`、端口 `443`、SNI `speed.cloudflare.com`、端点 IP 偏好选「仅 IPv6」、传输「自动」；保存后断开再重连一次
   - 保持「自动模式」开启
   - 点击「检测免流状态」，看到「免流已生效」即完成
3. 之后每次连上校园 Wi‑Fi（并完成校园网认证），自动模式会接管后续连接。
4. 离开校园网时请在通知栏或 usque 内手动断开隧道，避免走移动数据流量。

## 防踢保活说明

校园网门户（Dr.COM）通常 **约 30 分钟没有 IPv4 用户平面转发流量就会自动踢下线**。电脑版用 `防踢保活工具/campus_keepalive.py` 后台解决，手机版内置了同一思路的 `KeepAlive`（随前台服务常驻，开机自启）：

- **触发条件**：仅在当前 Wi-Fi 名称在校园网名单内时工作（不强制要求 IPv6 默认路由）；切到手机热点等名单外 Wi-Fi 自动休眠，不对外发包。
- **保活动作**：默认每 10 分钟（`KeepAlive.INTERVAL_MS = 600_000`）向校内免费目标 `202.113.32.6` / `202.113.32.50` 发送少量 ICMP 报文，并对 `http://www.cauc.edu.cn/` 做真实 HTTP 请求（几 KB 量级；实测门户 `flow` 计费计数不增长，以学校账单为准）。
- **绕过 VPN 直连物理网卡**：免流隧道（usque）开启时，Android 会拒绝普通 App 用 `Network.bindSocket` / `bindProcessToNetwork` 绑定 Wi-Fi（真机报 `EPERM` / `false`）。此时 App 自动走 `iface-tools`：调用系统自带 `ping -I <iface>` 与 `curl --interface <iface>`（`SO_BINDTODEVICE` 命中系统策略路由中的物理接口规则），让保活报文**从物理 Wi-Fi IPv4 发出、不走 `tun0` 隧道**。无 VPN 时优先直接用 Java socket 绑定 Wi-Fi。
- **在线检查与掉线提醒**：每轮查询 `http://192.168.100.200/drcom/chkstatus`（需带 `callback=cb`），连续确认离线后按 **240 秒冷却**发一条通知，点按打开门户登录页。App **不存储账号密码**，不会后台自动填密码登录。
- **独立开关**：总览页「防踢保活」卡片开关独立于「自动模式」（关掉自动连接隧道仍可保留防踢保活；两者都关才会停掉前台常驻服务），旁边「立即保活」可手动立即跑一轮，运行日志里能看到每轮的收发字节数与路由方式（`wifi-bind` / `proc-bind` / `iface-tools` / `fallback`）。
- 后台保活依赖前台服务存活；建议把 App 加入电池优化白名单，且**不要点「强行停止」或从最近任务划掉 App**（小米 HyperOS 还会因此清空无障碍授权）。

> **IPv6 门户认证与 usque 报「HTTP/3、HTTP/2 均连接失败」**：Dr.COM 门户把 IPv6 权限绑在认证会话记录的 `v6ip` 上；当会话只认证了 IPv4（门户页 `v6ip='::'`）或手机 IPv6 隐私临时地址轮换后（`ip -6 route` 看似正常），公网 IPv6 的 TCP 443 与 QUIC/UDP 会被直接丢弃，usque 报 `H3_HANDSHAKE_TIMEOUT` + `H2_TCP_CONNECT_FAILED` → 「HTTP/3 与 HTTP/2 均连接失败」。
> 遇到此情况直接点主界面 **「修复 usque」**：应用会在 Wi-Fi 上探测 IPv6 端点 443，确认门户已登录后**自动免密执行 `1.htm?mv6=<本机IPv6>` 联动绑定**（不用输密码、不用跳浏览器），再自动重连 usque 并以 `trace` 返回 `warp=on` 验收。仅当门户账号本身未登录时才会打开登录页让你手动登录；当前 SSID 不在名单（如外部教学楼的 `CAUC-WIFI`）也不会阻断修复，修复报告卡可一键加入名单。详见 [`docs/DEVLOG.md`](docs/DEVLOG.md)。

## 构建

依赖：Android SDK（`build-tools 35.0.0`、`platforms/android-35`）、JDK 17+、Python 3（新版打包用）。构建脚本默认 SDK 路径为 `D:\Android\Sdk`，按本机环境改脚本顶部 `$SDK` 即可。

```powershell
# v2.0 → newapp/CampusFree-newui-v2.0.apk
powershell -File newapp\build.ps1
```

构建脚本使用 `手机校园网免流/campusfree.keystore` 自签名（该文件不随仓库分发，需自行放置同签名密钥）。

## 目录结构

```
CampusFree/
├── dist/                         # 成品安装包
├── newapp/                       # v2.0 源码（包名 cn.campusfree.newui）
│   ├── assets/www/               #   WebView 界面：index.html + style.css + app.js
│   ├── java/cn/campusfree/newui/ #   MainActivity(Bridge) / WatchService / KeepAlive / AutoClickService / NetState ...
│   ├── res/                      #   字符串、无障碍配置、图标
│   ├── tools/                    #   verify-contract.py / verify-ui.mjs / verify-device.mjs
│   ├── build.ps1                 #   无 Gradle 构建脚本
│   └── README.md                 #   详细设计与改动记录
├── preview/                      # 界面改版交互预览稿 + 图标方案
├── docs/DEVLOG.md                # 完整开发 / 真机验证日志
└── .gitignore
```

## 验证

```bash
python newapp/tools/verify-contract.py    # 前后端契约静态核对
node   newapp/tools/verify-ui.mjs         # headless Chrome 前端回归（桩替换 CF 桥）
# 真机端到端（需 adb 连接手机并开启 cf_debug）：
adb forward tcp:9223 localabstract:webview_devtools_remote_<pid>
CDP_PORT=9223 node newapp/tools/verify-device.mjs
```

## 已知限制

- 小米 HyperOS 上，强行停止应用或从最近任务上滑划掉会清空无障碍服务（系统行为），需要重新到 设置 → 无障碍 开启。
- 息屏 / 锁屏状态下的后台拉起会被系统拦截，自动开启需亮屏解锁后生效。
- 是否计费以学校网络账单为准；本工具只保证「公网 IPv4 不经过物理网卡、隧道外层只走校园 IPv6」。
- usque 是第三方项目，本仓库不包含其安装包与源码。

## 声明

本项目仅供已获授权的校园网用户在遵守学校网络使用规定的前提下学习与个人使用；请勿用于任何未授权网络或违反当地法律法规的用途。使用产生的网络费用与账号风险由使用者自行承担。

## 许可证

[MIT](LICENSE)
