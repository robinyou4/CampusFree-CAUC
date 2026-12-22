package cn.campusfree.newui;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 新版界面主界面：WebView 承载改版 UI，JS 通过 CF 桥读取真实状态并触发系统设置 / usque / 检测。
 */
public class MainActivity extends Activity {
    private static final int REQ_PERM = 10;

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
        if (Prefs.auto(this)) startWatcher();
        ensurePermissions();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        enableWebDebugIfRequested(intent);
        readTabExtra(intent);
        syncUi();
    }

    /** 仅当显式传入 cf_debug=true（adb 调试用）时打开 WebView 调试；正常启动/切换都会复位为关闭。 */
    private void enableWebDebugIfRequested(Intent intent) {
        if (intent == null) return;
        try { WebView.setWebContentsDebuggingEnabled(intent.getBooleanExtra("cf_debug", false)); } catch (Throwable ignored) {}
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Prefs.auto(this) && !WatchService.running) startWatcher();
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

    private JSONObject fetchTraceJson() {
        JSONObject o = new JSONObject();
        HttpURLConnection c = null;
        try {
            URL u = new URL("https://www.cloudflare.com/cdn-cgi/trace");
            c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(5000);   // 连接 + 读取上限 10s，留出余量给前端 15s 超时兜底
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
                    msg = "连接超时（5s）";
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
                if (on) startWatcher(); else stopWatcher();
            });
        }

        @JavascriptInterface
        public void saveSsids(String raw) {
            String v = raw == null ? "" : raw.trim();
            Prefs.setSsidsRaw(MainActivity.this, v);
            LogBuf.add("校园网名单更新：" + v);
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
