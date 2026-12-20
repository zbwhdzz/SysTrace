package com.systrace.log;

import android.content.ComponentName;

import java.util.HashMap;
import java.util.Map;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * JobScheduler：后台 Job 真正开始执行时记一条（谁在后台被唤醒干活）。
 * Android 16 / ColorOS 的实际落点在 JobServiceContext.executeRunnableJob(JobStatus, int)；
 * JobSchedulerService 外层类里没有 startJob（旧版猜测的 4 个方法名 n=0）。
 * 参数里的 JobStatus 用公开方法取服务组件/包名/jobId，字段名随厂商变化也不怕。
 */
final class HooksJob {

    private HooksJob() {
    }

    private static final Map<String, Long> LAST = new HashMap<>();

    private static Object call(Object o, String method) {
        try {
            return XposedHelpers.callMethod(o, method);
        } catch (Throwable t) {
            return null;
        }
    }

    static void install(Class<?> job, ClassLoader cl) {
        XC_MethodHook cb = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    Object[] a = p.args;
                    if (a == null) return;
                    String target = null;
                    String pkg = null;
                    String id = "";
                    String uid = "";
                    String srcUid = "";
                    String ns = "";
                    for (Object o : a) {
                        if (o == null) continue;
                        if (o instanceof ComponentName) {
                            target = ((ComponentName) o).flattenToShortString();
                            continue;
                        }
                        String cn = o.getClass().getName();
                        if (cn.contains("JobStatus") || cn.contains("JobInfo") || cn.contains("JobWorkItem")) {
                            Object svc = call(o, "getServiceComponent");
                            if (!(svc instanceof ComponentName)) svc = call(o, "getService");
                            if (svc == null) svc = HookUtil.field(o, "service");
                            if (svc == null) svc = HookUtil.field(o, "mService");
                            if (svc == null) svc = HookUtil.field(o, "jobService");
                            if (svc instanceof ComponentName) {
                                target = ((ComponentName) svc).flattenToShortString();
                            }
                            Object pn = call(o, "getSourcePackageName");
                            if (!(pn instanceof String) || ((String) pn).isEmpty()) {
                                pn = HookUtil.field(o, "packageName");
                                if (pn == null) pn = HookUtil.field(o, "mPackageName");
                            }
                            if (pn instanceof String && ((String) pn).length() > 0) pkg = (String) pn;
                            if (pkg == null && svc instanceof ComponentName) {
                                pkg = ((ComponentName) svc).getPackageName();
                            }
                            Object jid = call(o, "getJobId");
                            if (jid == null) jid = HookUtil.field(o, "jobId");
                            if (jid == null) jid = HookUtil.field(o, "mJobId");
                            if (jid != null) id = String.valueOf(jid);
                            Object u = call(o, "getUid");
                            if (u != null) uid = String.valueOf(u);
                            Object su = call(o, "getSourceUid");
                            if (su != null) srcUid = String.valueOf(su);
                            Object nso = call(o, "getNamespace");
                            if (nso instanceof String) ns = (String) nso;
                        }
                    }
                    if (target == null && pkg == null) return;

                    String key = (target != null ? target : pkg) + "#" + id;
                    long now = System.currentTimeMillis();
                    synchronized (LAST) {
                        Long prev = LAST.get(key);
                        if (prev != null && now - prev < 400L) return;
                        LAST.put(key, now);
                        if (LAST.size() > 512) LAST.clear();
                    }

                    LogCore.e("JOB", "START", target != null ? target : pkg,
                            LogCore.kv("pkg", pkg,
                                    "id", id,
                                    "uid", uid,
                                    "srcUid", srcUid,
                                    "ns", ns,
                                    "by", "executeRunnableJob",
                                    "cuid", String.valueOf(HookUtil.cu())));
                } catch (Throwable ignored) {
                }
            }
        };
        // 实际执行入口在 JobServiceContext；JobSchedulerService 上没有 startJob 方法
        Class<?> ctx = HookUtil.find("com.android.server.job.JobServiceContext", cl);
        int total = 0;
        if (ctx != null) total += HookUtil.all(ctx, "executeRunnableJob", cb);
        if (total == 0) total += HookUtil.all(job, "executeRunnableJob", cb);
        LogCore.mark("HOOK_JOB", ctx != null ? ctx.getName() : job.getName(), "n=" + total);
    }
}
