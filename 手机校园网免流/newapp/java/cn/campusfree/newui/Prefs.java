package cn.campusfree.newui;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

/** 配置与常量。 */
public final class Prefs {
    public static final String USQUE = "io.github.georgexie2333.usque";
    public static final String DEFAULT_SSIDS = "CAUC-DORM";

    private Prefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("cf", Context.MODE_PRIVATE);
    }

    public static boolean auto(Context c) {
        return sp(c).getBoolean("auto", true);
    }

    public static void setAuto(Context c, boolean v) {
        sp(c).edit().putBoolean("auto", v).apply();
    }

    /** 防踢保活开关：默认开启（对齐电脑端装好保活默认自启）。 */
    public static boolean keepalive(Context c) {
        return sp(c).getBoolean("keepalive", true);
    }

    public static void setKeepalive(Context c, boolean v) {
        sp(c).edit().putBoolean("keepalive", v).apply();
    }

    /** 后台 IPv6 自动放行（临时地址轮换自动 mv6 绑定 + 假隧道自愈）开关：默认开启。 */
    public static boolean v6allow(Context c) {
        return sp(c).getBoolean("v6allow", true);
    }

    public static void setV6allow(Context c, boolean v) {
        sp(c).edit().putBoolean("v6allow", v).apply();
    }

    /** 上次因门户掉线发出提醒的时间戳（ms），用于跨进程重启仍保持冷却。 */
    public static long kaLastAlertTs(Context c) {
        return sp(c).getLong("ka_last_alert_ts", 0L);
    }

    public static void setKaLastAlertTs(Context c, long ts) {
        sp(c).edit().putLong("ka_last_alert_ts", ts).apply();
    }

    /** 首次使用设置向导（usque 端点自定义 + 仅 IPv6）是否已确认完成。 */
    public static boolean setupDone(Context c) {
        return sp(c).getBoolean("setup_done", false);
    }

    public static void setSetupDone(Context c, boolean v) {
        sp(c).edit().putBoolean("setup_done", v).apply();
    }

    /**
     * 折叠常见连字符变体（‐ ‑ ‒ – — ― − － 等）为 ASCII '-'，
     * 避免手机输入法打出的长横线与真实 SSID 中的 '-' 不一致导致误判。
     */
    public static String foldSsid(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\u2010' || ch == '\u2011' || ch == '\u2012' || ch == '\u2013' || ch == '\u2014'
                    || ch == '\u2015' || ch == '\u2212' || ch == '\uff0d' || ch == '\u00ad') {
                sb.append('-');
            } else {
                sb.append(ch);
            }
        }
        return sb.toString().trim();
    }

    /**
     * 规范化校园网 SSID 名单：去首尾空白、丢弃空名称、忽略大小写（含连字符变体）去重，并保持首次出现顺序。
     */
    public static List<String> normalizeSsids(List<String> in) {
        List<String> out = new ArrayList<>();
        if (in == null) return out;
        for (String s : in) {
            if (s == null) continue;
            String t = s.trim();
            if (t.isEmpty()) continue;
            boolean dup = false;
            String ft = foldSsid(t);
            for (String e : out) {
                if (foldSsid(e).equalsIgnoreCase(ft)) { dup = true; break; }
            }
            if (!dup) out.add(t);
        }
        return out;
    }

    /**
     * 解析名单文本：新版为 JSON 数组（支持含逗号/空格的 SSID），旧版为逗号/分号/空白分隔的纯文本。
     * 解析结果统一做规范化（去空、忽略大小写去重）。
     */
    public static List<String> parseSsidsText(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        String t = raw.trim();
        if (t.isEmpty()) return out;
        if (t.startsWith("[")) {
            try {
                JSONArray arr = new JSONArray(t);
                for (int i = 0; i < arr.length(); i++) {
                    if (!arr.isNull(i)) out.add(arr.optString(i, ""));
                }
                return normalizeSsids(out);
            } catch (Throwable ignored) {}
        }
        for (String s : t.split("[,，;；\\s]+")) out.add(s);
        return normalizeSsids(out);
    }

    private static String encodeSsids(List<String> list) {
        JSONArray arr = new JSONArray();
        for (String s : normalizeSsids(list)) arr.put(s);
        return arr.toString();
    }

    public static String ssidsRaw(Context c) {
        return sp(c).getString("ssids", DEFAULT_SSIDS);
    }

    /** 兼容旧调用：接受 JSON 数组或分隔文本，规范化后落盘。 */
    public static void setSsidsRaw(Context c, String v) {
        sp(c).edit().putString("ssids", encodeSsids(parseSsidsText(v))).apply();
    }

    /** 保存名单（规范化后写为 JSON 数组）；返回实际保存的名单。 */
    public static List<String> saveSsids(Context c, List<String> ssids) {
        List<String> list = normalizeSsids(ssids);
        sp(c).edit().putString("ssids", encodeSsids(list)).apply();
        return list;
    }

    public static List<String> ssids(Context c) {
        return parseSsidsText(ssidsRaw(c));
    }

    /** 指定 SSID 是否在名单内（忽略首尾空白与大小写，与界面判定口径一致）。 */
    public static boolean matches(List<String> list, String ssid) {
        if (list == null || ssid == null) return false;
        String t = foldSsid(ssid);
        if (t.isEmpty()) return false;
        for (String s : list) {
            if (s != null && foldSsid(s).equalsIgnoreCase(t)) return true;
        }
        return false;
    }
}
