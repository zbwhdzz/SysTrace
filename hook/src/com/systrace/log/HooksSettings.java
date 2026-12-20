package com.systrace.log;

import android.net.Uri;
import android.os.Bundle;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;

import de.robv.android.xposed.XC_MethodHook;

/**
 * 设置库（跑在 com.android.providers.settings 进程）：
 * 开发者选项、USB 调试、飞行模式、无障碍、未知来源安装等系统开关的每次写入。
 *
 * 降噪：默认全部记录（drop=0），列表里隐藏交给审计台「忽略」，不丢数据。
 * 只有在 config.ini 显式设置 set_drop=1 时，才按 set_deny / set_throttle_sec
 * 在采集端丢弃。壳层把这三项发布到 /data/system/systrace/set.cfg。
 */
final class HooksSettings {

    private static final String CFG = "/data/system/systrace/set.cfg";
    private static final long CFG_TTL = 60000;

    private static long cfgAt;
    private static boolean drop;
    private static String[] deny = new String[0];
    private static long throttleMs = 60000;
    private static final HashMap<String, Long> LAST = new HashMap<>();

    private HooksSettings() {
    }

    private static synchronized void loadCfg() {
        long now = System.currentTimeMillis();
        if (now - cfgAt < CFG_TTL) return;
        cfgAt = now;
        ArrayList<String> list = new ArrayList<>();
        long thr = 60000;
        boolean dr = false;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(CFG), "UTF-8"));
            String s;
            while ((s = r.readLine()) != null) {
                s = s.trim();
                if (s.startsWith("deny=")) {
                    for (String k : s.substring(5).split(",")) {
                        k = k.trim();
                        if (k.length() > 0) list.add(k);
                    }
                } else if (s.startsWith("drop=")) {
                    dr = "1".equals(s.substring(5).trim());
                } else if (s.startsWith("throttle=")) {
                    try {
                        thr = Long.parseLong(s.substring(9).trim()) * 1000L;
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            try {
                if (r != null) r.close();
            } catch (Throwable ignored) {
            }
        }
        drop = dr;
        deny = list.toArray(new String[0]);
        throttleMs = thr;
    }

    /** true = 这条不要记 */
    private static synchronized boolean skip(String name) {
        loadCfg();
        if (!drop) return false;          // 默认全记：降噪交给审计台「忽略」，日志一条不丢
        for (String k : deny) {
            if (k.equals(name)) return true;
        }
        if (throttleMs > 0) {
            long now = System.currentTimeMillis();
            Long last = LAST.get(name);
            if (last != null && now - last < throttleMs) return true;
            LAST.put(name, now);
            if (LAST.size() > 1024) LAST.clear();
        }
        return false;
    }

    static void install(ClassLoader cl) {
        Class<?> sp = HookUtil.find("com.android.providers.settings.SettingsProvider", cl);
        if (sp == null) return;
        LogCore.mark("HOOK_SET", sp.getName(), "");

        HookUtil.all(sp, "call", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    if (p.args == null || p.args.length < 1) return;
                    if (!(p.args[0] instanceof String)) return;
                    String method = (String) p.args[0];
                    if (!method.startsWith("PUT_") && !method.startsWith("DELETE_")) return;

                    String name = p.args.length > 1 && p.args[1] instanceof String
                            ? (String) p.args[1] : "-";
                    if (skip(name)) return;

                    String value = "";
                    String who = "";
                    if (p.args.length > 2 && p.args[2] instanceof Bundle) {
                        Bundle b = (Bundle) p.args[2];
                        Object v = b.get("value");
                        value = v == null ? "" : String.valueOf(v);
                        Object pk = b.get("_package");
                        if (pk == null) pk = b.get("calling_package");
                        if (pk == null) pk = b.get("attributionTag");
                        if (pk == null) pk = b.get("package");
                        if (pk == null) pk = b.get("requesting_package");
                        who = pk == null ? "" : String.valueOf(pk);
                    }
                    if (who == null || who.length() == 0) who = Pkg.of(HookUtil.cu());
                    LogCore.e("SET", method, name, LogCore.kv("value", value, "req", who));
                } catch (Throwable ignored) {
                }
            }
        });

    }
}
