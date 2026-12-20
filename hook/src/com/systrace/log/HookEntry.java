package com.systrace.log;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 入口。作用域只需要两个：
 *   android                        —— system_server，活动/进程/包/权限/AppOps
 *   com.android.providers.settings —— 设置库写入
 *
 * 重要：这里除了启动一个延后线程之外，不做任何事。
 * 上一版在 handleLoadPackage 里直接初始化日志、直接挂 hook，等于在 system_server
 * 开机最脆弱的几秒里动它的核心方法，结果就是安全模式。v2 全部搬到 15 秒之后。
 */
public class HookEntry implements IXposedHookLoadPackage {

    private static boolean guardNoted;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        try {
            String pkg = lp.packageName;

            if ("android".equals(pkg)) {
                // 保险丝：连续两次开机没跑到稳定就永久不挂
                if (!Guard.allow()) {
                    if (!guardNoted && Guard.tripped()) {
                        guardNoted = true;
                        LogCore.raw("SYS", "GUARD_OFF", "system_server",
                                "保险丝已熔断，本次开机 system_server 侧未挂载；到审计台自检里复位后重启");
                    }
                    return;
                }
                Boot.start(lp.classLoader);
            } else if ("com.android.providers.settings".equals(pkg)) {
                LogCore.init(lp.classLoader, "settings");
                HooksSettings.install(lp.classLoader);
            }
        } catch (Throwable ignored) {
            // 任何异常都不能抛进 zygote/system_server
        }
    }
}
