package com.systrace.log;

import android.content.ComponentName;
import android.content.Intent;

import java.util.HashMap;
import java.util.Map;

import de.robv.android.xposed.XC_MethodHook;

/**
 * Service 启动 / 前台服务：后台保活分析。
 * AMS 上挂 startService、setServiceForeground；同时尝试 ActiveServices.startServiceLocked /
 * setServiceForegroundLocked（AOSP 真正干活的地方）。同一目标 400ms 去重防止父子方法各记一次。
 */
final class HooksService {

    private HooksService() {
    }

    private static final Map<String, Long> LAST = new HashMap<>();

    private static boolean dup(String key, long winMs) {
        long now = System.currentTimeMillis();
        synchronized (LAST) {
            Long prev = LAST.get(key);
            if (prev != null && now - prev < winMs) return true;
            LAST.put(key, now);
            if (LAST.size() > 1024) LAST.clear();
            return false;
        }
    }

    static void install(Class<?> ams, ClassLoader cl) {
        int ns = 0, nf = 0;

        XC_MethodHook start = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    Intent it = (Intent) HookUtil.firstOf(p, Intent.class);
                    if (it == null) return;
                    String target = HookUtil.intentTarget(it);
                    if (dup("S/" + target, 400L)) return;
                    LogCore.e("SVC", "START", target,
                            LogCore.kv("cuid", String.valueOf(HookUtil.cu()),
                                    "args", HookUtil.args(p)));
                } catch (Throwable ignored) {
                }
            }
        };
        ns += HookUtil.all(ams, "startService", start);

        XC_MethodHook fg = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    Object[] a = p.args;
                    String target = null;
                    if (a != null) {
                        for (Object o : a) {
                            if (o instanceof ComponentName) {
                                target = ((ComponentName) o).flattenToShortString();
                                break;
                            }
                        }
                        if (target == null) {
                            Intent it = (Intent) HookUtil.firstOf(p, Intent.class);
                            if (it != null) target = HookUtil.intentTarget(it);
                        }
                    }
                    if (target == null || target.length() == 0) target = "service";
                    if (dup("F/" + target, 400L)) return;
                    LogCore.e("SVC", "FOREGROUND", target,
                            LogCore.kv("cuid", String.valueOf(HookUtil.cu()),
                                    "args", HookUtil.args(p)));
                } catch (Throwable ignored) {
                }
            }
        };
        nf += HookUtil.all(ams, "setServiceForeground", fg);

        Class<?> active = HookUtil.find("com.android.server.am.ActiveServices", cl);
        if (active == null) active = HookUtil.find("com.android.server.am.ActivityManagerService$ActiveServices", cl);
        if (active != null) {
            ns += HookUtil.all(active, "startServiceLocked", start);
            nf += HookUtil.all(active, "setServiceForegroundLocked", fg);
            nf += HookUtil.all(active, "setServiceForeground", fg);
        }
        LogCore.mark("HOOK_SVC", ams.getName() + (active != null ? "+" + active.getSimpleName() : ""),
                "start=" + ns + ";fg=" + nf);
    }
}