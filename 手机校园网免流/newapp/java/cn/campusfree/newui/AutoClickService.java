package cn.campusfree.newui;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

/**
 * 无障碍自动点击：
 *  - 仅在「自动模式」开启、且当前满足校园网条件（校园 SSID + 物理 Wi-Fi 有 IPv6 默认路由）时动作；
 *  - usque 前台且隧道未建立：点击文字为「连接 / Connect」的按钮（不是「断开」）；
 *  - 系统 VPN 授权弹窗（com.android.vpndialogs）与 MIUI 的「后台弹出界面」确认页（ConfirmStartActivity）：
 *    点击「始终允许 / 本次允许 / 确定」。
 *
 * MIUI 确认页的特点：事件类名可能是 miuix.appcompat.app.AlertDialog（不是 ConfirmStartActivity），
 * 存活时间可能只有零点几秒，且活动窗口有时仍是桌面。因此：
 *   1) 对 miui.securitycenter 的窗口按「内容特征」（想要打开/想要启动）判定，而不是只看类名；
 *   2) 弹窗分支不做 usque 的 2500ms 节流，只做 250ms 防抖；
 *   3) 通过 getWindows() 遍历所有窗口找目标包名的 root；
 *   4) ACTION_CLICK 失败时用无障碍手势（dispatchGesture）按按钮中心坐标点击兜底。
 */
public class AutoClickService extends AccessibilityService {
    public static volatile boolean connected = false;

    // 「始终允许」单独优先尝试；其后按常见顺序匹配含这些词的按钮
    private static final String[] ALLOW_ALWAYS = {"始终允许"};
    private static final String[] VPN_WANT = {"本次允许", "允许", "确定", "OK", "Allow", "同意"};
    private static final String[] VPN_AVOID = {"取消", "Cancel", "拒绝", "断开", "Disconnect"};
    // usque 主按钮候选词（按优先级逐个精确匹配）。注意：「等待连接」是状态文字、不是按钮（按钮文案是「连接」），不能列入；
    // 且只点自身或祖先可点击的节点，避免点到状态文字所在的容器。
    private static final String[][] CONNECT_WORDS = {
            {"连接"}, {"Connect"}, {"点击连接"}, {"重试"}, {"Retry"}
    };
    private static final String[][] DISCONNECT_WORDS = {
            {"断开"}, {"Disconnect"}
    };

    /** 一键修复窗口截止时间（SystemClock.elapsedRealtime）。窗口内忽略名单与 vpnActive 限制，让报错页的「重试/连接」能被点到。 */
    public static volatile long repairUntil = 0;
    /** 受控清理假隧道截止时间：仅当 doRepair 确认 VPN 存在但 warp!=on 时设置，点一次「断开」后由 doRepair 清零。 */
    public static volatile long disconnectRequestUntil = 0;

    public static boolean inRepairWindow() {
        return SystemClock.elapsedRealtime() < repairUntil;
    }

    private long lastAction = 0;      // 任意一次点击（弹窗防抖用）
    private long lastUsqueClick = 0;  // 上一次点击 usque 主按钮
    private long lastDiag = 0;
    private String lastDiagKey = "";

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        connected = true;
        LogBuf.add("无障碍服务已连接");
    }

    @Override
    public void onDestroy() {
        connected = false;
        super.onDestroy();
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        try {
            boolean repair = inRepairWindow();
            if (!Prefs.auto(this) && !repair) return;
            CharSequence pkgCs = event.getPackageName();
            if (pkgCs == null) return;
            String p = pkgCs.toString();
            CharSequence clsCs = event.getClassName();
            String cls = clsCs == null ? "" : clsCs.toString();
            long now = SystemClock.uptimeMillis();

            boolean isSysDialog = p.contains("vpndialog") || p.contains("lbe.security");
            boolean isMiuiSec = p.contains("miui.security");
            boolean isUsque = p.equals(Prefs.USQUE);
            if (!isSysDialog && !isMiuiSec && !isUsque) return;
            // 修复窗口内不要求 SSID 在名单（如 CAUC-WIFI）——由用户显式点击修复发起，且弹窗仍需通过内容白名单校验
            if (!repair && !NetState.onCampus(this)) return;

            if (isSysDialog || isMiuiSec) {
                // 授权/确认弹窗寿命极短：只做 250ms 防抖，不受 usque 点击节流限制
                if (now - lastAction < 250) return;
                AccessibilityNodeInfo root = findRootFor(p);
                if (root == null) {
                    diag(now, "dlg-noroot|" + p + "|" + cls,
                            "弹窗事件到达但找不到窗口节点 pkg=" + p + " cls=" + cls + " active=" + activePkg());
                    return;
                }
                if (isMiuiSec) {
                    // 只处理「后台弹出界面」确认页：内容带“想要打开/想要启动”（标题[启动应用]）；其它安全中心弹窗一律不点
                    String all = texts(root, 12);
                    boolean confirm = all.contains("想要打开") || all.contains("想要启动")
                            || (all.contains("启动应用") && all.contains("允许"));
                    if (!confirm) {
                        diag(now, "miui-skip|" + cls, "跳过 miui.security 非确认窗 cls=" + cls + " 文本=" + all);
                        return;
                    }
                }
                AccessibilityNodeInfo btn = findByText(root, ALLOW_ALWAYS, VPN_AVOID);
                if (btn == null) btn = findByText(root, VPN_WANT, VPN_AVOID);
                if (btn != null) {
                    String label = labelOf(btn);
                    boolean ok = click(btn);
                    boolean gesture = false;
                    if (!ok) {
                        ok = gestureClick(btn);
                        gesture = ok;
                    }
                    if (ok) {
                        lastAction = SystemClock.uptimeMillis();
                        LogBuf.add("已自动点击确认弹窗" + (gesture ? "（手势）" : "") + "「" + label + "」（" + p + "）");
                    } else {
                        diag(now, "dlg-clickfail|" + p + "|" + label,
                                "确认弹窗按钮点击失败「" + label + "」 cls=" + str(btn.getClassName())
                                        + " clickable=" + btn.isClickable() + " bounds=" + boundsOf(btn));
                    }
                } else {
                    diag(now, "dlg-nobtn|" + p + "|" + cls, "确认弹窗未见可点按钮 cls=" + cls + " 文本=" + texts(root, 8));
                }
            } else {
                if (now - lastUsqueClick < 2500) return;
                if (NetState.vpnActive(this) && !repair) return; // 正常模式：隧道已在不点；修复模式允许点报错页的「重试」
                AccessibilityNodeInfo root = findRootFor(p);
                if (root == null) {
                    diag(now, "usque-noroot|" + cls, "usque 事件到达但找不到窗口节点 cls=" + cls + " active=" + activePkg());
                    return;
                }
                AccessibilityNodeInfo btn = null;
                // 受控清理假隧道：doRepair 明确要求断开残留隧道时只点「断开」，绝不顺手点「连接/重试」把隧道又拉起来
                if (repair && SystemClock.elapsedRealtime() < disconnectRequestUntil) {
                    for (String[] w : DISCONNECT_WORDS) {
                        btn = findClickableExact(root, w, 0);
                        if (btn != null) break;
                    }
                    if (btn == null) {
                        diag(now, "usque-wait-disc|" + cls, "受控断开窗口内未找到「断开」按钮（可能已在断开中），本次不点连接 cls=" + cls + " 文本=" + texts(root, 10));
                        return;
                    }
                }
                if (btn == null) {
                    for (String[] w : CONNECT_WORDS) {
                        btn = findClickableExact(root, w, 0);
                        if (btn != null) break;
                    }
                }
                if (btn != null) {
                    String label = labelOf(btn);
                    boolean ok = click(btn) || gestureClick(btn);
                    if (ok) {
                        lastUsqueClick = SystemClock.uptimeMillis();
                        lastAction = lastUsqueClick;
                        LogBuf.add("已自动点击 usque「" + label + "」" + (repair ? "（修复窗口）" : ""));
                    }
                } else {
                    diag(now, "usque-nobtn|" + cls, "usque 界面未见可点「连接/重试」按钮 cls=" + cls + " 文本=" + texts(root, 16));
                }
            }
        } catch (Throwable t) {
            LogBuf.add("自动点击异常: " + t);
        }
    }

    /** 找包名为 pkg 的窗口根节点：先看活动窗口，不匹配再遍历 getWindows()（弹窗/浮窗时活动窗口可能仍是桌面）。 */
    private AccessibilityNodeInfo findRootFor(String pkg) {
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (active != null && pkg.equals(str(active.getPackageName()))) return active;
        try {
            List<AccessibilityWindowInfo> ws = getWindows();
            if (ws != null) {
                for (AccessibilityWindowInfo w : ws) {
                    if (w == null) continue;
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r != null && pkg.equals(str(r.getPackageName()))) return r;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private String activePkg() {
        try {
            AccessibilityNodeInfo r = getRootInActiveWindow();
            if (r == null) return "null";
            return str(r.getPackageName()) + "/" + str(r.getClassName());
        } catch (Throwable t) {
            return "err:" + t;
        }
    }

    private static String boundsOf(AccessibilityNodeInfo n) {
        try {
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            return r.toShortString();
        } catch (Throwable t) {
            return "?";
        }
    }

    /** 无障碍手势点击：按节点屏幕坐标中心点派发一次 60ms 的点击（ACTION_CLICK 失败时的兜底）。 */
    private boolean gestureClick(AccessibilityNodeInfo n) {
        try {
            if (n == null) return false;
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (r.width() <= 0 || r.height() <= 0) return false;
            Path path = new Path();
            path.moveTo(r.exactCenterX(), r.exactCenterY());
            GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(path, 0, 60);
            GestureDescription gd = new GestureDescription.Builder().addStroke(stroke).build();
            return dispatchGesture(gd, null, null);
        } catch (Throwable t) {
            return false;
        }
    }

    private void diag(long now, String key, String msg) {
        if (key.equals(lastDiagKey) && now - lastDiag < 1000) return;
        lastDiagKey = key;
        lastDiag = now;
        LogBuf.add("a11y诊断: " + msg);
    }

    private static String str(CharSequence cs) {
        return cs == null ? "" : cs.toString().trim();
    }

    private static boolean containsAny(String s, String[] arr) {
        for (String a : arr) if (s.contains(a)) return true;
        return false;
    }

    private static boolean matches(String s, String[] want, boolean exact) {
        for (String w : want) {
            if (exact ? s.equalsIgnoreCase(w) : s.toLowerCase().contains(w.toLowerCase())) return true;
        }
        return false;
    }

    /** 收集节点树里的文本（诊断用，最多 max 条、每条截断 24 字）。 */
    private static String texts(AccessibilityNodeInfo root, int max) {
        StringBuilder sb = new StringBuilder();
        collectTexts(root, sb, max, 0);
        return sb.length() == 0 ? "（空）" : sb.toString();
    }

    private static void collectTexts(AccessibilityNodeInfo node, StringBuilder sb, int max, int depth) {
        if (node == null || depth > 30 || sb.length() > 600) return;
        int count = 0;
        for (char c : sb.toString().toCharArray()) if (c == ']') count++;
        if (count >= max) return;
        String t = str(node.getText());
        String d = str(node.getContentDescription());
        for (String s : new String[]{t, d}) {
            if (s.isEmpty()) continue;
            s = s.replace("\n", "\\n");
            if (s.length() > 40) s = s.substring(0, 40) + "…";
            sb.append('[').append(s).append(']');
            break;
        }
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo ch;
            try { ch = node.getChild(i); } catch (Throwable e) { ch = null; }
            if (ch != null) collectTexts(ch, sb, max, depth + 1);
        }
    }

    private AccessibilityNodeInfo findByText(AccessibilityNodeInfo root, String[] want, String[] avoid) {
        AccessibilityNodeInfo n = dfs(root, want, avoid, true, 0);
        if (n == null) n = dfs(root, want, avoid, false, 0);
        return n;
    }

    /** 精确匹配「连接/重试」主按钮且自身或祖先可点击（只用于 usque 界面）。
     *  Flutter 语义树会把按钮文字和状态合成多行文本，例如 "连接状态: 未连接\n连接"：按「最后一行」比对；
     *  「等待连接」「未连接」等状态文字最后一行不等于按钮词，不会被命中。 */
    private AccessibilityNodeInfo findClickableExact(AccessibilityNodeInfo node, String[] want, int depth) {
        if (node == null || depth > 40) return null;
        for (CharSequence cs : new CharSequence[]{node.getText(), node.getContentDescription()}) {
            String s = str(cs);
            if (s.isEmpty()) continue;
            if (isConnectLabel(s, want) && isClickableChain(node)) return node;
        }
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo ch;
            try { ch = node.getChild(i); } catch (Throwable e) { ch = null; }
            if (ch == null) continue;
            AccessibilityNodeInfo r = findClickableExact(ch, want, depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    private static boolean isConnectLabel(String s, String[] want) {
        s = s.trim();
        if (s.isEmpty()) return false;
        int nl = s.lastIndexOf('\n');
        String last = (nl >= 0 ? s.substring(nl + 1) : s).trim();
        if (last.isEmpty() || last.length() > 8) return false;
        for (String w : want) if (last.equalsIgnoreCase(w)) return true;
        return false;
    }

    private static boolean isClickableChain(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo cur = n;
        for (int i = 0; i < 6 && cur != null; i++) {
            try { if (cur.isClickable()) return true; } catch (Throwable ignored) {}
            try { cur = cur.getParent(); } catch (Throwable t) { cur = null; }
        }
        return false;
    }

    private AccessibilityNodeInfo dfs(AccessibilityNodeInfo node, String[] want, String[] avoid, boolean exact, int depth) {
        if (node == null || depth > 40) return null;
        String t = str(node.getText());
        String d = str(node.getContentDescription());
        for (String s : new String[]{t, d}) {
            if (s.isEmpty()) continue;
            if (containsAny(s, avoid)) continue;
            if (matches(s, want, exact)) return node;
        }
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo ch;
            try { ch = node.getChild(i); } catch (Throwable e) { ch = null; }
            if (ch == null) continue;
            AccessibilityNodeInfo r = dfs(ch, want, avoid, exact, depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    private boolean click(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo cur = n;
        for (int i = 0; i < 6 && cur != null; i++) {
            try {
                if (cur.isClickable() && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            } catch (Throwable ignored) {}
            try { cur = cur.getParent(); } catch (Throwable t) { cur = null; }
        }
        try {
            return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        } catch (Throwable t) {
            return false;
        }
    }

    private static String labelOf(AccessibilityNodeInfo n) {
        String t = str(n.getText());
        if (!t.isEmpty()) return t;
        String d = str(n.getContentDescription());
        return d;
    }
}
