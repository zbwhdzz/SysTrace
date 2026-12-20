package com.systrace.log;

import android.app.PendingIntent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import de.robv.android.xposed.XC_MethodHook;

/**
 * AlarmManagerService：谁设的闹钟/定时任务真正被触发（半夜是谁叫醒的）。
 * 挂 deliverAlarmsLocked（AOSP 通用）；找不到就退回 triggerAlarmsLocked。
 * 只读参数，不 change 返回值；同一 闹钟包/类型/tag 500ms 内去重。
 */
final class HooksAlarm {

    private HooksAlarm() {
    }

    private static final Map<String, Long> LAST = new HashMap<>();

    static void install(Class<?> alarm) {
        XC_MethodHook cb = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    Object[] a = p.args;
                    if (a == null) return;
                    Object list = null;
                    for (Object o : a) {
                        if (o instanceof List) {
                            list = o;
                            break;
                        }
                    }
                    if (list == null) return;
                    List<?> l = (List<?>) list;
                    int n = Math.min(l.size(), 8);
                    for (int i = 0; i < n; i++) {
                        Object al = l.get(i);
                        if (al == null) continue;

                        Object pi = HookUtil.field(al, "operation");
                        String pkg = null;
                        if (pi instanceof PendingIntent) {
                            try {
                                pkg = ((PendingIntent) pi).getCreatorPackage();
                            } catch (Throwable ignored) {
                            }
                        }
                        int type = -1;
                        try {
                            type = Integer.parseInt(String.valueOf(HookUtil.field(al, "type")));
                        } catch (Throwable ignored) {
                        }
                        // RTC_WAKEUP=0, ELAPSED_REALTIME_WAKEUP=2 会把设备叫醒
                        boolean wake = type == 0 || type == 2;
                        String tag = HookUtil.s(HookUtil.field(al, "tag"));
                        String when = HookUtil.s(HookUtil.field(al, "when"));
                        String srcUid = HookUtil.s(HookUtil.field(al, "sourceUid"));
                        if (srcUid.isEmpty() || "-".equals(srcUid)) srcUid = HookUtil.s(HookUtil.field(al, "uid"));

                        String key = (pkg == null ? "?" : pkg) + "/" + type + "/" + tag + "/" + when;
                        long now = System.currentTimeMillis();
                        synchronized (LAST) {
                            Long prev = LAST.get(key);
                            if (prev != null && now - prev < 500L) continue;
                            LAST.put(key, now);
                            if (LAST.size() > 512) LAST.clear();
                        }

                        LogCore.e("ALM", "FIRE", pkg != null && pkg.length() > 0 ? pkg : ("type" + type),
                                LogCore.kv("type", String.valueOf(type),
                                        "wake", wake ? "1" : "0",
                                        "tag", tag,
                                        "when", when,
                                        "uid", srcUid,
                                        "cuid", String.valueOf(HookUtil.cu())));
                    }
                } catch (Throwable ignored) {
                }
            }
        };
        int n = HookUtil.all(alarm, "deliverAlarmsLocked", cb);
        if (n == 0) n = HookUtil.all(alarm, "triggerAlarmsLocked", cb);
        LogCore.mark("HOOK_ALARM", alarm.getName(), "n=" + n);
    }
}