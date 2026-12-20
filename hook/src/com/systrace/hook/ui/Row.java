package com.systrace.hook.ui;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 一条 10 列规范记录：解析、包名还原、高危归类（从 MainActivity 拆出） */
final class Row {
    String raw, ts, boot, pid, uid, proc, cat, act, target, detail;
    long epoch;
    long refEpoch;   // 流体云标记指向的原日志 epochMs（来自 detail 末尾的 [ref=...]）
    private static final Pattern REF_RE = Pattern.compile("\\s*\\[ref=(\\d+)\\]\\s*$");
    private String dang;
    private boolean dangDone;

    static Row of(String line) {
        String[] f = line.split("\t", -1);
        if (f.length < 10) return null;
        if (!MainActivity.VALID_CATS.contains(f[6])) return null;   // 字段错位的畸形行直接丢
        // 两行被写穿成一行时，detail 里会再出现一个 ISO 时间戳，这种撕裂行也丢
        if (f[9].matches(".*\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}.*")) return null;
        Row r = new Row();
        r.raw = line;
        r.ts = f[0];
        r.boot = f[2];
        r.pid = f[3];
        r.uid = f[4];
        r.proc = f[5];
        r.cat = f[6];
        r.act = f[7];
        r.target = f[8];
        r.detail = f[9];
        Matcher rm = REF_RE.matcher(r.detail);
        if (rm.find()) {
            try { r.refEpoch = Long.parseLong(rm.group(1)); } catch (Throwable ignored) { r.refEpoch = 0; }
            r.detail = r.detail.substring(0, rm.start()).trim();
        }
        try { r.epoch = Long.parseLong(f[1]); } catch (Throwable ignored) { r.epoch = 0; }
        return r;
    }

    boolean isErr() {
        return "AVC_DENY".equals(act) || "ANR".equals(act) || "CRASH".equals(act)
                || "KILL".equals(act) || "FORCESTOP".equals(act)
                || detail.contains("avc: denied") || "LOSS".equals(act) || "GAP".equals(act);
    }

    /** 从对象(target)里还原包名：组件名取斜杠前；SET 的 target 是设置键，不当包名 */
    String targetPkg() {
        String t = target == null ? "" : target.trim();
        int slash = t.indexOf('/');
        if (slash > 0) t = t.substring(0, slash);
        int c = t.indexOf(':');
        String t0 = c > 1 ? t.substring(0, c) : t;
        if (!"SET".equals(cat) && MainActivity.PKG_RE.matcher(t0).matches()) return t0;
        return null;
    }

    /** 从细节里的 req=/pkg=/cuid= 还原包名 */
    String detailPkg() {
        Matcher m = MainActivity.PKG_IN_DETAIL.matcher(detail == null ? "" : detail);
        if (m.find()) {
            String g = m.group(1);
            if (g.startsWith("android.uid.")) return null; // 系统 uid 标签不是包名
            return g;
        }
        return null;
    }

    /** 从进程名还原包名（进程本身就是包名的情况） */
    String procPkg() {
        String p = proc == null ? "" : proc.trim();
        if (MainActivity.PKG_RE.matcher(p).matches()) return p;
        return null;
    }

    /** 尽量还原这条记录涉及的包名：target 优先，其次 detail，最后 proc */
    String pkg() {
        String t = targetPkg();
        if (t != null) return t;
        String d = detailPkg();
        if (d != null) return d;
        return procPkg();
    }

    /** 高危标记：只做归类，不推送、不改变记录本身 */
    String danger() {
        if (dangDone) return dang;
        dangDone = true;
        String t = target == null ? "" : target;
        String d = detail == null ? "" : detail;
        String s = (t + " " + d).toLowerCase(Locale.US);
        String a = act == null ? "" : act;
        // 权限 FLAGS 只是改标记位（每次开机 PermissionManager 都会批量写），不是授权，不算高危
        if ("FLAGS".equals(a)) return dang;
        // 只看「无障碍服务列表」和具体 Service 组件，不看 accessibility_enabled 这个高频布尔位
        if (s.contains("enabled_accessibility_services") || s.contains("accessibilityservice")) {
            dang = "无障碍";
        } else if (s.contains("device_admin") || s.contains("deviceadmin") || s.contains("device_policy")) {
            dang = "设备管理";
        } else if (s.contains("notification_listener") || s.contains("enabled_notification_listeners")) {
            dang = "通知监听";
        } else if (s.contains("adb_enabled") || s.contains("development_settings_enabled")) {
            dang = "USB调试";
        } else if (s.contains("default_input_method") || s.contains("sms_default_application")) {
            dang = "默认应用";
        } else if ("SET".equals(cat) && s.contains("vpn")) {
            dang = "VPN";
        } else if ("PER".equals(cat)
                && ("GRANT".equals(a) || "GRANTSTATE".equals(a) || "AUTOGRANT".equals(a))) {
            String up = t.toUpperCase(Locale.US);
            for (int i = 0; i < MainActivity.DANGER_PERMS.length; i++) {
                if (up.contains(MainActivity.DANGER_PERMS[i])) {
                    dang = "敏感权限";
                    break;
                }
            }
        }
        return dang;
    }
}
