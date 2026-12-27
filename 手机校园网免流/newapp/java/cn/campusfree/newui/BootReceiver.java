package cn.campusfree.newui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** 开机后若自动模式开启，则恢复自动连接服务。 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        if (!Prefs.auto(context) && !Prefs.keepalive(context)) return;
        try {
            Intent svc = new Intent(context, WatchService.class);
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(svc); else context.startService(svc);
            LogBuf.add("开机自启：后台服务已拉起（自动连接 / 防踢保活）");
        } catch (Throwable t) {
            LogBuf.add("开机自启失败: " + t);
        }
    }
}
