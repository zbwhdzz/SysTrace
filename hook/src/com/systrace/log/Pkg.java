package com.systrace.log;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/**
 * uid -> 包名。日志里的 uid 一直是对的，只是没翻译成人看得懂的名字。
 * IPackageManager / AppGlobals 都是 @hide，编译期不可见，这里用反射调用。
 * 带 5 分钟缓存，避免每条日志都跨进程查询。
 */
final class Pkg {

    private static final Map<Integer, String> NAME = new HashMap<Integer, String>();
    private static final Map<Integer, Long> AT = new HashMap<Integer, Long>();
    private static final long TTL = 300000L;

    private static Method GET_PM;
    private static Method GET_NAME;

    private Pkg() {
    }

    static String of(int uid) {
        if (uid <= 0) return "";
        if (uid < 10000) return special(uid);

        long now = System.currentTimeMillis();
        synchronized (NAME) {
            String c = NAME.get(uid);
            Long t = AT.get(uid);
            if (c != null && t != null && now - t < TTL) return c;
        }

        String n = null;
        try {
            if (GET_NAME == null) {
                Class<?> ag = Class.forName("android.app.AppGlobals");
                GET_PM = ag.getMethod("getPackageManager");
                Class<?> ipm = Class.forName("android.content.pm.IPackageManager");
                GET_NAME = ipm.getMethod("getNameForUid", int.class);
            }
            Object pm = GET_PM.invoke(null);
            Object r = pm == null ? null : GET_NAME.invoke(pm, uid);
            if (r instanceof String) n = (String) r;
        } catch (Throwable ignored) {
        }

        if (n == null || n.length() == 0) n = "uid:" + uid;
        synchronized (NAME) {
            NAME.put(uid, n);
            AT.put(uid, now);
        }
        return n;
    }

    private static String special(int uid) {
        switch (uid) {
            case 1000: return "system";
            case 1001: return "phone";
            case 1002: return "bluetooth";
            case 1010: return "wifi";
            case 1013: return "media";
            case 1041: return "audioserver";
            case 1047: return "cameraserver";
            case 1067: return "webview_zygote";
            case 2000: return "shell";
            default:   return "uid:" + uid;
        }
    }
}
