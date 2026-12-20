package com.systrace.log;

import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * 开机保险丝。
 *
 * 规则：一次"没跑到稳定"的开机就记一笔；第二次仍然没跑到稳定，永久放弃挂载，
 * 从此这个模块在 system_server 里什么都不做（连文件都不写），只在 logcat 留一行说明。
 *
 * 为什么需要它：system_server 被打挂是没救的 —— 手机会自动进安全模式，
 * 而安全模式里没法打开任何三方 App 去关模块，只能靠 adb 或者硬扛。
 * 有了这个计数器，最坏情况是坏一次，下一次开机自己就退出了。
 *
 * 状态文件：/data/system/systrace/guard.state 内容 "bootid|n|ok"
 */
final class Guard {

    private static final String DIR = "/data/system/systrace";
    private static final String STATE = "guard.state";
    private static final String OFF = "GUARD_OFF";

    /** 连续第几轮没成功就放弃（2 = 允许坏一次） */
    private static final int LIMIT = 2;

    private static boolean decided;
    private static boolean allowed;

    private Guard() {
    }

    static synchronized boolean allow() {
        if (decided) return allowed;
        decided = true;
        allowed = false;
        try {
            File d = new File(DIR);
            if (!d.exists() && !d.mkdirs()) {
                Log.println(Log.WARN, LogCore.TAG, "guard: 目录建不出来，放弃挂载（安全优先）");
                return false;
            }

            String boot = bootId();
            St st = read(new File(d, STATE));         // boot | n | ok
            String sBoot = st.boot;
            int n = st.n;
            int ok = st.ok;

            // 关键：不能只看 boot_id。system_server 崩掉后是 zygote 在"同一次开机"里把它重启，
            // boot_id 根本不会变，所以必须按"加载次数"计数：只有上一轮跑到过稳定才归零。
            if (ok == 1) n = 0;
            n = n + 1;
            ok = 0;

            if (n >= LIMIT) {
                write(new File(d, STATE), boot + "|" + n + "|0");
                write(new File(d, OFF), "guard tripped: " + n + " boots without stable\n");
                Log.println(Log.ERROR, LogCore.TAG,
                        "guard: 连续 " + n + " 次开机未稳定，已永久停用。"
                                + "恢复方法：删掉 " + DIR + "/" + OFF + " 与 " + STATE);
                return false;
            }

            write(new File(d, STATE), boot + "|" + n + "|0");
            allowed = true;
            Log.println(Log.INFO, LogCore.TAG, "guard: pass n=" + n + " boot=" + boot);
            return true;
        } catch (Throwable t) {
            // 任何不确定的情况都不挂 —— 宁可没日志，也不能让手机开不了机
            Log.println(Log.WARN, LogCore.TAG, "guard: 异常，放弃挂载 " + t);
            return false;
        }
    }

    /** 稳定运行后调用，把这个 boot 标记为健康 */
    static void ok() {
        try {
            File d = new File(DIR);
            write(new File(d, STATE), bootId() + "|1|1");
            Log.println(Log.INFO, LogCore.TAG, "guard: 本轮标记为稳定");
        } catch (Throwable ignored) {
        }
    }

    static boolean tripped() {
        return new File(DIR, OFF).exists();
    }

    private static String bootId() {
        FileInputStream in = null;
        try {
            in = new FileInputStream("/proc/sys/kernel/random/boot_id");
            byte[] b = new byte[64];
            int n = in.read(b);
            if (n > 0) {
                String s = new String(b, 0, n, "UTF-8").replace("-", "").trim();
                return s.length() >= 8 ? s.substring(0, 8) : s;
            }
        } catch (Throwable ignored) {
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) { }
        }
        return "unknown";
    }

    static final class St {
        String boot = "";
        int n = 0;
        int ok = 0;
    }

    private static St read(File f) {
        String s = "";
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            byte[] b = new byte[128];
            int n = in.read(b);
            if (n > 0) s = new String(b, 0, n, "UTF-8").trim();
        } catch (Throwable ignored) {
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) { }
        }
        String[] p = s.split("\\|");
        St st = new St();
        if (p.length > 0) st.boot = p[0];
        try { if (p.length > 1) st.n = Integer.parseInt(p[1].trim()); } catch (Throwable ignored) { }
        try { if (p.length > 2) st.ok = Integer.parseInt(p[2].trim()); } catch (Throwable ignored) { }
        return st;
    }

    private static void write(File f, String s) {
        FileOutputStream o = null;
        try {
            o = new FileOutputStream(f, false);
            o.write(s.getBytes("UTF-8"));
            o.flush();
        } catch (Throwable ignored) {
        } finally {
            if (o != null) try { o.close(); } catch (Throwable ignored) { }
        }
    }
}
