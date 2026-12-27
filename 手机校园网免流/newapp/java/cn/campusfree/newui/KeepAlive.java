package cn.campusfree.newui;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.Uri;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 防踢保活（对齐电脑端 campus_keepalive.py）：
 * 校园网门户（Dr.COM）约 30 分钟没有 IPv4 用户平面转发流量会自动踢下线。
 * 本模块默认每 10 分钟仅向校内免费目标（202.113.32.6 / 202.113.32.50 / www.cauc.edu.cn）发送极少量报文（几 KB 量级），
 * 随后查询门户 chkstatus 确认会话在线。
 *
 * 物理 Wi-Fi 路由（真机实测 HyperOS + usque VPN 下 Java Network.bindSocket 报 EPERM、bindProcessToNetwork 返回 false）：
 *  1) wifi.bindSocket 单 socket 绑定可用时优先使用（无 VPN 或系统允许时）；
 *  2) 否则尝试临时 bindProcessToNetwork(wifi)，finally 立即恢复原绑定；
 *  3) 两者均被系统拒绝时走 iface-tools：调用系统自带 ping / curl 指定 -I wlan0 / --interface wlan0
 *     （内部 SO_BINDTODEVICE 命中 Android 策略路由中无 UID 限制的 oif 规则查 wlan0 路由表，绕开 netd 权限检查，
 *      真机实测源 IP 为物理 Wi-Fi IPv4，不经 usque tun0）；
 *  4) 以上全不可用才回退默认路由并如实标记 fallback（不把估算字节当成功）。
 *
 * 工作范围与开关：
 *  - 独立开关 Prefs.keepalive（默认开启），不依赖自动连接 auto 开关；两者任一开启即保持 WatchService 前台服务运行；
 *  - 仅在校园网名单内 SSID 工作，切手机热点等名单外 Wi-Fi 自动休眠（30s 自检或网络回调唤醒）；
 *  - 连续两次确认门户离线时按 240s 冷却发通知引导打开门户登录（不存账号密码，不后台乱弹 Activity）。
 */
public final class KeepAlive {
    private KeepAlive() {}

    /** 校内免费保活目标（与电脑端 keepalive_config.json 一致）。 */
    private static final String[] TARGET_IPS = {"202.113.32.6", "202.113.32.50"};
    private static final String HTTP_URL = "http://www.cauc.edu.cn/";
    private static final String HTTP_HOST = "www.cauc.edu.cn";
    private static final String PORTAL_HOST = "192.168.100.200";
    private static final String DNS_DOMAIN = "www.cauc.edu.cn";

    /** 保活间隔：10 分钟（与电脑端 interval_sec=600 一致，小于 30 分钟空闲踢线阈值）。 */
    public static final long INTERVAL_MS = 600_000L;
    /** 空闲/休眠自检间隔。 */
    private static final long IDLE_POLL_MS = 30_000L;
    /** 掉线提醒冷却（对齐电脑端 relogin_cooldown_sec=240）。 */
    private static final long ALERT_COOLDOWN_MS = 240_000L;
    /** 网络回调 nudge 最小间隔，避免 Wi-Fi 抖动刷屏。 */
    private static final long NUDGE_MIN_GAP_MS = 60_000L;

    private static final String CH_ALERT = "cf_keepalive";
    private static final int NID_ALERT = 2010;
    private static final Object LOCK = new Object();
    private static long generation = 0;

    // ---- 供界面 / 状态读取的实时状态 ----
    public static volatile boolean running = false;
    /** 当前是否处于校园网保活工作态（非名单 Wi-Fi 下为 false，即休眠）。 */
    public static volatile boolean activeNow = false;
    public static volatile long lastBeatTs = 0L;
    public static volatile boolean lastOk = false;
    public static volatile String lastMsg = "";
    /** 1 = 门户在线，0 = 门户离线，-1 = 尚未查询或查询失败。 */
    public static volatile int portalOnline = -1;
    /** 上次保活路由方式：wifi-bind / proc-bind / iface-tools / fallback。 */
    public static volatile String lastRouteMode = "-";
    private static volatile long nextDueElapsed = 0L;
    private static long lastNudgeTs = 0L;
    private static String lastIdleNote = "";

    public static long nextBeatInSec() {
        if (!activeNow || nextDueElapsed <= 0) return -1;
        long rem = nextDueElapsed - SystemClock.elapsedRealtime();
        return rem <= 0 ? 0 : rem / 1000L;
    }

    /** 由 WatchService 启动 / 拉起时调用，按代际保证同一时刻只有一个工作线程。 */
    public static void start(Context c) {
        final Context app = c.getApplicationContext();
        synchronized (LOCK) {
            generation++;
            final long gen = generation;
            running = true;
            Thread t = new Thread(() -> loop(app, gen), "cf-keepalive");
            t.setDaemon(true);
            t.start();
            LOCK.notifyAll();
        }
        triggerIfStale(app);
    }

    /** 开关关闭时调用：递增代际使旧工作线程退出循环。 */
    public static void stop() {
        synchronized (LOCK) {
            generation++;
            running = false;
            activeNow = false;
            nextDueElapsed = 0L;
            LOCK.notifyAll();
        }
    }

    /** 手动「立即保活」：唤醒工作线程马上跑一轮。 */
    public static void triggerNow(Context c) {
        synchronized (LOCK) {
            if (!running) {
                start(c);
                return;
            }
            nextDueElapsed = 0L;
            LOCK.notifyAll();
        }
    }

    /** 网络回调触发：仅唤醒循环检查状态（60s 内只 nudge 一次）。 */
    public static void nudge() {
        long now = SystemClock.elapsedRealtime();
        synchronized (LOCK) {
            if (now - lastNudgeTs < NUDGE_MIN_GAP_MS) return;
            lastNudgeTs = now;
            LOCK.notifyAll();
        }
    }

    private static void triggerIfStale(Context c) {
        synchronized (LOCK) {
            if (lastBeatTs == 0L || nextDueElapsed <= SystemClock.elapsedRealtime()) {
                nextDueElapsed = 0L;
                LOCK.notifyAll();
            }
        }
    }

    private static void loop(Context c, long gen) {
        while (true) {
            synchronized (LOCK) {
                if (gen != generation) return;
            }
            long sleepMs = IDLE_POLL_MS;
            try {
                boolean enabled = Prefs.keepalive(c);
                Network wifi = enabled ? NetState.wifiNetwork(c) : null;
                CampusCheck chk = checkCampus(c, wifi);

                if (!enabled) {
                    activeNow = false;
                    noteIdle("防踢保活已关闭");
                } else if (!chk.ok) {
                    activeNow = false;
                    nextDueElapsed = 0L;
                    noteIdle("防踢保活休眠：" + chk.reason);
                } else {
                    if (!activeNow) {
                        LogBuf.add("防踢保活：进入校园网 " + (chk.ssid == null ? "" : chk.ssid) + "，开始保活");
                    }
                    activeNow = true;
                    lastIdleNote = "";
                    long now = SystemClock.elapsedRealtime();
                    if (nextDueElapsed <= 0L || now >= nextDueElapsed) {
                        beatOnce(c, wifi);
                        nextDueElapsed = SystemClock.elapsedRealtime() + INTERVAL_MS;
                    }
                    long rem = nextDueElapsed - SystemClock.elapsedRealtime();
                    sleepMs = Math.min(Math.max(rem, 1000L), IDLE_POLL_MS);
                }
            } catch (Throwable t) {
                LogBuf.add("防踢保活循环异常: " + brief(t));
                sleepMs = 15_000L;
            }
            try {
                synchronized (LOCK) {
                    if (gen != generation) return;
                    if (sleepMs > 0) LOCK.wait(sleepMs);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static void noteIdle(String text) {
        if (!text.equals(lastIdleNote)) {
            lastIdleNote = text;
            LogBuf.add(text);
        }
    }

    private static final class CampusCheck {
        final boolean ok;
        final String ssid;
        final String reason;
        CampusCheck(boolean ok, String ssid, String reason) {
            this.ok = ok; this.ssid = ssid; this.reason = reason;
        }
    }

    /**
     * 保活生效环境：物理 Wi-Fi 在连 + SSID 在名单内。
     * 不强制要求 IPv6 默认路由（IPv6 暂缺时门户 IPv4 会话照样需要防踢）；
     * 读不到 SSID 时仅在具备教育网 IPv6 前缀时工作（防止误连外部热点误发包）。
     */
    private static CampusCheck checkCampus(Context c, Network wifi) {
        if (wifi == null) return new CampusCheck(false, null, "未连接 Wi-Fi");
        String ssid = NetState.ssid(c);
        if (ssid != null) {
            boolean inList = Prefs.matches(Prefs.ssids(c), ssid);
            if (!inList) return new CampusCheck(false, ssid, "当前 Wi-Fi「" + ssid + "」不在校园网名单");
            return new CampusCheck(true, ssid, "");
        }
        boolean[] v6 = NetState.wifiV6(c);
        if (v6[1]) return new CampusCheck(true, null, "");
        return new CampusCheck(false, null, "读不到 Wi-Fi 名称（需定位权限），为避免在热点误发包先休眠");
    }

    private static String brief(Throwable t) {
        if (t == null) return "";
        String m = t.getMessage();
        String s = t.getClass().getSimpleName() + (m != null && !m.isEmpty() ? ":" + m : "");
        return s.length() > 90 ? s.substring(0, 90) : s;
    }

    private static String fmtKb(int bytes) {
        return String.format(Locale.ROOT, "%.1fKB", bytes / 1024.0);
    }

    private static final class PortalSnap {
        boolean queried = false;
        boolean online = false;
        long flow = -1;
    }

    private static final class BeatOutcome {
        String routeMode = "fallback";
        int sentB = 0, recvB = 0, okTargets = 0;
        PortalSnap portal = new PortalSnap();
        String detail = "";
    }

    /** 执行一轮保活并更新状态 / 日志 / 掉线提醒。 */
    private static synchronized void beatOnce(Context c, Network wifi) {
        long startElapsed = SystemClock.elapsedRealtime();
        BeatOutcome out = null;
        StringBuilder bindErr = new StringBuilder();

        boolean perSocket = probeBindSocket(wifi, bindErr);
        if (perSocket) {
            out = runJavaBeat(c, wifi, true, "wifi-bind");
        } else {
            ConnectivityManager cm = NetState.cm(c);
            boolean procBound = false;
            Network prevNet = null;
            if (wifi != null && cm != null) {
                try {
                    prevNet = cm.getBoundNetworkForProcess();
                    procBound = cm.bindProcessToNetwork(wifi);
                    if (!procBound) bindErr.append("procRet:false ");
                } catch (Throwable t) {
                    bindErr.append("proc:").append(brief(t)).append(' ');
                }
            }
            if (procBound) {
                try {
                    out = runJavaBeat(c, wifi, false, "proc-bind");
                } finally {
                    try { cm.bindProcessToNetwork(prevNet); } catch (Throwable ignored) {}
                }
            } else {
                String iface = wifiInterfaceName(c, wifi);
                if (iface != null) out = beatViaIfaceTools(c, iface);
                if (out == null || "fallback".equals(out.routeMode)) {
                    String toolDetail = out != null ? out.detail : "ifaceName=null";
                    out = runJavaBeat(c, null, false, "fallback");
                    out.detail = (toolDetail + " " + out.detail).trim();
                    bindErr.setLength(0);
                    bindErr.append(toolDetail);
                }
            }
        }

        lastRouteMode = out.routeMode;
        lastBeatTs = System.currentTimeMillis();
        lastOk = (out.recvB > 0 || ("iface-tools".equals(out.routeMode) && out.okTargets > 0));
        portalOnline = out.portal.queried ? (out.portal.online ? 1 : 0) : -1;

        StringBuilder msg = new StringBuilder();
        msg.append("发 ").append(fmtKb(out.sentB)).append("/收 ").append(fmtKb(out.recvB))
           .append(" · 门户").append(out.portal.queried ? (out.portal.online ? "在线" : "离线") : "状态未知");
        lastMsg = msg.toString();

        LogBuf.add(String.format(Locale.ROOT,
                "防踢保活：%s · 用时 %dms · 路由=%s%s%s",
                msg, SystemClock.elapsedRealtime() - startElapsed, out.routeMode,
                out.portal.flow >= 0 ? " flow=" + out.portal.flow : "",
                out.detail != null && out.detail.length() > 0 && (out.recvB == 0 || !lastOk)
                        ? " | " + out.detail : ""));

        if (out.portal.queried && !out.portal.online) {
            long nowWall = System.currentTimeMillis();
            long lastAlert = Prefs.kaLastAlertTs(c);
            if (nowWall - lastAlert >= ALERT_COOLDOWN_MS) {
                Prefs.setKaLastAlertTs(c, nowWall);
                LogBuf.add("防踢保活：检测到校园网门户账号离线（冷却 240s），已发通知提醒登录");
                notifyOffline(c);
            } else {
                LogBuf.add("防踢保活：门户离线，距上次提醒不足 240s，暂不重复提醒");
            }
        }
    }

    private static boolean probeBindSocket(Network wifi, StringBuilder errOut) {
        if (wifi == null) return false;
        Socket s = null;
        try {
            s = new Socket();
            wifi.bindSocket(s);
            return true;
        } catch (Throwable t) {
            if (errOut != null) errOut.append(brief(t));
            return false;
        } finally {
            try { if (s != null) s.close(); } catch (Throwable ignored) {}
        }
    }

    private static String wifiInterfaceName(Context c, Network wifi) {
        if (wifi == null) return null;
        try {
            ConnectivityManager cm = NetState.cm(c);
            LinkProperties lp = cm != null ? cm.getLinkProperties(wifi) : null;
            String s = lp != null ? lp.getInterfaceName() : null;
            return (s != null && s.matches("[A-Za-z0-9_]+")) ? s : null;
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------ Java Socket 路径（wifi-bind / proc-bind / fallback）
    private static BeatOutcome runJavaBeat(Context c, Network wifi, boolean perSocket, String mode) {
        BeatOutcome out = new BeatOutcome();
        out.routeMode = mode;
        boolean[] tOk = new boolean[TARGET_IPS.length];
        StringBuilder detail = new StringBuilder();

        for (int ti = 0; ti < TARGET_IPS.length; ti++) {
            String ip = TARGET_IPS[ti];
            for (int i = 0; i < 2; i++) {
                int[] dns = sendDnsOnce(perSocket ? wifi : null, ip, 1200, detail);
                out.sentB += dns[0];
                out.recvB += dns[1];
                if (dns[1] > 0) tOk[ti] = true;
            }
        }

        int[] hr = httpPort80Once(perSocket ? wifi : null, TARGET_IPS[1], detail);
        out.sentB += hr[0];
        out.recvB += hr[1];
        if (hr[1] > 0) tOk[1] = true;

        for (boolean ok : tOk) if (ok) out.okTargets++;
        out.portal = queryPortalJava(c, perSocket ? wifi : null);
        out.detail = detail.toString().trim();
        return out;
    }

    private static byte[] buildDnsQuery(String domain) {
        Random rnd = new Random();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int tid = rnd.nextInt(65535) + 1;
        byte[] hdr = {
                (byte) (tid >> 8), (byte) tid, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00,
                0x00, 0x00, 0x00, 0x00
        };
        bos.write(hdr, 0, hdr.length);
        for (String part : domain.split("\\.")) {
            byte[] p = part.getBytes(StandardCharsets.US_ASCII);
            bos.write(p.length);
            bos.write(p, 0, p.length);
        }
        bos.write(0);
        byte[] tail = {0x00, 0x01, 0x00, 0x01};
        bos.write(tail, 0, tail.length);
        return bos.toByteArray();
    }

    private static int[] sendDnsOnce(Network wifi, String ip, int timeoutMs, StringBuilder errOut) {
        int sent = 0, received = 0;
        DatagramSocket ds = null;
        try {
            ds = new DatagramSocket();
            ds.setSoTimeout(timeoutMs);
            if (wifi != null) wifi.bindSocket(ds);
            byte[] q = buildDnsQuery(DNS_DOMAIN);
            ds.send(new DatagramPacket(q, q.length, InetAddress.getByName(ip), 53));
            sent += q.length + 28;
            byte[] buf = new byte[2048];
            DatagramPacket rp = new DatagramPacket(buf, buf.length);
            try {
                ds.receive(rp);
                received += rp.getLength();
            } catch (Throwable ignored) {}
        } catch (Throwable t) {
            errOut.append(ip).append(" udp:").append(brief(t)).append(' ');
        } finally {
            try { if (ds != null) ds.close(); } catch (Throwable ignored) {}
        }
        return new int[]{sent, received};
    }

    private static int[] httpPort80Once(Network wifi, String ip, StringBuilder errOut) {
        int sent = 0, received = 0;
        Socket s = null;
        try {
            s = new Socket();
            if (wifi != null) wifi.bindSocket(s);
            s.connect(new InetSocketAddress(InetAddress.getByName(ip), 80), 2500);
            s.setSoTimeout(2000);
            byte[] req = ("GET / HTTP/1.0\r\nHost: " + HTTP_HOST + "\r\nUser-Agent: Mozilla/5.0\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII);
            OutputStream out = s.getOutputStream();
            out.write(req);
            out.flush();
            sent += req.length + 52;
            InputStream in = s.getInputStream();
            byte[] buf = new byte[4096];
            int n;
            long deadline = SystemClock.elapsedRealtime() + 3000L;
            while (received < 16384 && SystemClock.elapsedRealtime() < deadline
                    && (n = in.read(buf, 0, Math.min(buf.length, 16384 - received))) != -1) {
                received += n;
            }
        } catch (Throwable t) {
            errOut.append(ip).append(" http:").append(brief(t)).append(' ');
        } finally {
            try { if (s != null) s.close(); } catch (Throwable ignored) {}
        }
        return new int[]{sent, received};
    }

    private static final Pattern JSON_OBJ = Pattern.compile("\\{[\\s\\S]*\\}");

    private static PortalSnap parsePortalBody(String text) {
        PortalSnap ps = new PortalSnap();
        if (text == null) return ps;
        try {
            Matcher m = JSON_OBJ.matcher(text);
            if (!m.find()) return ps;
            JSONObject d = new JSONObject(m.group());
            int result;
            try { result = Integer.parseInt(d.optString("result", "0").trim()); }
            catch (Throwable e) { result = 0; }
            String uid = d.optString("uid", "").trim();
            ps.online = (result == 1) && !uid.isEmpty();
            try { ps.flow = Long.parseLong(d.optString("flow", "-1").trim()); } catch (Throwable ignored) {}
            ps.queried = true;
        } catch (Throwable ignored) {}
        return ps;
    }

    private static PortalSnap queryPortalJava(Context c, Network wifi) {
        PortalSnap ps = new PortalSnap();
        String urlStr = "http://" + PORTAL_HOST + "/drcom/chkstatus?callback=cb&_t="
                + String.format(Locale.ROOT, "%.3f", System.currentTimeMillis() / 1000.0);
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            URL url = new URL(urlStr);
            if (wifi != null) {
                try { conn = (HttpURLConnection) wifi.openConnection(url); } catch (Throwable ignored) { conn = null; }
            }
            if (conn == null) conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(3500);
            conn.setReadTimeout(3500);
            conn.setUseCaches(false);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Connection", "close");
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) CampusFree");
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return ps;
            in = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while (bos.size() < 128 * 1024 && (n = in.read(buf)) != -1) bos.write(buf, 0, n);
            ps = parsePortalBody(new String(bos.toByteArray(), StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
            try { if (conn != null) conn.disconnect(); } catch (Throwable ignored) {}
        }
        return ps;
    }

    // ------------------------------------------------------------ iface-tools 路径（SO_BINDTODEVICE 子进程）
    private static final class CmdOut {
        boolean execFailed = false;
        String out = "";
        String err = "";
    }

    /** 子进程输出写临时文件 + 超时强杀，避免管道缓冲满阻塞与 EOF 挂死（对齐电脑端 run_cmd）。 */
    private static CmdOut runCmd(Context c, long timeoutMs, String... argv) {
        CmdOut r = new CmdOut();
        File tmp = null;
        Process p = null;
        try {
            tmp = File.createTempFile("cf_ka_", ".txt", c.getCacheDir());
            ProcessBuilder pb = new ProcessBuilder(argv);
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.to(tmp));
            p = pb.start();
            boolean finished = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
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

    private static final Pattern PING_TX = Pattern.compile("(\\d+)\\s+packets\\s+transmitted");
    private static final Pattern PING_RX = Pattern.compile("(\\d+)\\s+(?:packets\\s+)?received");
    private static final Pattern CURL_STAT = Pattern.compile("CFSTAT:(\\d+):(\\d+):(\\d+)");

    /**
     * 通过系统 ping / curl 绑定物理接口名（SO_BINDTODEVICE=wlan0）发包。
     * 命中 ip rule 中无 UID 限制的 oif 路由规则查 wlan0 路由表，绕开 Java bindSocket 的 EPERM。
     * 实测：ICMP 上行到 202.113.32.6/.50（禁 ping 不回包），HTTP GET www.cauc.edu.cn 拿到真实 301 响应（双向 TCP 流量）。
     */
    private static BeatOutcome beatViaIfaceTools(Context c, String iface) {
        BeatOutcome out = new BeatOutcome();
        out.routeMode = "iface-tools";
        int txPkts = 0, rxPkts = 0, httpOkCount = 0;
        boolean pingRan = false;
        StringBuilder errSb = new StringBuilder();

        for (String ip : TARGET_IPS) {
            CmdOut ping = runCmd(c, 3500, "/system/bin/ping", "-c", "3", "-i", "0.2", "-W", "1", "-I", iface, ip);
            if (ping.execFailed) {
                errSb.append("ping:").append(ping.err).append(' ');
                continue;
            }
            pingRan = true;
            Matcher mTx = PING_TX.matcher(ping.out);
            Matcher mRx = PING_RX.matcher(ping.out);
            if (mTx.find()) txPkts += Integer.parseInt(mTx.group(1));
            if (mRx.find()) rxPkts += Integer.parseInt(mRx.group(1));
        }

        // 对校园官网（与电脑端 DNS 查询同域名 www.cauc.edu.cn）发 2 次真实 HTTP GET，拿双向 TCP 字节
        for (int i = 0; i < 2; i++) {
            CmdOut http = runCmd(c, 4000, "/system/bin/curl", "-s", "-o", "/dev/null",
                    "-w", "CFSTAT:%{http_code}:%{size_download}:%{size_upload}",
                    "--interface", iface, "--connect-timeout", "2", "--max-time", "3", HTTP_URL);
            if (!http.execFailed) {
                Matcher mc = CURL_STAT.matcher(http.out);
                if (mc.find()) {
                    long code = Long.parseLong(mc.group(1));
                    int dl = Integer.parseInt(mc.group(2));
                    int ul = Integer.parseInt(mc.group(3));
                    out.recvB += dl;
                    out.sentB += ul;
                    if (code >= 200 && code < 400) httpOkCount++;
                }
            }
        }

        out.sentB += txPkts * 92;   // ICMP IPv4 包 + 链路头约 92B（对齐电脑端口径）
        out.recvB += rxPkts * 92;
        out.okTargets = Math.min(2, (httpOkCount > 0 ? httpOkCount : 0) + (txPkts > 0 ? 1 : 0));

        // 门户在线状态也用绑定 wlan0 的 curl 查（避免 VPN 内网 throw 路由干扰）
        CmdOut pc = runCmd(c, 5000, "/system/bin/curl", "-s", "--interface", iface, "--max-time", "4",
                "http://" + PORTAL_HOST + "/drcom/chkstatus?callback=cb");
        if (!pc.execFailed) {
            out.portal = parsePortalBody(pc.out);
            if (out.portal.queried && !out.portal.online) {
                try { Thread.sleep(2000L); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                CmdOut pc2 = runCmd(c, 5000, "/system/bin/curl", "-s", "--interface", iface, "--max-time", "4",
                        "http://" + PORTAL_HOST + "/drcom/chkstatus?callback=cb");
                if (!pc2.execFailed) out.portal = parsePortalBody(pc2.out);
            }
        }

        if (!pingRan && out.recvB == 0) {
            out.detail = "iface 工具不可用: " + errSb.toString().trim();
        }
        return out;
    }

    private static void notifyOffline(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (nm.getNotificationChannel(CH_ALERT) == null) {
                NotificationChannel ch = new NotificationChannel(CH_ALERT, "防踢保活提醒", NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("校园网门户会话离线提醒");
                nm.createNotificationChannel(ch);
            }
            Intent it = new Intent(Intent.ACTION_VIEW, Uri.parse("http://" + PORTAL_HOST + "/"));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(c, 1, it,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(c, CH_ALERT)
                    .setSmallIcon(R.drawable.ic_notify)
                    .setContentTitle("校园网账号已掉线")
                    .setContentText("防踢保活检测到门户会话离线，点按打开门户重新登录")
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(NID_ALERT, n);
        } catch (Throwable t) {
            LogBuf.add("防踢保活掉线通知发送失败: " + t);
        }
    }
}
