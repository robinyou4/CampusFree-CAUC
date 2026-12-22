# 校园网免流 · CampusFree

> 手机端校园网免流自动化助手：连上校园 Wi‑Fi 后自动建立只走校园 IPv6 的 WARP（MASQUE）隧道，把公网 IPv4 流量安全地放在隧道里走，不经过物理网卡的 IPv4 出口。

Android 原生应用（无 Gradle，`aapt2 → javac → d8 → apksigner` 直构），包含两代界面：

| 版本 | 包名 | 界面 | 安装包 | 源码 |
|---|---|---|---|---|
| **新版 v2.0（推荐）** | `cn.campusfree.newui` | WebView 三 Tab（总览 / 引导 / 日志） | [`dist/CampusFree-newui-v2.0.apk`](dist/CampusFree-newui-v2.0.apk) | [`newapp/`](newapp/) |
| 旧版 v1.0 | `cn.campusfree.app` | 原生 View 文本面板 | [`dist/CampusFree-v1.0.apk`](dist/CampusFree-v1.0.apk) | [`app/`](app/) |

两代包名独立，可并存安装。

## 功能

- **自动连接**：监听 Wi‑Fi 与网络状态；条件满足（校园 Wi‑Fi 名单 + IPv6 默认路由 + 隧道未连接）时自动拉起 [usque](https://github.com/georgexie2333/usque) 并点「连接」。
- **无障碍自动点击**：处理小米 HyperOS 的「启动应用」确认页、usque 的「连接」按钮、系统 VPN 授权「确定」。
- **状态判定**：同时满足「校园网环境 + WARP 隧道已连接 + Cloudflare trace 返回 `warp=on`」才判「免流已生效」，否则明确指出卡在哪一环（未生效 / 不构成免流 / 无法判定 / 状态不一致）。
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

> **IPv6 门户认证注意**：部分校园网门户（如 Dr.COM）把 IPv6 权限绑定在认证时设备的 IPv6 地址上；账号在别处重登或 IPv6 临时地址轮换后，会出现「`ip -6 route` 正常、网关能通，但公网 IPv6 全超时」，表现为 usque 连上却没流量、应用判「无法判定」。此时先在浏览器打开校园网门户**注销并重新登录**（或重连 Wi‑Fi 后重新认证），确认 `trace` 直连能返回 `ip=2001:da8:...`，再连 usque 即可。详见 [`docs/DEVLOG.md`](docs/DEVLOG.md)。

## 构建

依赖：Android SDK（`build-tools 35.0.0`、`platforms/android-35`）、JDK 17+、Python 3（新版打包用）。构建脚本默认 SDK 路径为 `D:\Android\Sdk`，按本机环境改脚本顶部 `$SDK` 即可。

```powershell
# 新版 v2.0 → newapp/CampusFree-newui-v2.0.apk
powershell -File newapp\build.ps1

# 旧版 v1.0 → CampusFree-v1.0.apk
powershell -File build.ps1
```

两个脚本都使用根目录的 `campusfree.keystore` 自签名（该文件不随仓库分发；缺失时脚本会尝试自动生成）。

## 目录结构

```
CampusFree/
├── dist/                         # 成品安装包（v1.0 / v2.0）
├── app/                          # 旧版 v1.0 源码（包名 cn.campusfree.app）
├── newapp/                       # 新版 v2.0 源码（包名 cn.campusfree.newui）
│   ├── assets/www/               #   WebView 界面：index.html + style.css + app.js
│   ├── java/cn/campusfree/newui/ #   MainActivity(Bridge) / WatchService / AutoClickService / NetState ...
│   ├── res/                      #   字符串、无障碍配置、图标
│   ├── tools/                    #   verify-contract.py / verify-ui.mjs / verify-device.mjs
│   └── README.md                 #   新版详细设计与改动记录
├── preview/                      # 界面改版交互预览稿 + 图标方案
├── docs/DEVLOG.md                # 完整开发 / 真机验证日志
├── build.ps1 / newapp/build.ps1  # 无 Gradle 构建脚本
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
