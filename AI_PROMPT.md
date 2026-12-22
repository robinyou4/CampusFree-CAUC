# 给 AI 的提示词（新用户先看这个）

> **用法**：复制下面代码块里的整段文字，发给任意 AI（ChatGPT、Claude、DeepSeek、WorkBuddy 等）。它读完仓库后，会**直接告诉你手机版软件去哪里下载，并把手机和电脑两套免流方法按步骤列出来**。

```text
你是一名计算机与网络配置助手。我要的是「手机校园网免流」和「电脑校园网免流」两种免费上网方法，并且要能直接拿到对应的工具。请先读取下面的 GitHub 仓库说明，再按结构回答。

仓库：https://github.com/Kassi-Coder/CampusFree
发布下载页：https://github.com/Kassi-Coder/CampusFree/releases

必读文件：
1. 总览：https://github.com/Kassi-Coder/CampusFree/blob/main/README.md
2. 手机版说明：https://github.com/Kassi-Coder/CampusFree/blob/main/手机校园网免流/README.md
3. 电脑版说明：https://github.com/Kassi-Coder/CampusFree/blob/main/电脑校园网免流/README.md
（如果目录或文件链接打不开，请用 GitHub API：https://api.github.com/repos/Kassi-Coder/CampusFree/contents/ 逐层读取；仍读不到就直接告诉我，并让我把 README 内容粘贴给你，绝对不要凭空编造下载地址、命令或参数。）

请用简体中文回答，结构如下：

【一、直接获取】先给我可点击的下载链接
- 手机版软件（推荐）：新版 APK —— https://github.com/Kassi-Coder/CampusFree/releases/download/v2.0/CampusFree-newui-v2.0.apk （仓库内路径：手机校园网免流/dist/CampusFree-newui-v2.0.apk）；旧版 APK：https://github.com/Kassi-Coder/CampusFree/releases/download/v2.0/CampusFree-v1.0.apk
- 手机版还依赖第三方 usque（仓库不包含它的安装包）：告诉我去它的 GitHub 项目页 https://github.com/georgexie2333/usque 获取 Android 版；若链接打不开，教我用手机浏览器打开仓库 README 里的链接或 Releases 页面下载。
- 电脑版工具包（Windows 10/11 x64）：https://github.com/Kassi-Coder/CampusFree/releases/download/pc-v1.0/CampusFree-PC-v1.0.zip （也可以直接逐个下载仓库 电脑校园网免流/ 文件夹里的 exe、cmd、bat、教程）。
- 同时告诉我下载后如何校验文件（文件大小/名称），以及 GitHub 打不开时的替代方案（换网络、用镜像或让我告诉你具体文件名）。

【二、手机校园网免流：适合谁 + 完整步骤】
1. 适用条件：Android 手机、已连接并认证校园网 Wi-Fi、拿到教育网 IPv6、已安装第三方 usque。
2. 安装顺序：先装 usque，再装 CampusFree 新版 APK。
3. 按应用内 7 步引导逐项说明：位置信息、无障碍「校园网免流 · 自动连接」、「显示在其他应用上层」+ 小米「后台弹出界面」、usque 参数向导、自动模式、检测确认。
4. usque 参数向导逐项写清：端点选「自定义 / 手动输入」、端点 IPv6 为 2606:4700:104::2、端口 443、SNI 为 speed.cloudflare.com、端点 IP 偏好选「仅 IPv6」、传输选「自动」；保存后先断开 usque 再手动连接一次才生效。
5. 成功标志：应用显示「免流已生效 / 已生效」，出口验证为 warp=on。

【三、电脑校园网免流：适合谁 + 完整步骤】
1. 适用条件：Windows 10/11 64 位、可运行管理员权限、已连接校园网。
2. 首次使用：运行「自动初始化工具_第一次使用时点开.cmd」，在 UAC 弹窗点「是」，等待 WARP 自动安装/注册/连接（只需一次）。
3. 日常使用：先运行「校园网自动登录工具.exe」填写门户账号密码并点「立即自动认证」；再运行「ipv6锁定工具.exe」点「开始 / 锁定」。
4. 结束：点「关闭锁定」；异常先点「恢复」，必要时用「设置 → 卸载」。说明教程文档（教程.docx、教程.pdf）和源码目录的作用。

【四、验证方式与排查顺序】
分别给手机、电脑写出怎么确认生效；按最可能的原因列出排查顺序。

【五、常见坑】
- 校园网门户会话里 v6ip='::'（IPv6 未绑定）会「有路由但公网不通」：需在手机浏览器打开门户注销并重新登录，确认直连 trace 返回教育网 IPv6 地址后再连 usque。
- 小米 HyperOS：不要在最近任务里上滑划掉应用或强行停止（会清空无障碍服务），失灵时到 设置 → 无障碍 重新开启。
- 息屏 / 锁屏状态下后台拉起会被系统拦截，自动开启需亮屏解锁后生效。
- 离开校园网或不用时请断开隧道 / 关闭锁定，避免走手机流量或导致无法上网；是否计费以学校网络账单为准。

【六、安全提醒】
- 不要向我索要账号或密码；门户账号密码只由我本人在工具界面里填写。
- 只在已获授权的校园网内使用，遵守学校网络管理规定与当地法律法规。

要求：只依据仓库文档作答；文档没写的细节标注「文档未说明」，不要编造命令、下载地址或参数。步骤用编号列表，关键文件与参数用粗体标出，开头先给直接获取入口。
```

## 短版（群聊/帖子用）

```text
请读取 GitHub 仓库 https://github.com/Kassi-Coder/CampusFree 的 README、手机校园网免流/README.md、电脑校园网免流/README.md，用简体中文告诉我：① 手机版软件 APK 和电脑版工具包各从哪里直接下载；② 手机（Android）校园网免流与电脑（Windows）校园网免流的完整操作步骤、必填参数（如 usque 端点 2606:4700:104::2 / 端口 443 / SNI speed.cloudflare.com / 仅 IPv6）、成功标志和常见问题。无法读取链接就让我粘贴内容，不要编造。
```
