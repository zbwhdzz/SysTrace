package com.systrace.log;

import de.robv.android.xposed.XC_MethodHook;

/** 包管理：卸载、安装、启用/禁用组件、冻结、挂起、安装会话 */
final class HooksPackage {

    private HooksPackage() {
    }

    static void install(Class<?> pms) {
        String[][] map = {
                {"deletePackageVersioned", "PKG", "UNINSTALL"},
                {"deletePackageX", "PKG", "UNINSTALL"},
                {"installExistingPackageAsUser", "PKG", "INSTALL_EXIST"},
                {"setApplicationEnabledSetting", "PKG", "ENABLE_APP"},
                {"setComponentEnabledSetting", "PKG", "ENABLE_COMP"},
                {"setPackagesSuspendedAsUser", "PKG", "SUSPEND"},
                {"freezePackage", "PKG", "FREEZE"},
                {"setDistractingPackageRestrictionsAsUser", "PKG", "DISTRACT"}
        };

        for (String[] m : map) {
            final String cat = m[1];
            final String act = m[2];
            final String name = m[0];
            HookUtil.all(pms, name, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        LogCore.e(cat, act, HookUtil.firstString(p),
                                LogCore.kv("by", name,
                                        "cuid", String.valueOf(HookUtil.cu()),
                                        "args", HookUtil.args(p)));
                    } catch (Throwable ignored) {
                    }
                }
            });
        }
    }

    /** 安装会话：PackageInstallerService 不是 SystemService，单独用类名找 */
    static void installInstaller(ClassLoader cl) {
        Class<?> pis = HookUtil.find("com.android.server.pm.PackageInstallerService", cl);
        if (pis == null) return;
        LogCore.mark("HOOK_PIS", pis.getName(), "");
        HookUtil.all(pis, "createSession", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    LogCore.e("PKG", "SESSION", HookUtil.firstString(p),
                            LogCore.kv("cuid", String.valueOf(HookUtil.cu()),
                                    "args", HookUtil.args(p)));
                } catch (Throwable ignored) {
                }
            }
        });
    }
}
