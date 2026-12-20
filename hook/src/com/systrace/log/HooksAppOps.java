package com.systrace.log;

import de.robv.android.xposed.XC_MethodHook;

/** AppOps：权限之外的所有运行时开关（后台定位、悬浮窗、自启、通知等） */
final class HooksAppOps {

    private HooksAppOps() {
    }

    static void install(Class<?> ops) {
        String[][] map = {
                {"setMode", "SETMODE"},
                {"setUidMode", "SETUIDMODE"},
                {"setModeForUid", "SETMODE_UID"},
                {"setModeSync", "SETMODE"}
        };

        for (String[] m : map) {
            final String act = m[1];
            final String name = m[0];
            HookUtil.all(ops, name, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        LogCore.e("OPS", act, target(p),
                                LogCore.kv("by", name,
                                        "cuid", String.valueOf(HookUtil.cu()),
                                        "args", HookUtil.args(p)));
                    } catch (Throwable ignored) {
                    }
                }
            });
        }
        installStartOperation(ops);
    }

    /**
     * AppOps startOperation：真正「启用」的那一刻（相机/麦克风/定位等），不是改模式。
     * AOSP 签名位置：startOperation(IBinder token, int code, int uid, String packageName, ...)
     * 只记录敏感 op，且同一 (包,op,uid) 1.5 秒内只记一次，避免刷屏。
     */
    private static final java.util.Map<String, Long> LAST_START = new java.util.HashMap<>();

    private static void installStartOperation(Class<?> ops) {
        XC_MethodHook cb = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    Object[] a = p.args;
                    if (a == null || a.length < 3) return;
                    if (!(a[1] instanceof Integer) || !(a[2] instanceof Integer)) return;
                    int code = (Integer) a[1];
                    int uid = (Integer) a[2];
                    if (code < 0) return;
                    String name = opName(code);
                    if (!interesting(name)) return;
                    String pkg = null;
                    for (Object o : a) {
                        if (o instanceof String && looksLikePkg((String) o)) {
                            pkg = (String) o;
                            break;
                        }
                    }
                    if (pkg == null) pkg = Pkg.of(uid);

                    String key = pkg + "/" + code + "/" + uid;
                    long now = System.currentTimeMillis();
                    synchronized (LAST_START) {
                        Long prev = LAST_START.get(key);
                        if (prev != null && now - prev < 1500L) return;
                        LAST_START.put(key, now);
                        if (LAST_START.size() > 1024) LAST_START.clear();
                    }
                    LogCore.e("OPS", "START", pkg,
                            LogCore.kv("op", name == null ? ("#" + code) : name,
                                    "code", String.valueOf(code),
                                    "uid", String.valueOf(uid),
                                    "by", "startOperation",
                                    "cuid", String.valueOf(HookUtil.cu())));
                } catch (Throwable ignored) {
                }
            }
        };
        int n = HookUtil.all(ops, "startOperation", cb);
        n += HookUtil.all(ops, "startOperationNoTrace", cb);
        LogCore.mark("HOOK_OPSTART", ops.getName(), "n=" + n);
    }

    /** 参数里的 String 不一定是包名（可能是监听器类名/带 @hash），只认规范小写包名 */
    private static boolean looksLikePkg(String s) {
        if (s == null || s.length() < 4 || s.length() > 96) return false;
        if (s.indexOf('.') <= 0 || s.charAt(s.length() - 1) == '.') return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '.';
            if (!ok) return false;
        }
        return true;
    }

    /** 通过隐藏静态方法 AppOpsManager.opToName(int) 把 code 转成名字；失败返回 null（放行记录） */
    private static String opName(int code) {
        try {
            Class<?> c = Class.forName("android.app.AppOpsManager");
            java.lang.reflect.Method m = c.getMethod("opToName", int.class);
            Object r = m.invoke(null, code);
            return r == null ? null : String.valueOf(r);
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean interesting(String name) {
        if (name == null) return true;      // 转不出名字时宁可记下来
        String u = name.toUpperCase(java.util.Locale.US);
        return u.contains("CAMERA") || u.contains("RECORD_AUDIO") || u.contains("MICROPHONE")
                || u.contains("LOCATION") || u.contains("GPS") || u.contains("CLIPBOARD")
                || u.contains("READ_CONTACTS") || u.contains("READ_SMS") || u.contains("READ_CALL");
    }

    /**
     * 目标包：优先取参数里的包名；没有包名就找参数里第一个"像 uid 的整数"
     *（setUidMode(op, uid, mode) 就是这种），最后才退回调用者。
     */
    private static String target(XC_MethodHook.MethodHookParam p) {
        String s = HookUtil.firstString(p);
        if (s != null && s.length() > 0 && !"-".equals(s) && s.indexOf('.') > 0) return s;

        Object[] a = p.args;
        if (a != null) {
            for (Object o : a) {
                if (o instanceof Integer) {
                    int v = (Integer) o;
                    if (v >= 10000 || v == 1000 || v == 1001 || v == 1010 || v == 1013) {
                        return Pkg.of(v);
                    }
                }
            }
        }
        return Pkg.of(HookUtil.cu());
    }
}
