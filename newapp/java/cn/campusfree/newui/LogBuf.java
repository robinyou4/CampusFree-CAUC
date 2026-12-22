package cn.campusfree.newui;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** 进程内日志环形缓冲（界面显示用）。 */
public final class LogBuf {
    private static final int MAX = 80;
    private static final ArrayDeque<String> BUF = new ArrayDeque<>();

    private LogBuf() {}

    public static synchronized void add(String s) {
        String t = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        BUF.addFirst(t + "  " + s);
        while (BUF.size() > MAX) BUF.removeLast();
        try {
            android.util.Log.i("CampusFree", s);
        } catch (Throwable ignored) {}
    }

    public static synchronized void clear() {
        BUF.clear();
    }

    public static synchronized String dump() {
        StringBuilder sb = new StringBuilder();
        for (String s : BUF) sb.append(s).append('\n');
        return sb.length() == 0 ? "（暂无日志）\n" : sb.toString();
    }

    /** 按时间正序（旧 → 新）返回日志行，供新版界面 JSON 输出。 */
    public static synchronized java.util.List<String> list() {
        java.util.ArrayList<String> out = new java.util.ArrayList<>(BUF.size());
        java.util.Iterator<String> it = BUF.descendingIterator();
        while (it.hasNext()) out.add(it.next());
        return out;
    }
}
