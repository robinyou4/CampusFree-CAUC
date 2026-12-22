# 校园网免流（手机 + 电脑）

> 一个仓库放两套端：**手机校园网免流**（Android）与 **电脑校园网免流**（Windows）。

> **新用户先看 / 让 AI 带你上手**：按需复制 [`AI_PROMPT.md`](AI_PROMPT.md) 里的**其中一段**提示词发给任意 AI：
> - **要手机版**（手机免流全部软件 + 步骤）：`请读取 https://github.com/Kassi-Coder/CampusFree 的 README 和 手机校园网免流/README.md，用简体中文直接告诉我手机版校园网免流要装的全部软件（usque 与 CampusFree APK）的下载链接、安装步骤、usque 必填参数、成功标志和常见问题；读不到就让我粘贴，不要编造，不要索要账号密码。`
> - **要电脑版**（电脑免流全部工具 + 步骤）：`请读取 https://github.com/Kassi-Coder/CampusFree 的 README 和 电脑校园网免流/README.md，用简体中文直接告诉我电脑版校园网免流需要的全部工具（工具包 zip 及各文件用途）的下载链接、使用步骤和注意事项；读不到就让我粘贴，不要编造，不要索要账号密码。`

| 文件夹 | 平台 | 内容 |
|---|---|---|
| [手机校园网免流/](手机校园网免流/) | Android | CampusFree 新版 v2.0（WebView 界面，`cn.campusfree.newui`）与旧版 v1.0（`cn.campusfree.app`）：源码、构建脚本、成品 APK、验证工具、开发日志 |
| [电脑校园网免流/](电脑校园网免流/) | Windows 10/11 x64 | 校园网全局免流 V2.0 工具包：自动初始化工具、校园网自动登录工具、IPv6 锁定工具、图文教程、源码与原理讲解 |

## 快速下载

- 手机版 APK：[`手机校园网免流/dist/CampusFree-newui-v2.0.apk`](手机校园网免流/dist/CampusFree-newui-v2.0.apk)（[Releases](https://github.com/Kassi-Coder/CampusFree/releases) 也提供下载）
- 手机版完整说明：[`手机校园网免流/README.md`](手机校园网免流/README.md)
- 电脑版说明：[`电脑校园网免流/README.md`](电脑校园网免流/README.md)

## 仓库结构

```
CampusFree/
├── 手机校园网免流/          # Android：CampusFree v2.0 / v1.0
│   ├── README.md            #   新版说明、安装、构建
│   ├── app/                 #   旧版 v1.0 源码（cn.campusfree.app）
│   ├── newapp/              #   新版 v2.0 源码（cn.campusfree.newui）
│   ├── dist/                #   成品 APK（v1.0 / v2.0）
│   ├── preview/             #   界面预览稿
│   ├── docs/DEVLOG.md       #   完整开发 / 真机验证日志
│   └── build.ps1            #   旧版构建脚本（新版在 newapp/build.ps1）
├── 电脑校园网免流/          # Windows：工具包 + 教程 + 源码
│   ├── README.md
│   ├── 自动初始化工具_第一次使用时点开.cmd
│   ├── 校园网自动登录工具.exe
│   ├── ipv6锁定工具.exe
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

## 许可证

[MIT](LICENSE)
