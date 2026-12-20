package com.systrace.hook.ui;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.Locale;

/**
 * 直读模块发布的状态文件（status-pub.sh 每秒原子更新），不经过 su。
 * 这样即使 Magisk su 偶发挂起，审计台界面与流体云也能持续拿到最新状态/条数/最新事件。
 *
 * 文件 8 列（TAB）：
 *   epochMs  state(running|paused)  totalLines  lastTime  boot  cat  act  target
 */
final class StatusReader {

    static final class Status {
        boolean ok;
        boolean paused;
        int total = -1;
        long epoch;
        String time = "-";
        String boot = "-";
        String cat = "-";
        String act = "-";
        String target = "";
    }

    private StatusReader() { }

    static Status read(Context c) {
        Status st = new Status();
        if (c != null) {
            File f = new File(c.getFilesDir(), "island_status.tsv");
            if (readFile(f, st)) return st;
        }
        if (readFile(new File("/data/local/tmp/systrace/status.tsv"), st)) return st;
        if (readFile(new File("/data/user/0/com.systrace.hook/files/island_status.tsv"), st)) return st;
        return st;
    }

    static boolean isPaused(Context c) {
        Status st = read(c);
        return st.ok && st.paused;
    }

    private static boolean readFile(File f, Status st) {
        BufferedReader r = null;
        try {
            if (f == null || !f.exists() || f.length() <= 0) return false;
            r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String line = r.readLine();
            return parse(line, st);
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (r != null) try { r.close(); } catch (Throwable ignored) { }
        }
    }

    private static boolean parse(String line, Status st) {
        if (line == null) return false;
        line = line.trim();
        if (line.length() == 0) return false;
        String[] f = line.split("\t", -1);
        if (f.length < 8) return false;
        try {
            st.epoch = Long.parseLong(f[0].trim());
        } catch (Throwable ignored) { st.epoch = 0; }
        st.paused = f[1].toLowerCase(Locale.US).contains("paused");
        try {
            st.total = Integer.parseInt(f[2].trim());
        } catch (Throwable ignored) { st.total = -1; }
        st.time = safe(f[3], "-");
        st.boot = safe(f[4], "-");
        st.cat = safe(f[5], "-");
        st.act = safe(f[6], "-");
        st.target = f[7] == null ? "" : f[7].trim();
        st.ok = true;
        return true;
    }

    private static String safe(String s, String def) {
        if (s == null) return def;
        s = s.trim();
        return s.length() == 0 ? def : s;
    }

    /** 拼成卡片/通知里那行：20:27:20  SET · PUT_global · xxx */
    static String formatLatest(Status st) {
        if (st == null || !st.ok) return "";
        String time = st.time;
        if (time.length() >= 19) time = time.substring(11, 19);
        else if (time.length() >= 8 && time.indexOf(':') >= 0) time = time.substring(0, 8);
        String tgt = st.target == null ? "" : st.target;
        if (tgt.length() > 18) tgt = tgt.substring(0, 17) + "…";
        return time + "  " + st.cat + " · " + st.act + (tgt.length() > 0 && !"-".equals(tgt) ? " · " + tgt : "");
    }
}