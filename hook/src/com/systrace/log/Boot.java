package com.systrace.log;

import java.lang.reflect.Method;

/**
 * 运行时发现：不写死 com.android.server.xxx 的类名。
 *
 * system_server 里所有系统服务都以「本地 Binder 实例」注册在 ServiceManager 上，
 * getService() 拿回来的就是实现对象本身（同进程，不是代理），
 * 于是 obj.getClass() 就是这台机器上真正在用的实现类 —— 厂商换成子类也能拿到。
 *
 * 三个保守设计（v2）：
 *   1. 不在 handleLoadPackage 里做任何事，全部延后 15 秒 —— 开机关键路径跑完再动手；
 *   2. 每个 install 单独 try/catch，一组挂了不影响其他组，也不往外抛；
 *   3. 挂完 60 秒仍活着才把这一轮标记为"稳定"，否则 guard 下次开机就会放弃。
 */
final class Boot {

    private static final long FIRST_DELAY_MS = 15000L;
    private static final long STABLE_MS = 60000L;

    private static ClassLoader CL;
    private static boolean doneAms, doneAtms, donePms, doneOps, doneMisc, donePerm;
    private static boolean doneNtf, doneClp;
    private static boolean doneAlarm, doneJob, doneSvc, donePwr, doneKg;

    private Boot() {
    }

    static void start(final ClassLoader cl) {
        CL = cl;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                sleep(FIRST_DELAY_MS);

                try {
                    LogCore.init(cl, "system_server");
                    LogCore.mark("BOOT", "system_server",
                            LogCore.kv("sdk", String.valueOf(android.os.Build.VERSION.SDK_INT),
                                    "rom", String.valueOf(android.os.Build.DISPLAY)));
                } catch (Throwable ignored) {
                }

                // Android 9+ SettingsProvider 跑在 system 进程里，类也在同一个 ClassLoader
                try {
                    HooksSettings.install(cl);
                    LogCore.mark("HOOK_SET", "system-process", "");
                } catch (Throwable ignored) {
                }

                int i = 0;
                for (; i < 600; i++) {          // 最多再等 5 分钟
                    boolean all;
                    try {
                        all = bind();
                    } catch (Throwable t2) {
                        all = false;
                    }
                    if (all) break;
                    sleep(500);
                }

                try {
                    LogCore.mark("HOOK_READY", String.valueOf(i < 600),
                            LogCore.kv("waited", (FIRST_DELAY_MS + i * 500L) + "ms",
                                    "ams", String.valueOf(doneAms),
                                    "atms", String.valueOf(doneAtms),
                                    "pms", String.valueOf(donePms),
                                    "ops", String.valueOf(doneOps),
                                    "perm", String.valueOf(donePerm)));
                } catch (Throwable ignored) {
                }

                // 活过 60 秒才算这一轮开机健康
                try {
                    sleep(STABLE_MS);
                    Guard.ok();
                    LogCore.mark("STABLE", (STABLE_MS / 1000) + "s", "");
                } catch (Throwable ignored) {
                }
            }
        }, "SysTraceBoot");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (Throwable ignored) {
        }
    }

    private static Method GET;

    /** android.os.ServiceManager 是 @hide，用反射拿，避免编译期依赖隐藏 API */
    private static Object svc(String name) {
        try {
            if (GET == null) {
                Class<?> sm = Class.forName("android.os.ServiceManager");
                GET = sm.getMethod("getService", String.class);
            }
            return GET.invoke(null, name);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 返回 true 表示该挂的都挂上了，可以退出轮询 */
    private static boolean bind() {
        Object atms = svc("activity_task");
        Object ams = svc("activity");
        Object pms = svc("package");
        Object ops = svc("appops");
        Object perm = svc("permissionmgr");
        Object alarm = svc("alarm");
        Object jobs = svc("jobscheduler");
        Object power = svc("power");

        if (atms != null && !doneAtms) {
            doneAtms = true;                 // 先置位，防止半路异常导致每轮重复 hook
            Class<?> c = atms.getClass();
            try {
                LogCore.mark("HOOK_ATMS", c.getName(), "");
                HooksActivity.install(c, CL);
                try {
                    HooksWindow.install(c, CL);
                } catch (Throwable ignored) {
                }
            } catch (Throwable ignored) {
            }
        }

        if (ams != null && !doneAms) {
            doneAms = true;
            try {
                LogCore.mark("HOOK_AMS", ams.getClass().getName(), "");
                HooksProcess.install(ams.getClass());
            } catch (Throwable ignored) {
            }
            if (!doneSvc) {
                doneSvc = true;
                try {
                    HooksService.install(ams.getClass(), CL);
                } catch (Throwable ignored) {
                }
            }
        }

        if (pms != null && !donePms) {
            donePms = true;
            try {
                LogCore.mark("HOOK_PMS", pms.getClass().getName(), "");
                HooksPackage.install(pms.getClass());
                HooksPermission.installFromPms(pms, CL);
                try {
                    Class<?> pmImpl = HookUtil.find(
                            "com.android.server.pm.permission.PermissionManagerServiceImpl", CL);
                    if (pmImpl != null) {
                        LogCore.mark("HOOK_PERM", pmImpl.getName(), "level=direct");
                        HooksPermission.install(pmImpl);
                    }
                } catch (Throwable ignored) {
                }
            } catch (Throwable ignored) {
            }
        }

        // Android 17：pm grant/revoke 走独立的 permissionmgr 服务（IPermissionManager）
        if (perm != null && !donePerm) {
            donePerm = true;
            try {
                HooksPermission.installFromPermissionService(perm);
            } catch (Throwable ignored) {
            }
        }

        if (ops != null && !doneOps) {
            doneOps = true;
            try {
                LogCore.mark("HOOK_OPS", ops.getClass().getName(), "");
                HooksAppOps.install(ops.getClass());
            } catch (Throwable ignored) {
            }
        }

        if (!doneNtf) {
            doneNtf = true;
            try {
                Object nms = svc("notification");
                if (nms == null) {
                    LogCore.mark("HOOK_NTF", "nms=null", "");
                } else {
                    HooksNotify.install(nms.getClass());
                }
            } catch (Throwable t) {
                LogCore.mark("HOOK_NTF", "error", t.getClass().getSimpleName());
            }
        }

        if (!doneClp && Cfg.clipboard) {
            doneClp = true;
            try {
                Object cbs = svc("clipboard");
                if (cbs != null) HooksClipboard.install(cbs.getClass());
            } catch (Throwable ignored) {
            }
        }

        // Alarm / Job / Power / Keyguard：唤醒归因 + 亮屏熄屏解锁
        if (alarm != null && !doneAlarm) {
            doneAlarm = true;
            try {
                // ServiceManager 拿到的是 AlarmManagerService 内部的 BinderService（如 $4），
                // 真正的方法 deliverAlarmsLocked 在外层 AlarmManagerService 上，必须按类名找。
                Class<?> ac = HookUtil.find("com.android.server.alarm.AlarmManagerService", CL);
                if (ac == null) ac = alarm.getClass();
                HooksAlarm.install(ac);
            } catch (Throwable t) {
                LogCore.mark("HOOK_ALARM", "error", t.getClass().getSimpleName());
            }
        }
        if (jobs != null && !doneJob) {
            doneJob = true;
            try {
                // jobscheduler 服务返回的是 JobSchedulerService$JobSchedulerStub，startJob 等方法在外层。
                Class<?> jc = HookUtil.find("com.android.server.job.JobSchedulerService", CL);
                if (jc == null) jc = jobs.getClass();
                HooksJob.install(jc, CL);
            } catch (Throwable t) {
                LogCore.mark("HOOK_JOB", "error", t.getClass().getSimpleName());
            }
        }
        if (power != null && !donePwr) {
            donePwr = true;
            try {
                HooksPower.installPower(power.getClass());
            } catch (Throwable t) {
                LogCore.mark("HOOK_PWR", "error", t.getClass().getSimpleName());
            }
        }
        if (!doneKg) {
            doneKg = true;
            try {
                HooksPower.installKeyguard(CL);
            } catch (Throwable t) {
                LogCore.mark("HOOK_KG", "error", t.getClass().getSimpleName());
            }
        }

        if (!doneMisc) {
            doneMisc = true;
            try {
                HooksPackage.installInstaller(CL);
            } catch (Throwable ignored) {
            }
        }

        return doneAtms && doneAms && donePms && doneOps && donePerm && doneNtf
                && doneAlarm && doneJob && doneSvc && donePwr;
    }
}
