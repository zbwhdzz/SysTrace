package com.systrace.log;

import android.content.ClipData;

import de.robv.android.xposed.XC_MethodHook;

/**
 * 剪贴板：谁读、谁写、几条、什么类型。永远不记录内容本身。
 */
final class HooksClipboard {

    private HooksClipboard() {
    }

    static void install(Class<?> cs) {
        XC_MethodHook h = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    String m = p.method.getName();
                    String act;
                    if (m.startsWith("setPrimaryClip")) act = "WRITE";
                    else if (m.startsWith("getPrimaryClip")) act = "READ";
                    else act = "TOUCH";

                    ClipData cd = (ClipData) HookUtil.firstOf(p, ClipData.class);
                    int items = cd == null ? 0 : cd.getItemCount();
                    String mime = "";
                    if (cd != null) {
                        try {
                            mime = cd.getDescription().getMimeType(0);
                        } catch (Throwable ignored) {
                        }
                    }
                    String who = HookUtil.firstString(p);
                    if (who == null || who.length() == 0 || "-".equals(who) || who.indexOf('.') < 0) {
                        who = Pkg.of(HookUtil.cu());
                    }
                    LogCore.e("CLP", act, who,
                            LogCore.kv("items", String.valueOf(items), "mime", mime == null ? "" : mime));
                } catch (Throwable ignored) {
                }
            }
        };

        int n = 0;
        n += HookUtil.all(cs, "setPrimaryClip", h);
        n += HookUtil.all(cs, "getPrimaryClip", h);
        n += HookUtil.all(cs, "setPrimaryClipAsPackage", h);
        if (n > 0) LogCore.mark("HOOK_CLP", cs.getName(), "n=" + n);
    }
}
