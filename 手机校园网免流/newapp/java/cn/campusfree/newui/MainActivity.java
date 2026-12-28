package cn.campusfree.newui;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 新版界面主界面：WebView 承载改版 UI，JS 通过 CF 桥读取真实状态并触发系统设置 / usque / 检测。
 */
public class MainActivity extends Activity {
    private static final int REQ_PERM = 10;

    /** usque 的 IPv6 端点（仅 IPv6）：修复时用它探测校园网 IPv6 出口是否真的可达。 */
    private static final String USQUE_V6_ENDPOINT = "2606:4700:104::2";
    /** 校园网门户入口（IPv4 可访问，会按状态跳转到登录页 / 注销页）。 */
    private static final String PORTAL_URL = "http://192.168.100.200/";
    private static final String PORTAL_BASE_DEFAULT = "http://192.168.100.200";

    private static final String USQUE_PARAMS =
            "usque → 设置 → 高级网络设置（端点：自定义 / 手动输入）：\n"
            + "端点选择：自定义\n"
            + "端点 IPv4：162.159.198.2\n"
            + "端点 IPv6：2606:4700:104::2\n"
            + "端口：443\n"
            + "SNI：speed.cloudflare.com\n"
            + "端点 IP 偏好：仅 IPv6\n"
            + "传输协议：自动\n"
            + "填完点底部「应用修改」→ 断开 usque → 重新点「连接」。";

    private WebView web;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private int pendingTab = -1;   // 供 adb / 外部 Intent 指定初始或切换的 Tab（0 总览 / 1 引导 / 2 日志）
    private AccessibilityManager a11yMgr;
    private boolean a11yListenerOn = false;
    // 无障碍总开关变化时立即刷新页面（单个服务开关切换 + 从设置返回由 onResume 刷新兜底）
    private final AccessibilityManager.AccessibilityStateChangeListener a11yListener = enabled -> runOnUiThread(this::syncUi);

    private void readTabExtra(Intent intent) {
        if (intent != null && intent.hasExtra("cf_tab")) {
            int t = intent.getIntExtra("cf_tab", -1);
            if (t >= 0 && t <= 2) pendingTab = t;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setupBars();
        enableWebDebugIfRequested(getIntent());
        buildWeb();
        readTabExtra(getIntent());
        if (Prefs.auto(this) || Prefs.keepalive(this)) startWatcher();
        handleV6AllowExtra(getIntent());
        ensurePermissions();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        enableWebDebugIfRequested(intent);
        readTabExtra(intent);
        handleV6AllowExtra(intent);
        syncUi();
    }

    /** 显式 adb extra（cf_v6check / cf_v6bind / cf_v6heal）触发一次后台 IPv6 放行或自愈自测。 */
    private void handleV6AllowExtra(Intent it) {
        if (it == null) return;
        boolean heal = it.getBooleanExtra("cf_v6heal", false);
        boolean bind = it.getBooleanExtra("cf_v6bind", false);
        boolean check = it.getBooleanExtra("cf_v6check", false);
        if (heal || bind || check) {
            V6Allow.requestDebugRun(this, heal, bind || !check);
        }
    }

    /** 仅当显式传入 cf_debug=true（adb 调试用）时打开 WebView 调试；正常启动/切换都会复位为关闭。 */
    private void enableWebDebugIfRequested(Intent intent) {
        if (intent == null) return;
        try { WebView.setWebContentsDebuggingEnabled(intent.getBooleanExtra("cf_debug", false)); } catch (Throwable ignored) {}
    }

    @Override
    protected void onResume() {
        super.onResume();
        if ((Prefs.auto(this) || Prefs.keepalive(this)) && !WatchService.running) startWatcher();
        registerA11yListener();
        syncUi();
    }

    @Override
    protected void onPause() {
        unregisterA11yListener();
        super.onPause();
    }

    private void registerA11yListener() {
        if (a11yListenerOn) return;
        try {
            if (a11yMgr == null) a11yMgr = (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
            if (a11yMgr != null) {
                a11yMgr.addAccessibilityStateChangeListener(a11yListener);
                a11yListenerOn = true;
            }
        } catch (Throwable ignored) {}
    }

    private void unregisterA11yListener() {
        if (!a11yListenerOn) return;
        try {
            if (a11yMgr != null) a11yMgr.removeAccessibilityStateChangeListener(a11yListener);
        } catch (Throwable ignored) {}
        a11yListenerOn = false;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        pool.shutdownNow();
        if (web != null) {
            try { web.removeJavascriptInterface("CF"); } catch (Throwable ignored) {}
            try { web.destroy(); } catch (Throwable ignored) {}
            web = null;
        }
    }
    private void setupBars() {
        try {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            getWindow().setStatusBarColor(0xFFF3F6FB);
            getWindow().setNavigationBarColor(0xFFFFFFFF);
            int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        } catch (Throwable ignored) {}
    }

    private void buildWeb() {
        WebView w = new WebView(this);
        web = w;
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);
        w.setBackgroundColor(0xFFF3F6FB);
        w.setOverScrollMode(View.OVER_SCROLL_NEVER);
        w.addJavascriptInterface(new Bridge(), "CF");
        setContentView(w);
        w.loadUrl("file:///android_asset/www/index.html");
    }

    private void syncUi() {
        if (web == null) return;
        String js = "window.__cfResume&&window.__cfResume()";
        if (pendingTab >= 0) {
            js += ";window.__cfTab&&window.__cfTab(" + pendingTab + ")";
            pendingTab = -1;
        }
        try { web.evaluateJavascript(js, null); } catch (Throwable ignored) {}
    }

    private void ensurePermissions() {
        ArrayList<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            need.add("android.permission.POST_NOTIFICATIONS");
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), REQ_PERM);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM) {
            boolean loc = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            toast(loc ? "定位权限已授予" : "定位权限未授予：无法读取 Wi-Fi 名称");
            syncUi();
        }
    }

    private boolean isUsqueInstalled() {
        try {
            getPackageManager().getPackageInfo(Prefs.USQUE, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean locationSwitchOn() {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
                if (lm != null) return lm.isLocationEnabled();
            }
            return Settings.Secure.getInt(getContentResolver(), Settings.Secure.LOCATION_MODE) != 0;
        } catch (Throwable t) {
            return true;
        }
    }

    /** 本包无障碍服务是否已在系统设置中启用（比 AutoClickService.connected 可靠：服务被系统延迟绑定时不误报未开启）。 */
    private boolean a11yEnabled() {
        try {
            // 总开关关闭时即便列表里还留着本服务，系统也不会绑定，按“未开启”处理
            int on = Settings.Secure.getInt(getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 0);
            if (on != 1) return false;
            String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (s != null) {
                ComponentName want = new ComponentName(this, AutoClickService.class);
                for (String e : s.split(":")) {
                    ComponentName cn = ComponentName.unflattenFromString(e.trim());
                    if (want.equals(cn)) return true;
                }
                return false;
            }
            return AutoClickService.connected;
        } catch (Throwable t) {
            return AutoClickService.connected;
        }
    }

    private boolean overlayAllowed() {
        try {
            return Settings.canDrawOverlays(this);
        } catch (Throwable t) {
            return false;
        }
    }

    private void startWatcher() {
        try {
            Intent i = new Intent(this, WatchService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        } catch (Throwable t) {
            toast("启动自动连接服务失败: " + t);
            LogBuf.add("启动自动连接服务失败: " + t);
        }
    }

    private void stopWatcher() {
        try {
            stopService(new Intent(this, WatchService.class));
            LogBuf.add("自动连接服务已停止");
        } catch (Throwable ignored) {}
    }

    /** 修复中途失败需要用户看报告卡时，把本应用切回前台（不重建任务栈）。 */
    private void bringSelfToFront() {
        try {
            Intent it = getPackageManager().getLaunchIntentForPackage(getPackageName());
            if (it != null) {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                startActivity(it);
            }
        } catch (Throwable ignored) {}
    }

    private void launchUsque() {
        try {
            Intent it = getPackageManager().getLaunchIntentForPackage(Prefs.USQUE);
            if (it == null) {
                toast("未安装 usque（" + Prefs.USQUE + "）");
                LogBuf.add("未安装 usque");
                return;
            }
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(it);
        } catch (Throwable t) {
            toast("打开 usque 失败: " + t);
            LogBuf.add("打开 usque 失败: " + t);
        }
    }

    private void doAction(String name) {
        if (name == null) return;
        try {
            switch (name) {
                case "openWifi":
                    LogBuf.add("手动：打开 WLAN 设置");
                    startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
                    break;
                case "askLocation":
                    if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, REQ_PERM);
                    } else if (!locationSwitchOn()) {
                        toast("请打开系统“位置信息”开关");
                        startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                    } else {
                        toast("定位权限已授权，位置信息已开启");
                    }
                    break;
                case "openA11y":
                    LogBuf.add("手动：打开无障碍设置");
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    toast("在无障碍列表里开启「校园网免流新版 · 自动连接」");
                    break;
                case "openOverlay":
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                    } catch (Throwable t) {
                        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
                    }
                    toast("允许“显示在其他应用上层”；小米还需在“后台弹出界面”里允许本应用");
                    break;
                case "openUsque":
                    LogBuf.add("手动：打开 usque");
                    launchUsque();
                    break;
                case "openPortal":
                    LogBuf.add("手动：打开校园网门户登录页");
                    openPortal();
                    break;
                case "wizardOpenUsque":
                    LogBuf.add("向导：打开 usque（去 设置 → 高级网络设置）");
                    launchUsque();
                    break;
                case "openVpnSettings":
                    try {
                        startActivity(new Intent(Settings.ACTION_VPN_SETTINGS));
                    } catch (Throwable t) {
                        startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
                    }
                    toast("「始终开启的 VPN」「屏蔽未使用 VPN 的所有连接」两项保持关闭，不要打开");
                    break;
                case "openBattery":
                    try {
                        startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
                    } catch (Throwable t) {
                        startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    }
                    break;
                case "openDetails":
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                    break;
                default:
                    break;
            }
        } catch (Throwable t) {
            toast("无法打开系统页面: " + t);
            LogBuf.add("打开系统页面失败(" + name + "): " + t);
        }
    }

    /** 打开校园网门户页（登录 / 注销）。 */
    private void openPortal() {
        openPortalUrl(PORTAL_URL);
    }

    private void openPortalUrl(String url) {
        try {
            Intent it = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
        } catch (Throwable t) {
            LogBuf.add("打开校园网门户页失败: " + t);
        }
    }

    /**
     * 探测校园网 IPv6 出口：把 socket 绑定到 Wi-Fi 网络（避免默认网络是移动数据或残留 VPN 时误判），
     * 连接 usque 的 IPv6 端点 TCP 443。连上说明 Wi-Fi 的 IPv6 能出公网；失败多半是门户只授权了 IPv4（v6ip='::'）。
     * 注意：80 端口返回 302 是未认证强制跳门户的假通，必须测 443。
     */
    private boolean probeUsqueV6(int timeoutMs) {
        return probeUsqueV6(NetState.wifiNetwork(this), timeoutMs);
    }

    private volatile String lastProbeErr = "";
    private volatile String lastHttpErr = "";

    private static String errBrief(Throwable t) {
        if (t == null) return "unknown";
        String m = t.getMessage();
        return t.getClass().getSimpleName() + (m != null && !m.isEmpty() ? "(" + m + ")" : "");
    }

    private boolean probeUsqueV6(Network wifi, int timeoutMs) {
        lastProbeErr = "";
        Socket s = null;
        try {
            s = new Socket();
            if (wifi != null) wifi.bindSocket(s);
            s.connect(new InetSocketAddress(InetAddress.getByName(USQUE_V6_ENDPOINT), 443), timeoutMs);
            return true;
        } catch (Throwable t) {
            lastProbeErr = errBrief(t);
        } finally {
            try { if (s != null) s.close(); } catch (Throwable ignored) {}
        }
        // 回退仅限无 VPN 接口时：VPN 仍在时默认路由的 IPv6 出口是 tun0，直连回退会把包送进死隧道并把源地址选成 VPN 地址
        if (NetState.vpnActive(this)) {
            lastProbeErr = lastProbeErr + "（VPN 接口仍在，已跳过默认路由回退避免走进 tun0）";
            return false;
        }
        Socket s2 = null;
        try {
            s2 = new Socket();
            s2.connect(new InetSocketAddress(InetAddress.getByName(USQUE_V6_ENDPOINT), 443), timeoutMs);
            return true;
        } catch (Throwable t2) {
            lastProbeErr = lastProbeErr + " / 直连回退 " + errBrief(t2);
            return false;
        } finally {
            try { if (s2 != null) s2.close(); } catch (Throwable ignored) {}
        }
    }

    /** 把 HTTP GET 显式绑定到指定 Network（Wi-Fi），失败时回退默认连接（usque 对内网 192.168/16 路由为 throw 直连）。 */
    private String httpGetOnNetwork(Network net, String urlStr, int timeoutMs) {
        String r = httpGetConn(net != null ? openConnSafe(net, urlStr) : openDefaultSafe(urlStr), timeoutMs, true);
        return r;
    }

    private HttpURLConnection openConnSafe(Network net, String urlStr) {
        try {
            return (HttpURLConnection) net.openConnection(new URL(urlStr));
        } catch (Throwable t) {
            lastHttpErr = "Wi-Fi 绑定连接失败 " + errBrief(t);
            // VPN 活跃时不回退默认连接（IPv6/默认路由可能仍指向坏隧道），只有无 VPN 时才回退
            if (NetState.vpnActive(this)) return null;
            return openDefaultSafe(urlStr);
        }
    }

    private HttpURLConnection openDefaultSafe(String urlStr) {
        try {
            return (HttpURLConnection) new URL(urlStr).openConnection();
        } catch (Throwable t) {
            lastHttpErr = errBrief(t);
            return null;
        }
    }

    private String httpGetConn(HttpURLConnection c, int timeoutMs, boolean allowFallback) {
        if (c == null) return null;
        InputStream in = null;
        try {
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("Cache-Control", "no-cache");
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) CampusFree");
            int code = c.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) { lastHttpErr = "HTTP " + code; return null; }
            in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while (bos.size() < 512 * 1024 && (n = in.read(buf, 0, Math.min(buf.length, 512 * 1024 - bos.size()))) != -1) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            lastHttpErr = errBrief(t);
            return null;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
            if (c != null) c.disconnect();
        }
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
        return html != null && (html.contains("v6ip=") || html.contains("Dr.COM") || html.contains("drcom") || html.contains("Dr.COMWebLoginID"));
    }

    /** 优先用默认门户 http://192.168.100.200/；不可达或非 Dr.COM 页时尝试 Wi-Fi 默认网关。 */
    private String discoverPortalBase(Network wifi) {
        String html = httpGetOnNetwork(wifi, PORTAL_URL, 3500);
        if (isDrcomPage(html)) return PORTAL_BASE_DEFAULT;
        try {
            ConnectivityManager cm = NetState.cm(this);
            LinkProperties lp = cm != null && wifi != null ? cm.getLinkProperties(wifi) : null;
            if (lp != null) {
                for (RouteInfo r : lp.getRoutes()) {
                    if (r.getGateway() instanceof Inet4Address && !r.getGateway().isAnyLocalAddress()) {
                        String gw = r.getGateway().getHostAddress();
                        String cand = "http://" + gw;
                        String ghtml = httpGetOnNetwork(wifi, cand + "/", 2500);
                        if (isDrcomPage(ghtml)) {
                            LogBuf.add("修复：默认门户不可达，改用网关门户 " + cand);
                            return cand;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return PORTAL_BASE_DEFAULT;
    }

    /** Wi-Fi 的全局 IPv6 候选（去链路本地/环回/组播；优先教育网前缀，并优先列表末尾的隐私临时地址）。 */
    /** 收集物理 Wi-Fi（wlan*）的全局 IPv6：绝不把 tun0/VPN 的 2606:4700:* 地址当成校园物理地址。 */
    private void collectWlanV6(List<String> raw, InetAddress a) {
        if (a instanceof Inet6Address && !a.isLinkLocalAddress() && !a.isLoopbackAddress() && !a.isMulticastAddress()) {
            String h = a.getHostAddress();
            if (h == null) return;
            int pct = h.indexOf('%');
            if (pct > 0) h = h.substring(0, pct);
            h = h.toLowerCase(java.util.Locale.ROOT);
            if (h.startsWith("fe80:") || h.startsWith("2606:4700:")) return; // 排除链路本地与 Cloudflare/WARP 隧道地址
            if (!raw.contains(h)) raw.add(h);
        }
    }

    private List<String> wifiGlobalIpv6Candidates(Network wifi) {
        List<String> raw = new ArrayList<>();
        try {
            ConnectivityManager cm = NetState.cm(this);
            LinkProperties lp = cm != null && wifi != null ? cm.getLinkProperties(wifi) : null;
            if (lp != null) {
                String ifName = lp.getInterfaceName();
                // 接口名非物理 wlan 时（例如被 VPN 覆盖成 tun0）跳过 LinkProperties 来源
                if (ifName == null || ifName.startsWith("wlan")) {
                    List<LinkAddress> addrs = lp.getLinkAddresses();
                    for (int i = addrs.size() - 1; i >= 0; i--) {
                        collectWlanV6(raw, addrs.get(i).getAddress());
                    }
                }
            }
        } catch (Throwable ignored) {}
        try {
            java.util.Enumeration<java.net.NetworkInterface> ifs = java.net.NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                java.net.NetworkInterface ni = ifs.nextElement();
                String name = ni.getName();
                if (name == null || !name.startsWith("wlan") || !ni.isUp()) continue;
                java.util.Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) collectWlanV6(raw, addrs.nextElement());
            }
        } catch (Throwable ignored) {}
        List<String> out = new ArrayList<>();
        for (String h : raw) {
            if (h.startsWith("2001:da8:") || h.startsWith("2001:250:") || h.startsWith("2001:252:")) out.add(h);
        }
        for (String h : raw) if (!out.contains(h)) out.add(h);
        return out;
    }

    private boolean hasIpv6DefaultRoute(Network wifi) {
        try {
            ConnectivityManager cm = NetState.cm(this);
            LinkProperties lp = cm != null && wifi != null ? cm.getLinkProperties(wifi) : null;
            if (lp == null) return false;
            for (RouteInfo r : lp.getRoutes()) {
                if (r.getDestination() != null && r.getDestination().getAddress() instanceof Inet6Address
                        && r.getDestination().getPrefixLength() == 0) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean warpOn(JSONObject t) {
        return t != null && t.optBoolean("ok", false) && "on".equals(t.optString("warp"));
    }

    private static long nowElapsed() {
        return SystemClock.elapsedRealtime();
    }

    private static JSONObject repairStep(String label, String state, String text) {
        JSONObject s = new JSONObject();
        try { s.put("label", label); s.put("state", state); s.put("text", text); } catch (Throwable ignored) {}
        return s;
    }

    /** 向页面推送修复进度 / 最终结果。done=false 时页面同步更新按钮文案与明细卡片。 */
    private void emitRepair(final String token, final JSONArray steps, final boolean done, final boolean ok, final String msg) {
        try {
            JSONObject r = new JSONObject();
            r.put("done", done);
            r.put("ok", ok);
            r.put("msg", msg == null ? "" : msg);
            r.put("steps", steps == null ? new JSONArray() : steps);
            final String js = "window.__cfRepair&&window.__cfRepair(" + JSONObject.quote(token) + "," + r.toString() + ")";
            ui.post(() -> { try { if (web != null) web.evaluateJavascript(js, null); } catch (Throwable ignored) {} });
        } catch (Throwable ignored) {}
    }

    /**
     * usque 一键修复（后台线程）：
     * 安装 → 无障碍检查（不阻断纯网络修复）→ Wi-Fi + IPv6 默认路由（SSID 不在名单只提示不阻断）→ 绑定 Wi-Fi 探测 IPv6 443
     * → 不通时自动做免密门户 IPv6 联动绑定（/1.htm?mv6=<IPv6>&url=，无需密码，不跳浏览器；账号未登录才回退打开门户页）
     * → 验证已有 VPN 是否真正 warp=on（清理僵尸/假隧道，而不是见 tun0 就返回“无需修复”）
     * → 修复窗口内由无障碍自动点「断开/重试/连接」并自动确认 VPN 授权 → 以实际 trace warp=on 作为修复成功标准。
     */
    private void doRepair(final String token) {
        JSONArray steps = new JSONArray();
        AutoClickService.disconnectRequestUntil = 0;
        AutoClickService.repairUntil = nowElapsed() + 120_000;
        WatchService.pausedForRepairUntil = nowElapsed() + 120_000; // 修复期间暂停后台监听抢跑拉起 usque
        try {
            LogBuf.add("修复 usque：开始诊断");
            if (!isUsqueInstalled()) {
                steps.put(repairStep("usque 已安装", "fail", "未安装 usque（" + Prefs.USQUE + "）"));
                LogBuf.add("修复失败：未安装 usque");
                emitRepair(token, steps, true, false, "未安装 usque，请先安装 usque 0.4.0");
                return;
            }
            steps.put(repairStep("usque 已安装", "ok", "已安装 usque"));

            // 若系统 VPN 当前已实际返回 warp=on，直接确认健康，避免去底层绑定物理网卡探测时受 VPN 规则干扰而误报
            if (NetState.vpnActive(this)) {
                emitRepair(token, steps, false, false, "正在验证当前隧道出口…");
                JSONObject tNow = fetchTraceJson(2500, 3000);
                if (warpOn(tNow)) {
                    if (!Prefs.auto(this)) { Prefs.setAuto(this, true); ui.post(this::startWatcher); }
                    steps.put(repairStep("WARP 隧道", "ok", "隧道出口已实测 warp=on（出口 " + tNow.optString("ip") + "），当前免流正常，无需重启"));
                    emitRepair(token, steps, true, true, "当前隧道已正常工作（warp=on），无需修复");
                    return;
                }
                steps.put(repairStep("当前隧道初检", "warn", "VPN 接口在但出口 warp=" + (tNow != null && tNow.optBoolean("ok") ? tNow.optString("warp") : "不可达") + "，继续排查 IPv6 与重连"));
            }

            boolean a11y = a11yEnabled();
            if (a11y) {
                steps.put(repairStep("无障碍服务", "ok", "已开启，可自动点击 usque「重试 / 连接」与授权弹窗"));
            } else {
                steps.put(repairStep("无障碍服务", "warn", "未开启：IPv6 门户绑定仍可自动修复，但拉起 usque 后需手动点「重试/连接」"));
            }
            emitRepair(token, steps, false, false, "检查校园网 Wi-Fi 与 IPv6 路由…");

            Network wifi = NetState.wifiNetwork(this);
            String ssid = NetState.ssid(this);
            if (wifi == null) {
                String why = "当前未检测到已连接的 Wi-Fi（请先连接 CAUC-DORM / CAUC-WIFI）";
                steps.put(repairStep("校园网环境", "fail", why));
                emitRepair(token, steps, true, false, why);
                return;
            }
            if (!hasIpv6DefaultRoute(wifi)) {
                String why = "当前 Wi-Fi（" + (ssid != null ? ssid : "未知 SSID") + "）没有 IPv6 默认路由，外层无法走 IPv6 免流";
                steps.put(repairStep("校园网环境", "fail", why));
                emitRepair(token, steps, true, false, why);
                return;
            }
            boolean inList = ssid != null && Prefs.matches(Prefs.ssids(this), ssid);
            if (inList) {
                steps.put(repairStep("校园网环境", "ok", (ssid != null ? ssid : "校园网") + " 在名单内 · IPv6 默认路由可用"));
            } else {
                steps.put(repairStep("校园网环境", "warn", (ssid != null ? ssid : "当前 Wi-Fi") + " 不在自动名单内：本次照常修复 IPv6 与 usque，但不自动改名单"));
            }
            // 关键顺序修正：只要当前存在非健康 VPN（tun0 在但 warp!=on），必须先断开它再做 IPv6 探测与门户绑定！
            // 否则 Android IPv6 默认路由指向 tun0，探测包源地址会被选成 VPN 的 2606:4700:110:* 并走进死隧道，门户也会绑错地址。
            if (NetState.vpnActive(this)) {
                emitRepair(token, steps, false, false, "检测到出口不通的残留隧道，正在先断开 VPN…");
                LogBuf.add("修复：tun0 在但出口非 warp=on，先执行受控断开（暂停后台自动拉起）");
                AutoClickService.disconnectRequestUntil = nowElapsed() + 18_000;
                ui.post(this::launchUsque);
                for (int i = 0; i < 28 && NetState.vpnActive(this); i++) {
                    try { Thread.sleep(500); } catch (InterruptedException ie) { break; }
                }
                AutoClickService.disconnectRequestUntil = 0;
                if (!NetState.vpnActive(this)) {
                    steps.put(repairStep("残留隧道清理", "ok", "已断开出口不通的残留隧道（tun0 已消失），接下来在纯 Wi-Fi 直连下修复 IPv6"));
                    LogBuf.add("修复：残留 VPN 已断开，开始纯 Wi-Fi IPv6 检测");
                } else {
                    steps.put(repairStep("残留隧道清理", "fail", "tun0 仍在且出口不通，14 秒内自动断开未完成（可能被系统弹窗遮挡或未点到「断开」）"));
                    ui.post(this::bringSelfToFront);
                    emitRepair(token, steps, true, false,
                            "残留 VPN 未能自动断开：请到 usque 手动点一次「断开」，确认隧道关闭后再回来点「修复 usque」");
                    return;
                }
            }

            emitRepair(token, steps, false, false, "探测校园网 IPv6 出口…");

            boolean v6ok = probeUsqueV6(wifi, 3500);
            if (v6ok) {
                steps.put(repairStep("IPv6 出口探测", "ok", "usque IPv6 端点 " + USQUE_V6_ENDPOINT + ":443 可达"));
            } else {
                steps.put(repairStep("IPv6 出口探测", "fail", "usque IPv6 端点 " + USQUE_V6_ENDPOINT + ":443 探测失败：" + lastProbeErr + "（典型原因：门户只认证了 IPv4，v6ip='::' 未绑定 IPv6）"));
                LogBuf.add("修复：IPv6 端点 443 不通（" + lastProbeErr + "）→ 尝试免密门户 IPv6 联动绑定");
                emitRepair(token, steps, false, false, "IPv6 不通，正在尝试免密绑定到门户会话…");

                String portalBase = discoverPortalBase(wifi);
                String html = httpGetOnNetwork(wifi, portalBase + "/", 4000);
                if (html == null) {
                    steps.put(repairStep("门户访问", "fail", "请求 " + portalBase + "/ 未拿到 200 页面：" + lastHttpErr + "（这是网络请求失败，不等于账号未登录）"));
                    final String portalUrl = portalBase + "/";
                    LogBuf.add("修复：门户 HTTP 请求失败（" + lastHttpErr + "）");
                    ui.post(() -> openPortalUrl(portalUrl));
                    emitRepair(token, steps, true, false,
                            "无法从应用内直接读取门户页（" + lastHttpErr + "），已打开浏览器门户页：若显示已登录但 v6ip='::'，请注销后重登一次（或开关 Wi-Fi 后）再点修复");
                    return;
                }
                String uid = extractPortalVar(html, "uid");
                String oldV6 = extractPortalVar(html, "v6ip");
                boolean loggedIn = (uid != null && !uid.isEmpty()) || html.contains("注销页");

                if (!loggedIn) {
                    steps.put(repairStep("门户 IPv6 绑定", "fail", "校园网门户账号未登录（当前是登录页而非在线/注销页），无法免密绑定 IPv6"));
                    final String portalUrl = portalBase + "/";
                    LogBuf.add("修复：门户未登录（IPv4 未认证），打开登录页 " + portalUrl);
                    ui.post(() -> openPortalUrl(portalUrl));
                    emitRepair(token, steps, true, false,
                            "校园网账号未登录：已打开门户登录页。请登录（登录时确保手机 IPv6 已开）后回到本页再点一次「修复 usque」，会自动完成 IPv6 绑定与重连");
                    return;
                }

                List<String> candidates = wifiGlobalIpv6Candidates(wifi);
                boolean boundOk = false;
                String boundV6 = "";
                int tried = 0;
                for (String v6addr : candidates) {
                    if (tried >= 3) break;
                    tried++;
                    // 冒号是 RFC 3986 query 合法字符，直接拼接与 curl 实测一致
                    String resp = httpGetOnNetwork(wifi, portalBase + "/1.htm?mv6=" + v6addr + "&url=", 6000);
                    String nowV6 = extractPortalVar(resp, "v6ip");
                    if (nowV6 == null) nowV6 = extractPortalVar(httpGetOnNetwork(wifi, portalBase + "/", 3500), "v6ip");
                    LogBuf.add("修复：联动绑定 mv6=" + v6addr + " → 门户 v6ip=" + nowV6);
                    if (nowV6 != null && !"::".equals(nowV6) && !nowV6.isEmpty() && !nowV6.toLowerCase(java.util.Locale.ROOT).startsWith("2606:4700:")) {
                        emitRepair(token, steps, false, false, "已绑定 IPv6，复测 443 出口…");
                        try { Thread.sleep(700); } catch (InterruptedException ie) { break; }
                        if (probeUsqueV6(wifi, 3500)) {
                            boundOk = true;
                            boundV6 = nowV6;
                            break;
                        }
                    }
                }
                if (boundOk) {
                    v6ok = true;
                    steps.put(repairStep("门户 IPv6 绑定", "ok", "已免密绑定 IPv6（" + boundV6 + "）到当前门户会话（原 v6ip=" + (oldV6 != null ? oldV6 : "?") + "），443 出口复测通过"));
                    LogBuf.add("修复成功：免密 IPv6 联动绑定生效，v6ip=" + boundV6);
                } else {
                    steps.put(repairStep("门户 IPv6 绑定", "fail", "账号在线，但已尝试 " + tried + " 个本机 IPv6 联动绑定，443 出口仍超时（可能临时地址刚轮换或该网段限制出口）"));
                    LogBuf.add("修复：免密 IPv6 联动绑定未能恢复 443，回退打开门户页");
                    ui.post(this::openPortal);
                    emitRepair(token, steps, true, false,
                            "IPv6 出口仍不通：已尝试自动绑定未成功。建议关闭再开启 Wi-Fi 开关（获取新 IPv6 后）回来再点「修复 usque」，或手动注销重登门户");
                    return;
                }
            }

            // IPv6 已通：再次确认无残留坏隧道（前面已前置清理，此处仅做保险）
            if (NetState.vpnActive(this)) {
                JSONObject t0 = fetchTraceJson(2500, 3000);
                if (warpOn(t0)) {
                    if (!Prefs.auto(this)) {
                        Prefs.setAuto(this, true);
                        ui.post(this::startWatcher);
                    }
                    steps.put(repairStep("WARP 隧道", "ok", "隧道出口已验证 warp=on（出口 " + t0.optString("ip") + "），无需重启"));
                    emitRepair(token, steps, true, true, "修复完成：隧道已在正常免流（warp=on），正在重新检测");
                    return;
                }
                emitRepair(token, steps, false, false, "发现隧道接口再次出现且未通，正在断开…");
                AutoClickService.disconnectRequestUntil = nowElapsed() + 12_000;
                ui.post(this::launchUsque);
                for (int i = 0; i < 12 && NetState.vpnActive(this); i++) {
                    try { Thread.sleep(500); } catch (InterruptedException ie) { break; }
                }
                AutoClickService.disconnectRequestUntil = 0;
            }

            emitRepair(token, steps, false, false, "开启自动模式并拉起 usque 自动重连…");
            if (!Prefs.auto(this)) {
                Prefs.setAuto(this, true);
                LogBuf.add("修复：已自动开启自动模式");
                ui.post(this::startWatcher);
            }
            AutoClickService.repairUntil = nowElapsed() + 75_000;
            try {
                ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) am.killBackgroundProcesses(Prefs.USQUE); // 只清缓存 UI 进程，前台 :vpn 由无障碍点重试恢复
            } catch (Throwable ignored) {}
            ui.post(this::launchUsque);
            LogBuf.add("修复：已拉起 usque，等待自动点击「重试/连接」并验证 warp=on…");

            boolean warpVerified = false;
            String exitIp = "";
            long deadline = nowElapsed() + (a11y ? 30_000 : 8_000);
            boolean vpnSeen = false;
            while (nowElapsed() < deadline) {
                if (NetState.vpnActive(this)) {
                    vpnSeen = true;
                    JSONObject t = fetchTraceJson(2500, 3000);
                    if (warpOn(t)) {
                        warpVerified = true;
                        exitIp = t.optString("ip");
                        break;
                    }
                }
                try { Thread.sleep(1000); } catch (InterruptedException ie) { break; }
            }

            if (warpVerified) {
                steps.put(repairStep("WARP 隧道", "ok", "隧道已建立且出口实测 warp=on（出口 " + exitIp + "）"));
                LogBuf.add("修复完成：隧道已建立且 warp=on，出口 " + exitIp);
                emitRepair(token, steps, true, true, "修复完成：IPv6 出口与 WARP 隧道均已恢复（warp=on），正在检测免流状态");
            } else if (!a11y) {
                steps.put(repairStep("WARP 隧道", "fail", "无障碍未开启，无法自动点「重试/连接」"));
                ui.post(() -> {
                    try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); } catch (Throwable ignored) {}
                });
                emitRepair(token, steps, true, false,
                        "IPv6 出口已修好！无障碍服务未开启，已打开无障碍设置：开启「校园网免流新版 · 自动连接」后再点一次修复，即可自动完成 usque 连接");
            } else {
                String detail = vpnSeen
                        ? "VPN 接口已拉起但 30 秒内出口未返回 warp=on"
                        : "30 秒内隧道接口未建立（请确认手机屏幕解锁、usque 窗口真正在前台且未被系统安全弹窗遮挡）";
                steps.put(repairStep("WARP 隧道", "fail", detail + "：请确认 usque 停留在首页并可点「重试/连接」，已允许系统 VPN 授权后手动点一次"));
                LogBuf.add("修复未完成：" + detail);
                emitRepair(token, steps, true, false,
                        "IPv6 出口已修好，usque 已拉起但未能自动完成连接：" + detail + "。请在 usque 点「重试」或允许 VPN 弹窗后再试");
            }
        } catch (Throwable t) {
            LogBuf.add("修复异常: " + t);
            emitRepair(token, steps, true, false, "修复异常：" + t);
        } finally {
            AutoClickService.disconnectRequestUntil = 0;
            WatchService.pausedForRepairUntil = 0;
            // 收尾后只留 12s 窗口给可能晚到的 VPN 授权弹窗，随后恢复严格名单与 vpnActive 门槛
            long tail = nowElapsed() + 12_000;
            if (AutoClickService.repairUntil > tail) AutoClickService.repairUntil = tail;
        }
    }

    private JSONObject fetchTraceJson() {
        return fetchTraceJson(5000, 5000);
    }

    private JSONObject fetchTraceJson(int connectMs, int readMs) {
        JSONObject o = new JSONObject();
        HttpURLConnection c = null;
        try {
            URL u = new URL("https://www.cloudflare.com/cdn-cgi/trace");
            c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(connectMs);
            c.setReadTimeout(readMs);   // 默认连接 + 读取上限 10s，留出余量给前端超时兜底
            c.setUseCaches(false);
            c.setRequestProperty("Cache-Control", "no-cache");
            int code = c.getResponseCode();
            if (code != 200) {
                o.put("ok", false);
                o.put("error", "HTTP " + code);
                return o;
            }
            String warp = "-", ip = "-", colo = "-";
            try (BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.startsWith("warp=")) warp = line.substring(5).trim();
                    else if (line.startsWith("ip=")) ip = line.substring(3).trim();
                    else if (line.startsWith("colo=")) colo = line.substring(5).trim();
                }
            }
            o.put("ok", true);
            o.put("warp", warp);
            o.put("ip", ip);
            o.put("colo", colo);
        } catch (Throwable t) {
            try {
                String msg;
                if (t instanceof SocketTimeoutException) {
                    msg = "连接超时（" + (connectMs / 1000) + "s）";
                } else {
                    msg = t.getMessage();
                    if (msg == null || msg.isEmpty()) msg = t.getClass().getSimpleName();
                }
                o.put("ok", false);
                o.put("error", msg);
            } catch (Throwable ignored) {}
        } finally {
            if (c != null) c.disconnect();
        }
        return o;
    }

    private void copyToClipboard(String label, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                toast("剪贴板不可用");
                return;
            }
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        } catch (Throwable t) {
            toast("复制失败: " + t);
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    /** JS 桥：方法运行在 WebView 的 JavaBridge 线程，需要 UI 的操作 post 回主线程。 */
    private final class Bridge {
        @JavascriptInterface
        public String state() {
            try {
                JSONObject o = new JSONObject();
                String ssid = NetState.ssid(MainActivity.this);
                boolean[] v6 = NetState.wifiV6(MainActivity.this);
                boolean loc = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
                o.put("ssid", ssid == null ? "" : ssid);
                o.put("ssidList", new JSONArray(Prefs.ssids(MainActivity.this)));
                o.put("ipv6", v6[0]);
                o.put("v6Cernet", v6[1]);
                o.put("vpn", NetState.vpnActive(MainActivity.this));
                o.put("auto", Prefs.auto(MainActivity.this));
                o.put("watching", WatchService.running);
                o.put("usque", isUsqueInstalled());
                o.put("locPerm", loc);
                o.put("locOn", locationSwitchOn());
                o.put("a11y", a11yEnabled());
                o.put("a11yBound", AutoClickService.connected);
                o.put("overlay", overlayAllowed());
                o.put("setupDone", Prefs.setupDone(MainActivity.this));
                o.put("kaOn", Prefs.keepalive(MainActivity.this));
                o.put("kaRunning", KeepAlive.running && Prefs.keepalive(MainActivity.this));
                o.put("kaActive", KeepAlive.activeNow);
                o.put("kaLastTs", KeepAlive.lastBeatTs);
                o.put("kaLastOk", KeepAlive.lastOk);
                o.put("kaMsg", KeepAlive.lastMsg == null ? "" : KeepAlive.lastMsg);
                o.put("kaPortal", KeepAlive.portalOnline);
                o.put("kaNextInSec", KeepAlive.nextBeatInSec());
                return o.toString();
            } catch (Throwable t) {
                return "{}";
            }
        }

        @JavascriptInterface
        public String logs() {
            try {
                JSONArray arr = new JSONArray();
                List<String> lines = LogBuf.list();
                for (String line : lines) {
                    String t = "", m = line;
                    int sp = line.indexOf("  ");
                    if (sp > 0 && sp <= 8) {
                        t = line.substring(0, sp);
                        m = line.substring(sp + 2);
                    }
                    JSONObject o = new JSONObject();
                    o.put("t", t);
                    o.put("m", m);
                    arr.put(o);
                }
                return arr.toString();
            } catch (Throwable t) {
                return "[]";
            }
        }

        @JavascriptInterface
        public void action(final String name) {
            ui.post(() -> doAction(name));
        }

        @JavascriptInterface
        public void toggleAuto(final boolean on) {
            Prefs.setAuto(MainActivity.this, on);
            LogBuf.add("自动模式: " + (on ? "开" : "关"));
            ui.post(() -> {
                if (on || Prefs.keepalive(MainActivity.this)) startWatcher(); else stopWatcher();
            });
        }

        @JavascriptInterface
        public void toggleKeepalive(final boolean on) {
            Prefs.setKeepalive(MainActivity.this, on);
            LogBuf.add("防踢保活: " + (on ? "开" : "关"));
            ui.post(() -> {
                if (on || Prefs.auto(MainActivity.this)) startWatcher(); else stopWatcher();
                if (on) KeepAlive.triggerNow(MainActivity.this); else KeepAlive.stop();
            });
        }

        @JavascriptInterface
        public void keepaliveNow() {
            ui.post(() -> {
                if (!WatchService.running) startWatcher();
                KeepAlive.triggerNow(MainActivity.this);
            });
        }

        @JavascriptInterface
        public void saveSsids(String payload) {
            List<String> list = Prefs.normalizeSsids(Prefs.parseSsidsText(payload));
            if (list.isEmpty()) {
                LogBuf.add("校园网名单保存被忽略：至少保留一个 SSID");
                return;
            }
            list = Prefs.saveSsids(MainActivity.this, list);
            StringBuilder sb = new StringBuilder();
            for (String s : list) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(s);
            }
            LogBuf.add("校园网名单更新：" + sb);
            // 名单变更后立即触发一次自动连接服务重评估（已连在任一新增校园网时马上生效）
            ui.post(() -> { if (Prefs.auto(MainActivity.this)) startWatcher(); });
        }

        @JavascriptInterface
        public void copyText(final String text, final String okMsg) {
            ui.post(() -> {
                copyToClipboard("校园网免流", text);
                if (okMsg != null && !okMsg.isEmpty()) toast(okMsg);
            });
        }

        @JavascriptInterface
        public void wizardCopyParams() {
            LogBuf.add("向导：已复制 usque 参数到剪贴板");
            ui.post(() -> {
                copyToClipboard("usque 参数", USQUE_PARAMS);
                toast("已复制 usque 参数");
            });
        }

        @JavascriptInterface
        public void wizardDone() {
            Prefs.setSetupDone(MainActivity.this, true);
            LogBuf.add("首次设置向导：已确认按参数设好 usque");
            ui.post(() -> toast("已记录。之后连上校园网会自动开启隧道"));
        }

        @JavascriptInterface
        public void toastMsg(final String msg) {
            ui.post(() -> toast(msg));
        }

        @JavascriptInterface
        public void repairUsque(final String token) {
            LogBuf.add("修复 usque：收到请求");
            pool.execute(() -> doRepair(token));
        }

        @JavascriptInterface
        public void check(final String token) {
            LogBuf.add("自检开始：GET https://www.cloudflare.com/cdn-cgi/trace");
            pool.execute(() -> {
                final JSONObject res = fetchTraceJson();
                if (res.optBoolean("ok", false)) {
                    LogBuf.add("自检结果：warp=" + res.optString("warp") + " ip=" + res.optString("ip") + " colo=" + res.optString("colo"));
                } else {
                    LogBuf.add("自检失败：" + res.optString("error"));
                }
                final String js = "window.__cfCheck&&window.__cfCheck(" + JSONObject.quote(token) + "," + res.toString() + ")";
                ui.post(() -> {
                    try {
                        if (web != null) web.evaluateJavascript(js, null);
                    } catch (Throwable ignored) {}
                });
            });
        }
    }
}
