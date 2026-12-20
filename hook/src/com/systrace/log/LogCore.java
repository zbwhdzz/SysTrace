package com.systrace.log;

import android.os.Binder;
import android.os.Process;
import android.util.Log;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 日志核心：所有 hook 只调用 {@link #e} 投递一条事件，真正的格式化、写盘、轮转都在单个
 * 低优先级守护线程里完成，保证不拖慢 system_server 的锁路径。
 *
 * 落盘位置优先 /data/system/systrace（system_server 有写权限的 system_data_file），
 * 若被 SELinux 或权限拦掉，则自动降级为「打到 logcat，由 Magisk 侧 logcat 采集器兜底」。
 */
public final class LogCore {

    public static final String TAG = "SysTrace";

    private static final String[] DIRS = {
            "/data/system/systrace",
            "/data/local/tmp/systrace",
            "/data/misc/systrace"
    };

    private static final ArrayBlockingQueue<Event> Q = new ArrayBlockingQueue<>(4096);
    private static final AtomicLong DROP = new AtomicLong();
    private static final SimpleDateFormat ISO =
            new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US);

    private static volatile boolean started;
    private static volatile boolean logcatMode;
    private static volatile boolean pausedFlag;
    private static volatile long pausedNextCheck;

    private static File dir;
    private static String procName = "?";
    private static int pid;
    private static String bootId = "00000000";
    private static long maxBytes = 32L * 1024 * 1024;

    private LogCore() {
    }

    public static synchronized void init(ClassLoader cl, String fallbackProc) {
        if (started) return;
        started = true;
        pid = Process.myPid();
        procName = readProc(fallbackProc);
        bootId = readBootId();
        dir = pickDir();
        if (dir != null) {
            Cfg.load(dir);
        } else {
            logcatMode = true;
        }
        maxBytes = Math.max(1, Cfg.maxFileMB) * 1024L * 1024L;
        Thread t = new Thread(new Pump(), "SysTracePump");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /** 不依赖 init 的兜底写一行：给保险丝熔断、钩子没起来这类场景用 */
    static void raw(String cat, String act, String target, String detail) {
        try {
            File d = dir != null ? dir : pickDir();
            if (d == null) return;
            if (pid == 0) pid = Process.myPid();
            if ("00000000".equals(bootId)) bootId = readBootId();
            if ("?".equals(procName)) procName = "systrace";
            String line = format(System.currentTimeMillis(), 0, cat, act, target, detail) + "\n";
            FileOutputStream fo = new FileOutputStream(new File(d, "live.tsv"), true);
            fo.write(line.getBytes("UTF-8"));
            fo.close();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 去重窗口：同一动作常被父类/子类、SettingsProvider 的 call 与 put 各调一次，
     * 甚至几百毫秒内反复写同一个键。用「按签名保留最近 150ms」的 LRU 表，
     * 而不是只跟前一条比较（中间插入别的事件就会漏掉重复）。
     */
    private static final int DEDUP_MS = 150;
    /** 系统每秒都在反复写同一个键值（如护眼色温），这类"写"按 10 秒窗口去重，免得刷屏 */
    private static final int DEDUP_MS_WRITE = 10000;
    private static final java.util.Map<String, Long> RECENT =
            new java.util.LinkedHashMap<String, Long>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, Long> e) {
                    return size() > 4096;
                }
            };

    /** 唯一对外入口：cat/act/target/detail 四段式 */
    public static void e(String cat, String act, String target, String detail) {
        e(cat, act, target, detail, false);
    }

    /**
     * 自检/安装标记（SYS HOOK_*、BOOT、STABLE）不受暂停影响：
     * 暂停状态重启后若把标记也丢掉，恢复采集时自检会误判 Hook 没装上。
     * 只有这十几行一次性启动诊断会落盘，普通事件仍严格暂停。
     */
    private static void e(String cat, String act, String target, String detail, boolean force) {
        if (!started) return;
        if (!force && pausedNow()) return;
        try {
            // 同一个动作经常被父类/子类两个重载各调一次，150ms 内的完全一样的一条只留一次
            long t0 = System.currentTimeMillis();
            String key = cat + '\t' + act + '\t' + target + '\t' + detail;
            synchronized (RECENT) {
                long win = ("SET".equals(cat) || "OPS".equals(cat)) ? DEDUP_MS_WRITE : DEDUP_MS;
                Long prev = RECENT.get(key);
                if (prev != null && t0 - prev < win) return;
                RECENT.put(key, t0);
            }
            int uid = 0;
            try {
                uid = Binder.getCallingUid();
            } catch (Throwable ignored) {
            }
            Event ev = new Event(System.currentTimeMillis(), pid, uid, cat, act,
                    target == null ? "-" : target, detail == null ? "" : detail);
            if (!Q.offer(ev)) {
                DROP.incrementAndGet();
            }
        } catch (Throwable ignored) {
        }
    }

    public static void mark(String act, String target, String detail) {
        e("SYS", act, target, detail, true);
    }

    /**
     * 用户按下「暂停采集」后，模块会在 live 目录留一个 paused 文件。
     * 每 1 秒最多 stat 一次，避免每条事件都读磁盘；文件存在就直接丢弃事件，
     * 这样 system_server 里的 hook 也真正闭嘴，而不是只停 UI。
     */
    private static boolean pausedNow() {
        long t = System.currentTimeMillis();
        if (t < pausedNextCheck) return pausedFlag;
        pausedNextCheck = t + 1000L;
        try {
            pausedFlag = dir != null && new File(dir, "paused").exists();
        } catch (Throwable ignored) {
        }
        return pausedFlag;
    }

    /** 把 k=v 拼接成 detail，值做转义，保证一行就是一条记录 */
    public static String kv(String... kv) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (kv[i + 1] == null) continue;
            if (sb.length() > 0) sb.append(';');
            sb.append(kv[i]).append('=').append(esc(kv[i + 1]));
        }
        return sb.toString();
    }

    public static String esc(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') sb.append("\\\\");
            else if (c == '\t') sb.append("\\t");
            else if (c == '\n') sb.append("\\n");
            else if (c == '\r') sb.append("\\r");
            else if (c == ';') sb.append("\\;");
            else if (c < 0x20) sb.append(' ');
            else sb.append(c);
        }
        return sb.toString();
    }

    static String format(long ts, int uid, String cat, String act, String target, String detail) {
        String time;
        int off;
        synchronized (ISO) {
            time = ISO.format(new Date(ts));
            off = TimeZone.getDefault().getOffset(ts);
        }
        StringBuilder sb = new StringBuilder(192);
        sb.append(time).append(tz(off)).append('\t')
                .append(ts).append('\t')
                .append(bootId).append('\t')
                .append(pid).append('\t')
                .append(uid).append('\t')
                .append(esc(procName)).append('\t')
                .append(cat).append('\t')
                .append(act).append('\t')
                .append(esc(target)).append('\t')
                .append(detail);
        return sb.toString();
    }

    private static String tz(int offMs) {
        int m = offMs / 60000;
        char sign = m < 0 ? '-' : '+';
        if (m < 0) m = -m;
        return String.format(Locale.US, "%c%02d%02d", sign, m / 60, m % 60);
    }

    private static File pickDir() {
        for (String p : DIRS) {
            File d = new File(p);
            try {
                if (!d.exists() && !d.mkdirs()) continue;
                File probe = new File(d, ".probe");
                FileOutputStream fo = new FileOutputStream(probe, true);
                fo.write('x');
                fo.close();
                probe.delete();
                new File(d, "archive").mkdirs();
                return d;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static String readProc(String fallback) {
        FileInputStream in = null;
        try {
            in = new FileInputStream("/proc/self/cmdline");
            byte[] b = new byte[128];
            int n = in.read(b);
            if (n > 0) {
                int i = 0;
                while (i < n && b[i] != 0) i++;
                if (i > 0) return new String(b, 0, i, "UTF-8");
            }
        } catch (Throwable ignored) {
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) { }
        }
        return fallback == null ? "?" : fallback;
    }

    private static String readBootId() {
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
            if (in != null) try { in.close(); } catch (IOException ignored) { }
        }
        return "00000000";
    }

    private static final class Pump implements Runnable {
        private FileOutputStream fos;
        private long bytes;
        private final List<Event> batch = new ArrayList<>(64);
        private final StringBuilder out = new StringBuilder(4096);

        @Override
        public void run() {
            while (true) {
                try {
                    // 批量取：等新事件最多 400ms（空闲时及时落盘），有积压就一次最多取 64 条
                    Event first = Q.poll(400, TimeUnit.MILLISECONDS);
                    long dropped = DROP.getAndSet(0);
                    if (first == null && dropped == 0) {
                        flushOut();
                        continue;
                    }
                    batch.clear();
                    if (first != null) batch.add(first);
                    Q.drainTo(batch, 63);
                    out.setLength(0);
                    if (dropped > 0) {
                        appendRow(System.currentTimeMillis(), 0, "SYS", "LOSS", "queue",
                                "dropped=" + dropped);
                    }
                    for (int i = 0; i < batch.size(); i++) {
                        Event ev = batch.get(i);
                        appendRow(ev.ts, ev.uid, ev.cat, ev.act, ev.target, ev.detail);
                    }
                    flushOut();
                    if (bytes >= maxBytes) rotate();
                } catch (Throwable ignored) {
                    // 写盘线程绝不能死
                }
            }
        }

        /** 先把一批行格式化攒在内存里；不再每行一次 write + fsync 式 flush */
        private void appendRow(long ts, int uid, String cat, String act, String target, String detail) {
            String line = format(ts, uid, cat, act, target, detail);
            if (logcatMode) {
                Log.println(Log.INFO, TAG, line);
                return;
            }
            // 单行超长截断，保证一行就是一条记录
            if (line.length() > 1200) line = line.substring(0, 1200) + "…";
            // 每次 write 控制在 ~1.8KB 以内，避免和壳层脚本追加的行写穿
            if (out.length() > 0 && out.length() + line.length() + 1 > 1800) writeChunk();
            out.append(line).append('\n');
        }

        private void writeChunk() {
            if (out.length() == 0) return;
            byte[] b;
            try {
                b = out.toString().getBytes("UTF-8");
            } catch (Throwable t) {
                b = out.toString().getBytes();
            }
            out.setLength(0);
            try {
                if (fos == null) open();
                fos.write(b);
                bytes += b.length;
            } catch (Throwable t) {
                // 文件写不了（SELinux/权限/磁盘满）→ 永久降级到 logcat
                logcatMode = true;
                closeQuietly();
                try {
                    Log.println(Log.INFO, TAG, new String(b, "UTF-8").trim());
                } catch (Throwable ignored) {
                }
            }
        }

        /** 整批写完只 flush 一次，系统调用次数从「每行一次」降到「每批一次」 */
        private void flushOut() {
            writeChunk();
            if (fos != null) {
                try {
                    fos.flush();
                } catch (Throwable ignored) {
                }
            }
        }

        private void open() throws IOException {
            File live = new File(dir, "live.tsv");
            fos = new FileOutputStream(live, true);
            bytes = live.length();
        }

        private void rotate() {
            flushOut();
            closeQuietly();
            try {
                File live = new File(dir, "live.tsv");
                File arch = new File(dir, "archive");
                if (!arch.exists()) arch.mkdirs();
                File dst = new File(arch, bootId + "_" + System.currentTimeMillis() + ".tsv");
                if (!live.renameTo(dst)) {
                    live.delete();
                }
                bytes = 0;
                cleanup(arch);
            } catch (Throwable ignored) {
            }
        }

        private void cleanup(File arch) {
            try {
                long cutoff = System.currentTimeMillis() - Math.max(1, Cfg.keepDays) * 86400000L;
                File[] fs = arch.listFiles();
                if (fs == null) return;
                for (File f : fs) {
                    if (f.lastModified() < cutoff) f.delete();
                }
            } catch (Throwable ignored) {
            }
        }

        private void closeQuietly() {
            if (fos != null) {
                try {
                    fos.close();
                } catch (Throwable ignored) {
                }
            }
            fos = null;
        }
    }
}
