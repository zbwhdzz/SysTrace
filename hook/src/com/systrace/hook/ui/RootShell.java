package com.systrace.hook.ui;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.BufferedReader;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 从 MainActivity 拆出的 root 命令执行器：常驻 su 会话 + 超时兜底 + 独立进程模式 */
final class RootShell {
    private static Process proc;
    private static BufferedWriter stdin;
    private static LinkedBlockingQueue<String> queue;
    private static Thread pump;

    static String exec(String cmd) {
        return exec(cmd, 10000);
    }

    static synchronized String exec(String cmd, long timeoutMs) {
        try {
            if (proc == null || !proc.isAlive() || queue == null) start();
            String mark = "__SYS_" + System.nanoTime() + "__";
            stdin.write(cmd);
            stdin.write("\necho " + mark + "\n");
            stdin.flush();
            StringBuilder sb = new StringBuilder();
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (true) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) { close(); return sb.toString(); }
                // 只睡小片，顺便盯着 su 有没有直接退出（被拒绝时它会马上死，标记行永远等不到）
                String line = queue.poll(Math.min(left, 250L), TimeUnit.MILLISECONDS);
                if (line == null) {
                    if (proc == null || !proc.isAlive()) {
                        String tail;
                        while ((tail = queue.poll()) != null) sb.append(tail).append('\n');
                        close();
                        return sb.toString();
                    }
                    continue;
                }
                // 日志末行常常没有换行，echo 出来的标记会黏在它后面：按后缀匹配再剥掉
                if (line.endsWith(mark)) {
                    String rest = line.substring(0, line.length() - mark.length());
                    if (rest.length() > 0) sb.append(rest);
                    return sb.toString();
                }
                sb.append(line).append('\n');
            }
        } catch (Throwable t) {
            close();
            return execFresh(cmd, 20);
        }
    }

    private static void start() throws Exception {
        proc = new ProcessBuilder("su").redirectErrorStream(true).start();
        stdin = new BufferedWriter(new OutputStreamWriter(proc.getOutputStream(), "UTF-8"));
        final LinkedBlockingQueue<String> q = new LinkedBlockingQueue<>();
        queue = q;
        final Process p = proc;
        pump = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
                    String l;
                    while ((l = r.readLine()) != null) q.offer(l);
                } catch (Throwable ignored) {
                }
            }
        });
        pump.setDaemon(true);
        pump.start();
    }

    static synchronized void close() {
        try { if (stdin != null) stdin.close(); } catch (Throwable ignored) { }
        try { if (proc != null) proc.destroy(); } catch (Throwable ignored) { }
        if (pump != null) {
            try { pump.interrupt(); } catch (Throwable ignored) { }
        }
        proc = null;
        stdin = null;
        queue = null;
        pump = null;
    }

    /** 独立进程执行：互不阻塞，超时强杀（用户触发的统计/差异/体检等用这个） */
    static String execFresh(String cmd, int timeoutSec) {
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            try { p.getOutputStream().close(); } catch (Throwable ignored) { }
            final InputStream in = p.getInputStream();
            final ByteArrayOutputStream bos = new ByteArrayOutputStream();
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        byte[] b = new byte[8192];
                        int n;
                        while ((n = in.read(b)) > 0) bos.write(b, 0, n);
                    } catch (Throwable ignored) {
                    }
                }
            });
            t.setDaemon(true);
            t.start();
            // 注意：Android 的 Process.waitFor(timeout, unit) 在部分 ROM/ART 上不会按时返回，
            // 这里自己轮询 exitValue，超时就强杀，避免一次卡死的 su 把整个后台线程拖死。
            long deadline = System.currentTimeMillis() + Math.max(1, timeoutSec) * 1000L;
            boolean exited = false;
            while (true) {
                try {
                    p.exitValue();
                    exited = true;
                    break;
                } catch (IllegalThreadStateException notYet) {
                    if (System.currentTimeMillis() >= deadline) break;
                    try { Thread.sleep(40); } catch (InterruptedException ie) { break; }
                }
            }
            if (!exited) {
                try { p.destroy(); } catch (Throwable ignored) { }
                try { Thread.sleep(80); } catch (Throwable ignored) { }
                try { p.destroyForcibly(); } catch (Throwable ignored) { }
            }
            t.join(400);
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return "";
        } finally {
            if (p != null) try { p.destroy(); } catch (Throwable ignored) { }
        }
    }
}
