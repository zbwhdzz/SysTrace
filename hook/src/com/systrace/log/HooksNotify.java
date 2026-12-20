package com.systrace.log;

import android.app.Notification;

import de.robv.android.xposed.XC_MethodHook;

/**
 * 通知：谁在什么时候发了一条通知。
 * 默认只记 包名/渠道/id（notify_body=1 才记标题前 60 字，超长末尾加 …）。
 */
final class HooksNotify {

    private HooksNotify() {
    }

    static void install(Class<?> nms) {
        XC_MethodHook cb = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    String pkg = null;
                    Notification nt = null;
                    int id = -1;
                    Object[] a = p.args;
                    if (a != null) {
                        for (Object o : a) {
                            if (pkg == null && o instanceof String && ((String) o).indexOf('.') > 0) {
                                pkg = (String) o;
                            } else if (nt == null && o instanceof Notification) {
                                nt = (Notification) o;
                            } else if (o instanceof Integer && id < 0) {
                                id = (Integer) o;
                            }
                        }
                    }
                    if (pkg == null) pkg = Pkg.of(HookUtil.cu());

                    String ch = "";
                    if (nt != null && nt.getChannelId() != null) ch = nt.getChannelId();

                    String title = "";
                    if (Cfg.notifyBody && nt != null && nt.extras != null) {
                        CharSequence t = nt.extras.getCharSequence(Notification.EXTRA_TITLE);
                        if (t != null) {
                            title = t.toString();
                            if (title.length() > 60) title = title.substring(0, 60) + "…";
                        }
                    }
                    LogCore.e("NTF", "POST", pkg,
                            LogCore.kv("ch", ch, "id", String.valueOf(id), "t", title));
                } catch (Throwable ignored) {
                }
            }
        };
        int n = HookUtil.all(nms, "enqueueNotificationInternal", cb);
        int n2 = HookUtil.all(nms, "enqueueNotification", cb);

        // ServiceManager 里注册的可能是 INotificationManager.Stub 外壳，真正实现在同包的
        // NotificationManagerService 里；按类名再挂一次（已挂过的重载不会重复生效）
        int n3 = 0, n4 = 0;
        if (n == 0 && n2 == 0) {
            try {
                Class<?> real = Class.forName(
                        "com.android.server.notification.NotificationManagerService",
                        false, nms.getClassLoader());
                n3 = HookUtil.all(real, "enqueueNotificationInternal", cb);
                n4 = HookUtil.all(real, "enqueueNotification", cb);
            } catch (Throwable ignored) {
            }
        }
        LogCore.mark("HOOK_NTF", nms.getName(),
                "internal=" + n + ";plain=" + n2 + ";real=" + n3 + "/" + n4);
    }
}
