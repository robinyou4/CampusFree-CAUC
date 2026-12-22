package cn.campusfree.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 校园网免流 · 助手主界面（按 preview/campusfree-redesign.html 演示稿重做）。
 * 三个 Tab：总览 / 引导 / 日志；底部导航。
 * 原理同 PC 版 V2.0：WARP 隧道（MASQUE）外层强制走校园网 IPv6；引擎复用 usque，
 * 本 App 负责检测（judge 五分支）、自动拉起、自动点击与验收。
 */
public class MainActivity extends Activity {

    // ------------------------------------------------------------ 设计系统（取自演示稿 CSS）
    private static final int BRAND = 0xFF2563EB;
    private static final int BRAND2 = 0xFF0EA5E9;
    private static final int INK1 = 0xFF0F1B33;
    private static final int INK2 = 0xFF44536A;
    private static final int INK3 = 0xFF7B889C;
    private static final int BG = 0xFFEEF2F8;
    private static final int CARD = 0xFFFFFFFF;
    private static final int LINE = 0xFFE3E9F2;
    private static final int OK = 0xFF059669;
    private static final int OK_BG = 0xFFECFDF5;
    private static final int BAD = 0xFFDC2626;
    private static final int BAD_BG = 0xFFFEF2F2;
    private static final int WARN = 0xFFD97706;
    private static final int WARN_BG = 0xFFFFFBEB;
    private static final int UNK = 0xFF64748B;
    private static final int UNK_BG = 0xFFF1F5F9;
    private static final int BLUE_BG = 0xFFEFF6FF;
    private static final int WIZ_BG = 0xFFFFF7E6;
    private static final int WIZ_INK = 0xFF7C2D12;
    private static final int HERO_A = 0xFF0A1734;
    private static final int HERO_B = 0xFF0D2148;
    private static final int HERO_C = 0xFF0B3459;
    private static final int HERO_SUB = 0xFF8FA3C2;

    private static final String[] STAGE_NAMES = {"读取网络环境", "请求 Cloudflare trace", "判定免流是否生效"};

    private static final int REQ_PERM = 10;

    // ------------------------------------------------------------ usque 参数（与首次向导同一组值）
    private static final String[][] USQUE_FIELDS = {
            {"端点选择", "自定义"},
            {"端点 IPv4", "162.159.198.2"},
            {"端点 IPv6", "2606:4700:104::2"},
            {"端口", "443"},
            {"SNI", "speed.cloudflare.com"},
            {"端点 IP 偏好", "仅 IPv6"},
            {"传输协议", "自动"}
    };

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

    private static final String[] STEP_TITLES = {
            "连接校园网 Wi-Fi", "授予定位权限", "开启无障碍自动点击", "允许后台弹出界面",
            "首次使用设置向导", "打开自动模式", "检测并确认免流生效"
    };
    private static final String[] STEP_ACT = {
            "打开 WLAN 设置", "去授权定位", "打开无障碍设置", "允许显示在其他应用上层",
            "我已按上表设好 usque", "开启自动模式", "立即检测免流状态"
    };
    private static final String[] STEP_WHY = {
            "先连上名为 CAUC-DORM 的校园网，并在浏览器完成校园网门户认证。",
            "Android 只有拿到定位权限（且系统的“位置信息”开关打开），应用才能读到当前 Wi-Fi 名称，用来判断是不是校园网。",
            "自动点击用于三处：usque 的「连接」按钮、MIUI「启动应用」确认页的「始终允许」、系统 VPN 授权弹窗的「确定」。",
            "允许“显示在其他应用上层”后，后台拉起 usque 时才不会弹「启动应用」确认页，也不会被系统以 Abort background activity starts 拦截。",
            "",
            "自动模式开启后，自动连接服务会监听网络变化：连上名单内且带 IPv6 的校园网、而隧道未连接时，自动拉起 usque 并建隧道。",
            "执行 WARP 检测：同时满足「校园网环境 + WARP 隧道已连接 + trace 返回 warp=on」才判定免流生效；否则会指出卡在哪一环。"
    };
    private static final String[] STEP_TIP = {
            "",
            "若已授权但仍读不到 SSID，请检查下拉栏里的“位置信息”总开关。",
            "不要对本应用点“强行停止”，MIUI 会同时清空无障碍；若失效，到 设置 → 更多设置 → 无障碍 → 已下载的应用 重新开启。",
            "小米还要在 应用信息 → 权限 → 后台弹出界面 中允许。",
            "",
            "自动连接服务会常驻一条通知；建议把本应用加入电池优化白名单并允许自启动，避免被 MIUI 清理（入口见本页底部）。",
            "判定不通过时，结果卡会直接给出对应操作：连接 usque、重新认证 IPv6 或断开隧道。"
    };
    private static final int[] STEP_ICONS = {
            R.drawable.ic_i_wifi, R.drawable.ic_i_pin, R.drawable.ic_i_tap, R.drawable.ic_i_pip,
            R.drawable.ic_i_terminal, R.drawable.ic_i_bolt, R.drawable.ic_i_radar
    };

    // ------------------------------------------------------------ 运行状态
    private int tab = 0;          // 0 总览 1 引导 2 日志
    private int step = 1;
    private boolean detecting = false;
    private int detStage = 0;
    private boolean connecting = false;
    private boolean editingList = false;
    private Trace trace;
    private Res result;
    private String resultAt = "";
    private Trace pendingTrace;
    private boolean traceDone = false;

    static class Trace {
        boolean ok;
        String warp = "", ip = null, colo = null, error = null;
    }

    static class Check {
        String label, text, state; // ok / fail / unknown
        Check(String l, String t, String s) { label = l; text = t; state = s; }
    }

    static class Res {
        String status, tone, pill, title, desc, heroDesc, adviceText, adviceAction;
        Check[] checks;
    }

    // ------------------------------------------------------------ 视图
    private FrameLayout contentHost;
    private LinearLayout viewHome, viewGuide, viewLogs;
    // Tab
    private LinearLayout tabHome, tabGuide, tabLogs;
    private ImageView tabHomeIc, tabGuideIc, tabLogsIc;
    private TextView tabHomeTx, tabGuideTx, tabLogsTx;
    // 总览
    private TextView heroPill, heroTime, heroTitle, heroDesc, mSsid, mV6, mVpn;
    private OrbitView orbit;
    private LinearLayout btnCheck, btnUsque;
    private TextView btnCheckText, btnUsqueText;
    private LinearLayout resultWrap;
    private PrepRingView prepRing;
    private TextView prepNum, prepTitle, prepSub;
    private TextView autoSub;
    private Switch swAuto;
    private LinearLayout ssidChips, listEditHost;
    private EditText ssidInput;
    private Button btnEditList, btnSaveList;
    // 引导
    private LinearLayout stepperHost, stepHost;
    private TextView guideCount;
    private BarView guideBar;
    private Button btnPrev, btnNext;
    // 日志
    private LinearLayout logHost;
    private TextView logCount;
    private View logDot;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refreshLight();
            ui.postDelayed(this, 1000);
        }
    };
    private final Runnable connPoll = new Runnable() {
        @Override
        public void run() {
            if (!connecting) return;
            if (NetState.vpnActive(MainActivity.this)) {
                connecting = false;
                LogBuf.add("ok：隧道已建立：tun0 就绪，外层走校园 IPv6");
                renderAll();
                toast("usque 已连接 · tun0 建立");
                ui.postDelayed(new Runnable() {
                    @Override
                    public void run() { runCheck(); }
                }, 420);
                return;
            }
            if (--connPollLeft <= 0) {
                connecting = false;
                LogBuf.add("警告：未检测到隧道建立（等待超时），请确认 usque 内已点「连接」");
                renderAll();
                toast("等待隧道超时，请确认 usque 已连接");
                return;
            }
            ui.postDelayed(this, 1500);
        }
    };
    private int connPollLeft = 0;

    // ================================================================ 生命周期
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        if (Prefs.auto(this)) startWatcher();
        ensurePermissions();
        int t0 = getIntent() != null && getIntent().hasExtra("cf_tab")
                ? getIntent().getIntExtra("cf_tab", 0) : 0;
        if (t0 >= 0 && t0 <= 2) setTab(t0);
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && intent.hasExtra("cf_tab")) {
            int t = intent.getIntExtra("cf_tab", 0);
            if (t >= 0 && t <= 2) setTab(t);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Prefs.auto(this) && !WatchService.running) startWatcher();
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ui.removeCallbacksAndMessages(null);
        pool.shutdownNow();
    }

    // ================================================================ 真实状态映射（演示稿 isDone）
    private String curSsid() {
        String s = NetState.ssid(this);
        return s == null ? "" : s;
    }

    private boolean inList() {
        String ssid = NetState.ssid(this);
        if (ssid == null) return false;
        for (String s : Prefs.ssids(this)) if (s.equalsIgnoreCase(ssid)) return true;
        return false;
    }

    private boolean campus() {
        boolean[] v6 = NetState.wifiV6(this);
        if (!v6[0]) return false;
        String ssid = NetState.ssid(this);
        if (ssid != null) return inList();
        return v6[1]; // SSID 读不到时退化为教育网前缀判定（与 NetState.onCampus 一致）
    }

    private boolean isDone(int n) {
        switch (n) {
            case 1: return inList();
            case 2: return checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            case 3: return a11yEnabled();
            case 4: return Settings.canDrawOverlays(this);
            case 5: return Prefs.setupDone(this);
            case 6: return Prefs.auto(this);
            case 7: return result != null && "active".equals(result.status);
            default: return false;
        }
    }

    private int doneCount() {
        int c = 0;
        for (int n = 1; n <= 7; n++) if (isDone(n)) c++;
        return c;
    }

    // ================================================================ 免流判定（judge 五分支，文案照搬演示稿）
    private Trace newTrace() {
        Trace t = new Trace();
        t.ok = false;
        t.error = "尚未检测";
        return t;
    }

    private Res judge() {
        if (trace == null) trace = newTrace();
        boolean inList = inList();
        String ssid = curSsid();
        boolean ipv6 = NetState.wifiV6(this)[0];
        boolean camp = inList && ipv6;
        boolean tunnel = NetState.vpnActive(this);
        boolean probed = trace.ok && "on".equals(trace.warp);
        String ssidShow = ssid.isEmpty() ? "（读不到 SSID）" : ssid;

        Check[] checks = new Check[]{
                new Check("校园网环境",
                        camp
                                ? (ssidShow + " 在名单内 · IPv6 默认路由可用")
                                : (!inList
                                ? ("当前 SSID「" + ssidShow + "」不在校园网名单内")
                                : (ssidShow + " 有 IPv6 路由，但公网不可达")),
                        camp ? "ok" : "fail"),
                new Check("WARP 隧道",
                        tunnel
                                ? "系统 VPN 已接管 · tun0 已建立（外层走校园 IPv6）"
                                : "隧道未连接 · 流量仍从物理网卡发出",
                        tunnel ? "ok" : "fail"),
                new Check("出口验证（Cloudflare trace）",
                        !trace.ok
                                ? ("请求失败：" + trace.error)
                                : (probed
                                ? ("warp=on · 出口 " + trace.ip + "（" + trace.colo + "）")
                                : ("warp=" + trace.warp + " · 请求未经过 WARP 出口")),
                        !trace.ok ? "unknown" : (probed ? "ok" : "fail"))
        };

        Res r = new Res();
        r.checks = checks;

        // 1) trace 不可达 → 无法判定
        if (!trace.ok) {
            boolean campusish = ipv6 && inList;
            r.status = "unknown";
            r.tone = "unknown";
            r.pill = "无法判定";
            r.title = "无法判定";
            r.desc = "检测请求没有拿到结果，暂时无法确认免流是否生效。";
            r.heroDesc = "检测端点不可达，先排查校园网认证与 IPv6 连通性。";
            r.adviceText = campusish
                    ? "IPv6 默认路由存在但公网不通：在手机浏览器打开 http://192.168.100.200 注销并重新登录，恢复 IPv6 后再连接 usque。"
                    : "先连上校园网 CAUC-DORM 并完成认证，再回来重新检测。";
            r.adviceAction = campusish ? "retry" : "guide1";
            return r;
        }

        // 2) 出口没经过 WARP（warp != on）
        if (!probed) {
            if (!tunnel) {
                if (camp) {
                    r.status = "inactive"; r.tone = "bad"; r.pill = "未生效"; r.title = "免流未生效";
                    r.desc = "WARP 隧道尚未建立，流量仍直接从校园网物理网卡发出，未进入免流链路。";
                    r.heroDesc = "WARP 隧道未连接，流量仍走物理网卡。";
                    r.adviceText = "拉起 usque 并点击「连接」，隧道建立后会自动重新检测。";
                    r.adviceAction = "connect";
                    return r;
                }
                r.status = "inactive"; r.tone = "bad"; r.pill = "未生效"; r.title = "免流未生效";
                r.desc = inList
                        ? "当前 Wi-Fi 有 IPv6 路由却不可用，不满足“校园网 IPv6”条件，无法承载免流隧道。"
                        : "当前既不在校园网名单内，也没有可用的 WARP 隧道。";
                r.heroDesc = "当前网络不满足免流条件。";
                r.adviceText = "先连接校园网 CAUC-DORM 并完成认证，按引导完成准备后再检测。";
                r.adviceAction = "guide1";
                return r;
            }
            r.status = "inactive"; r.tone = "bad"; r.pill = "未生效"; r.title = "免流未生效";
            r.desc = "系统 VPN 显示已连接，但 Cloudflare 出口没有识别为 WARP，请求未进入 WARP 隧道。";
            r.heroDesc = "出口不是 WARP，请重连 usque。";
            r.adviceText = "断开并重新连接 usque，让隧道重新协商 WARP 出口，再检测一次。";
            r.adviceAction = "reconnect";
            return r;
        }

        // 3) warp=on 但系统隧道状态不一致 → 警告
        if (!tunnel) {
            r.status = "inconsistent"; r.tone = "warn"; r.pill = "状态不一致"; r.title = "隧道状态不一致";
            r.desc = "检测请求经过了 WARP 出口，但系统隧道显示未建立——可能有其他代理或残留路由接管了流量。";
            r.heroDesc = "WARP 响应正常，但系统隧道显示未建立。";
            r.adviceText = "打开 usque 重新连接系统 VPN，确认 tun0 建立后再检测。";
            r.adviceAction = "connect";
            return r;
        }

        // 4) warp=on 且隧道在，但不在校园网 IPv6 环境 → 不构成免流
        if (!camp) {
            r.status = "offcampus"; r.tone = "warn"; r.pill = "不构成免流"; r.title = "不构成免流";
            r.desc = inList
                    ? "WARP 已开启，但当前 Wi-Fi 缺少可用的 IPv6 默认路由，外层无法走校园 IPv6，不计入校园网免流。"
                    : "WARP 隧道仍开着，但当前不在校园网（SSID 不在名单），流量走的是蜂窝或其他网络，不构成免流。";
            r.heroDesc = "WARP 已开启，但不在校园网 IPv6 环境。";
            if (inList) {
                r.adviceText = "切换到有 IPv6 的校园网（CAUC-DORM）并完成认证，再重新检测。";
                r.adviceAction = "guide1";
            } else {
                r.adviceText = "离开校园网时请手动断开 usque，避免继续消耗蜂窝流量。";
                r.adviceAction = "disconnect";
            }
            return r;
        }

        // 5) 三项全部通过 → 生效
        r.status = "active"; r.tone = "ok"; r.pill = "已生效"; r.title = "免流已生效";
        r.desc = "流量经 WARP 隧道从校园 IPv6 发出，公网 IPv4 不经过物理网卡。";
        r.heroDesc = "外层走校园 IPv6，流量不过物理 IPv4。";
        r.adviceText = "链路完整。离开校园网时记得手动断开隧道。";
        r.adviceAction = null;
        return r;
    }

    private static final String[] RESULT_TOAST = {
            "检测通过：免流已生效 ✓", "免流未生效，按建议处理", "不构成免流，注意流量计费",
            "隧道状态不一致，请重连 usque", "无法判定：检测请求失败"
    };

    // ================================================================ 检测流程
    private void runCheck() {
        if (detecting || connecting) return;
        detecting = true;
        detStage = 0;
        result = null;
        trace = null;
        traceDone = false;
        pendingTrace = null;
        LogBuf.add("自检开始：GET https://www.cloudflare.com/cdn-cgi/trace");
        renderAll();

        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!detecting) return;
                detStage = 1;
                renderAll();
            }
        }, 430);
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!detecting) return;
                detStage = 2;
                renderAll();
                pool.execute(new Runnable() {
                    @Override
                    public void run() {
                        final Trace t = fetchTrace();
                        ui.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!detecting) return;
                                pendingTrace = t;
                                traceDone = true;
                                tryFinish();
                            }
                        });
                    }
                });
            }
        }, 880);
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!detecting) return;
                tryFinish();
            }
        }, 1280);
    }

    private void tryFinish() {
        if (!detecting || !traceDone) return;
        trace = pendingTrace;
        finishCheck();
    }

    private void finishCheck() {
        detecting = false;
        result = judge();
        resultAt = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
                .format(new java.util.Date());

        if ("active".equals(result.status)) {
            LogBuf.add("自检通过：warp=on ip=" + trace.ip + " colo=" + trace.colo + " → 判定：免流已生效");
        } else if ("unknown".equals(result.status)) {
            LogBuf.add("自检失败：" + trace.error + " → 判定：无法判定");
        } else if ("inactive".equals(result.status)) {
            LogBuf.add("自检未通过：" + result.desc + " → 判定：免流未生效");
        } else {
            LogBuf.add("自检异常：" + result.desc + " → 判定：" + result.pill);
        }
        renderAll();
        toast(RESULT_TOAST[toastIndex(result.status)]);
    }

    private static int toastIndex(String status) {
        if ("active".equals(status)) return 0;
        if ("inactive".equals(status)) return 1;
        if ("offcampus".equals(status)) return 2;
        if ("inconsistent".equals(status)) return 3;
        return 4;
    }

    // ================================================================ 连接 / 断开
    private void connectUsque() {
        if (connecting || detecting) return;
        connecting = true;
        connPollLeft = 27; // ~40s（1.5s 间隔）
        LogBuf.add("手动：拉起 usque → 无障碍自动点击「连接」→ 系统 VPN 自动确定");
        renderAll();
        launchUsque();
        ui.postDelayed(connPoll, 1500);
    }

    private void adviceAction(String a) {
        if (a == null) return;
        if ("connect".equals(a) || "reconnect".equals(a)) {
            connectUsque();
        } else if ("retry".equals(a)) {
            runCheck();
        } else if ("guide1".equals(a)) {
            setTab(1);
            goStep(1);
        } else if ("disconnect".equals(a)) {
            LogBuf.add("手动：打开 usque，请在其中点「断开」");
            launchUsque();
            toast("请在 usque 里点「断开」");
        }
    }

    // ================================================================ UI 构建
    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    /** 系统状态栏高度（px），用于让出顶部 insets。 */
    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    /** 系统导航栏高度（px），用于让出底部 insets。 */
    private int navigationBarHeight() {
        int id = getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : 0;
    }

    /** 本包无障碍服务是否已在系统设置中启用（对应演示稿步 3 isDone）。 */
    private boolean a11yEnabled() {
        String s = android.provider.Settings.Secure.getString(getContentResolver(),
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s != null && s.contains(getPackageName());
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private GradientDrawable roundStroke(int color, int radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable g = round(color, radiusDp);
        g.setStroke(dp(strokeDp), strokeColor);
        return g;
    }

    private TextView tv(String text, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private ImageView ic(int res, int tint, int sizeDp) {
        ImageView v = new ImageView(this);
        v.setImageResource(res);
        v.setImageTintList(ColorStateList.valueOf(tint));
        v.setLayoutParams(new ViewGroup.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return v;
    }

    private LinearLayout hRow() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(CARD, 16));
        c.setPadding(dp(14), dp(14), dp(14), dp(14));
        return c;
    }

    private LinearLayout.LayoutParams mp(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

    private LinearLayout.LayoutParams mpMargins(int w, int h, float weight, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = mp(w, h, weight);
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }

    private void buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(BG);
        sv.setFillViewport(true);

        FrameLayout page = new FrameLayout(this);
        contentHost = page;
        sv.addView(page, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        viewHome = buildHome();
        viewGuide = buildGuide();
        viewLogs = buildLogs();
        page.addView(viewHome, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(viewGuide, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        page.addView(viewLogs, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setPadding(0, statusBarHeight(), 0, 0);
        root.addView(sv, mp(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(buildTabBar(), new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(58)));
        root.setPadding(0, statusBarHeight(), 0, navigationBarHeight());
        setContentView(root);

        setTab(0);
        renderAll();
    }

    // ------------------------------------------------------------ 底部导航
    private LinearLayout buildTabBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(CARD);
        bar.setPadding(dp(6), dp(6), dp(6), dp(8));

        tabHome = tabItem(R.drawable.ic_i_home, "总览");
        tabGuide = tabItem(R.drawable.ic_i_compass, "引导");
        tabLogs = tabItem(R.drawable.ic_i_pulse, "日志");
        tabHomeIc = (ImageView) tabHome.getChildAt(0);
        tabHomeTx = (TextView) tabHome.getChildAt(1);
        tabGuideIc = (ImageView) tabGuide.getChildAt(0);
        tabGuideTx = (TextView) tabGuide.getChildAt(1);
        tabLogsIc = (ImageView) tabLogs.getChildAt(0);
        tabLogsTx = (TextView) tabLogs.getChildAt(1);

        tabHome.setOnClickListener(v -> setTab(0));
        tabGuide.setOnClickListener(v -> setTab(1));
        tabLogs.setOnClickListener(v -> setTab(2));
        bar.addView(tabHome, mp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        bar.addView(tabGuide, mp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        bar.addView(tabLogs, mp(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        return bar;
    }

    private LinearLayout tabItem(int iconRes, String label) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        ImageView iv = ic(iconRes, INK3, 22);
        TextView t = tv(label, 10.4f, INK3, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(2), 0, 0);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(22), dp(22));
        ip.gravity = Gravity.CENTER_HORIZONTAL;
        l.addView(iv, ip);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.gravity = Gravity.CENTER_HORIZONTAL;
        l.addView(t, tp);
        return l;
    }

    private void setTab(int t) {
        tab = t;
        viewHome.setVisibility(t == 0 ? View.VISIBLE : View.GONE);
        viewGuide.setVisibility(t == 1 ? View.VISIBLE : View.GONE);
        viewLogs.setVisibility(t == 2 ? View.VISIBLE : View.GONE);
        applyTab(tabHomeIc, tabHomeTx, R.drawable.ic_i_home, "总览", t == 0);
        applyTab(tabGuideIc, tabGuideTx, R.drawable.ic_i_compass, "引导", t == 1);
        applyTab(tabLogsIc, tabLogsTx, R.drawable.ic_i_pulse, "日志", t == 2);
        renderAll();
    }

    private void applyTab(ImageView iv, TextView tx, int iconRes, String label, boolean active) {
        iv.setImageResource(iconRes);
        iv.setImageTintList(ColorStateList.valueOf(active ? BRAND : INK3));
        tx.setText(label);
        tx.setTextColor(active ? BRAND : INK3);
        tx.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    }

    // ------------------------------------------------------------ 总览页
    private LinearLayout buildHome() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(14), dp(14), dp(20));

        // ===== Hero 卡
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable hg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{HERO_A, HERO_B, HERO_C});
        hg.setCornerRadius(dp(20));
        hero.setBackground(hg);
        hero.setPadding(dp(16), dp(16), dp(16), dp(16));
        page.addView(hero, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(12)));

        // 第一行：pill + 时间 + 轨道环
        LinearLayout top = hRow();
        heroPill = tv("待检测", 11.5f, Color.WHITE, true);
        heroPill.setBackground(round(BRAND, 20));
        heroPill.setPadding(dp(10), dp(3), dp(10), dp(3));
        top.addView(heroPill);
        heroTime = tv("尚未检测", 11.5f, HERO_SUB, false);
        heroTime.setPadding(dp(8), 0, 0, 0);
        top.addView(heroTime);
        View spacer = new View(this);
        top.addView(spacer, mp(0, 1, 1f));

        FrameLayout orbitHost = new FrameLayout(this);
        orbit = new OrbitView(this);
        orbitHost.addView(orbit, new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER));
        heroOrbitIcon = ic(R.drawable.ic_i_radar, Color.WHITE, 22);
        FrameLayout.LayoutParams olp = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER);
        orbitHost.addView(heroOrbitIcon, olp);
        top.addView(orbitHost, new LinearLayout.LayoutParams(dp(56), dp(56)));
        hero.addView(top, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(8)));

        heroTitle = tv("等待检测", 25, Color.WHITE, true);
        hero.addView(heroTitle);
        heroDesc = tv("点击下方按钮，验证流量是否真的经校园 IPv6 隧道发出。", 12.2f, HERO_SUB, false);
        heroDesc.setPadding(0, dp(3), 0, 0);
        hero.addView(heroDesc);

        // 指标行：SSID / IPv6 / 隧道
        LinearLayout metrics = new LinearLayout(this);
        metrics.setOrientation(LinearLayout.HORIZONTAL);
        metrics.setBackground(round(0x1FFFFFFF, 14));
        metrics.setPadding(dp(12), dp(10), dp(12), dp(10));
        metrics.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams mlp = mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, dp(12), 0, 0);
        mSsid = metricCol(metrics, "Wi-Fi");
        metrics.addView(metricDiv());
        mV6 = metricCol(metrics, "IPv6 路由");
        metrics.addView(metricDiv());
        mVpn = metricCol(metrics, "隧道");
        hero.addView(metrics, mlp);

        // ===== 主按钮：检测免流状态
        btnCheck = new LinearLayout(this);
        btnCheck.setOrientation(LinearLayout.HORIZONTAL);
        btnCheck.setGravity(Gravity.CENTER);
        GradientDrawable cg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT, new int[]{BRAND, BRAND2});
        cg.setCornerRadius(dp(14));
        btnCheck.setBackground(cg);
        int padV = dp(13);
        btnCheck.setPadding(dp(14), padV, dp(14), padV);
        btnCheckIcon = ic(R.drawable.ic_i_radar, Color.WHITE, 18);
        btnCheck.addView(btnCheckIcon, new LinearLayout.LayoutParams(dp(18), dp(18)));
        btnCheckText = tv("检测免流状态", 15, Color.WHITE, true);
        btnCheckText.setPadding(dp(8), 0, 0, 0);
        btnCheck.addView(btnCheckText);
        btnCheck.setOnClickListener(v -> runCheck());
        page.addView(btnCheck, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, dp(2), 0, dp(8)));

        // ===== 次按钮：打开 usque 并连接
        btnUsque = new LinearLayout(this);
        btnUsque.setOrientation(LinearLayout.HORIZONTAL);
        btnUsque.setGravity(Gravity.CENTER);
        btnUsque.setBackground(roundStroke(CARD, 14, LINE, 1));
        btnUsque.setPadding(dp(14), padV, dp(14), padV);
        btnUsqueIcon = ic(R.drawable.ic_i_pulse, BRAND, 18);
        btnUsque.addView(btnUsqueIcon, new LinearLayout.LayoutParams(dp(18), dp(18)));
        btnUsqueText = tv("打开 usque 并连接", 12.6f, INK1, true);
        btnUsqueText.setPadding(dp(8), 0, 0, 0);
        btnUsque.addView(btnUsqueText);
        btnUsque.setOnClickListener(v -> connectUsque());
        page.addView(btnUsque, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(12)));

        // ===== 判定结果卡宿主
        resultWrap = new LinearLayout(this);
        resultWrap.setOrientation(LinearLayout.VERTICAL);
        page.addView(resultWrap, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(12)));

        // ===== 准备进度卡
        LinearLayout prep = card();
        LinearLayout prepRow = hRow();
        FrameLayout ringHost = new FrameLayout(this);
        prepRing = new PrepRingView(this);
        ringHost.addView(prepRing, new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER));
        prepNum = tv("0", 10.6f, BRAND, true);
        prepNum.setGravity(Gravity.CENTER);
        ringHost.addView(prepNum, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        prepRow.addView(ringHost, new LinearLayout.LayoutParams(dp(52), dp(52)));

        LinearLayout prepMid = new LinearLayout(this);
        prepMid.setOrientation(LinearLayout.VERTICAL);
        prepMid.setPadding(dp(12), 0, 0, 0);
        prepTitle = tv("首次使用准备", 13.6f, INK1, true);
        prepSub = tv("0 / 7 已完成", 11.5f, INK3, false);
        prepSub.setPadding(0, dp(2), 0, 0);
        prepSub.setSingleLine(true);
        prepSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        prepMid.addView(prepTitle);
        prepMid.addView(prepSub);
        prepRow.addView(prepMid, mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button goGuide = pillButton("去引导", false);
        goGuide.setOnClickListener(v -> setTab(1));
        prepRow.addView(goGuide);
        prep.addView(prepRow);
        page.addView(prep, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(12)));

        // ===== 自动模式卡
        LinearLayout auto = card();
        LinearLayout autoRow = hRow();
        LinearLayout autoLeft = new LinearLayout(this);
        autoLeft.setOrientation(LinearLayout.VERTICAL);
        TextView autoTitle = tv("自动模式", 13.6f, INK1, true);
        autoSub = tv("已关闭 · 需手动打开 usque 连接", 12, INK3, false);
        autoSub.setPadding(0, dp(2), 0, 0);
        autoLeft.addView(autoTitle);
        autoLeft.addView(autoSub);
        autoRow.addView(autoLeft, mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        swAuto = new Switch(this);
        swAuto.setChecked(Prefs.auto(this));
        swAuto.setOnCheckedChangeListener((b, on) -> {
            Prefs.setAuto(this, on);
            LogBuf.add((on ? "自动模式：开（自动连接服务启动）" : "警告：自动模式：关（自动连接服务停止）"));
            if (on) startWatcher(); else stopWatcher();
            renderAll();
            toast(on ? "自动模式已开启" : "自动模式已关闭");
        });
        autoRow.addView(swAuto);
        auto.addView(autoRow);
        page.addView(auto, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(12)));

        // ===== SSID 名单卡
        LinearLayout ssid = card();
        LinearLayout ssidHead = hRow();
        ssidHead.addView(tv("校园网名单", 13.6f, INK1, true), mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnEditList = pillButton("编辑", false);
        btnEditList.setOnClickListener(v -> toggleEditList());
        ssidHead.addView(btnEditList);
        ssid.addView(ssidHead);
        ssidChips = new LinearLayout(this);
        ssidChips.setOrientation(LinearLayout.VERTICAL);
        ssid.addView(ssidChips, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, dp(8), 0, 0));
        listEditHost = new LinearLayout(this);
        listEditHost.setOrientation(LinearLayout.VERTICAL);
        ssidInput = new EditText(this);
        ssidInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        ssidInput.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        ssidInput.setSingleLine(true);
        ssidInput.setBackground(roundStroke(BG, 10, LINE, 1));
        ssidInput.setPadding(dp(10), dp(8), dp(10), dp(8));
        ssidInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                // 输入过程中不落盘，点「保存」才生效
            }
        });
        listEditHost.addView(ssidInput, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, dp(8), 0, 0));
        LinearLayout listBtns = hRow();
        btnSaveList = pillButton("保存", true);
        btnSaveList.setOnClickListener(v -> {
            Prefs.setSsidsRaw(this, ssidInput.getText().toString());
            editingList = false;
            LogBuf.add("校园网名单已更新：" + Prefs.ssidsRaw(this));
            renderAll();
            toast("名单已保存");
        });
        listBtns.addView(btnSaveList, mpMargins(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f, 0, dp(6), dp(4), 0));
        Button btnCancelList = pillButton("取消", false);
        btnCancelList.setOnClickListener(v -> toggleEditList());
        listBtns.addView(btnCancelList, mpMargins(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f, dp(4), dp(6), 0, 0));
        listEditHost.addView(listBtns, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, 0));
        listEditHost.setVisibility(View.GONE);
        ssid.addView(listEditHost);
        page.addView(ssid, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(8)));

        // 底注
        TextView foot = tv("免流链路：校园 Wi-Fi IPv6 → usque（MASQUE/WARP）→ Cloudflare 出口", 11, INK3, false);
        foot.setGravity(Gravity.CENTER);
        page.addView(foot);
        return page;
    }

    private TextView metricCol(LinearLayout parent, String label) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        TextView l = tv(label, 10, HERO_SUB, false);
        TextView v = tv("—", 12.8f, Color.WHITE, true);
        v.setPadding(0, dp(2), 0, 0);
        col.addView(l);
        col.addView(v);
        parent.addView(col, mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return v;
    }

    private View metricDiv() {
        View d = new View(this);
        d.setBackground(round(0x33FFFFFF, 1));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(1), dp(26));
        p.setMargins(dp(4), 0, dp(4), 0);
        p.gravity = Gravity.CENTER_VERTICAL;
        d.setLayoutParams(p);
        return d;
    }

    // ------------------------------------------------------------ 引导页
    private LinearLayout buildGuide() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(14), dp(14), dp(20));

        page.addView(tv("引导", 23, INK1, true));
        TextView sub = tv("按 7 步完成一次配置，之后全程自动", 12.2f, INK3, false);
        sub.setPadding(0, dp(2), 0, dp(10));
        page.addView(sub);

        // 进度头
        LinearLayout prog = card();
        LinearLayout progRow = hRow();
        guideCount = tv("0", 24, BRAND, true);
        progRow.addView(guideCount);
        TextView total = tv("/ 7 已完成", 10.6f, INK3, false);
        total.setPadding(dp(4), dp(6), 0, 0);
        progRow.addView(total, mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        guideBar = new BarView(this);
        progRow.addView(guideBar, new LinearLayout.LayoutParams(dp(90), dp(6)));
        prog.addView(progRow);
        page.addView(prog, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(12)));

        // 步骤条
        stepperHost = new LinearLayout(this);
        stepperHost.setOrientation(LinearLayout.HORIZONTAL);
        stepperHost.setGravity(Gravity.CENTER);
        page.addView(stepperHost, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(12)));

        // 步卡宿主
        stepHost = new LinearLayout(this);
        stepHost.setOrientation(LinearLayout.VERTICAL);
        page.addView(stepHost, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(10)));

        // 上一步 / 下一步
        LinearLayout navRow = new LinearLayout(this);
        navRow.setOrientation(LinearLayout.HORIZONTAL);
        btnPrev = pillButton("上一步", false);
        btnPrev.setOnClickListener(v -> goStep(step - 1));
        navRow.addView(btnPrev, mpMargins(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f, 0, 0, dp(4), 0));
        btnNext = pillButton("下一步", true);
        btnNext.setOnClickListener(v -> onNext());
        navRow.addView(btnNext, mpMargins(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f, dp(4), 0, 0, 0));
        page.addView(navRow, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(14)));

        // 维护入口
        LinearLayout maintain = card();
        maintain.addView(tv("更多维护入口", 12, INK1, true));
        maintain.addView(maintainRow(R.drawable.ic_i_battery, "电池优化白名单", v -> openBattery()));
        maintain.addView(maintainRow(R.drawable.ic_i_shield, "系统 VPN 设置（两项开关保持关闭）", v -> openVpnSettings()));
        maintain.addView(maintainRow(R.drawable.ic_i_terminal, "重新打开首次设置向导", v -> {
            Prefs.setSetupDone(this, false);
            LogBuf.add("首次设置向导：已重新打开");
            goStep(5);
            toast("已显示首次设置向导（引导第 5 步）");
        }));
        page.addView(maintain, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, 0));
        return page;
    }

    private View maintainRow(int iconRes, String label, View.OnClickListener l) {
        LinearLayout r = hRow();
        r.setPadding(0, dp(8), 0, dp(8));
        r.addView(ic(iconRes, BRAND, 18), new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView t = tv(label, 13, INK2, false);
        t.setPadding(dp(10), 0, 0, 0);
        r.addView(t, mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.addView(ic(R.drawable.ic_i_chevron, INK3, 14), new LinearLayout.LayoutParams(dp(14), dp(14)));
        r.setOnClickListener(l);
        return r;
    }

    private void buildStepper() {
        stepperHost.removeAllViews();
        for (int i = 1; i <= 7; i++) {
            final int n = i;
            boolean d = isDone(n);
            boolean cur = step == n;

            FrameLayout dot = new FrameLayout(this);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            if (d) {
                bg.setColor(OK);
            } else if (cur) {
                bg.setColor(BRAND);
            } else {
                bg.setColor(CARD);
                bg.setStroke(dp(2), LINE);
            }
            dot.setBackground(bg);

            if (d) {
                ImageView ck = ic(R.drawable.ic_i_check, Color.WHITE, 14);
                ck.setLayoutParams(new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));
                dot.addView(ck);
            } else {
                TextView num = tv(String.valueOf(n), 12, d ? Color.WHITE : (cur ? Color.WHITE : INK3), true);
                num.setGravity(Gravity.CENTER);
                dot.addView(num, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
            }
            dot.setOnClickListener(v -> goStep(n));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(32), dp(32));
            stepperHost.addView(dot, dlp);

            if (i < 7) {
                View line = new View(this);
                GradientDrawable lg = round(isDone(i) ? OK : LINE, 1);
                line.setBackground(lg);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(12), dp(2));
                llp.setMargins(dp(3), 0, dp(3), 0);
                llp.gravity = Gravity.CENTER_VERTICAL;
                stepperHost.addView(line, llp);
            }
        }
    }

    private void renderStepCard() {
        stepHost.removeAllViews();
        int n = step;
        boolean d = isDone(n);
        boolean isWz = (n == 5);

        LinearLayout cardP = new LinearLayout(this);
        cardP.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = round(CARD, 16);
        if (d) bg.setStroke(dp(1), 0x33AAE5C8);
        if (isWz && !d) bg.setStroke(dp(1), 0x55F0C98A);
        cardP.setBackground(bg);
        cardP.setPadding(dp(14), dp(14), dp(14), dp(14));
        stepHost.addView(cardP, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, 0));

        // 头部：图标 + STEP xx/07 + 标题 + 状态 pill
        LinearLayout head = hRow();
        FrameLayout iconBox = new FrameLayout(this);
        iconBox.setBackground(round(BLUE_BG, 12));
        ImageView iv = ic(STEP_ICONS[n - 1], BRAND, 20);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER);
        iconBox.addView(iv, ilp);
        head.addView(iconBox, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout headMid = new LinearLayout(this);
        headMid.setOrientation(LinearLayout.VERTICAL);
        headMid.setPadding(dp(10), 0, 0, 0);
        headMid.addView(tv(String.format("STEP %02d / 07", n), 10f, BRAND, true));
        headMid.addView(tv(STEP_TITLES[n - 1], 16, INK1, true));
        head.addView(headMid, mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView statePill = tv(d ? "已完成" : "待完成", 10.6f, Color.WHITE, true);
        statePill.setBackground(round(d ? OK : INK3, 20));
        statePill.setPadding(dp(10), dp(3), dp(10), dp(3));
        head.addView(statePill);
        cardP.addView(head, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(10)));

        // why
        if (!STEP_WHY[n - 1].isEmpty()) {
            TextView why = tv(STEP_WHY[n - 1], 13, INK2, false);
            why.setLineSpacing(dp(2), 1f);
            cardP.addView(why, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(8)));
        }

        // tip
        if (!STEP_TIP[n - 1].isEmpty()) {
            LinearLayout tipBox = new LinearLayout(this);
            tipBox.setOrientation(LinearLayout.HORIZONTAL);
            tipBox.setBackground(round(UNK_BG, 10));
            tipBox.setPadding(dp(10), dp(8), dp(10), dp(8));
            tipBox.setGravity(Gravity.TOP);
            tipBox.addView(ic(R.drawable.ic_i_info, UNK, 14), new LinearLayout.LayoutParams(dp(14), dp(14)));
            TextView tip = tv(STEP_TIP[n - 1], 12, INK2, false);
            tip.setLineSpacing(dp(2), 1f);
            tip.setPadding(dp(8), 0, 0, 0);
            tipBox.addView(tip, mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            cardP.addView(tipBox, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(8)));
        }

        // 状态行
        LinearLayout statusRow = hRow();
        View sd = new View(this);
        GradientDrawable sdg = new GradientDrawable();
        sdg.setShape(GradientDrawable.OVAL);
        int dotColor = d ? OK : (n == 7 && detecting ? BRAND2 : LINE);
        sdg.setColor(dotColor);
        sd.setBackground(sdg);
        statusRow.addView(sd, new LinearLayout.LayoutParams(dp(8), dp(8)));
        TextView st = tv(stepStatus(n), 12, INK2, false);
        st.setPadding(dp(8), 0, 0, 0);
        statusRow.addView(st, mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cardP.addView(statusRow, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(10)));

        // 动作区
        if (isWz) {
            if (d) {
                LinearLayout doneBox = hRow();
                doneBox.setGravity(Gravity.CENTER);
                doneBox.setBackground(round(OK_BG, 12));
                doneBox.setPadding(dp(12), dp(10), dp(12), dp(10));
                doneBox.addView(ic(R.drawable.ic_i_check, OK, 16), new LinearLayout.LayoutParams(dp(16), dp(16)));
                TextView dt = tv("已按上表设好 usque", 13f, OK, true);
                dt.setPadding(dp(8), 0, 0, 0);
                doneBox.addView(dt);
                cardP.addView(doneBox);
            } else {
                cardP.addView(buildWizard());
            }
        } else {
            String actLabel;
            if (d && n == 7) actLabel = "重新检测免流状态";
            else if (d && n == 6) actLabel = "自动模式已开启";
            else actLabel = STEP_ACT[n - 1];
            LinearLayout act = new LinearLayout(this);
            act.setOrientation(LinearLayout.HORIZONTAL);
            act.setGravity(Gravity.CENTER);
            GradientDrawable ag = round(d ? OK_BG : BLUE_BG, 12);
            act.setBackground(ag);
            act.setPadding(dp(12), dp(12), dp(12), dp(12));
            int iconRes = d ? R.drawable.ic_i_check : (n == 7 ? R.drawable.ic_i_radar : R.drawable.ic_i_arrow_right);
            int iconTint = d ? OK : BRAND;
            act.addView(ic(iconRes, iconTint, 16), new LinearLayout.LayoutParams(dp(16), dp(16)));
            TextView at = tv(actLabel, 14, d ? OK : BRAND, true);
            at.setPadding(dp(8), 0, 0, 0);
            act.addView(at);
            act.setOnClickListener(v -> onStepAction(n));
            cardP.addView(act);
        }
    }

    private LinearLayout buildWizard() {
        LinearLayout wz = new LinearLayout(this);
        wz.setOrientation(LinearLayout.VERTICAL);
        wz.setBackground(round(WIZ_BG, 12));
        wz.setPadding(dp(12), dp(12), dp(12), dp(12));

        // 头
        LinearLayout head = hRow();
        head.addView(tv("首次使用设置向导（只需做一次）", 14, WIZ_INK, true),
                mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView badge = tv("待设置", 10.6f, Color.WHITE, true);
        badge.setBackground(round(WIZ_INK, 20));
        badge.setPadding(dp(8), dp(2), dp(8), dp(2));
        head.addView(badge);
        wz.addView(head, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(6)));

        wz.addView(tv("打开 usque，按下面 4 步操作，最后回到本页确认。", 12, WIZ_INK, false));

        // 4 步操作
        String[] ops = {
                "点「打开 usque」→ 底部「设置」→「高级网络设置」。",
                "端点选择点「自定义」→ 下方选「手动输入」，填写下表 7 项：",
                "点底部「应用修改」→ 断开 usque → 重新点「连接」。",
                "回到本页，点「我已按上表设好 usque」。"
        };
        for (int i = 0; i < ops.length; i++) {
            LinearLayout op = new LinearLayout(this);
            op.setOrientation(LinearLayout.HORIZONTAL);
            op.setPadding(0, dp(4), 0, 0);
            TextView num = tv((i + 1) + ".", 12, WIZ_INK, true);
            num.setPadding(0, 0, dp(6), 0);
            op.addView(num);
            TextView body = tv(ops[i], 12, WIZ_INK, false);
            body.setLineSpacing(dp(1), 1f);
            op.addView(body, mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            wz.addView(op, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, 0));
            if (i == 1) {
                // 7 项参数表
                LinearLayout table = new LinearLayout(this);
                table.setOrientation(LinearLayout.VERTICAL);
                table.setBackground(round(0xFFFFFBF0, 10));
                table.setPadding(dp(10), dp(8), dp(10), dp(8));
                for (String[] f : USQUE_FIELDS) {
                    LinearLayout row = hRow();
                    TextView k = tv(f[0], 12, INK2, false);
                    row.addView(k, mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    TextView v = tv(f[1], 12, WIZ_INK, true);
                    v.setTypeface(Typeface.MONOSPACE);
                    row.addView(v);
                    table.addView(row, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                }
                LinearLayout.LayoutParams tlp = mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, dp(14), dp(4), 0, dp(4));
                wz.addView(table, tlp);
            }
        }

        // 按钮行：复制 / 打开 usque
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        Button copyB = pillButton("复制 usque 参数", false);
        copyB.setOnClickListener(v -> copyUsqueParams());
        btns.addView(copyB, mpMargins(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f, 0, dp(8), dp(4), 0));
        Button openB = pillButton("打开 usque", true);
        openB.setOnClickListener(v -> {
            LogBuf.add("向导：打开 usque（去 设置 → 高级网络设置）");
            launchUsque();
        });
        btns.addView(openB, mpMargins(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f, dp(4), dp(8), 0, 0));
        wz.addView(btns, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, 0));

        // 确认按钮
        Button done = new Button(this);
        done.setText("我已按上表设好 usque");
        done.setAllCaps(false);
        done.setTextColor(Color.WHITE);
        done.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        done.setTypeface(Typeface.DEFAULT_BOLD);
        done.setBackground(round(WIZ_INK, 12));
        done.setOnClickListener(v -> finishSetup());
        wz.addView(done, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, 0));
        return wz;
    }

    private String stepStatus(int n) {
        String ssid = curSsid();
        boolean d = isDone(n);
        switch (n) {
            case 1:
                if (!ssid.isEmpty() && inList()) return "Wi-Fi：" + ssid;
                if (!ssid.isEmpty()) return "当前 Wi-Fi：" + ssid + "（非校园网）";
                return "尚未连接校园网 CAUC-DORM";
            case 2:
                return d ? "定位权限：已授权 · 系统“位置信息”已开启" : "定位权限：未授权，无法读取 Wi-Fi 名称";
            case 3:
                return d ? "无障碍服务：已开启 · 自动点击就绪" : "无障碍服务：未开启";
            case 4:
                return d ? "后台弹出界面：已允许" : "后台弹出界面：未允许";
            case 5:
                return d ? "usque 参数：已确认（端点自定义 · 仅 IPv6）" : "usque 参数：待设置（7 项）";
            case 6:
                return d ? "自动模式：开 · 自动连接服务运行中" : "自动模式：关 · 自动连接服务未运行";
            default:
                if (detecting) return "检测进行中：读取网络环境并请求 trace…";
                if (result == null) return "尚未检测";
                return "上次判定：" + result.pill + "（" + resultAt + "）";
        }
    }

    private void goStep(int n) {
        step = Math.max(1, Math.min(7, n));
        renderAll();
    }

    private void onStepAction(int n) {
        switch (n) {
            case 1:
                openWifiSettings();
                break;
            case 2:
                askLocation();
                break;
            case 3:
                openA11y();
                break;
            case 4:
                openOverlay();
                break;
            case 5:
                // 向导卡内按钮已处理
                break;
            case 6:
                if (!Prefs.auto(this)) {
                    Prefs.setAuto(this, true);
                    swAuto.setChecked(true);
                    LogBuf.add("自动模式：开（自动连接服务启动）");
                    startWatcher();
                    renderAll();
                    toast("自动模式已开启");
                } else {
                    toast("自动模式已是开启状态");
                }
                break;
            case 7:
                setTab(0);
                runCheck();
                break;
        }
    }

    private void onNext() {
        int n = step;
        if (n == 7) {
            boolean active = result != null && "active".equals(result.status);
            setTab(0);
            if (!active) runCheck();
            return;
        }
        String msg;
        if (!isDone(n)) {
            if (n == 5) {
                Prefs.setSetupDone(this, true);
            } else if (n == 6) {
                Prefs.setAuto(this, true);
                swAuto.setChecked(true);
                startWatcher();
            }
            LogBuf.add("引导步骤 " + n + " 已标记完成：" + STEP_TITLES[n - 1]);
            msg = n == 5 ? "usque 参数已确认 ✓" : ("第 " + n + " 步已完成 ✓");
        } else {
            msg = "第 " + n + " 步已完成 ✓";
        }
        step = Math.min(7, n + 1);
        renderAll();
        toast(msg);
    }

    private void finishSetup() {
        Prefs.setSetupDone(this, true);
        LogBuf.add("首次设置向导：已确认按参数设好 usque");
        renderAll();
        toast("已记录。之后连上校园网会自动开启隧道");
    }

    private void copyUsqueParams() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                toast("剪贴板不可用");
                return;
            }
            cm.setPrimaryClip(ClipData.newPlainText("usque 参数", USQUE_PARAMS));
            LogBuf.add("向导：已复制 usque 参数到剪贴板");
            toast("已复制 usque 参数");
        } catch (Throwable t) {
            toast("复制失败: " + t);
        }
    }

    // ------------------------------------------------------------ 日志页
    private LinearLayout buildLogs() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(14), dp(14), dp(20));

        LinearLayout head = hRow();
        LinearLayout headLeft = hRow();
        logDot = new View(this);
        GradientDrawable dg = new GradientDrawable();
        dg.setShape(GradientDrawable.OVAL);
        dg.setColor(UNK);
        logDot.setBackground(dg);
        headLeft.addView(logDot, new LinearLayout.LayoutParams(dp(9), dp(9)));
        TextView lt = tv(" 运行日志", 23, INK1, true);
        headLeft.addView(lt);
        head.addView(headLeft, mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        logCount = tv("0 条", 11.4f, INK3, false);
        head.addView(logCount, mpMargins(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, dp(6), 0, dp(8), 0));
        Button copyB = pillButton("复制", false);
        copyB.setOnClickListener(v -> {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("CampusFree 日志", LogBuf.dump()));
                    toast("日志已复制");
                }
            } catch (Throwable t) {
                toast("复制失败: " + t);
            }
        });
        head.addView(copyB);
        page.addView(head, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(10)));

        logHost = new LinearLayout(this);
        logHost.setOrientation(LinearLayout.VERTICAL);
        logHost.setBackground(round(CARD, 16));
        logHost.setPadding(dp(12), dp(10), dp(12), dp(10));
        page.addView(logHost, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, 0));
        return page;
    }

    /** 日志级别分类：err → warn → ok → info。 */
    private static String logLevel(String msg) {
        if (contains(msg, "失败", "错误", "未通过", "超时", "未检测到")) return "err";
        if (contains(msg, "警告", "注意", "提醒", "冷却", "不在名单", "不构成", "未生效", "不一致",
                "未连接", "未开启", "未允许", "待设置", "尚未")) return "warn";
        if (contains(msg, "通过", "成功", "已确认", "已建立", "已开启", "已允许", "已授予",
                "已更新", "已保存", "已生效", "✓")) return "ok";
        return "info";
    }

    private static boolean contains(String s, String... keys) {
        for (String k : keys) if (s.contains(k)) return true;
        return false;
    }

    private void renderLogs() {
        logHost.removeAllViews();
        String dump = LogBuf.dump();
        boolean running = WatchService.running;
        GradientDrawable dg = new GradientDrawable();
        dg.setShape(GradientDrawable.OVAL);
        dg.setColor(running ? OK : UNK);
        logDot.setBackground(dg);

        if (dump.startsWith("（暂无日志")) {
            TextView e = tv("暂无日志", 11.4f, INK3, false);
            e.setPadding(0, dp(4), 0, dp(4));
            logHost.addView(e);
            logCount.setText("0 条");
            return;
        }
        String[] lines = dump.split("\n");
        int shown = 0;
        for (String line : lines) {
            if (line.trim().isEmpty()) continue;
            String t = "", msg = line;
            if (line.length() > 9 && line.charAt(2) == ':' && line.charAt(5) == ':') {
                t = line.substring(0, 8);
                msg = line.length() > 10 ? line.substring(10) : "";
            }
            String lv = logLevel(msg);
            if (msg.startsWith("ok：")) msg = msg.substring(3);
            else if (msg.startsWith("警告：")) msg = msg.substring(3);
            else if (msg.startsWith("错误：")) msg = msg.substring(3);
            int lvColor = "err".equals(lv) ? BAD : "warn".equals(lv) ? WARN : "ok".equals(lv) ? OK : BRAND;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(3), 0, dp(3));
            TextView time = tv(t, 10.4f, INK3, false);
            time.setTypeface(Typeface.MONOSPACE);
            row.addView(time, mpMargins(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, dp(8), 0));
            TextView pill = tv(levelName(lv), 10.4f, Color.WHITE, true);
            pill.setBackground(round(lvColor, 20));
            pill.setPadding(dp(6), dp(1), dp(6), dp(1));
            row.addView(pill, mpMargins(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, dp(8), 0));
            TextView m = tv(msg, 11.4f, INK2, false);
            row.addView(m, mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            logHost.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            shown++;
        }
        logCount.setText(shown + " 条");
    }

    private static String levelName(String lv) {
        if ("err".equals(lv)) return "错误";
        if ("warn".equals(lv)) return "警告";
        if ("ok".equals(lv)) return "完成";
        return "信息";
    }

    // ================================================================ 渲染（轻量 + 全量）
    private ImageView btnCheckIcon, btnUsqueIcon, heroOrbitIcon;

    private String lastHomeKey = "";
    private String lastGuideKey = "";

    /** 每秒轻量刷新：hero 指标 / prep / auto / chips / 引导状态行 / 日志。 */
    private void refreshLight() {
        // hero 指标
        String ssid = curSsid();
        boolean[] v6 = NetState.wifiV6(this);
        boolean vpn = NetState.vpnActive(this);
        mSsid.setText(ssid.isEmpty() ? "—" : ssid);
        mV6.setText(v6[0] ? "有" : "无");
        mV6.setTextColor(v6[0] ? Color.WHITE : 0xFF9FB2D6);
        mVpn.setText(vpn ? "已连接" : "未连接");
        mVpn.setTextColor(vpn ? Color.WHITE : 0xFF9FB2D6);

        // prep
        int count = doneCount();
        prepRing.setFrac(count / 7f, count == 7 ? OK : BRAND);
        prepNum.setText(String.valueOf(count));
        prepNum.setTextColor(count == 7 ? OK : BRAND);
        prepTitle.setText(count == 7 ? "准备完成" : "首次使用准备");
        if (count == 7) {
            prepSub.setText("7 / 7 步已完成 · 免流链路已就绪");
        } else {
            int next = -1;
            for (int i = 1; i <= 7; i++) if (!isDone(i)) { next = i; break; }
            prepSub.setText(count + " / 7 已完成 · 下一步：" + (next > 0 ? STEP_TITLES[next - 1] : ""));
        }

        // auto sub
        boolean auto = Prefs.auto(this);
        autoSub.setText(auto
                ? (vpn ? "已开启 · 自动连接服务运行中，隧道在线" : "已开启 · 自动连接服务运行中，等待自动重连")
                : "已关闭 · 需手动打开 usque 连接");

        // chips
        renderChips();

        // 引导进度 + 步卡状态行（不重建交互区）
        if (tab == 1) {
            guideCount.setText(String.valueOf(count));
            guideBar.setFrac(count / 7f, count == 7 ? OK : BRAND);
            String gk = "g" + count + "|" + step + "|" + (detecting ? "d" + detStage : "i") + "|" + (result == null ? "n" : result.status + resultAt);
            if (!gk.equals(lastGuideKey)) {
                lastGuideKey = gk;
                buildStepper();
                renderStepCard();
                btnPrev.setEnabled(step > 1);
                btnPrev.setAlpha(step > 1 ? 1f : 0.45f);
                boolean activeLast = result != null && "active".equals(result.status);
                btnNext.setText(step == 7
                        ? (activeLast ? "返回总览" : "完成并检测免流")
                        : (isDone(step) ? "下一步" : "完成本步并继续"));
            }
        }

        // 日志
        if (tab == 2) renderLogs();
    }

    private void renderChips() {
        if (editingList) return;
        ssidChips.removeAllViews();
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        List<String> list = Prefs.ssids(this);
        LinearLayout cur = null;
        for (int i = 0; i < list.size(); i++) {
            if (cur == null || i % 3 == 0) {
                cur = new LinearLayout(this);
                cur.setOrientation(LinearLayout.HORIZONTAL);
                wrap.addView(cur, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            cur.addView(chip(R.drawable.ic_i_wifi, list.get(i), UNK_BG, INK2),
                    mpMargins(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, dp(6), dp(6)));
        }
        String ssid = curSsid();
        if (!ssid.isEmpty() && !inList()) {
            wrap.addView(chip(R.drawable.ic_i_alert, "当前「" + ssid + "」不在名单", WARN_BG, WARN),
                    mpMargins(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(4)));
        } else if (!ssid.isEmpty()) {
            wrap.addView(chip(R.drawable.ic_i_check, "当前已命中", OK_BG, OK),
                    mpMargins(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(4)));
        }
        ssidChips.addView(wrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private LinearLayout chip(int iconRes, String text, int bg, int fg) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setBackground(round(bg, 20));
        c.setPadding(dp(10), dp(5), dp(10), dp(5));
        c.addView(ic(iconRes, fg, 13), new LinearLayout.LayoutParams(dp(13), dp(13)));
        TextView t = tv(text, 12, fg, false);
        t.setPadding(dp(6), 0, 0, 0);
        c.addView(t);
        return c;
    }

    private void toggleEditList() {
        editingList = !editingList;
        btnEditList.setText(editingList ? "取消" : "编辑");
        listEditHost.setVisibility(editingList ? View.VISIBLE : View.GONE);
        ssidChips.setVisibility(editingList ? View.GONE : View.VISIBLE);
        if (editingList) {
            ssidInput.setText(Prefs.ssidsRaw(this));
            ssidInput.requestFocus();
        } else {
            renderChips();
        }
    }

    /** 全量渲染：hero 主体 + 主按钮 + 结果卡。 */
    private void renderAll() {
        renderHero();
        renderPrimary();
        renderResult();
        refreshLight();
    }

    private void renderHero() {
        String tone = "neutral";
        String pill = "待检测";
        String time = "尚未检测";
        String title = "等待检测";
        String desc = "点击下方按钮，验证流量是否真的经校园 IPv6 隧道发出。";
        int orbitIcon = R.drawable.ic_i_radar;

        if (detecting) {
            tone = "detect";
            pill = "检测中";
            time = "刚刚";
            title = "正在检测…";
            orbitIcon = R.drawable.ic_i_radar;
            desc = detStage < STAGE_NAMES.length ? ((detStage + 1) + " / 3　" + STAGE_NAMES[detStage]) : "";
        } else if (result != null) {
            tone = result.tone;
            pill = result.pill;
            time = "检测于 " + resultAt;
            title = result.title;
            desc = result.heroDesc;
            orbitIcon = "ok".equals(result.tone) ? R.drawable.ic_i_shield_check
                    : "unknown".equals(result.tone) ? R.drawable.ic_i_question
                    : R.drawable.ic_i_alert;
        }

        int pillColor = toneColor(tone);
        heroPill.setText(pill);
        heroPill.setBackground(round(pillColor, 20));
        heroTime.setText(time);
        heroTitle.setText(title);
        heroDesc.setText(desc);
        heroOrbitIcon.setImageResource(orbitIcon);
        orbit.setActive(detecting || result != null);
    }

    private static int toneColor(String tone) {
        if ("ok".equals(tone)) return OK;
        if ("bad".equals(tone)) return BAD;
        if ("warn".equals(tone)) return WARN;
        if ("unknown".equals(tone)) return UNK;
        if ("detect".equals(tone)) return BRAND2;
        return BRAND;
    }

    private void renderPrimary() {
        if (detecting) {
            btnCheck.setEnabled(false);
            btnCheck.setAlpha(0.75f);
            btnCheckIcon.setImageResource(R.drawable.ic_i_radar);
            btnCheckText.setText("检测中 · " + (detStage < STAGE_NAMES.length ? STAGE_NAMES[detStage] : ""));
        } else {
            btnCheck.setEnabled(!connecting);
            btnCheck.setAlpha(connecting ? 0.6f : 1f);
            btnCheckIcon.setImageResource(R.drawable.ic_i_radar);
            btnCheckText.setText(result != null ? "重新检测" : "检测免流状态");
        }
        if (connecting) {
            btnUsque.setEnabled(false);
            btnUsque.setAlpha(0.6f);
            btnUsqueText.setText("正在拉起 usque…");
        } else {
            btnUsque.setEnabled(!detecting);
            btnUsque.setAlpha(detecting ? 0.6f : 1f);
            btnUsqueText.setText("打开 usque 并连接");
        }
    }

    private void renderResult() {
        resultWrap.removeAllViews();
        if (detecting) {
            resultWrap.addView(detectingCard());
            return;
        }
        if (result == null) {
            resultWrap.addView(emptyCard());
            return;
        }
        resultWrap.addView(resultCard(result));
    }

    private LinearLayout emptyCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER);
        c.setBackground(roundStroke(CARD, 16, LINE, 1));
        c.setPadding(dp(16), dp(20), dp(16), dp(20));
        FrameLayout ib = new FrameLayout(this);
        ib.setBackground(round(BLUE_BG, 24));
        ib.addView(ic(R.drawable.ic_i_radar, BRAND, 22),
                new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        c.addView(ib, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView t = tv("尚未检测", 18, INK1, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(10), 0, 0);
        c.addView(t);
        TextView d = tv("检测会逐项验证 3 个条件：校园网环境、WARP 隧道、Cloudflare 出口；并给出「已生效 / 未生效 / 不构成免流 / 无法判定」结论。",
                12, INK3, false);
        d.setGravity(Gravity.CENTER);
        d.setLineSpacing(dp(2), 1f);
        d.setPadding(0, dp(4), 0, 0);
        c.addView(d);
        return c;
    }

    private LinearLayout detectingCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(roundStroke(BLUE_BG, 16, 0x442563EB, 1));
        c.setPadding(dp(14), dp(14), dp(14), dp(14));

        LinearLayout head = hRow();
        head.addView(tv("免流判定 · 进行中", 11.4f, BRAND, true), mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView p = tv((detStage + 1) + " / 3", 11, Color.WHITE, true);
        p.setBackground(round(BRAND, 20));
        p.setPadding(dp(8), dp(2), dp(8), dp(2));
        head.addView(p);
        c.addView(head);
        c.addView(tv(STAGE_NAMES[Math.min(detStage, 2)] + "…", 15, INK1, true),
                mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, dp(6), 0, dp(8)));

        String ssid = curSsid();
        boolean[] v6 = NetState.wifiV6(this);
        boolean vpn = NetState.vpnActive(this);
        String[] descs = {
                detStage >= 1
                        ? (ssid.isEmpty() ? "SSID 读不到" : ssid) + " · IPv6 默认路由" + (v6[0] ? "可用" : "不可用") + " · 隧道" + (vpn ? "已连接" : "未连接")
                        : "读取当前 SSID、IPv6 默认路由与系统 VPN 状态…",
                detStage >= 2
                        ? (traceDone && pendingTrace != null
                        ? ("warp=" + pendingTrace.warp + ("on".equals(pendingTrace.warp) ? " · 出口 " + pendingTrace.ip + "（" + pendingTrace.colo + "）" : ""))
                        : "经隧道访问 cloudflare.com/cdn-cgi/trace…")
                        : "经隧道访问 cloudflare.com/cdn-cgi/trace…",
                detStage >= 2 ? "综合三个条件，生成结论与建议操作…" : "三项同时满足才算生效；否则指出卡在哪一环"
        };
        for (int i = 0; i < 3; i++) {
            String s = i < detStage ? "done" : (i == detStage ? "doing" : "pending");
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(5), 0, dp(5));
            View dot = new View(this);
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor("done".equals(s) ? OK : "doing".equals(s) ? BRAND2 : LINE);
            dot.setBackground(dg);
            row.addView(dot, new LinearLayout.LayoutParams(dp(10), dp(10)));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(dp(10), 0, 0, 0);
            col.addView(tv(STAGE_NAMES[i], 13, INK1, true));
            TextView dd = tv(descs[i], 11, INK3, false);
            dd.setLineSpacing(dp(1), 1f);
            dd.setPadding(0, dp(1), 0, 0);
            col.addView(dd);
            row.addView(col, mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            c.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return c;
    }

    private LinearLayout resultCard(Res r) {
        int tone = toneColor(r.tone);
        int bg = "ok".equals(r.tone) ? OK_BG : "bad".equals(r.tone) ? BAD_BG
                : "warn".equals(r.tone) ? WARN_BG : UNK_BG;
        int iconRes = "active".equals(r.status) ? R.drawable.ic_i_shield_check
                : "unknown".equals(r.status) ? R.drawable.ic_i_question
                : "inactive".equals(r.status) ? R.drawable.ic_i_x
                : R.drawable.ic_i_alert;

        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(roundStroke(bg, 16, 0x33 << 24 | (tone & 0xFFFFFF), 1));
        c.setPadding(dp(14), dp(14), dp(14), dp(14));

        // 头
        LinearLayout head = hRow();
        FrameLayout ib = new FrameLayout(this);
        ib.setBackground(round(0x1A000000 | (tone & 0xFFFFFF), 22));
        ib.addView(ic(iconRes, tone, 20), new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        head.addView(ib, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout hm = new LinearLayout(this);
        hm.setOrientation(LinearLayout.VERTICAL);
        hm.setPadding(dp(10), 0, 0, 0);
        hm.addView(tv("免流判定 · " + resultAt, 11, INK3, false));
        hm.addView(tv(r.title, 16, INK1, true));
        head.addView(hm, mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView pill = tv(r.pill, 11, Color.WHITE, true);
        pill.setBackground(round(tone, 20));
        pill.setPadding(dp(10), dp(3), dp(10), dp(3));
        head.addView(pill);
        c.addView(head, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(8)));

        c.addView(tv(r.desc, 12, INK2, false),
                mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, 0, 0, dp(10)));

        // 三项检查
        for (Check ck : r.checks) {
            int ckColor = "ok".equals(ck.state) ? OK : "unknown".equals(ck.state) ? UNK : BAD;
            int ckIcon = "ok".equals(ck.state) ? R.drawable.ic_i_check
                    : "unknown".equals(ck.state) ? R.drawable.ic_i_minus : R.drawable.ic_i_x;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(4), 0, dp(4));
            FrameLayout cb = new FrameLayout(this);
            cb.setBackground(round(0x1A000000 | (ckColor & 0xFFFFFF), 14));
            cb.addView(ic(ckIcon, ckColor, 13), new FrameLayout.LayoutParams(dp(13), dp(13), Gravity.CENTER));
            row.addView(cb, new LinearLayout.LayoutParams(dp(26), dp(26)));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(dp(10), 0, 0, 0);
            col.addView(tv(ck.label, 13, INK1, true));
            TextView tx = tv(ck.text, 11, INK3, false);
            tx.setLineSpacing(dp(1), 1f);
            tx.setPadding(0, dp(1), 0, 0);
            col.addView(tx);
            row.addView(col, mp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            c.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        // 建议区
        if (r.adviceText != null) {
            LinearLayout adv = new LinearLayout(this);
            adv.setOrientation(LinearLayout.VERTICAL);
            adv.setBackground(round(0xFFFFFFFF, 12));
            adv.setPadding(dp(12), dp(10), dp(12), dp(10));
            TextView at = tv(r.adviceText, 12, INK2, false);
            at.setLineSpacing(dp(2), 1f);
            adv.addView(at);
            if (r.adviceAction != null) {
                String label = adviceLabel(r.adviceAction);
                int ai = actionIcon(r.adviceAction);
                Button ab = new Button(this);
                ab.setText(label);
                ab.setAllCaps(false);
                ab.setTextColor(Color.WHITE);
                ab.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
                ab.setTypeface(Typeface.DEFAULT_BOLD);
                ab.setBackground(round(tone, 12));
                ab.setCompoundDrawablePadding(dp(6));
                android.graphics.drawable.Drawable dw = getResources().getDrawable(ai);
                if (dw != null) {
                    dw.setTint(Color.WHITE);
                    dw.setBounds(0, 0, dp(14), dp(14));
                    ab.setCompoundDrawables(dw, null, null, null);
                }
                final String act = r.adviceAction;
                ab.setOnClickListener(v -> adviceAction(act));
                LinearLayout.LayoutParams alp = mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, dp(8), 0, 0);
                adv.addView(ab, alp);
            }
            c.addView(adv, mpMargins(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f, 0, dp(10), 0, 0));
        }
        return c;
    }

    private static String adviceLabel(String a) {
        if ("connect".equals(a)) return "打开 usque 并连接";
        if ("reconnect".equals(a)) return "重新连接 usque";
        if ("retry".equals(a)) return "重新检测";
        if ("guide1".equals(a)) return "查看第 1 步引导";
        if ("disconnect".equals(a)) return "断开 usque 隧道";
        return "继续";
    }

    private static int actionIcon(String a) {
        if ("connect".equals(a) || "reconnect".equals(a)) return R.drawable.ic_i_pulse;
        if ("disconnect".equals(a)) return R.drawable.ic_i_x;
        if ("retry".equals(a)) return R.drawable.ic_i_rotate;
        if ("guide1".equals(a)) return R.drawable.ic_i_compass;
        return R.drawable.ic_i_arrow_right;
    }

    // ================================================================ 控件
    private Button pillButton(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        b.setTypeface(primary ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        if (primary) {
            b.setTextColor(Color.WHITE);
            b.setBackground(round(BRAND, 12));
        } else {
            b.setTextColor(INK2);
            b.setBackground(roundStroke(BG, 12, LINE, 1));
        }
        b.setPadding(dp(14), dp(6), dp(14), dp(6));
        return b;
    }

    /** 轨道环：旋转虚线圈 + 静止内圈（Hero 右上角）。 */
    class OrbitView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint p2 = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float ang = 0;
        private boolean active = false;

        OrbitView(Context c) {
            super(c);
            p.setColor(0xFF3B5B7E);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2));
            p.setPathEffect(new DashPathEffect(new float[]{dp(4), dp(4)}, 0));
            p2.setColor(0x66296BC9);
            p2.setStyle(Paint.Style.STROKE);
            p2.setStrokeWidth(dp(2));
        }

        void setActive(boolean a) {
            active = a;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = Math.min(cx, cy) - dp(2);
            canvas.save();
            canvas.rotate(ang, cx, cy);
            canvas.drawCircle(cx, cy, r, p);
            canvas.restore();
            canvas.drawCircle(cx, cy, r - dp(6), p2);
            ang = (ang + 2.4f) % 360;
            if (isAttachedToWindow() && getVisibility() == VISIBLE) postInvalidateOnAnimation();
        }
    }

    /** 环形进度（准备卡）。 */
    class PrepRingView extends View {
        private final Paint bgP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fgP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float frac = 0;
        private int color = BRAND;

        PrepRingView(Context c) {
            super(c);
            bgP.setStyle(Paint.Style.STROKE);
            bgP.setStrokeWidth(dp(4));
            bgP.setColor(LINE);
            fgP.setStyle(Paint.Style.STROKE);
            fgP.setStrokeWidth(dp(4));
            fgP.setStrokeCap(Paint.Cap.ROUND);
        }

        void setFrac(float f, int c) {
            frac = f;
            color = c;
            fgP.setColor(c);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = Math.min(cx, cy) - dp(2);
            canvas.drawCircle(cx, cy, r, bgP);
            if (frac > 0) {
                android.graphics.RectF rf = new android.graphics.RectF(cx - r, cy - r, cx + r, cy + r);
                canvas.drawArc(rf, -90, 360 * Math.min(1f, frac), false, fgP);
            }
        }
    }

    /** 细进度条（引导页头部）。 */
    class BarView extends View {
        private final Paint bgP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fgP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float frac = 0;

        BarView(Context c) {
            super(c);
            bgP.setColor(LINE);
            fgP.setColor(BRAND);
        }

        void setFrac(float f, int c) {
            frac = f;
            fgP.setColor(c);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float h = getHeight();
            float r = h / 2f;
            GradientDrawable b = round(LINE, (int) r);
            b.setBounds(0, 0, getWidth(), getHeight());
            b.draw(canvas);
            int w = (int) (getWidth() * Math.min(1f, frac));
            if (w > 0) {
                GradientDrawable f = round(fgP.getColor(), (int) r);
                f.setBounds(0, 0, Math.max(w, getHeight()), getHeight());
                f.draw(canvas);
            }
        }
    }

    // ================================================================ 动作
    private boolean isUsqueInstalled() {
        try {
            getPackageManager().getPackageInfo(Prefs.USQUE, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private void ensurePermissions() {
        List<String> need = new ArrayList<>();
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need.add(android.Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            need.add("android.permission.POST_NOTIFICATIONS");
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), REQ_PERM);
    }

    private void askLocation() {
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION}, REQ_PERM);
        } else {
            toast("定位权限已有；若 SSID 仍读不到，请打开系统“位置信息”开关");
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM) {
            boolean loc = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            toast(loc ? "定位权限已授予" : "定位权限未授予：无法读取 Wi-Fi 名称");
            renderAll();
        }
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

    private void startWatcher() {
        try {
            Intent i = new Intent(this, WatchService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        } catch (Throwable t) {
            toast("启动监听服务失败: " + t);
            LogBuf.add("启动监听服务失败: " + t);
        }
    }

    private void stopWatcher() {
        try {
            stopService(new Intent(this, WatchService.class));
            LogBuf.add("监听服务已停止");
        } catch (Throwable ignored) {}
    }

    private void openA11y() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            toast("在“已下载的服务/已安装的服务”里开启「校园网免流 · 自动连接」");
        } catch (Throwable t) {
            toast("无法打开无障碍设置: " + t);
        }
    }

    private void openOverlay() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()));
            startActivity(i);
            toast("允许“显示在其他应用上层”；小米还需在“后台弹出界面”里允许本应用");
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
            } catch (Throwable t2) {
                toast("无法打开悬浮窗设置: " + t2);
            }
        }
    }

    private void openVpnSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_VPN_SETTINGS));
            toast("“始终开启的 VPN”“屏蔽未使用 VPN 的所有连接”两项保持关闭，不要打开");
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
            } catch (Throwable t2) {
                toast("无法打开 VPN 设置: " + t2);
            }
        }
    }

    private void openWifiSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
        } catch (Throwable t) {
            toast("无法打开 WLAN 设置: " + t);
        }
    }

    private void openBattery() {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable t2) {
                toast("无法打开电池优化设置: " + t2);
            }
        }
    }

    private Trace fetchTrace() {
        HttpURLConnection c = null;
        Trace t = new Trace();
        try {
            URL u = new URL("https://www.cloudflare.com/cdn-cgi/trace");
            c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setUseCaches(false);
            c.setRequestProperty("Cache-Control", "no-cache");
            int code = c.getResponseCode();
            if (code != 200) {
                t.ok = false;
                t.error = "HTTP " + code;
                return t;
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
            }
            t.ok = true;
            for (String line : sb.toString().split("\n")) {
                if (line.startsWith("warp=")) t.warp = line.substring(5).trim();
                else if (line.startsWith("ip=")) t.ip = line.substring(3).trim();
                else if (line.startsWith("colo=")) t.colo = line.substring(5).trim();
            }
            return t;
        } catch (Throwable e) {
            t.ok = false;
            String m = e.getMessage();
            t.error = m == null ? e.getClass().getSimpleName() : m;
            return t;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
