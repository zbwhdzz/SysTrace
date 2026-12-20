package com.systrace.log;

import de.robv.android.xposed.XC_MethodHook;

/**
 * 权限层：运行时权限的授予/撤销、授权状态设置、安装时默认授权。
 *
 * Android 17 把权限系统拆成了独立的 binder 服务（ServiceManager 名 "permission"，
 * 接口 android.permission.IPermissionManager），pm grant 走的是这条新路，
 * 不再经过 PackageManagerService$IPackageManagerImpl —— 这就是 v3.2/v3.3 里 PER 一条都没有的原因。
 * 所以这里优先挂 permission 服务实例的类，同时保留 PMS 那条老路做兜底。
 */
final class HooksPermission {

    private static final String[][] MAP = {
            {"grantRuntimePermission", "GRANT"},
            {"grantRuntimePermissionInternal", "GRANT"},
            {"revokeRuntimePermission", "REVOKE"},
            {"revokeRuntimePermissionInternal", "REVOKE"},
            {"setPermissionGrantState", "GRANTSTATE"},
            {"grantRuntimePermissions", "AUTOGRANT"},
            {"revokeRuntimePermissions", "AUTOREVOKE"},
            {"updatePermissionFlags", "FLAGS"}
    };

    private HooksPermission() {
    }

    /** 返回挂上的方法总数，便于在日志里确认到底有没有挂上 */
    static int install(Class<?> target) {
        if (target == null) return 0;
        int total = 0;
        for (String[] m : MAP) {
            final String act = m[1];
            final String name = m[0];
            total += HookUtil.all(target, name, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        String pkg = "-";
                        String perm = "-";
                        if (p.args != null) {
                            int seen = 0;
                            for (Object o : p.args) {
                                if (!(o instanceof String)) continue;
                                if (seen == 0) pkg = (String) o;
                                else if (seen == 1) perm = (String) o;
                                seen++;
                            }
                        }
                        String cls = "-";
                        try {
                            cls = p.method.getDeclaringClass().getSimpleName();
                        } catch (Throwable ignored) {
                        }
                        LogCore.e("PER", act, pkg + ":" + perm,
                                LogCore.kv("by", name,
                                        "cls", cls,
                                        "cuid", String.valueOf(HookUtil.cu()),
                                        "args", HookUtil.args(p)));
                    } catch (Throwable ignored) {
                    }
                }
            });
        }
        return total;
    }

    /** 从 PackageManagerService 实例往里挖，挖不到就退回 PMS 自己 */
    static void installFromPms(Object pms, ClassLoader cl) {
        Object permMgr = HookUtil.field(pms, "mPermissionManager");
        Object impl = HookUtil.field(permMgr, "mPermissionManagerServiceImpl");

        if (impl != null) {
            int n = install(impl.getClass());
            LogCore.mark("HOOK_PERM", impl.getClass().getName(), "level=impl n=" + n);
            return;
        }
        if (permMgr != null) {
            int n = install(permMgr.getClass());
            LogCore.mark("HOOK_PERM", permMgr.getClass().getName(), "level=wrapper n=" + n);
            return;
        }
        int n = install(pms.getClass());
        LogCore.mark("HOOK_PERM", pms.getClass().getName(), "level=pms n=" + n);
    }

    /** 新路：独立的 permission 服务（Android 17 起 pm grant/revoke 的真正入口） */
    static void installFromPermissionService(Object svc) {
        if (svc == null) return;
        int n = install(svc.getClass());
        LogCore.mark("HOOK_PERM", svc.getClass().getName(), "level=service n=" + n);
    }
}
