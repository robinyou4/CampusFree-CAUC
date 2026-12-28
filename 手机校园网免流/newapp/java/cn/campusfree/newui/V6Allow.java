package cn.campusfree.newui;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 后台 IPv6 自动放行与假隧道自愈守护（由常驻前台服务 WatchService 驱动）。
 *
 * 背景：Android 隐私临时 IPv6 地址在 Wi-Fi 重连或约 24h 后会更换。校园网网关只放行已登记的源 IPv6，
 * 新地址未放行时 usque 的 H3/H2 握手包全部石沉大海（8s 超时 ALL_TRANSPORTS_FAILED）。
 * 本模块不依赖用户点「修复 usque」，全程在独立后台线程完成：
 *
 *  1) 预放行（每 20s 或网络回调唤醒）：
 *     取当前物理 Wi-Fi 默认源 IPv6（优先 `ip -6 route get` 的 src，回退绑定 Wi-Fi 的 UDP connect 选源与候选列表），
 *     与上次已放行地址比较。地址变化时先探测 usque IPv6 端点 443；不通且门户 IPv4 账号在线时，
 *     自动免密 GET <门户>/1.htm?mv6=<IPv6>&url= 放行并复测。同地址失败冷却 90s，不刷门户。
 *     探测与 mv6 优先绑定 Wi-Fi / 物理接口名（SO_BINDTODEVICE），不要求先断开健康 VPN。
 *
 *  2) 假隧道自愈（tun0 存在但出口非 warp=on）：
 *     tun0 持续超过 20s 且连续 2 次 trace 非 warp=on 才判定，避免刚握手误判。
 *     触发后挂起 WatchService 普通拉起 → 同时用 usque 自带 SHORTCUT_DISCONNECT（冷/热启动均有效）
 *     和无障碍受控断开窗口（只点「断开」不点「重试」）清理残留隧道 → 纯 Wi-Fi 下探测/mv6 放行 IPv6
 *     → 发 SHORTCUT_CONNECT 拉起隧道（无障碍兜底点连接与确认系统授权弹窗）→ 以实测 warp=on 验收。
 *
 *  3) 自动连接迟迟未连上兜底：Prefs.auto 开启且校园网下持续未建立隧道超过 45s（或普通拉起 burst>=2），
 *     冷却 120s 执行一次「IPv6 放行 + SHORTCUT_CONNECT 重连」，解决无障碍乱点但根因未修的问题。
 *
 *  4) 与手动「修复 usque」互斥：SystemClock.elapsedRealtime() < WatchService.pausedForRepairUntil 时自动让路。
 *     不打开浏览器/门户页，仅门户离线时按 10 分钟冷却发一条通知。
 */
public final class V6Allow {
    private V6Allow() {}

    /** usque 目标 IPv6 端点（与 MainActivity 修复逻辑一致）。 */
    public static final String USQUE_V6_ENDPOINT = "2606:4700:104::2";
    private static final String TRACE_URL = "https://www.cloudflare.com/cdn-cgi/trace";
    private static final String PORTAL_DEFAULT_BASE = "http://192.168.100.200";

    private static final String USQUE_SHORTCUT_CONNECT = "io.github.georgexie2333.usque.SHORTCUT_CONNECT";
    private static final String USQUE_SHORTCUT_DISCONNECT = "io.github.georgexie2333.usque.SHORTCUT_DISCONNECT";
    private static final String USQUE_MAIN_ACTIVITY = "io.github.georgexie2333.usque.MainActivity";

    /** 周期自检间隔（IPv6 源地址变化检测）。 */
    private static final long CHECK_INTERVAL_MS = 20_000L;
    /** nudge 唤醒最小间隔。 */
    private static final long NUDGE_MIN_GAP_MS = 12_000L;
    /** 已成功放行的地址重复验证周期。 */
    private static final long REVERIFY_INTERVAL_MS = 300_000L;
    /** 同一 IPv6 地址 mv6 放行失败冷却。 */
    private static final long BIND_FAIL_COOLDOWN_MS = 90_000L;
    /** 假隧道判定：tun0 存在需超过该时长才考虑判假。 */
    private static final long VPN_YOUNG_GRACE_MS = 20_000L;
    /** 两次假隧道确认间隔与最小次数。 */
    private static final long BAD_VPN_CONFIRM_GAP_MS = 12_000L;
    /** 假隧道自愈失败后重试冷却。 */
    private static final long HEAL_FAIL_COOLDOWN_MS = 120_000L;
    /** 自动模式未连隧道时，触发后台兜底重连的未连时长阈值。 */
    private static final long NO_VPN_AUTO_HEAL_AFTER_MS = 45_000L;

    private static final String CH_ALERT = "cf_v6allow";
    private static final int NID_OFFLINE = 2011;

    private static final Object LOCK = new Object();
    private static long generation = 0;
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);

    // ---- 可观测状态 ----
    public static volatile boolean running = false;
    public static volatile String lastCurV6 = "";
    public static volatile String lastAllowedV6 = "";
    public static volatile String lastStatus = "未运行";
    public static volatile long lastCheckTs = 0L;

    private static long lastNudgeTs = 0L;
    private static long lastOkVerifyElapsed = 0L;
    private static String failBindV6 = "";
    private static long failBindElapsed = 0L;
    private static long lastHealAttemptElapsed = 0L;
    private static long offlineAlertTs = 0L;

    private static long vpnFirstSeenElapsed = 0L;
    private static long lastBadVpnCheckElapsed = 0L;
    private static int badVpnStrikes = 0;
    private static long noVpnCampusSinceElapsed = 0L;

    public static boolean isBusy() {
        return BUSY.get();
    }

    /** WatchService 启动时调用，按代际保证只有一个工作线程。 */
    public static void start(Context c) {
        final Context app = c.getApplicationContext();
        synchronized (LOCK) {
            generation++;
            final long gen = generation;
            running = true;
            Thread t = new Thread(() -> loop(app, gen), "cf-v6allow");
            t.setDaemon(true);
            t.start();
            LOCK.notifyAll();
        }
    }

    public static void stop() {
        synchronized (LOCK) {
            generation++;
            running = false;
            lastStatus = "已停止";
            LOCK.notifyAll();
        }
    }

    /** 网络变化回调唤醒（12s 节流）。 */
    public static void nudge() {
        long now = SystemClock.elapsedRealtime();
        synchronized (LOCK) {
            if (now - lastNudgeTs < NUDGE_MIN_GAP_MS) return;
            lastNudgeTs = now;
            LOCK.notifyAll();
        }
    }

    private static void loop(Context c, long gen) {
        while (true) {
            synchronized (LOCK) {
                if (gen != generation) return;
            }
            long sleepMs = CHECK_INTERVAL_MS;
            try {
                sleepMs = tick(c);
            } catch (Throwable t) {
                LogBuf.add("IPv6 放行守护异常: " + brief(t));
                sleepMs = 15_000L;
            }
            try {
                synchronized (LOCK) {
                    if (gen != generation) return;
                    LOCK.wait(Math.max(sleepMs, 2000L));
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static long tick(Context c) {
        lastCheckTs = System.currentTimeMillis();
        if (!Prefs.v6allow(c)) {
            if (!"已停用（开关关闭）".equals(lastStatus)) {
                lastStatus = "已停用（开关关闭）";
            }
            resetStateMachines();
            return CHECK_INTERVAL_MS;
        }
        if (SystemClock.elapsedRealtime() < WatchService.pausedForRepairUntil) {
            lastStatus = "手动修复进行中，后台放行让路";
            return 3000L;
        }
        if (BUSY.get()) return 3000L;

        boolean campus = isCampusWifi(c);
        boolean vpn = NetState.vpnActive(c);
        long now = SystemClock.elapsedRealtime();

        if (!campus) {
            resetStateMachines();
            lastStatus = "非校园网 Wi-Fi，后台放行休眠";
            return CHECK_INTERVAL_MS;
        }

        // 1) 假隧道自愈：tun0 存在但出口长期非 warp=on
        if (vpn) {
            if (vpnFirstSeenElapsed == 0L) vpnFirstSeenElapsed = now;
            noVpnCampusSinceElapsed = 0L;
            if (now - vpnFirstSeenElapsed >= VPN_YOUNG_GRACE_MS) {
                if (now - lastBadVpnCheckElapsed >= BAD_VPN_CONFIRM_GAP_MS) {
                    lastBadVpnCheckElapsed = now;
                    TraceSnap t = fetchTrace(c, null, 3500, 3500);
                    if (isWarpOn(t)) {
                        badVpnStrikes = 0;
                        lastStatus = "隧道正常 warp=on";
                        // 隧道健康时也记录当前物理源 IPv6 基线（供下次隧道断开后比对）
                        if (lastCurV6.length() == 0) {
                            String src = currentSourceV6(c, NetState.wifiNetwork(c));
                            if (src != null) lastCurV6 = src;
                        }
                    } else {
                        badVpnStrikes++;
                        LogBuf.add("IPv6 放行：tun0 在但 trace 非 warp=on（第 " + badVpnStrikes + " 次，"
                                + (t.err.length() > 0 ? t.err : "warp=" + t.warp) + "）");
                        if (badVpnStrikes >= 2 && now - lastHealAttemptElapsed >= HEAL_FAIL_COOLDOWN_MS) {
                            healDeadTunnel(c);
                            return CHECK_INTERVAL_MS;
                        }
                    }
                }
            } else {
                badVpnStrikes = 0;
            }
            return CHECK_INTERVAL_MS;
        }

        // 无 VPN 状态机
        vpnFirstSeenElapsed = 0L;
        badVpnStrikes = 0;
        if (noVpnCampusSinceElapsed == 0L) noVpnCampusSinceElapsed = now;

        // 2) IPv6 预放行（地址变化即检查并放行）
        preAllowCurrentIpv6(c, false);

        // 3) 自动模式迟迟未连上的兜底重连：先保证 IPv6 已放行，再直接触发 usque 连接
        long unconnectedFor = now - noVpnCampusSinceElapsed;
        if (Prefs.auto(c) && unconnectedFor >= NO_VPN_AUTO_HEAL_AFTER_MS
                && now - lastHealAttemptElapsed >= HEAL_FAIL_COOLDOWN_MS) {
            lastHealAttemptElapsed = now;
            LogBuf.add("IPv6 放行：校园网已 " + (unconnectedFor / 1000L) + "s 无隧道，执行 IPv6 放行 + 直接触发 usque 连接");
            ensureIpv6Allowed(c);
            sendUsqueShortcut(c, USQUE_SHORTCUT_CONNECT);
            launchUsqueUi(c);
            noVpnCampusSinceElapsed = SystemClock.elapsedRealtime();
        }
        return CHECK_INTERVAL_MS;
    }

    private static void resetStateMachines() {
        vpnFirstSeenElapsed = 0L;
        lastBadVpnCheckElapsed = 0L;
        badVpnStrikes = 0;
        noVpnCampusSinceElapsed = 0L;
        lastStatus = "休眠";
    }

    /** 校园网环境：名单内 SSID，或读不到 SSID 但有教育网 IPv6 默认路由。 */
    private static boolean isCampusWifi(Context c) {
        Network wifi = NetState.wifiNetwork(c);
        if (wifi == null) return false;
        boolean[] v6 = NetState.wifiV6(c);
        if (!v6[0]) return false;
        String ssid = NetState.ssid(c);
        if (ssid != null) return Prefs.matches(Prefs.ssids(c), ssid);
        return v6[1];
    }

    // =====================================================================
    // 预放行与 IPv6 检测绑定
    // =====================================================================

    private static void preAllowCurrentIpv6(Context c, boolean force) {
        Network wifi = NetState.wifiNetwork(c);
        if (wifi == null || !hasIpv6DefaultRoute(wifi, c)) return;
        String src = currentSourceV6(c, wifi);
        if (src == null || src.isEmpty()) return;
        lastCurV6 = src;
        long now = SystemClock.elapsedRealtime();
        if (!force && src.equals(lastAllowedV6) && now - lastOkVerifyElapsed < REVERIFY_INTERVAL_MS) {
            lastStatus = "IPv6 已在白名单（" + shortV6(src) + "）";
            return;
        }
        // 地址变化时先复测物理直连是否已通，不通才 mv6；预放行与正在建立的 usque 隧道不冲突
        boolean ok = probeV6(c, wifi);
        if (ok) {
            lastAllowedV6 = src;
            lastOkVerifyElapsed = now;
            failBindV6 = "";
            lastStatus = "IPv6 已放行（" + shortV6(src) + "）";
            LogBuf.add("IPv6 放行：当前源地址 " + src + " 物理直连 443 已通（已在门户白名单）");
            return;
        }
        ensureIpv6Allowed(c);
    }

    /** 检测当前 IPv6 出口，不通则免密 mv6 绑定并复测。返回是否最终放行可用。 */
    private static boolean ensureIpv6Allowed(Context c) {
        return ensureIpv6Allowed(c, false);
    }

    private static boolean ensureIpv6Allowed(Context c, boolean forceMv6) {
        Network wifi = NetState.wifiNetwork(c);
        if (wifi == null || !hasIpv6DefaultRoute(wifi, c)) {
            LogBuf.add("IPv6 放行：当前 Wi-Fi 无 IPv6 默认路由，跳过放行");
            lastStatus = "无 IPv6 默认路由";
            return false;
        }
        String src = currentSourceV6(c, wifi);
        if (src != null) lastCurV6 = src;
        if (!forceMv6 && probeV6(c, wifi)) {
            if (src != null) {
                lastAllowedV6 = src;
                lastOkVerifyElapsed = SystemClock.elapsedRealtime();
            }
            lastStatus = "IPv6 直连已通";
            LogBuf.add("IPv6 放行：探测 usque IPv6 端点 443 可达（" + (src != null ? src : "?") + "）");
            return true;
        }

        long now = SystemClock.elapsedRealtime();
        if (src != null && src.equals(failBindV6) && now - failBindElapsed < BIND_FAIL_COOLDOWN_MS) {
            lastStatus = "IPv6 绑定冷却中（" + shortV6(src) + "）";
            LogBuf.add("IPv6 放行：地址 " + src + " 绑定失败后冷却未满 90s，暂不重复请求门户");
            return false;
        }

        String portalBase = discoverPortalBase(c, wifi);
        String html = portalHttpGet(c, wifi, portalBase + "/", 4500);
        String uid = extractPortalVar(html, "uid");
        boolean loggedIn = (uid != null && !uid.isEmpty()) || (html != null && html.contains("注销页"));
        if (html == null) {
            LogBuf.add("IPv6 放行：门户 HTTP 请求失败（" + lastHttpErr + "），本次无法 mv6 绑定");
            lastStatus = "门户请求失败";
            return false;
        }
        if (!loggedIn) {
            failBindV6 = src != null ? src : "";
            failBindElapsed = now;
            lastStatus = "门户未登录，需先登录账号";
            LogBuf.add("IPv6 放行：校园网门户账号未登录，无法免密放行 IPv6（10 分钟内不重复提醒）");
            notifyOfflineOnce(c);
            return false;
        }

        List<String> candidates = new ArrayList<>();
        if (src != null) candidates.add(src);
        for (String h : wifiGlobalIpv6Candidates(c, wifi, wifiInterfaceName(c, wifi))) {
            if (!candidates.contains(h)) candidates.add(h);
        }

        boolean boundOk = false;
        String okV6 = null;
        int tried = 0;
        for (String cand : candidates) {
            if (tried >= 3) break;
            tried++;
            portalHttpGet(c, wifi, portalBase + "/1.htm?mv6=" + cand + "&url=", 6000);
            try { Thread.sleep(800L); } catch (InterruptedException ie) { break; }
            LogBuf.add("IPv6 放行：已请求免密绑定 mv6=" + cand + "，复测 443…");
            if (probeV6(c, wifi)) {
                boundOk = true;
                okV6 = cand;
                break;
            }
        }

        if (boundOk) {
            lastAllowedV6 = okV6;
            lastCurV6 = okV6;
            lastOkVerifyElapsed = SystemClock.elapsedRealtime();
            failBindV6 = "";
            lastStatus = "已自动放行新 IPv6（" + shortV6(okV6) + "）";
            LogBuf.add("IPv6 放行成功：新源地址 " + okV6 + " 已通过门户联动放行，443 复测通过");
            return true;
        }

        failBindV6 = src != null ? src : "";
        failBindElapsed = SystemClock.elapsedRealtime();
        lastStatus = "mv6 放行后 443 仍不通（冷却 90s）";
        LogBuf.add("IPv6 放行：尝试 " + tried + " 个候选 IPv6 做 mv6 后 443 仍不通（冷却 90s 后重试）");
        return false;
    }

    /** 探测 usque IPv6 端点 443：无 VPN 用 Java socket 绑 Wi-Fi；有残留 VPN 时改用物理接口 curl 避免死隧道干扰。 */
    private static boolean probeV6(Context c, Network wifi) {
        if (!NetState.vpnActive(c)) {
            String err = tryConnectEndpoint(wifi);
            if (err == null) return true;
            Socket s = null;
            try {
                s = new Socket();
                s.connect(new InetSocketAddress(InetAddress.getByName(USQUE_V6_ENDPOINT), 443), 3000);
                return true;
            } catch (Throwable ignored) {
            } finally {
                try { if (s != null) s.close(); } catch (Throwable ignored) {}
            }
            return false;
        }
        String iface = wifiInterfaceName(c, wifi);
        if (iface == null) return false;
        CmdOut r = runCmd(c, 5000, "/system/bin/curl", "-k", "-s", "--interface", iface, "-6",
                "--connect-timeout", "3", "--max-time", "4",
                "-o", "/dev/null", "-w", "CFSTAT:%{http_code}:%{time_connect}",
                "https://[" + USQUE_V6_ENDPOINT + "]/");
        Matcher m = Pattern.compile("CFSTAT:(\\d+):([0-9.]+)").matcher(r.out);
        // Cloudflare 端点根路径可能回 400/404，只要 TCP time_connect > 0 即说明 443 TCP 已连上
        return m.find() && Double.parseDouble(m.group(2)) > 0.0d;
    }

    /** 返回 null 表示连通成功，否则为错误摘要。 */
    private static String tryConnectEndpoint(Network wifi) {
        Socket s = null;
        try {
            s = new Socket();
            if (wifi != null) wifi.bindSocket(s);
            s.connect(new InetSocketAddress(InetAddress.getByName(USQUE_V6_ENDPOINT), 443), 3500);
            return null;
        } catch (Throwable t) {
            return brief(t);
        } finally {
            try { if (s != null) s.close(); } catch (Throwable ignored) {}
        }
    }

    /**
     * 取内核当前真实使用的源 IPv6（RFC 6724 优先 temporary 临时隐私地址）：
     *  1) 无 VPN 时用绑定 Wi-Fi 的 UDP connect 选源（不实际发包，getLocalAddress 即真实源地址）；
     *  2) `ip -6 route get` 的 src（注意部分内核 RTA_PREFSRC 指向稳定 MAC 地址，因此放在 socket 选源之后）；
     *  3) 候选列表首位（候选列表已把 `scope global temporary` 地址排在最前）。
     */
    private static String currentSourceV6(Context c, Network wifi) {
        if (!NetState.vpnActive(c)) {
            DatagramSocket ds = null;
            try {
                ds = new DatagramSocket();
                if (wifi != null) wifi.bindSocket(ds);
                ds.connect(InetAddress.getByName(USQUE_V6_ENDPOINT), 443);
                String h = cleanV6(ds.getLocalAddress().getHostAddress());
                if (isUsableCampusV6(h)) return h;
            } catch (Throwable ignored) {
            } finally {
                try { if (ds != null) ds.close(); } catch (Throwable ignored) {}
            }
        }
        String iface = wifiInterfaceName(c, wifi);
        // VPN 存在时 Java bindSocket 常报 EPERM，改用已验证可用的 curl --interface 拉 trace，返回的 ip= 即真实物理源 IPv6
        if (iface != null) {
            CmdOut cr = runCmd(c, 4500, "/system/bin/curl", "-s", "--interface", iface, "-6",
                    "--connect-timeout", "3", "--max-time", "4", TRACE_URL);
            if (!cr.execFailed) {
                String ipFound = null, warpFound = null;
                for (String line : cr.out.split("\n")) {
                    line = line.trim();
                    if (line.startsWith("ip=")) ipFound = cleanV6(line.substring(3));
                    else if (line.startsWith("warp=")) warpFound = line.substring(5).trim();
                }
                // warp=off 说明是物理直连出口，其 ip= 就是物理网卡真实源地址；warp=on 说明走到隧道则不可信
                if (!"on".equals(warpFound) && isUsableCampusV6(ipFound)) return ipFound;
            }
        }
        List<String> list = wifiGlobalIpv6Candidates(c, wifi, iface);
        return list.isEmpty() ? null : list.get(0);
    }

    private static boolean isUsableCampusV6(String h) {
        if (h == null || h.isEmpty()) return false;
        String t = h.toLowerCase(Locale.ROOT);
        return !t.startsWith("fe80:") && !t.startsWith("::") && !t.startsWith("2606:4700:");
    }

    private static String cleanV6(String h) {
        if (h == null) return "";
        int pct = h.indexOf('%');
        if (pct > 0) h = h.substring(0, pct);
        return h.trim().toLowerCase(Locale.ROOT);
    }

    private static List<String> wifiGlobalIpv6Candidates(Context c, Network wifi, String iface) {
        List<String> temporaries = new ArrayList<>();
        // 优先用 `ip -6 addr` 中的 temporary 标记精确挑出临时隐私地址（RFC 6724 默认源地址）
        String ifName = iface != null ? iface : "wlan0";
        CmdOut ar = runCmd(c, 2500, "/system/bin/ip", "-6", "addr", "show", "dev", ifName);
        if (!ar.execFailed) {
            Matcher tm = Pattern.compile("inet6\\s+([0-9a-fA-F:]+)/\\d+\\s+scope\\s+global\\s+temporary").matcher(ar.out);
            while (tm.find()) {
                String h = cleanV6(tm.group(1));
                if (isUsableCampusV6(h) && !temporaries.contains(h)) temporaries.add(h);
            }
        }
        List<String> rest = new ArrayList<>();
        try {
            java.util.Enumeration<java.net.NetworkInterface> ifs = java.net.NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                java.net.NetworkInterface ni = ifs.nextElement();
                String name = ni.getName();
                if (name == null || !name.startsWith("wlan") || !ni.isUp()) continue;
                java.util.Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet6Address && !a.isLinkLocalAddress() && !a.isLoopbackAddress() && !a.isMulticastAddress()) {
                        String h = cleanV6(a.getHostAddress());
                        if (isUsableCampusV6(h) && !temporaries.contains(h) && !rest.contains(h)) rest.add(h);
                    }
                }
            }
        } catch (Throwable ignored) {}
        // 排序：temporary 临时隐私地址 > 教育网全局地址 > 其余候选
        List<String> sorted = new ArrayList<>(temporaries);
        for (String h : rest) {
            if (h.startsWith("2001:da8:") || h.startsWith("2001:250:") || h.startsWith("2001:252:")) sorted.add(h);
        }
        for (String h : rest) if (!sorted.contains(h)) sorted.add(h);
        return sorted;
    }

    private static boolean hasIpv6DefaultRoute(Network wifi, Context c) {
        try {
            ConnectivityManager cm = NetState.cm(c);
            LinkProperties lp = cm != null ? cm.getLinkProperties(wifi) : null;
            if (lp == null) return false;
            for (RouteInfo r : lp.getRoutes()) {
                if (r.getDestination() != null && r.getDestination().getAddress() instanceof Inet6Address
                        && r.getDestination().getPrefixLength() == 0) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    // =====================================================================
    // 假隧道自愈流程
    // =====================================================================

    private static void healDeadTunnel(Context c) {
        if (!BUSY.compareAndSet(false, true)) return;
        lastHealAttemptElapsed = SystemClock.elapsedRealtime();
        long beginElapsed = lastHealAttemptElapsed;
        WatchService.pausedForRepairUntil = beginElapsed + 95_000L;
        try {
            LogBuf.add("IPv6 放行自愈：确认假隧道（tun0 在但非 warp=on），开始后台自愈");
            lastStatus = "正在断开卡死的残留隧道…";
            long now = SystemClock.elapsedRealtime();
            AutoClickService.repairUntil = now + 75_000L;
            AutoClickService.disconnectRequestUntil = now + 18_000L;

            // 双通道断开：usque 自身 SHORTCUT_DISCONNECT + 无障碍只点「断开」
            sendUsqueShortcut(c, USQUE_SHORTCUT_DISCONNECT);
            if (!NetState.vpnActive(c)) {
                // usque UI 可能没在跑导致 shortcut 未被消费（实际启动由下面再确保）
            }
            for (int i = 0; i < 36 && NetState.vpnActive(c); i++) {
                if (i == 6 || i == 18) sendUsqueShortcut(c, USQUE_SHORTCUT_DISCONNECT);
                try { Thread.sleep(500L); } catch (InterruptedException ie) { break; }
            }
            AutoClickService.disconnectRequestUntil = 0L;

            if (NetState.vpnActive(c)) {
                AutoClickService.repairUntil = 0L;
                lastStatus = "残留 VPN 16 秒内未断开";
                LogBuf.add("IPv6 放行自愈：残留 VPN 在 18 秒内未断开（请手动点一次 usque 断开或检查无障碍），120s 后重试");
                vpnFirstSeenElapsed = SystemClock.elapsedRealtime();
                badVpnStrikes = 0;
                return;
            }

            // 纯 Wi-Fi 下检测/放行 IPv6（避免源地址被选成 tun0 的地址）
            lastStatus = "正在放行当前物理 IPv6…";
            boolean v6ok = ensureIpv6Allowed(c);
            if (!v6ok) {
                AutoClickService.repairUntil = 0L;
                lastStatus = "IPv6 未放行成功，本次不重连";
                LogBuf.add("IPv6 放行自愈：IPv6 出口仍不可用，本次先不重连，避免盲连超时");
                vpnFirstSeenElapsed = 0L;
                badVpnStrikes = 0;
                return;
            }

            // 拉起 usque 连接：SHORTCUT_CONNECT 直接触发 CONNECT_LAST，不依赖界面按钮时机
            lastStatus = "IPv6 已放行，正在重连 usque…";
            sendUsqueShortcut(c, USQUE_SHORTCUT_CONNECT);
            launchUsqueUi(c);
            try { Thread.sleep(800L); } catch (InterruptedException ignored) {}
            sendUsqueShortcut(c, USQUE_SHORTCUT_CONNECT);
            LogBuf.add("IPv6 放行自愈：已触发 usque 重连，等待实测 warp=on…");

            long deadline = SystemClock.elapsedRealtime() + 28_000L;
            boolean ok = false;
            String exitIp = "";
            while (SystemClock.elapsedRealtime() < deadline) {
                if (NetState.vpnActive(c)) {
                    TraceSnap t = fetchTrace(c, null, 3000, 3500);
                    if (isWarpOn(t)) {
                        ok = true;
                        exitIp = t.ip;
                        break;
                    }
                }
                try { Thread.sleep(1000L); } catch (InterruptedException ie) { break; }
            }
            AutoClickService.repairUntil = 0L;
            if (ok) {
                lastStatus = "自愈成功，隧道 warp=on";
                LogBuf.add("IPv6 放行自愈成功：IPv6 已放行且隧道恢复 warp=on（出口 " + exitIp + "）");
                noVpnCampusSinceElapsed = 0L;
            } else {
                lastStatus = "重连后 28s 内未达 warp=on";
                LogBuf.add("IPv6 放行自愈：已重新拉起 usque，但 28s 内未达 warp=on，转由 WatchService 常规重试");
            }
            vpnFirstSeenElapsed = 0L;
            badVpnStrikes = 0;
        } catch (Throwable t) {
            AutoClickService.disconnectRequestUntil = 0L;
            LogBuf.add("IPv6 放行自愈异常: " + brief(t));
        } finally {
            BUSY.set(false);
            WatchService.pausedForRepairUntil = SystemClock.elapsedRealtime() + 8000L;
        }
    }

    private static void sendUsqueShortcut(Context c, String action) {
        try {
            PackageManager pm = c.getPackageManager();
            if (pm.getPackageInfo(Prefs.USQUE, 0) == null) return;
            Intent it = new Intent(action);
            it.setClassName(Prefs.USQUE, USQUE_MAIN_ACTIVITY);
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            c.startActivity(it);
        } catch (Throwable t) {
            LogBuf.add("触发 usque 快捷指令失败(" + action + "): " + brief(t));
        }
    }

    private static void launchUsqueUi(Context c) {
        try {
            Intent it = c.getPackageManager().getLaunchIntentForPackage(Prefs.USQUE);
            if (it != null) {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                c.startActivity(it);
            }
        } catch (Throwable ignored) {}
    }

    // =====================================================================
    // HTTP / 门户 / 子进程工具
    // =====================================================================

    private static final class TraceSnap {
        boolean ok = false;
        String warp = "-";
        String ip = "";
        String err = "";
    }

    private static TraceSnap fetchTrace(Context c, Network wifi, int connMs, int readMs) {
        TraceSnap t = new TraceSnap();
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            URL u = new URL(TRACE_URL);
            if (wifi != null) {
                try { conn = (HttpURLConnection) wifi.openConnection(u); } catch (Throwable ignored) { conn = null; }
            }
            if (conn == null) conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(connMs);
            conn.setReadTimeout(readMs);
            conn.setUseCaches(false);
            conn.setRequestProperty("Connection", "close");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) CampusFree");
            if (conn.getResponseCode() != 200) {
                t.err = "HTTP " + conn.getResponseCode();
                return t;
            }
            in = conn.getInputStream();
            String body = readAll(in, 65536);
            for (String line : body.split("\n")) {
                line = line.trim();
                if (line.startsWith("warp=")) t.warp = line.substring(5).trim();
                else if (line.startsWith("ip=")) t.ip = line.substring(3).trim();
            }
            t.ok = true;
        } catch (Throwable e) {
            if (e instanceof SocketTimeoutException) t.err = "超时";
            else t.err = brief(e);
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
            try { if (conn != null) conn.disconnect(); } catch (Throwable ignored) {}
        }
        return t;
    }

    private static boolean isWarpOn(TraceSnap t) {
        return t != null && t.ok && "on".equals(t.warp);
    }

    private static volatile String lastHttpErr = "";

    /**
     * 访问内网门户 HTTP：优先用 `curl --interface <wlan>` 子进程（SO_BINDTODEVICE 命中 oif 策略路由，绕开
     * usque VPN 下 Java bindSocket/openConnection 在 connect 阶段抛 EPERM 的问题）。失败回退 Java 连接。
     */
    private static String portalHttpGet(Context c, Network wifi, String urlStr, int timeoutMs) {
        String iface = wifiInterfaceName(c, wifi);
        if (iface != null) {
            String sec = String.valueOf(Math.max(2, timeoutMs / 1000));
            File tmp = null;
            Process p = null;
            try {
                tmp = File.createTempFile("cf_phttp_", ".html", c.getCacheDir());
                ProcessBuilder pb = new ProcessBuilder("/system/bin/curl", "-s", "--interface", iface,
                        "--connect-timeout", sec, "--max-time", sec, "-o", tmp.getAbsolutePath(),
                        "-w", "%{http_code}", urlStr);
                pb.redirectErrorStream(true);
                ByteArrayOutputStream stdoutBuf = new ByteArrayOutputStream();
                p = pb.start();
                // stdout 只输出 3 位状态码，数据量极小，边等边读不会阻塞管道
                byte[] buf = new byte[64];
                int n;
                while ((n = p.getInputStream().read(buf)) != -1) {
                    stdoutBuf.write(buf, 0, n);
                    if (stdoutBuf.size() > 4096) break;
                }
                boolean done = p.waitFor(timeoutMs + 1000L, TimeUnit.MILLISECONDS);
                if (!done) { p.destroyForcibly(); }
                String code = stdoutBuf.toString(StandardCharsets.UTF_8).trim();
                if (done && code.matches("\\d+")) {
                    int httpCode = Integer.parseInt(code);
                    if (httpCode == 200) {
                        byte[] body = java.nio.file.Files.readAllBytes(tmp.toPath());
                        return new String(body, StandardCharsets.UTF_8);
                    }
                    lastHttpErr = "HTTP " + httpCode + " (iface-tools)";
                } else {
                    lastHttpErr = "curl timeout/err (iface-tools)";
                }
            } catch (Throwable t) {
                lastHttpErr = "iface-tools " + brief(t);
            } finally {
                try { if (p != null) p.destroy(); } catch (Throwable ignored) {}
                try { if (tmp != null) tmp.delete(); } catch (Throwable ignored) {}
            }
        }
        return httpGet(c, wifi, urlStr, timeoutMs);
    }

    private static String httpGet(Context c, Network wifi, String urlStr, int timeoutMs) {
        lastHttpErr = "";
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            URL u = new URL(urlStr);
            if (wifi != null) {
                try { conn = (HttpURLConnection) wifi.openConnection(u); } catch (Throwable ignored) { conn = null; }
            }
            // 内网门户 192.168/16 在 usque 路由中为 throw，直连不会进隧道；失败且无 VPN 时可回退默认连接
            if (conn == null) {
                if (NetState.vpnActive(c) && !urlStr.startsWith("http://192.168.")) {
                    lastHttpErr = "VPN 活跃且非内网地址，跳过默认回退";
                    return null;
                }
                conn = (HttpURLConnection) u.openConnection();
            }
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setUseCaches(false);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Connection", "close");
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) CampusFree");
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                lastHttpErr = "HTTP " + code;
                return null;
            }
            in = conn.getInputStream();
            return readAll(in, 512 * 1024);
        } catch (Throwable t) {
            lastHttpErr = brief(t);
            return null;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
            try { if (conn != null) conn.disconnect(); } catch (Throwable ignored) {}
        }
    }

    private static String readAll(InputStream in, int cap) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while (bos.size() < cap && (n = in.read(buf, 0, Math.min(buf.length, cap - bos.size()))) != -1) {
            bos.write(buf, 0, n);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String extractPortalVar(String html, String name) {
        if (html == null) return null;
        try {
            Matcher m = Pattern.compile("\\b" + Pattern.quote(name) + "\\s*=\\s*['\"]([^'\"]*)['\"]").matcher(html);
            return m.find() ? m.group(1).trim() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isDrcomPage(String html) {
        return html != null && (html.contains("v6ip=") || html.contains("Dr.COM") || html.contains("drcom")
                || html.contains("Dr.COMWebLoginID"));
    }

    private static String discoverPortalBase(Context c, Network wifi) {
        String html = portalHttpGet(c, wifi, PORTAL_DEFAULT_BASE + "/", 3500);
        if (isDrcomPage(html)) return PORTAL_DEFAULT_BASE;
        try {
            ConnectivityManager cm = NetState.cm(c);
            LinkProperties lp = cm != null && wifi != null ? cm.getLinkProperties(wifi) : null;
            if (lp != null) {
                for (RouteInfo r : lp.getRoutes()) {
                    if (r.getGateway() instanceof Inet4Address && !r.getGateway().isAnyLocalAddress()) {
                        String cand = "http://" + r.getGateway().getHostAddress();
                        String ghtml = portalHttpGet(c, wifi, cand + "/", 2500);
                        if (isDrcomPage(ghtml)) {
                            LogBuf.add("IPv6 放行：默认门户不可达，改用网关门户 " + cand);
                            return cand;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return PORTAL_DEFAULT_BASE;
    }

    private static String wifiInterfaceName(Context c, Network wifi) {
        try {
            ConnectivityManager cm = NetState.cm(c);
            LinkProperties lp = cm != null && wifi != null ? cm.getLinkProperties(wifi) : null;
            String s = lp != null ? lp.getInterfaceName() : null;
            if (s != null && s.matches("[A-Za-z0-9_]+")) return s;
        } catch (Throwable ignored) {}
        return null;
    }

    private static final class CmdOut {
        boolean execFailed = false;
        String out = "";
        String err = "";
    }

    private static CmdOut runCmd(Context c, long timeoutMs, String... argv) {
        CmdOut r = new CmdOut();
        File tmp = null;
        Process p = null;
        try {
            tmp = File.createTempFile("cf_v6a_", ".txt", c.getCacheDir());
            ProcessBuilder pb = new ProcessBuilder(argv);
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.to(tmp));
            p = pb.start();
            if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly();
                r.err = "timeout";
                return r;
            }
            if (tmp.length() > 0) {
                r.out = new String(java.nio.file.Files.readAllBytes(tmp.toPath()), StandardCharsets.UTF_8);
            }
        } catch (Throwable t) {
            r.execFailed = true;
            r.err = brief(t);
        } finally {
            try { if (p != null) p.destroy(); } catch (Throwable ignored) {}
            try { if (tmp != null) tmp.delete(); } catch (Throwable ignored) {}
        }
        return r;
    }

    private static void notifyOfflineOnce(Context c) {
        long now = System.currentTimeMillis();
        if (now - offlineAlertTs < 600_000L) return;
        offlineAlertTs = now;
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            nm.createNotificationChannel(new android.app.NotificationChannel(CH_ALERT, "IPv6 放行提醒",
                    NotificationManager.IMPORTANCE_DEFAULT));
            Intent it = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(PORTAL_DEFAULT_BASE + "/"));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            android.app.PendingIntent pi = android.app.PendingIntent.getActivity(c, 2, it,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            nm.notify(NID_OFFLINE, new Notification.Builder(c, CH_ALERT)
                    .setSmallIcon(R.drawable.ic_notify)
                    .setContentTitle("校园网门户未登录，无法自动放行 IPv6")
                    .setContentText("后台 IPv6 自动放行检测到门户账号离线，点按打开门户登录")
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build());
        } catch (Throwable ignored) {}
    }

    private static String brief(Throwable t) {
        if (t == null) return "";
        String m = t.getMessage();
        String s = t.getClass().getSimpleName() + (m != null && !m.isEmpty() ? ":" + m : "");
        return s.length() > 90 ? s.substring(0, 90) : s;
    }

    /** adb / 手动触发一次自检（forceHeal=true 走完整假隧道断开重连自愈；forceBind=true 强制测一次 mv6 放行）。 */
    public static void requestDebugRun(Context c, boolean forceHeal, boolean forceBind) {
        final Context app = c.getApplicationContext();
        if (!V6Allow.running) V6Allow.start(app);
        Thread t = new Thread(() -> {
            if (forceHeal) {
                healDeadTunnel(app);
            } else if (forceBind) {
                if (BUSY.compareAndSet(false, true)) {
                    try {
                        LogBuf.add("IPv6 放行自检：开始强制测试一次 mv6 联动放行闭环");
                        ensureIpv6Allowed(app, true);
                    } finally {
                        BUSY.set(false);
                    }
                }
            } else {
                preAllowCurrentIpv6(app, true);
            }
        }, "cf-v6allow-debug");
        t.setDaemon(true);
        t.start();
    }

    private static String shortV6(String v6) {
        if (v6 == null || v6.length() < 8) return String.valueOf(v6);
        return v6.substring(0, v6.indexOf(':')) + ":…:" + v6.substring(v6.lastIndexOf(':') + 1);
    }
}
