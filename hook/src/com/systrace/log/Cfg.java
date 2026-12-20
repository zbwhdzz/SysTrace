package com.systrace.log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

/** 配置：/data/system/systrace/config.ini，key=value，# 开头为注释 */
final class Cfg {

    /** normal = 事件级；full = 追加 ActivityRecord 全生命周期状态机 */
    static String level = "normal";
    static int maxFileMB = 32;
    static int keepDays = 7;
    /** 通知是否记录标题正文（默认关，只记渠道和 id） */
    static boolean notifyBody;
    /** 剪贴板读写是否记录（只记条数和 MIME，永不记内容） */
    static boolean clipboard = true;

    static boolean fullLifecycle;

    private Cfg() {
    }

    static void load(File dir) {
        File f = new File(dir, "config.ini");
        if (!f.exists()) return;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(f));
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.length() == 0 || line.charAt(0) == '#') continue;
                int i = line.indexOf('=');
                if (i <= 0) continue;
                String k = line.substring(0, i).trim();
                String v = line.substring(i + 1).trim();
                if ("level".equals(k)) level = v;
                else if ("max_file_mb".equals(k)) maxFileMB = num(v, 32);
                else if ("keep_days".equals(k)) keepDays = num(v, 7);
                else if ("notify_body".equals(k)) notifyBody = "1".equals(v);
                else if ("clipboard".equals(k)) clipboard = !"0".equals(v);
            }
        } catch (Throwable ignored) {
        } finally {
            if (r != null) try { r.close(); } catch (Throwable ignored) { }
        }
        fullLifecycle = "full".equalsIgnoreCase(level);
    }

    private static int num(String v, int def) {
        try {
            return Integer.parseInt(v.trim());
        } catch (Throwable t) {
            return def;
        }
    }
}
