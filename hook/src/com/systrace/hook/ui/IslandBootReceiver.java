package com.systrace.hook.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机/更新后恢复顶部胶囊（仅在用户开着开关且仍有悬浮窗权限时） */
public class IslandBootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String a = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(a)) return;
        if (!IslandService.isEnabled(context)) return;
        IslandService.ensureStarted(context);
    }
}
