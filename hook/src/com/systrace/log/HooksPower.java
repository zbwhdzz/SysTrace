package com.systrace.log;

import de.robv.android.xposed.XC_MethodHook;

/**
 * 电源与锁屏：事件级（和 sysprobe 120 秒采样互补）。
 *  - PowerManagerService.wakeUp / goToSleep → PWR WAKEUP / SLEEP
 *  - KeyguardViewMediator.handleHide / handleShow（类名按版本尝试）→ KG UNLOCK / LOCK
 * 找不到方法时只写 HOOK_* n=0 的 mark，不影响其它钩子。
 */
final class HooksPower {

    private HooksPower() {
    }

    static void installPower(Class<?> power) {
        int n = 0;
        XC_MethodHook wake = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    LogCore.e("PWR", "WAKEUP", "display",
                            LogCore.kv("cuid", String.valueOf(HookUtil.cu()), "args", HookUtil.args(p)));
                } catch (Throwable ignored) {
                }
            }
        };
        XC_MethodHook sleep = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    LogCore.e("PWR", "SLEEP", "display",
                            LogCore.kv("cuid", String.valueOf(HookUtil.cu()), "args", HookUtil.args(p)));
                } catch (Throwable ignored) {
                }
            }
        };
        n += HookUtil.all(power, "wakeUp", wake);
        n += HookUtil.all(power, "goToSleep", sleep);
        LogCore.mark("HOOK_PWR", power.getName(), "n=" + n);
    }

    static void installKeyguard(ClassLoader cl) {
        String[] names = {
                "com.android.server.policy.keyguard.KeyguardViewMediator",
                "com.android.server.wm.KeyguardViewMediator",
                "com.android.server.policy.KeyguardViewMediator"
        };
        for (String cn : names) {
            Class<?> k = HookUtil.find(cn, cl);
            if (k == null) continue;
            XC_MethodHook unlock = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        LogCore.e("KG", "UNLOCK", "keyguard",
                                LogCore.kv("args", HookUtil.args(p)));
                    } catch (Throwable ignored) {
                    }
                }
            };
            XC_MethodHook lock = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        LogCore.e("KG", "LOCK", "keyguard",
                                LogCore.kv("args", HookUtil.args(p)));
                    } catch (Throwable ignored) {
                    }
                }
            };
            int n = 0;
            n += HookUtil.all(k, "handleHide", unlock);
            n += HookUtil.all(k, "hideLocked", unlock);
            n += HookUtil.all(k, "keyguardDone", unlock);
            n += HookUtil.all(k, "handleShow", lock);
            n += HookUtil.all(k, "showLocked", lock);
            LogCore.mark("HOOK_KG", k.getName(), "n=" + n);
            return;
        }
        // Android 16 / ColorOS 部分版本把 KeyguardViewMediator 移出 system_server 或改名，
        // 改挂 system_server 里稳定存在的 KeyguardServiceDelegate.onShowingStateChanged(boolean)
        Class<?> del = HookUtil.find("com.android.server.policy.keyguard.KeyguardServiceDelegate", cl);
        if (del != null) {
            int dn = 0;
            dn += HookUtil.all(del, "onShowingStateChanged", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        boolean showing = true;
                        if (p.args != null && p.args.length > 0 && p.args[0] instanceof Boolean) {
                            showing = (Boolean) p.args[0];
                        }
                        LogCore.e("KG", showing ? "LOCK" : "UNLOCK", "keyguard",
                                LogCore.kv("via", "KeyguardServiceDelegate", "args", HookUtil.args(p)));
                    } catch (Throwable ignored) {
                    }
                }
            });
            if (dn > 0) {
                LogCore.mark("HOOK_KG", del.getName(), "n=" + dn + ";via=delegate");
                return;
            }
        }
        LogCore.mark("HOOK_KG", "not_found", "n=0");
    }
}