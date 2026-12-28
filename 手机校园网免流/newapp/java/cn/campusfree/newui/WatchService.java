package cn.campusfree.newui;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * 监听网络变化：满足校园网条件（校园 SSID + 物理 Wi-Fi 有 IPv6 默认路由）且 WARP 隧道未建立时，
 * 自动拉起 usque 界面；随后由 AutoClickService 自动点击「连接」与系统 VPN 授权弹窗。
 */
public class WatchService extends Service {
    public static volatile boolean running = false;
    /** 一键修复期间暂停自动拉起 usque（避免修 IPv6 时又把隧道拉起来污染路由），到期自动恢复。 */
    public static volatile long pausedForRepairUntil = 0;

    private static final String CH = "cf_watch";
    private static final int NID = 2001;

    private ConnectivityManager.NetworkCallback cb;
    private Handler h;
    private Runnable pending;
    private String lastKey = "";
    private String lastNotif = "";
    private long lastLaunch = 0;
    private int burst = 0;
    private boolean pausedLogged = false;
    private boolean noA11yLogged = false;

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        h = new Handler(Looper.getMainLooper());
        ensureChannel();
        startFg();
        pending = new Runnable() {
            @Override
            public void run() {
                evaluate();
            }
        };
        cb = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) { schedule(); }
            @Override public void onLost(Network n) { schedule(); }
            @Override public void onLinkPropertiesChanged(Network n, LinkProperties lp) { schedule(); }
            @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities c) { schedule(); }
        };
        try {
            ConnectivityManager cm = NetState.cm(this);
            if (cm != null) cm.registerDefaultNetworkCallback(cb);
        } catch (Throwable t) {
            LogBuf.add("注册网络回调失败: " + t);
        }
        LogBuf.add("自动连接服务已启动");
        KeepAlive.start(this);
        V6Allow.start(this);
        schedule();
    }

    private void schedule() {
        KeepAlive.nudge();
        V6Allow.nudge();
        if (h == null || pending == null) return;
        h.removeCallbacks(pending);
        h.postDelayed(pending, 1200);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        KeepAlive.start(this);
        if (!V6Allow.running) V6Allow.start(this);
        schedule();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (!Prefs.keepalive(this)) KeepAlive.stop();
        V6Allow.stop();
        try { if (h != null && pending != null) h.removeCallbacks(pending); } catch (Throwable ignored) {}
        try {
            if (cb != null && NetState.cm(this) != null) NetState.cm(this).unregisterNetworkCallback(cb);
        } catch (Throwable ignored) {}
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void evaluate() {
        try {
            String ssid = NetState.ssid(this);
            boolean[] v6 = NetState.wifiV6(this);
            boolean vpn = NetState.vpnActive(this);
            boolean campus = NetState.onCampus(this);
            boolean auto = Prefs.auto(this);
            boolean keepalive = Prefs.keepalive(this);

            String key = (ssid == null ? "?" : ssid) + "|" + v6[0] + "|" + vpn + "|" + campus + "|" + auto + "|" + keepalive;
            if (!key.equals(lastKey)) {
                lastKey = key;
                LogBuf.add("状态: " + NetState.summary(this) + " auto=" + auto + " keepalive=" + keepalive);
                updateNotif(statusText(ssid, v6[0], vpn, campus, auto, keepalive));
            }

            if (vpn) {
                burst = 0;
                pausedLogged = false;
                noA11yLogged = false;
                lastLaunch = 0;
                return;
            }
            if (!auto) return;
            if (V6Allow.isBusy()) return; // 后台 IPv6 放行/假隧道自愈进行中，让出控制权避免抢着拉起
            if (android.os.SystemClock.elapsedRealtime() < pausedForRepairUntil) return;
            if (campus && !vpn) {
                long now = System.currentTimeMillis();
                // 冷却：距上次动作超过 60 秒 → 重置重试计数（连续失败后也要能恢复）
                if (burst > 0 && now - lastLaunch > 60000) {
                    burst = 0;
                    pausedLogged = false;
                }
                if (now - lastLaunch < 12000) return;

                if (!AutoClickService.connected) {
                    // 无障碍被关（例如被系统“强行停止”清除）时自动点击不可用：只提示一次，不反复拉起界面
                    if (!noA11yLogged) {
                        noA11yLogged = true;
                        LogBuf.add("无障碍服务未开启，无法自动点击；请在 系统设置 → 无障碍 开启「校园网免流新版 · 自动连接」");
                    }
                    return;
                }
                noA11yLogged = false;

                if (burst >= 4) {
                    if (!pausedLogged) {
                        pausedLogged = true;
                        lastLaunch = now;
                        LogBuf.add("自动连接连续失败，暂停自动拉起 60 秒后重试；请检查 usque 是否可用，或手动连接一次");
                    }
                    return;
                }

                burst++;
                lastLaunch = now;
                LogBuf.add("检测到校园网且隧道未连 → 拉起 usque 并自动连接（第 " + burst + " 次）");
                launchUsque();
            }
        } catch (Throwable t) {
            LogBuf.add("监听评估异常: " + t);
        } finally {
            // 只要条件仍满足（校园网 + 未连上），12 秒后再评估一次，避免网络回调不再触发时只拉起一次就放弃
            try {
                if (Prefs.auto(this) && NetState.onCampus(this) && !NetState.vpnActive(this)) {
                    h.removeCallbacks(pending);
                    h.postDelayed(pending, 12000);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static String statusText(String ssid, boolean v6, boolean vpn, boolean campus, boolean auto, boolean keepalive) {
        if (!auto) return keepalive ? "防踢保活运行中（自动连接已关闭）" : "自动模式已关闭";
        if (vpn) return "隧道已连接 ✓  " + (ssid == null ? "" : ssid);
        if (campus) return "校园网就绪，正在开启隧道…";
        if (ssid == null) return "未连接 Wi-Fi（或无定位权限）";
        if (!v6) return "已连 " + ssid + "，但无 IPv6，不触发免流";
        return "已连 " + ssid + "（非校园网名单）";
    }

    private void launchUsque() {
        try {
            PackageManager pm = getPackageManager();
            Intent it = pm.getLaunchIntentForPackage(Prefs.USQUE);
            if (it == null) {
                LogBuf.add("未安装 usque（" + Prefs.USQUE + "），无法自动开启");
                return;
            }
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            if (!android.provider.Settings.canDrawOverlays(this)) {
                LogBuf.add("提示：未授予“显示在其他应用上层”，后台拉起 usque 可能被系统拦截（请到主界面点“允许后台弹出”）");
            }
            startActivity(it);
            LogBuf.add("已拉起 usque 界面");
        } catch (Throwable t) {
            LogBuf.add("拉起 usque 失败: " + t);
        }
    }

    private void ensureChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (nm.getNotificationChannel(CH) == null) {
            NotificationChannel ch = new NotificationChannel(CH, "免流监听", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ch.setDescription("校园网免流后台监听状态");
            nm.createNotificationChannel(ch);
        }
        // 清理 01:19 临时版本的“无障碍被关闭提醒”通知渠道（已按用户要求移除）
        try { nm.deleteNotificationChannel("cf_alert"); } catch (Throwable ignored) {}
    }

    private Notification buildNotif(String text) {
        Intent it = new Intent(this, MainActivity.class);
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, it,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("校园网免流")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private void startFg() {
        Notification n = buildNotif("自动连接服务运行中：连上校园网后自动开启隧道");
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NID, n);
        }
    }

    private void updateNotif(String text) {
        if (text == null || text.equals(lastNotif)) return;
        lastNotif = text;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NID, buildNotif(text));
        } catch (Throwable ignored) {}
    }
}
