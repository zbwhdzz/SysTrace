package com.systrace.log;

import de.robv.android.xposed.XC_MethodHook;

/** 进程层：启动、被杀、强停、进程死亡 */
final class HooksProcess {

    private HooksProcess() {
    }

    static void install(Class<?> ams) {
        HookUtil.all(ams, "startProcessLocked", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    LogCore.e("PRC", "SPAWN", HookUtil.firstString(p),
                            LogCore.kv("cuid", String.valueOf(HookUtil.cu()),
                                    "args", HookUtil.args(p)));
                } catch (Throwable ignored) {
                }
            }
        });

        String[] kills = {"killProcess", "killProcessQuiet", "killApplicationProcess",
                "forceStopPackage", "forceStopPackageLocked"};
        for (String name : kills) {
            final String nm = name;
            HookUtil.all(ams, nm, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        LogCore.e("PRC",
                                nm.startsWith("forceStop") ? "FORCESTOP" : "KILL",
                                HookUtil.firstString(p),
                                LogCore.kv("by", nm,
                                        "cuid", String.valueOf(HookUtil.cu()),
                                        "args", HookUtil.args(p)));
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        HookUtil.all(ams, "handleProcessDied", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    Object rec = p.args != null && p.args.length > 0 ? p.args[0] : null;
                    String name = "-";
                    String pid = "-";
                    Object pn = HookUtil.field(rec, "processName");
                    if (pn != null) name = String.valueOf(pn);
                    Object pi = HookUtil.field(rec, "pid");
                    if (pi != null) pid = String.valueOf(pi);
                    LogCore.e("PRC", "DIED", name, LogCore.kv("pid", pid));
                } catch (Throwable ignored) {
                }
            }
        });
    }
}
