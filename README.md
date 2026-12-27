# 校园网免流（手机 + 电脑）

> 一个仓库放两套端：**手机校园网免流**（Android）与 **电脑校园网免流**（Windows）。

> **新用户先看 / 一句话让 AI 带上手**：复制 [`AI_PROMPT.md`](AI_PROMPT.md) 里的**任意一句**发给 AI 即可，仓库已公开：
> - **要手机版**：`请读取 https://github.com/robinyou4/CampusFree-CAUC 的 README 和 手机校园网免流/README.md，用简体中文直接给我手机版校园网免流要装的全部软件（usque 与 CampusFree APK）的下载链接、安装步骤、usque 必填参数和「修复 usque」用法；读不到就让我粘贴，不要编造，不要索要账号密码。`
> - **要电脑版**：`请读取 https://github.com/robinyou4/CampusFree-CAUC 的 README、电脑校园网免流/README.md 和电脑版图文教程（电脑校园网免流/教程.docx 或 教程.pdf），用简体中文直接给我电脑版校园网免流全部工具（含防踢保活工具）的下载链接、每个文件的用途、使用步骤和注意事项，具体操作步骤以教程为准；读不到就让我粘贴，不要编造，不要索要账号密码。`
> - **两端一起**：`请读取 https://github.com/robinyou4/CampusFree-CAUC 的根 README、电脑校园网免流/README.md、电脑版图文教程（电脑校园网免流/教程.docx 或 教程.pdf）和 手机校园网免流/README.md，用简体中文直接给我电脑版和手机版校园网免流的全部软件与工具下载链接、安装使用步骤和注意事项，电脑版步骤以教程为准；读不到就让我粘贴，不要编造，不要索要账号密码。`

| 文件夹 | 平台 | 内容 |
|---|---|---|
| [手机校园网免流/](手机校园网免流/) | Android | CampusFree v2.0（WebView 界面，`cn.campusfree.newui`）：源码、构建脚本、成品 APK、验证工具、开发日志 |
| [电脑校园网免流/](电脑校园网免流/) | Windows 10/11 x64 | 校园网全局免流 V2.0 工具包：自动初始化工具、校园网自动登录工具、IPv6 锁定工具、防踢保活工具、图文教程、源码与原理讲解 |

## 快速下载

- 手机版 APK：[`手机校园网免流/dist/CampusFree-newui-v2.0.apk`](手机校园网免流/dist/CampusFree-newui-v2.0.apk)（[Releases](https://github.com/robinyou4/CampusFree-CAUC/releases) 也提供下载）
- 手机版完整说明：[`手机校园网免流/README.md`](手机校园网免流/README.md)（内置自动连接 usque + 防踢保活，防踢保活与电脑版一样每 10 分钟向校内免费目标发少量报文防门户踢下线，总览页可独立开关）
- 电脑版说明：[`电脑校园网免流/README.md`](电脑校园网免流/README.md)

## 仓库结构

```
CampusFree/
├── 手机校园网免流/          # Android：CampusFree v2.0
│   ├── README.md            #   说明、安装、构建
│   ├── newapp/              #   v2.0 源码（cn.campusfree.newui）
│   ├── dist/                #   成品 APK
│   ├── preview/             #   界面预览稿
│   └── docs/DEVLOG.md       #   完整开发 / 真机验证日志
├── 电脑校园网免流/          # Windows：工具包 + 教程 + 源码
│   ├── README.md
│   ├── 自动初始化工具_第一次使用时点开.cmd
│   ├── 校园网自动登录工具.exe
│   ├── ipv6锁定工具.exe
│   ├── 防踢保活工具/        #   无窗口后台保活（SYSTEM 计划任务 + 防火墙同步 + 开关/卸载）
│   ├── 教程.docx / 教程.pdf
│   └── 各种源码、原理…/     #   两个工具的源码 zip + 原理讲解.pdf
├── LICENSE                  # MIT
└── .gitignore
```

## 基本用法（两端同一思路）

1. 先连上校园网并完成门户认证（手机版用 App 的自动模式 + usque；电脑版用「校园网自动登录工具」），确保拿到教育网 IPv6。
2. 再开 WARP 隧道并把外层流量锁定走 IPv6（手机版 usque 端点选「仅 IPv6」；电脑版运行「ipv6锁定工具」）。
3. 验证出口为 Cloudflare WARP 且物理网卡不再发出公网 IPv4。
4. 不用时及时断开隧道 / 关闭锁定，避免影响正常上网与流量计费。

## 声明

本项目仅供已获授权的校园网用户在遵守学校网络使用规定的前提下学习与个人使用；请勿用于任何未授权网络或违反当地法律法规的用途。使用产生的网络费用与账号风险由使用者自行承担。

##好用的话，请点一个star，谢谢

## 许可证

[MIT](LICENSE)
