package com.systrace.hook.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 搜索语法：cat:FRM[,SET] pkg:包名 pid:123 uid:10161 -排除词 @09:00-10:00 其余为普通关键字 */
final class Q {
    final List<String> cats = new ArrayList<>();
    final List<String> words = new ArrayList<>();
    final List<String> nots = new ArrayList<>();
    String pkg, pid, uid;
    int h1 = -1, h2 = -1;

    static Q parse(String raw) {
        Q q = new Q();
        if (raw == null) return q;
        String s = raw.trim();
        if (s.length() == 0) return q;
        String[] tk = s.split("\\s+");
        for (String t : tk) {
            if (t.length() == 0) continue;
            String low = t.toLowerCase(Locale.US);
            if (low.startsWith("cat:") || low.startsWith("cats:")) {
                String v = t.substring(t.indexOf(':') + 1);
                for (String c : v.split(",")) {
                    c = c.trim().toUpperCase(Locale.US);
                    if (c.length() > 0) q.cats.add(c);
                }
            } else if (low.startsWith("pkg:")) {
                q.pkg = low.substring(4);
            } else if (low.startsWith("pid:")) {
                q.pid = t.substring(4).trim();
            } else if (low.startsWith("uid:")) {
                q.uid = t.substring(4).trim();
            } else if (t.length() > 1 && t.charAt(0) == '-') {
                q.nots.add(low.substring(1));
            } else if (t.length() > 1 && t.charAt(0) == '@') {
                q.range(t.substring(1));
            } else {
                q.words.add(low);
            }
        }
        return q;
    }

    private void range(String v) {
        try {
            String[] p = v.split("-");
            int a, b;
            if (p.length >= 2) {
                a = hh(p[0]);
                b = hh(p[1]);
            } else if (p.length == 1) {
                a = b = hh(p[0]);              // @18 等价于 @18-18
            } else {
                h1 = h2 = -1;
                return;
            }
            if (a < 0 || a > 23 || b < 0 || b > 23) {
                h1 = h2 = -1;                  // 写歪了就当没写，别筛成空
            } else {
                h1 = a;
                h2 = b;
            }
        } catch (Throwable ignored) {
            h1 = h2 = -1;
        }
    }

    private static int hh(String s) {
        s = s.trim();
        if (s.contains(":")) s = s.split(":")[0];
        return Integer.parseInt(s);
    }

    boolean match(Row r) {
        if (cats.size() > 0) {
            boolean ok = false;
            for (String c : cats) {
                if ("PRC".equals(c) ? MainActivity.isProcRow(r) : c.equals(r.cat)) { ok = true; break; }
            }
            if (!ok) return false;
        }
        if (pkg != null && pkg.length() > 0) {
            String h = (nz(r.target) + "\t" + nz(r.detail) + "\t" + nz(r.proc)).toLowerCase(Locale.US);
            if (!h.contains(pkg)) return false;
        }
        if (pid != null && pid.length() > 0 && !pid.equals(r.pid)) return false;
        if (uid != null && uid.length() > 0 && !uid.equals(r.uid)) return false;
        if (h1 >= 0 && h2 >= 0) {
            int h = -1;
            try {
                h = Integer.parseInt(r.ts.substring(11, 13));
            } catch (Throwable ignored) { }
            if (h >= 0) {
                boolean in = h1 <= h2 ? (h >= h1 && h <= h2) : (h >= h1 || h <= h2);
                if (!in) return false;
            }
        }
        if (words.isEmpty() && nots.isEmpty()) return true;
        String hay = (nz(r.target) + "\t" + nz(r.detail) + "\t" + nz(r.act) + "\t" + nz(r.proc))
                .toLowerCase(Locale.US);
        for (int i = 0; i < words.size(); i++) if (!hay.contains(words.get(i))) return false;
        for (int i = 0; i < nots.size(); i++) if (hay.contains(nots.get(i))) return false;
        return true;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
