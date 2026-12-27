package cn.campusfree.newui;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.List;
import java.util.Locale;

/** 网络状态读取：SSID、IPv6 默认路由、VPN、校园网条件判定。 */
public final class NetState {
    private NetState() {}

    public static ConnectivityManager cm(Context c) {
        return (ConnectivityManager) c.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    /** 当前物理 Wi-Fi 的 Network 句柄（修复时用于把探测/门户请求绑定到 Wi-Fi，避免默认网络是移动数据或残留 VPN 时误判）。 */
    public static Network wifiNetwork(Context c) {
        ConnectivityManager cm = cm(c);
        if (cm == null) return null;
        try {
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return n;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** 是否存在 VPN 传输的网络（即 usque 隧道是否已建立）。 */
    public static boolean vpnActive(Context c) {
        ConnectivityManager cm = cm(c);
        if (cm == null) return false;
        try {
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /** 当前 Wi-Fi 的 SSID（去引号）；读不到（无定位权限/未开定位/未连 Wi-Fi）时返回 null。 */
    public static String ssid(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return null;
            WifiInfo wi = wm.getConnectionInfo();
            if (wi == null) return null;
            String s = wi.getSSID();
            if (s == null) return null;
            s = s.trim();
            if (s.length() > 1 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length() - 1);
            if (s.isEmpty() || s.equals("<unknown ssid>")) return null;
            return s;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 物理 Wi-Fi 网络上的 IPv6 信息。
     * 返回 {hasIPv6DefaultRoute, hasCernetPrefix}。
     */
    public static boolean[] wifiV6(Context c) {
        boolean hasDefault = false, hasCernet = false;
        ConnectivityManager cm = cm(c);
        if (cm == null) return new boolean[]{false, false};
        try {
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue;
                LinkProperties lp = cm.getLinkProperties(n);
                if (lp == null) continue;
                List<RouteInfo> routes = lp.getRoutes();
                for (RouteInfo r : routes) {
                    if (r.getDestination() == null) continue;
                    if (r.getDestination().getAddress() instanceof Inet6Address && r.getDestination().getPrefixLength() == 0) {
                        hasDefault = true;
                    }
                }
                List<android.net.LinkAddress> addrs = lp.getLinkAddresses();
                for (android.net.LinkAddress la : addrs) {
                    if (la == null) continue;
                    InetAddress a = la.getAddress();
                    if (a instanceof Inet6Address) {
                        String h = a.getHostAddress().toLowerCase(Locale.ROOT);
                        if (h.startsWith("2001:da8:") || h.startsWith("2001:250:") || h.startsWith("2001:252:")) hasCernet = true;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return new boolean[]{hasDefault, hasCernet};
    }

    /**
     * 校园网条件：
     *  1) 物理 Wi-Fi 上有 IPv6 默认路由（否则 WARP 隧道外层只能走 IPv4，必然计费）；
     *  2) SSID 在校园网名单内；若 SSID 读不到（无定位权限等），退化为“教育网 IPv6 前缀”判定。
     */
    public static boolean onCampus(Context c) {
        boolean[] v6 = wifiV6(c);
        if (!v6[0]) return false;
        String ssid = ssid(c);
        List<String> list = Prefs.ssids(c);
        if (ssid != null && !list.isEmpty()) return Prefs.matches(list, ssid);
        return v6[1];
    }

    /** 给界面用的一行摘要。 */
    public static String summary(Context c) {
        String ssid = ssid(c);
        boolean[] v6 = wifiV6(c);
        boolean vpn = vpnActive(c);
        boolean campus = onCampus(c);
        return "ssid=" + (ssid == null ? "?" : ssid)
                + " ipv6=" + (v6[0] ? "有" : "无")
                + " vpn=" + vpn
                + " campus=" + campus;
    }
}
