package com.systrace.hook.ui;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.widget.Toast;

import com.systrace.hook.R;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Locale;

/**
 * 真正的 ColorOS 流体云 / Android 16 Live Updates 接入。
 * 走系统「流体云显示实时活动」特殊权限（android.permission.POST_PROMOTED_NOTIFICATIONS）
 * + 推广 ongoing 通知（EXTRA_REQUEST_PROMOTED_ONGOING），由 SystemUI 自己绘制胶囊、
 * 展开卡片、点击进入审计台，并处理系统手势（左右滑/收起等）；不再用悬浮窗自绘。
 */
public class IslandService extends Service {

    static final String PREF = "systrace";
    static final String KEY_ON = "island.on";
    private static final String CHANNEL = "systrace_live";
    private static final String OLD_CHANNEL = "systrace_island";
    private static final int NID = 0x535452;
    private static final String MODULE = "/data/adb/modules/systrace";
    private static final String ACTION_TOGGLE = "com.systrace.hook.action.TOGGLE_COLLECT";
    private static final String ACTION_MARK = "com.systrace.hook.action.MARK_EVENT";
    private static final String EXTRA_PROMOTED = "android.requestPromotedOngoing";
    private static long lastGrantTryAt = 0L;
    private static volatile IslandService INSTANCE;

    private final Object sleepLock = new Object();
    private volatile boolean alive = true;
    private volatile boolean collectPaused;
    private volatile boolean gotData;
    private volatile int total;
    private volatile String boot = "-";
    private volatile String latest = "等待事件…";
    private volatile boolean foregroundStarted;
    private String lastKey = "";
    private long lastPostAt = 0L;

    static boolean isEnabled(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_ON, true);
    }

    static void setEnabled(Context c, boolean on) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply();
    }

    /** 系统是否已允许本应用显示流体云实时活动（Android 16+ 的 Promoted Notifications 特殊权限）。 */
    static boolean canPostPromoted(Context c) {
        if (Build.VERSION.SDK_INT < 36) return false;
        try {
            NotificationManager nm = (NotificationManager) c.getApplicationContext()
                    .getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return false;
            Method m = NotificationManager.class.getMethod("canPostPromotedNotifications");
            Object r = m.invoke(nm);
            return r instanceof Boolean && (Boolean) r;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void grantWithRoot(final Context c) {
        try {
            int uid = Process.myUid();
            RootShell.execFresh("appops set --uid " + uid + " POST_PROMOTED_NOTIFICATIONS allow; "
                    + "cmd appops set --uid " + uid + " POST_PROMOTED_NOTIFICATIONS allow", 6);
        } catch (Throwable ignored) { }
    }

    /** 确保前台服务在跑；没有流体云权限时先用 root 试授权，失败也不影响普通通知继续工作。 */
    static void ensureStarted(final Context c) {
        if (!isEnabled(c)) return;
        final Context app = c.getApplicationContext();
        startFg(app);
        if (!canPostPromoted(app)) {
            long now = System.currentTimeMillis();
            if (now - lastGrantTryAt > 10000L) {
                lastGrantTryAt = now;
                new Thread(new Runnable() {
                    @Override public void run() {
                        grantWithRoot(app);
                        if (canPostPromoted(app)) startFg(app);
                    }
                }).start();
            }
        }
    }

    /** 审计台里点了暂停/恢复：立刻把新状态推给正在显示的流体云，并叫醒 worker 再去读状态文件确认。 */
    static void notifyLocalState(Context c, boolean paused) {
        IslandService s = INSTANCE;
        if (s != null) {
            s.collectPaused = paused;
            s.lastKey = "";
            s.postNotification(true);
            synchronized (s.sleepLock) { s.sleepLock.notifyAll(); }
        } else if (c != null) {
            startFg(c.getApplicationContext());
        }
    }

    /** 外部动作完成后叫醒 worker 立即刷新，不用等下一个轮询间隔。 */
    static void nudge(Context c) {
        IslandService s = INSTANCE;
        if (s != null) {
            s.lastKey = "";
            synchronized (s.sleepLock) { s.sleepLock.notifyAll(); }
        } else if (c != null) {
            ensureStarted(c);
        }
    }

    /** 用户在设置里打开开关：先 root 试授权；不行就跳到系统「流体云显示实时活动」页。 */
    static void enableWithGuide(final Activity act) {
        final Context app = act.getApplicationContext();
        if (Build.VERSION.SDK_INT >= 33
                && act.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            try {
                act.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 9101);
            } catch (Throwable ignored) { }
            Toast.makeText(act, "请先允许「通知」权限，再回来开启系统流体云", Toast.LENGTH_LONG).show();
            return;
        }
        startFg(app);
        if (canPostPromoted(app)) {
            Toast.makeText(act, "系统流体云已开启", Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                grantWithRoot(app);
                try { Thread.sleep(300); } catch (Throwable ignored) { }
                final boolean ok = canPostPromoted(app);
                act.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (ok) {
                            startFg(app);
                            Toast.makeText(act, "系统流体云已开启", Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(act,
                                    "请打开「流体云显示实时活动」权限（特殊应用权限）", Toast.LENGTH_LONG).show();
                            openPromotionSettings(act);
                        }
                    }
                });
            }
        }).start();
    }

    private static void openPromotionSettings(Activity act) {
        Intent i = null;
        try {
            Field f = Settings.class.getField("ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS");
            Object v = f.get(null);
            if (v instanceof String && ((String) v).length() > 0) {
                i = new Intent((String) v);
                i.putExtra(Settings.EXTRA_APP_PACKAGE, act.getPackageName());
                i.setData(Uri.parse("package:" + act.getPackageName()));
            }
        } catch (Throwable ignored) { }
        if (i == null) {
            i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, act.getPackageName());
        }
        try {
            act.startActivity(i);
        } catch (Throwable t) {
            try {
                act.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + act.getPackageName())));
            } catch (Throwable ignored) { }
        }
    }

    static void disable(Context c) {
        try { c.stopService(new Intent(c, IslandService.class)); } catch (Throwable ignored) { }
    }

    static void startFg(Context c) {
        try {
            Intent i = new Intent(c, IslandService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Throwable ignored) { }
    }

    @Override public void onCreate() {
        super.onCreate();
        INSTANCE = this;
        startAsForeground();
        startWorker();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent != null ? intent.getAction() : null;
        if (ACTION_TOGGLE.equals(act)) {
            new Thread(new Runnable() {
                @Override public void run() {
                    toggleCollect();
                }
            }, "systrace-island-toggle").start();
        } else if (ACTION_MARK.equals(act)) {
            new Thread(new Runnable() {
                @Override public void run() {
                    markEvent();
                }
            }, "systrace-island-mark").start();
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        alive = false;
        if (INSTANCE == this) INSTANCE = null;
        synchronized (sleepLock) { sleepLock.notifyAll(); }
        try {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE);
            else stopForeground(true);
        } catch (Throwable ignored) { }
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NID);
        } catch (Throwable ignored) { }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private void startAsForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            try { nm.deleteNotificationChannel(OLD_CHANNEL); } catch (Throwable ignored) { }
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                    "SysTrace 流体云实时活动", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ch.setSound(null, null);
            ch.enableVibration(false);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(ch);
        }
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NID, n);
        }
        foregroundStarted = true;
    }

    private PendingIntent openIntent() {
        Intent it = new Intent(this, MainActivity.class);
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 1, it,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent toggleIntent() {
        Intent it = new Intent(this, IslandService.class).setAction(ACTION_TOGGLE);
        return PendingIntent.getService(this, 2, it,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent markIntent() {
        Intent it = new Intent(this, IslandService.class).setAction(ACTION_MARK);
        return PendingIntent.getService(this, 3, it,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotification() {
        boolean paused = collectPaused;
        String title = paused ? "SysTrace · 已暂停采集" : "SysTrace · 正在采集";
        String text;
        if (!gotData) {
            text = "正在读取 SysTrace 日志…";
        } else {
            text = "本开机 " + total + " 条 · boot " + boot + "\n" + latest;
        }
        String chip = paused ? "已暂停" : (gotData ? fmtChip(total) : "采集中");

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_island_notif)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setAutoCancel(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(openIntent());

        try {
            int icon = paused ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause;
            Notification.Action action = new Notification.Action.Builder(icon,
                    paused ? "恢复采集" : "暂停采集", toggleIntent()).build();
            b.addAction(action);
            Notification.Action mark = new Notification.Action.Builder(android.R.drawable.ic_menu_edit,
                    "标记", markIntent()).build();
            b.addAction(mark);
        } catch (Throwable ignored) { }

        // Android 16+ Live Update 推广：优先反射调用正式 API，再写入系统识别的 extra 兜底
        try {
            Method m = Notification.Builder.class.getMethod("setRequestPromotedOngoing", boolean.class);
            m.invoke(b, true);
        } catch (Throwable ignored) { }
        try {
            Bundle ex = new Bundle();
            ex.putBoolean(EXTRA_PROMOTED, true);
            b.addExtras(ex);
        } catch (Throwable ignored) { }
        // 状态栏/胶囊里的短文字（Android 16+ API；旧系统自动跳过）
        try {
            Method m = Notification.Builder.class.getMethod("setShortCriticalText", String.class);
            m.invoke(b, chip);
        } catch (Throwable ignored) { }

        return b.build();
    }

    private void postNotification(boolean force) {
        if (!foregroundStarted) return;
        String key = collectPaused + "|" + total + "|" + latest + "|" + gotData + "|" + canPostPromoted(this);
        if (!force && key.equals(lastKey)) return;
        long now = SystemClock.elapsedRealtime();
        // 预览/流体云不需要每秒发一次：最小 1.8 秒一条，避免通知更新自己制造大量 NTF POST 日志
        if (!force && lastPostAt > 0 && now - lastPostAt < 1800L) return;
        lastKey = key;
        lastPostAt = now;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NID, buildNotification());
        } catch (Throwable ignored) { }
    }

    private static String fmtChip(int n) {
        if (n >= 100000) return String.format(Locale.US, "%.0f万条", n / 10000f);
        if (n >= 10000) return String.format(Locale.US, "%.1f万条", n / 10000f);
        if (n >= 1000) return String.format(Locale.US, "%.1fk条", n / 1000f);
        return Math.max(0, n) + "条";
    }

    private void toggleCollect() {
        // 以状态文件里的真实状态为准（每秒由模块 status-pub.sh 更新，免 su）
        StatusReader.Status st = StatusReader.read(this);
        boolean wantPause = st.ok ? !st.paused : !collectPaused;
        // 先乐观更新卡片，点击后立刻有反馈
        collectPaused = wantPause;
        lastKey = "";
        postNotification(true);
        RootShell.execFresh("sh " + MODULE + "/bin/control.sh " + (wantPause ? "pause" : "resume"), 8);
        // 轮询等状态文件追上目标状态（最多 3 秒）：固定睡 700ms 可能读到旧状态，
        // 把刚点出来的「已暂停/正在采集」又翻回去。
        StatusReader.Status now = null;
        for (int i = 0; i < 12; i++) {
            try { Thread.sleep(250); } catch (Throwable ignored) { }
            now = StatusReader.read(this);
            if (now.ok && now.paused == wantPause) break;
        }
        // 按状态文件校准（su 万一挂起/超时，界面也不会停留在错误状态）
        if (now != null && now.ok) applyStatus(now, false);
        else postNotification(true);
        synchronized (sleepLock) { sleepLock.notifyAll(); }
    }

    private void markEvent() {
        long started = System.currentTimeMillis();
        RootShell.execFresh("sh " + MODULE + "/bin/control.sh mark", 8);
        // 等 status-pub.sh 发布点击之后的新状态（通常 <1 秒），再强制刷新流体云
        long deadline = started + 2500L;
        while (alive && System.currentTimeMillis() < deadline) {
            StatusReader.Status st = StatusReader.read(this);
            if (st.ok && st.epoch >= started) {
                applyStatus(st, false);
                return;
            }
            try { Thread.sleep(150); } catch (Throwable ignored) { }
        }
        applyStatus(StatusReader.read(this), false);
    }

    private void startWorker() {
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                while (alive) {
                    // 只读模块发布的本地状态文件，不再每 2.5 秒 su 一次：
                    // Magisk su 偶尔挂住时，这里的刷新完全不受影响。
                    StatusReader.Status st = StatusReader.read(IslandService.this);
                    if (st.ok) applyStatus(st, false);
                    synchronized (sleepLock) {
                        if (!alive) break;
                        try { sleepLock.wait(1000); } catch (InterruptedException ignored) { }
                    }
                }
            }
        }, "systrace-island-worker");
        t.setDaemon(true);
        t.start();
    }

    private void applyStatus(StatusReader.Status st, boolean force) {
        if (st == null || !st.ok) return;
        collectPaused = st.paused;
        if (st.total >= 0) total = st.total;
        if (st.boot != null && st.boot.length() > 0) boot = st.boot;
        boolean hasEvent = st.cat != null && st.cat.length() > 0 && !"-".equals(st.cat);
        if (hasEvent) {
            latest = StatusReader.formatLatest(st);
            gotData = true;
        } else if (st.total > 0) {
            gotData = true;
        }
        if (force) lastKey = "";
        postNotification(force);
    }
}