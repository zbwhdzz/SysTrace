package com.systrace.log;

import android.content.Intent;

import de.robv.android.xposed.XC_MethodHook;

/** 活动层：启动/结束/任务置顶，以及（full 级别）ActivityRecord 的状态机 */
final class HooksActivity {

    private HooksActivity() {
    }

    static void install(Class<?> atms, ClassLoader cl) {
        XC_MethodHook start = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    Intent it = (Intent) HookUtil.firstOf(p, Intent.class);
                    if (it == null) return;
                    LogCore.e("ACT", "START", HookUtil.intentTarget(it),
                            LogCore.kv("cuid", String.valueOf(HookUtil.cu()),
                                    "flags", "0x" + Integer.toHexString(it.getFlags()),
                                    "mime", HookUtil.s(it.getType()),
                                    "pkg", HookUtil.s(it.getPackage())));
                } catch (Throwable ignored) {
                }
            }
        };
        HookUtil.all(atms, "startActivity", start);
        HookUtil.all(atms, "startActivityAsUser", start);

        HookUtil.all(atms, "startActivities", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    Intent[] arr = (Intent[]) HookUtil.firstOf(p, Intent[].class);
                    if (arr == null) return;
                    for (Intent it : arr) {
                        if (it == null) continue;
                        LogCore.e("ACT", "START_MULTI", HookUtil.intentTarget(it),
                                LogCore.kv("cuid", String.valueOf(HookUtil.cu()),
                                        "n", String.valueOf(arr.length)));
                    }
                } catch (Throwable ignored) {
                }
            }
        });

        HookUtil.all(atms, "finishActivity", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    LogCore.e("ACT", "FINISH", "-",
                            LogCore.kv("cuid", String.valueOf(HookUtil.cu()),
                                    "args", HookUtil.args(p)));
                } catch (Throwable ignored) {
                }
            }
        });

        String[] front = {"moveTaskToFront", "moveRootTaskToFront", "moveTaskToRootTask"};
        for (String name : front) {
            final String nm = name;
            HookUtil.all(atms, nm, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        LogCore.e("ACT", "FRONT", "-",
                                LogCore.kv("by", nm,
                                        "cuid", String.valueOf(HookUtil.cu()),
                                        "args", HookUtil.args(p)));
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        // ActivityRecord 的状态机挂在 AMS 高频锁路径上，噪声大、风险高，默认不碰
        if (!Cfg.fullLifecycle) return;
        Class<?> ar = HookUtil.find("com.android.server.wm.ActivityRecord", cl);
        if (ar == null) return;

        LogCore.mark("HOOK_AR", ar.getName(), "");

        HookUtil.all(ar, "setState", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (!Cfg.fullLifecycle) return;
                try {
                    String to = p.args != null && p.args.length > 0 ? HookUtil.s(p.args[0]) : "?";
                    String why = p.args != null && p.args.length > 1 ? HookUtil.s(p.args[1]) : "";
                    LogCore.e("ACT", "STATE", HookUtil.componentOf(p.thisObject),
                            LogCore.kv("to", to, "why", why));
                } catch (Throwable ignored) {
                }
            }
        });

        HookUtil.all(ar, "finishIfPossible", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    LogCore.e("ACT", "CLOSE", HookUtil.componentOf(p.thisObject),
                            LogCore.kv("args", HookUtil.args(p)));
                } catch (Throwable ignored) {
                }
            }
        });

        HookUtil.all(ar, "destroyImmediately", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    LogCore.e("ACT", "DESTROY", HookUtil.componentOf(p.thisObject),
                            LogCore.kv("args", HookUtil.args(p)));
                } catch (Throwable ignored) {
                }
            }
        });
    }
}
