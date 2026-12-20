package com.systrace.log;

import android.content.ComponentName;
import android.content.Intent;
import android.os.Binder;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * hook 通用工具。
 * 关键点：服务实例可能是厂商子类，方法声明在父类里，所以按「继承链」逐层 hook，
 * 只 hook 声明类本身不会命中。
 */
final class HookUtil {

    private HookUtil() {
    }

    /** 在整个继承链上 hook 同名方法（含所有重载），返回挂上的方法数 */
    static int all(Class<?> c, String name, XC_MethodHook hook) {
        if (c == null) return 0;
        int n = 0;
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            try {
                java.util.Set<XC_MethodHook.Unhook> u = XposedBridge.hookAllMethods(k, name, hook);
                if (u != null) n += u.size();
            } catch (Throwable ignored) {
            }
        }
        return n;
    }

    static Class<?> find(String name, ClassLoader cl) {
        try {
            return XposedHelpers.findClassIfExists(name, cl);
        } catch (Throwable t) {
            return null;
        }
    }

    static Object field(Object target, String name) {
        if (target == null) return null;
        try {
            return XposedHelpers.getObjectField(target, name);
        } catch (Throwable t) {
            return null;
        }
    }

    static Object firstOf(XC_MethodHook.MethodHookParam p, Class<?> type) {
        Object[] a = p.args;
        if (a == null) return null;
        for (Object o : a) {
            if (o != null && type.isInstance(o)) return o;
        }
        return null;
    }

    static String firstString(XC_MethodHook.MethodHookParam p) {
        Object o = firstOf(p, String.class);
        return o == null ? "-" : (String) o;
    }

    static String s(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    static int cu() {
        try {
            return Binder.getCallingUid();
        } catch (Throwable t) {
            return -1;
        }
    }

    static String intentTarget(Intent it) {
        try {
            ComponentName cn = it.getComponent();
            if (cn != null) return cn.flattenToShortString();
            String p = it.getPackage();
            if (p != null) return p;
            String a = it.getAction();
            return a == null ? "?" : "action:" + a;
        } catch (Throwable t) {
            return "?";
        }
    }

    /** 参数兜底：只取可读类型，最多 8 个，签名随版本变化时也能留下证据 */
    static String args(XC_MethodHook.MethodHookParam p) {
        Object[] a = p.args;
        if (a == null) return "";
        StringBuilder sb = new StringBuilder();
        int n = Math.min(a.length, 8);
        for (int i = 0; i < n; i++) {
            Object o = a[i];
            if (o == null) continue;
            String v;
            if (o instanceof String) v = (String) o;
            else if (o instanceof Integer || o instanceof Long || o instanceof Boolean) v = String.valueOf(o);
            else if (o instanceof ComponentName) v = ((ComponentName) o).flattenToShortString();
            else if (o instanceof Intent) v = intentTarget((Intent) o);
            else continue;
            if (sb.length() > 0) sb.append(';');
            sb.append('a').append(i).append('=').append(LogCore.esc(v));
        }
        return sb.toString();
    }

    /** 取 ActivityRecord / ProcessRecord 之类的组件名，字段名逐版本试 */
    static String componentOf(Object record) {
        if (record == null) return "?";
        Object cn = field(record, "mActivityComponent");
        if (cn instanceof ComponentName) return ((ComponentName) cn).flattenToShortString();

        Object info = field(record, "info");
        if (info != null) {
            Object pkg = field(info, "packageName");
            Object nm = field(info, "name");
            if (pkg != null && nm != null) return pkg + "/" + nm;
        }
        Object pn = field(record, "packageName");
        if (pn instanceof String) return (String) pn;

        String s = String.valueOf(record);
        return s.length() > 80 ? s.substring(0, 80) : s;
    }
}
