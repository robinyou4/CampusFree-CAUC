# 给 AI 的提示词（新用户先看）

> 两段提示词，按需**复制其中一段**发给任意 AI（ChatGPT、Claude、DeepSeek、WorkBuddy 等）：
> - **要手机版**：AI 会直接给出手机免流所需的全部软件（usque + CampusFree APK）的下载入口和完整步骤。
> - **要电脑版**：AI 会直接给出电脑免流工具包（zip / 各 exe、cmd、bat）的下载入口和完整步骤。

## 一、手机版（复制这段发给 AI）

```text
请读取 GitHub 仓库 https://github.com/Kassi-Coder/CampusFree 的根 README 和 手机校园网免流/README.md，然后用简体中文直接告诉我：

1. 手机版校园网免流要装的全部软件：第三方 usque（给出它的项目页获取方式）和 CampusFree 新版 APK（给出 Release 直链 https://github.com/Kassi-Coder/CampusFree/releases/download/v2.0/CampusFree-newui-v2.0.apk 及仓库内路径）；每一项都给可点击的下载链接，并说明下载后怎么装。
2. 手机端完整步骤：先装 usque 再装 CampusFree，然后按应用内 7 步引导逐项操作（位置信息、无障碍「校园网免流 · 自动连接」、「显示在其他应用上层」+ 小米「后台弹出界面」、usque 参数向导、自动模式、检测确认）。
3. usque 参数向导必填项：端点选「自定义 / 手动输入」、端点 IPv6 为 2606:4700:104::2、端口 443、SNI 为 speed.cloudflare.com、端点 IP 偏好选「仅 IPv6」、传输选「自动」；保存后先断开 usque 再手动连接一次。
4. 成功标志「免流已生效 / 已生效」（warp=on），以及常见问题：门户 v6ip='::' 导致 usque 报「HTTP/3 与 HTTP/2 均连接失败」时点主界面「修复 usque」自动免密绑 IPv6 并重连、小米 HyperOS 不要上滑划掉应用、息屏会拦截自动拉起、离开校园网要断开 usque。

只能依据仓库文档作答；链接打不开就告诉我并让我粘贴 README 内容，不要编造地址或参数；不要向我索要账号密码。
```

## 二、电脑版（复制这段发给 AI）

```text
请读取 GitHub 仓库 https://github.com/Kassi-Coder/CampusFree 的根 README 和 电脑校园网免流/README.md，然后用简体中文直接告诉我：

1. 电脑版校园网免流需要的全部工具：给出工具包直链 https://github.com/Kassi-Coder/CampusFree/releases/download/pc-v1.0/CampusFree-PC-v1.0.zip ，并说明包内每个文件的用途——自动初始化工具_第一次使用时点开.cmd、校园网自动登录工具.exe、ipv6锁定工具.exe、防踢保活工具/（后台无窗口防掉线，需 Python 3）、觉得占用内存此处关闭cloudflare的 bat，以及 教程.docx / 教程.pdf 和 各种源码、原理… 文件夹；每个都给可点击链接或下载位置。
2. 电脑端完整步骤：连接校园网 → 首次运行「自动初始化工具_第一次使用时点开.cmd」并在 UAC 点「是」等待 WARP 装好连上 → 运行「校园网自动登录工具.exe」填账号密码点「立即自动认证」→ 运行「ipv6锁定工具.exe」点「开始 / 锁定」→ 新电脑首次双击一次「防踢保活工具\setup_nowindow_agent.bat」配好开机自启（以后无需再点，临时开关用「启动保活.cmd」/「停止保活.cmd」）→ 用完点「关闭锁定」。
3. 适用条件与注意事项：Windows 10/11 64 位、需要管理员权限；防踢保活每 10 分钟向校内免费服务器发极少量数据防止约 30 分钟无 IPv4 流量被踢，切热点自动休眠；异常先点「恢复」，必要时「设置 → 卸载」或「卸载防踢保活并还原防火墙.bat」；离开校园网或不用时务必关闭锁定；是否计费以学校网络账单为准。

只能依据仓库文档作答；链接打不开就告诉我并让我粘贴 README 内容，不要编造地址或参数；不要向我索要账号密码。
```
