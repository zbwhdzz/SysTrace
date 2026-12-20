package com.systrace.log;

import de.robv.android.xposed.XC_MethodHook;

/** 窗口/焦点：当前顶层任务是哪个 */
final class HooksWindow {

    private HooksWindow() {
    }

    static void install(Class<?> atms, ClassLoader cl) {
        HookUtil.all(atms, "setFocusedTask", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    LogCore.e("WIN", "FOCUS_TASK", "-",
                            LogCore.kv("cuid", String.valueOf(HookUtil.cu()),
                                    "args", HookUtil.args(p)));
                } catch (Throwable ignored) {
                }
            }
        });

        HookUtil.all(atms, "resumeFocusedTasksTopActivities", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    LogCore.e("WIN", "TOP_RESUME", "-", LogCore.kv("args", HookUtil.args(p)));
                } catch (Throwable ignored) {
                }
            }
        });

        Class<?> rwc = HookUtil.find("com.android.server.wm.RootWindowContainer", cl);
        if (rwc == null) return;
        HookUtil.all(rwc, "setResumedActivity", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    String tgt = "?";
                    Object ar = p.args != null && p.args.length > 0 ? p.args[0] : null;
                    if (ar != null) tgt = HookUtil.componentOf(ar);
                    LogCore.e("WIN", "RESUMED", tgt, LogCore.kv("args", HookUtil.args(p)));
                } catch (Throwable ignored) {
                }
            }
        });
    }
}
