package cn.campusfree.newui;

import android.content.Context;
import android.content.SharedPreferences;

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

    /** 首次使用设置向导（usque 端点自定义 + 仅 IPv6）是否已确认完成。 */
    public static boolean setupDone(Context c) {
        return sp(c).getBoolean("setup_done", false);
    }

    public static void setSetupDone(Context c, boolean v) {
        sp(c).edit().putBoolean("setup_done", v).apply();
    }

    public static String ssidsRaw(Context c) {
        return sp(c).getString("ssids", DEFAULT_SSIDS);
    }

    public static void setSsidsRaw(Context c, String v) {
        sp(c).edit().putString("ssids", v == null ? "" : v.trim()).apply();
    }

    public static List<String> ssids(Context c) {
        List<String> out = new ArrayList<>();
        String raw = ssidsRaw(c);
        if (raw == null) return out;
        for (String s : raw.split("[,，;；\\s]+")) {
            String t = s.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }
}
