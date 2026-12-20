package com.systrace.hook.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.net.Uri;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.WindowManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.systrace.hook.R;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SysTrace 审计台：一个纯壳 UI，读 root 下的日志文件，不参与采集、不碰系统设置。
 * 只在用户点开图标时运行，退出即停，对 system_server 零影响。
 */
public class MainActivity extends Activity {

    private static volatile String LIVE = "/data/system/systrace/live.tsv";
    private static final String MERGED = "/data/adb/systrace/merged/latest.tsv";
    private static final String MARKS = "/data/adb/systrace/marks.tsv";
    private static final int CACHE_LIVE_LINES = 6000;
    private static final int CACHE_MERGED_LINES = 8000;
    private static final String MODULE = "/data/adb/modules/systrace";

    // Material / Google Play 风格调色板：跟随系统深浅色
    static int BG, CARD, LINE, TXT, DIM, ACCENT, TONAL, ON_TONAL;
    private static int CHIP_ON_BG, CHIP_ON_TXT, SEARCH_BG, RISK;
    static boolean NIGHT;

    private static final String[] CATS = {"ALL", "RISK", "ERR", "ACT", "PRC", "PKG", "PER", "OPS", "SET", "WIN", "SYS", "EVT", "FRM", "KRN",
            "ALM", "JOB", "SVC", "PWR", "KG", "NET", "NTF", "CLP", "EXE"};
    private static final String[] NAMES = {"全部", "高危", "异常", "活动", "进程", "安装包", "权限", "AppOps", "设置", "窗口", "系统", "事件", "框架", "内核",
            "闹钟", "任务", "服务", "电源", "锁屏", "网络", "通知", "剪贴板", "执行"};
    /** 合法的记录分类：不在这个集合里说明该行字段错位（多行拼一行、被截断），显示层直接丢弃 */
    static final java.util.HashSet<String> VALID_CATS = new java.util.HashSet<>(java.util.Arrays.asList(
            "ACT", "PRC", "PKG", "PER", "OPS", "SET", "WIN", "SYS", "EVT", "FRM", "KRN",
            "NET", "NTF", "CLP", "EXE", "ALM", "JOB", "SVC", "PWR", "KG"));

    private static final Map<String, Integer> COLOR = new HashMap<>();


    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Row> all = new ArrayList<>();
    private final List<Row> shown = new ArrayList<>();
    private final List<Object> view = new ArrayList<>();   // Row 或 Fold
    /** 从真实记录里归纳出的包名：只有它们才会被渲染成可点文字，避免把设置键/域名误当包名 */
    private final java.util.Set<String> knownPkg = java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
    private final SimpleDateFormat hms = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private TextView status;
    private Button srcBtn;
    private Button pauseBtn;
    private Button foldBtn;
    private ListView list;
    private TextView emptyView;
    private EditText search;
    private RowAdapter adapter;
    private android.app.Dialog sheetDlg;
    private LiquidGlassDock catDock;
    private FrameLayout listWrap;
    private FloatingGlassDock glassDock;
    private Drawable rowGlass, rowGlassSel, rowGlassMarkSel;
    private LinearLayout groupRowRef;
    private LinearLayout groupPanel;
    private LinearLayout groupBar;
    private LinearLayout searchBox;
    private SearchBallView searchBall;
    private RefreshButtonView refreshBtn;
    private boolean searchBoxOpen = false;
    private ValueAnimator searchBoxAnim;
    private ValueAnimator searchPanelAnim;
    private TextView groupChipData, groupChipView, groupChipAnalyze;
    private View[][] groupItems;
    private int openGroup = -1;
    private ValueAnimator groupAnim;
    private boolean collapseArmed;
    private boolean swallowGroupTouch;
    private float gDownX, gDownY;
    private final Runnable collapseRunnable = new Runnable() {
        @Override public void run() { collapseGroup(); }
    };

    private String cat = "ALL";
    private boolean merged;
    private boolean paused;          // 只暂停界面刷新（全库检索时也会用）
    private boolean collectPaused;   // 真正的后台采集已停止（control.sh 的 paused 标记）
    private volatile long collectActionPendingUntil; // 本机刚点过暂停/恢复，短暂屏蔽旧状态文件防闪烁
    private boolean loading;
    private boolean fullMode;      // 当前列表来自「全库检索」
    private boolean foldOn = true; // 相同动作+目标的连续重复折叠（默认开，避免轮询刷屏）
    private int lastRaw;

    // ---- 忽略规则 / 交互设置 ----
    private SharedPreferences sp;
    private boolean ignoreOn;              // 忽略规则总开关（首次运行会带两条默认噪声规则，可随时关）
    private boolean pkgTap = true;         // 包名单击是否跳转应用信息
    private final List<String> ignoreRules = new ArrayList<>();
    private int ignoredN;                  // 本次被规则隐藏的条数
    private Button ignoreBtn;
    private Runnable searchApply;          // 搜索输入防抖

    // ---- 搜索面板 / 条数上限：全部交给用户自己定 ----
    private static final String[] SCOPES = {"关键字", "包名", "分类", "PID", "UID"};
    private boolean rowGear = true;        // 行右上角齿轮（补充入口，关掉后整行点击照旧）
    private boolean islandOn = true;       // 本机顶部流体云胶囊（悬浮窗）
    private int limRead = -1;              // 读取上限：-1 默认(6000/8000)，0 不限
    private int limExport = 0;             // 导出上限：0 全部
    private int limDrill = 2000;           // 下钻上限：0 不限
    private int limOther = 400;            // 前后 10 秒 / 时间线 / 包名命中：0 不限
    private int scope;                     // 搜索模式 0 关键字 1 包名 2 分类 3 PID 4 UID
    private int tb1, tb2 = 23;             // 时间条起止小时
    private LinearLayout searchPanel;
    private LinearLayout modesRow;
    private TextView scopeBtn;
    private TextView timeLbl;
    private EditText exclEt;
    private TimeBar timeBar;

    // ---- 左滑勾选 / 导出所选 / 丢失可见 ----
    private final Set<String> picked = new HashSet<>();   // key = Row.raw
    private final Set<String> markedKeys = new HashSet<>(); // 已标记日志 key = Row.raw（与 marks.tsv 对齐）
    private AiExplain.Request activeAi;                    // 当前正在等待的 AI 请求，可随时取消
    private int pickN;                  // 当前显示里被勾中的条数
    private LinearLayout pickBar;       // 勾选摘要条（勾选任意一行才出现）
    private TextView pickInfo;
    private TextView pickClearTop;     // 顶部右上角「✕」：一键取消全部勾选（仅在有勾选时出现）
    private TextView lossBanner;        // 完整性横幅（本开机有 LOSS/GAP 才出现）
    private int lossN, gapN;            // 本开机 SYS LOSS / SYS GAP 行数
    private int pickAnchor = -1;        // 上次左滑的行（区间勾选锚点）
    private boolean pickMode;           // 这一批左滑是「勾选(true)」还是「取消(false)」
    private boolean keepAnchor;         // 本次 apply 是由左滑触发的，保留锚点

    // ---- 只看所选 / 关注名单 / 回放 ----
    private boolean onlyPicked;         // 只看所选：临时过滤，只显示勾中的行；清除勾选即恢复
    private final Set<String> watch = new HashSet<>();   // 关注名单：pkg:<包名> 或 key:<类别>|<目标>
    // 标记增删查串行执行：避免「刚点亮就熄灭退出」时 add/del 两个 su 进程乱序导致标记残留
    private static final java.util.concurrent.ExecutorService MARK_OPS =
            java.util.concurrent.Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "systrace-mark-op");
                    t.setDaemon(true);
                    return t;
                }
            });
    private boolean watchOnly;          // 只看关注名单
    private LinearLayout replayBar;
    private TextView replayLbl, replayPlay, replaySpeed;
    private android.widget.SeekBar replaySeek;
    private boolean replayOn, replayPlaying;
    private long replayMin, replayMax, replayT, replayLastTick;
    private long[] replayEvents = new long[0];
    private long[] replaySegStart = new long[0], replaySegEnd = new long[0], replaySegCum = new long[0];
    private long replaySegTotal = 1;
    private boolean replaySeeking;
    private int replayRate = 1, replayFrame;
    private static final long REPLAY_MAX_GAP_WAIT_MS = 800L;   // 空档在真实时间里超过 0.8 秒就自动跳到下一条事件
    private static final long REPLAY_GAP_COMPRESS_MS = 10000L; // 进度条把超过 10 秒的纯空档压掉
    private static final long REPLAY_MIN_SEG_WEIGHT_MS = 30000L; // 每段至少占 30 秒宽度，避免孤立日志挤成 0
    private final SimpleDateFormat replayFmt = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);

    // ---- 导出附带 raw / 通知标题开关 / AI 解读 ----
    private boolean expRaw;              // 导出时附带 raw 原始日志（打包成 ZIP）
    private boolean notifyBodyCfg;       // Hook 配置 /data/system/systrace/config.ini 的 notify_body 当前值

    @Override
    protected void onCreate(Bundle b) {
        setTheme(isNight() ? R.style.SysTraceDark : R.style.SysTraceLight);
        super.onCreate(b);
        initPalette();
        sp = getSharedPreferences("systrace", MODE_PRIVATE);
        ignoreOn = sp.getBoolean("ignore.on", false);
        pkgTap = sp.getBoolean("pkg.tap", true);
        rowGear = sp.getBoolean("row.gear", true);
        islandOn = sp.getBoolean("island.on", true);
        limRead = sp.getInt("lim.read", -1);
        limExport = sp.getInt("lim.export", 0);
        limDrill = sp.getInt("lim.drill", 2000);
        limOther = sp.getInt("lim.other", 400);
        scope = sp.getInt("q.scope", 0);
        watchOnly = sp.getBoolean("watch.only", false);
        expRaw = sp.getBoolean("exp.raw", false);
        loadWatch();
        loadIgnore();
        seedNoiseRules();
        searchApply = new Runnable() {
            @Override
            public void run() {
                apply();
            }
        };
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        int flags = getWindow().getDecorView().getSystemUiVisibility();
        if (NIGHT) flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        else flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(flags);
        buildUi();
        updateSearchBall();
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (!ensureRoot(8000L)) return;
                try {
                    String nb = RootShell.exec("grep '^notify_body=' /data/system/systrace/config.ini 2>/dev/null | tail -1", 5000);
                    notifyBodyCfg = nb != null && nb.contains("=1");
                } catch (Throwable ignored) {
                }
                final String liveBefore = LIVE;
                resolveLive();
                final boolean liveChanged = !liveBefore.equals(LIVE);
                StatusReader.Status s0 = StatusReader.read(MainActivity.this);
                final boolean stopped;
                if (s0.ok) {
                    stopped = s0.paused;
                } else {
                    final String st = sh("sh " + MODULE + "/bin/control.sh status 2>/dev/null");
                    stopped = st != null && st.contains("paused");
                }
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (System.currentTimeMillis() < collectActionPendingUntil) return;
                        collectPaused = stopped;
                        if (stopped) {
                            paused = true;
                            status.setText("已停止采集 · 后台已停，重启也不会自启");
                        }
                        updatePauseBtn();
                        if (liveChanged) load();
                        refreshMarkedKeys();
                    }
                });
            }
        }).start();
        loadCache(merged);
        load();
    }

    private boolean isNight() {
        return (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    private GradientDrawable round(int color, float radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    /** 统一液态玻璃底板：替代旧版纯色圆角 */
    private Drawable glass(float radiusDp, int variant) {
        return new GlassSurfaceDrawable(dp(radiusDp), variant, NIGHT, false);
    }

    private Drawable glassTop(float radiusDp, int variant) {
        return new GlassSurfaceDrawable(dp(radiusDp), variant, NIGHT, true);
    }

    private Drawable glassRipple(float radiusDp, int variant, int rippleColor) {
        Drawable content = new GlassSurfaceDrawable(dp(radiusDp), variant, NIGHT, false);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(radiusDp));
        return new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(rippleColor), content, mask);
    }

    /** 弹层顶部的小玻璃横条 */
    private View glassGrab() {
        View grab = new View(this);
        grab.setBackground(new GlassSurfaceDrawable(dp(4), GlassSurfaceDrawable.GLASS, NIGHT, false));
        return grab;
    }

    /** 弹层窗口：透明底 + 真·窗口背景模糊（API31+），让玻璃后面透出被糊化的日志列表 */
    private void applyGlassWindow(android.view.Window w) {
        if (w == null) return;
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        w.setGravity(Gravity.BOTTOM);
        w.setDimAmount(0f);
        w.setWindowAnimations(0);
        applyGlassBlur(w, 9);
    }

    private void applyGlassBlur(android.view.Window w, int radiusDp) {
        if (w == null) return;
        w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
        if (Build.VERSION.SDK_INT >= 31) w.setBackgroundBlurRadius(dp(radiusDp));
    }

    /** 回放进度条也换成玻璃轨道 + 白色玻璃滑钮 */
    private void styleGlassSeek(android.widget.SeekBar sb) {
        GlassSurfaceDrawable tr = new GlassSurfaceDrawable(dp(5), GlassSurfaceDrawable.INPUT, NIGHT, false);
        GradientDrawable prog = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF7CB6FF, 0xFF2563EB, NIGHT ? 0xFF1B45B0 : 0xFF1D4ED8});
        prog.setCornerRadius(dp(5));
        ClipDrawable clip = new ClipDrawable(prog, Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable ld = new LayerDrawable(new Drawable[]{tr, clip});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        ld.setLayerHeight(0, dp(10));
        ld.setLayerHeight(1, dp(10));
        ld.setLayerGravity(0, Gravity.CENTER_VERTICAL);
        ld.setLayerGravity(1, Gravity.CENTER_VERTICAL);
        sb.setProgressDrawable(ld);
        sb.setThumb(new GlassThumbDrawable(dp(24)));
        sb.setThumbOffset(0);
        sb.setSplitTrack(false);
        sb.setPadding(0, dp(8), 0, dp(8));
    }

    private void initPalette() {
        NIGHT = isNight();
        COLOR.clear();
        if (NIGHT) {
            BG = 0xFF0B1118; CARD = 0xFF1B2027; LINE = 0xFF2B323C;
            TXT = 0xFFE3E6EB; DIM = 0xFF9AA4B2; ACCENT = 0xFFA8C7FA;
            TONAL = 0xFF22354C; ON_TONAL = 0xFFD3E3FD;
            CHIP_ON_BG = 0xFF004A77; CHIP_ON_TXT = 0xFFC2E7FF;
            SEARCH_BG = 0xFF1E242C; RISK = 0xFFFF8A80;
            COLOR.put("ACT", 0xFF7CC4F8); COLOR.put("PRC", 0xFFF2B26B);
            COLOR.put("PKG", 0xFFC99BF0); COLOR.put("PER", 0xFF8FD49B);
            COLOR.put("OPS", 0xFFF6CF6B); COLOR.put("SET", 0xFF8AB4F8);
            COLOR.put("WIN", 0xFF6FD3C8); COLOR.put("SYS", 0xFF9FB0BD);
            COLOR.put("EVT", 0xFFB79B90); COLOR.put("FRM", 0xFFB39BE8);
            COLOR.put("KRN", 0xFF93A6B2); COLOR.put("ERR", 0xFFF28B82);
            COLOR.put("ALM", 0xFFF7B267); COLOR.put("JOB", 0xFF9CCFD8);
            COLOR.put("SVC", 0xFFB4BEFE); COLOR.put("PWR", 0xFFF9E2AF);
            COLOR.put("KG", 0xFFCBA6F7); COLOR.put("NET", 0xFF74C7EC);
            COLOR.put("NTF", 0xFFF38BA8); COLOR.put("CLP", 0xFFA6E3A1);
            COLOR.put("EXE", 0xFFE6C07B);
        } else {
            BG = 0xFFF2F6FC; CARD = 0xFFFFFFFF; LINE = 0xFFE3E8EF;
            TXT = 0xFF1F1F1F; DIM = 0xFF5F6368; ACCENT = 0xFF0B57D0;
            TONAL = 0xFFD3E3FD; ON_TONAL = 0xFF041E49;
            CHIP_ON_BG = 0xFFC2E7FF; CHIP_ON_TXT = 0xFF001D35;
            SEARCH_BG = 0xFFE9EEF6; RISK = 0xFFD93025;
            COLOR.put("ACT", 0xFF1A73E8); COLOR.put("PRC", 0xFFE8710A);
            COLOR.put("PKG", 0xFF9334E6); COLOR.put("PER", 0xFF188038);
            COLOR.put("OPS", 0xFFB06000); COLOR.put("SET", 0xFF0B57D0);
            COLOR.put("WIN", 0xFF00796B); COLOR.put("SYS", 0xFF5F6368);
            COLOR.put("EVT", 0xFF795548); COLOR.put("FRM", 0xFF7627BB);
            COLOR.put("KRN", 0xFF546E7A); COLOR.put("ERR", 0xFFD93025);
            COLOR.put("ALM", 0xFFB45F06); COLOR.put("JOB", 0xFF00695C);
            COLOR.put("SVC", 0xFF3949AB); COLOR.put("PWR", 0xFF8A6D00);
            COLOR.put("KG", 0xFF6A1B9A); COLOR.put("NET", 0xFF0277BD);
            COLOR.put("NTF", 0xFFC2185B); COLOR.put("CLP", 0xFF2E7D32);
            COLOR.put("EXE", 0xFF795548);
        }
    }

    @Override
    public void onBackPressed() {
        if (sheetDlg != null && sheetDlg.isShowing()) {
            Motion.sheetOut(sheetDlg);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncCollectStateFromFile();
        ui.post(tick);
        ui.post(clock);
        if (islandOn) IslandService.ensureStarted(this);
        refreshMarkedKeys();
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
        ui.removeCallbacks(clock);
        replaySeeking = false;
        if (replayPlaying) {
            replayPlaying = false;
            ui.removeCallbacks(replayTick);
            ui.removeCallbacks(replayScrubApply);
            replayT = snapReplayTime(replayT);
            updateReplayLbl();
            if (replaySeek != null) replaySeek.setProgress(replayTimeToProgress(replayT));
            updateReplayBtns();
        }
    }

    private String statusHead = "";
    private volatile boolean rootReady = false;      // su 已确认真的能执行
    private volatile long lastRootMs = -1;           // 最近一次 su 握手耗时
    private volatile String lastRootOut = "";        // 最近一次 su 握手的原始返回
    private volatile long lastReadMs = -1;           // 最近一次读日志耗时
    private volatile int lastReadBytes = -1;         // 最近一次读到的字符数
    private volatile long loadStartAt = 0;           // 本次读取开始时间（看门狗用）
    private volatile String statusOverride = null;   // 等待授权/读取失败时优先显示这一句

    /** 顶部那行：除时钟以外的部分先存起来，时钟每 1 秒自己走 */
    private void tickStatus() {
        if (statusOverride != null) { status.setText(statusOverride); return; }
        if (statusHead == null || statusHead.length() == 0) return;
        String suffix = collectPaused ? " · 已停止采集"
                : (paused ? " · 已暂停刷新" : (pickN > 0 ? " · 勾选冻结刷新" : ""));
        status.setText(statusHead + " · " + hms.format(new java.util.Date()) + suffix);
    }

    /** 暂停按钮三态：运行 → 暂停采集；刷新暂停 → 继续刷新；已停采 → 恢复采集 */
    private void updatePauseBtn() {
        if (pauseBtn == null) return;
        pauseBtn.setText(collectPaused ? "恢复采集" : (paused ? "继续刷新" : "暂停采集"));
        if (glassDock != null) glassDock.setCollectState(collectPaused, paused);
    }

    /**
     * 从模块发布的本地状态文件同步采集状态（不经过 su）：
     * 流体云卡片/胶囊里点了暂停或恢复后，回到审计台或每隔几秒都会自动对齐。
     */
    private void syncCollectStateFromFile() {
        if (System.currentTimeMillis() < collectActionPendingUntil) return;
        StatusReader.Status st = StatusReader.read(this);
        if (!st.ok) return;
        if (st.paused == collectPaused) return;
        boolean wasPaused = collectPaused;
        collectPaused = st.paused;
        if (collectPaused) {
            paused = true;
        } else {
            paused = false;
        }
        updatePauseBtn();
        tickStatus();
        if (wasPaused && !collectPaused && !paused && pickN == 0 && !replayOn) load();
    }

    private final Runnable clock = new Runnable() {
        @Override
        public void run() {
            tickStatus();
            ui.postDelayed(this, 1000);
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            syncCollectStateFromFile();
            if (!paused && !loading && pickN == 0 && !replayOn) load();
            else if (loading && loadStartAt > 0 && System.currentTimeMillis() - loadStartAt > 30000) {
                // 读线程万一被异常卡死，这里强制解锁；否则界面会一直白着，只能杀进程
                loading = false;
                statusOverride = "上次读取卡住了，已强制重置，正在重试…";
                tickStatus();
            }
            ui.postDelayed(this, 3000);
        }
    };

    private int dp(float v) {
        return (int) (TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()) + 0.5f);
    }

    /** 列表面板高度：条数少就矮（最多 8 行），不再一律占半屏 */
    private int listHeight(int n) {
        int max = (int) (getResources().getDisplayMetrics().heightPixels * 0.55f);
        int rows = Math.max(1, Math.min(n, 8));
        int h = dp(10) + dp(56) * rows;
        return Math.min(max, Math.max(dp(96), h));
    }

    private TextView chipView(String label, boolean on) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), dp(8), dp(14), dp(8));
        t.setTextColor(on ? ACCENT : DIM);
        t.setBackground(glassRipple(24, on ? GlassSurfaceDrawable.TONAL : GlassSurfaceDrawable.GLASS,
                Motion.rippleColor(on ? ACCENT : DIM)));
        Motion.press(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        t.setLayoutParams(lp);
        return t;
    }

    private Button action(String label) {
        return action(label, false);
    }

    private Button action(String label, boolean primary) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setTextSize(12);
        btn.setAllCaps(false);
        int on = primary ? 0xFFFFFFFF : ON_TONAL;
        btn.setTextColor(on);
        btn.setBackground(glassRipple(24, primary ? GlassSurfaceDrawable.PRIMARY : GlassSurfaceDrawable.GLASS,
                Motion.rippleColor(on)));
        btn.setStateListAnimator(null);
        Motion.press(btn);
        btn.setPadding(dp(16), 0, dp(16), 0);
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        btn.setMinHeight(0);
        btn.setMinimumHeight(dp(42));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        btn.setLayoutParams(lp);
        return btn;
    }

    /** 分组面板里的小号液态玻璃按钮：跟底部大胶囊同一套质感 */
    private Button glassAction(String label, boolean primary) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setTextSize(12);
        btn.setAllCaps(false);
        int on = primary ? 0xFFFFFFFF : (NIGHT ? 0xFFDBEAFE : ON_TONAL);
        btn.setTextColor(on);
        GlassPillDrawable gp = new GlassPillDrawable(dp(22), primary, false);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(22));
        btn.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Motion.rippleColor(on)), gp, mask));
        btn.setStateListAnimator(null);
        Motion.press(btn);
        btn.setPadding(dp(16), 0, dp(16), 0);
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        btn.setMinHeight(0);
        btn.setMinimumHeight(dp(42));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        btn.setLayoutParams(lp);
        return btn;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0x00000000);
        root.setFitsSystemWindows(true);
        rowGlass = new GlassSurfaceDrawable(dp(18), GlassSurfaceDrawable.GLASS, NIGHT, false);
        rowGlassSel = new GlassSurfaceDrawable(dp(18), GlassSurfaceDrawable.SELECTED, NIGHT, false);
        rowGlassMarkSel = new GlassSurfaceDrawable(dp(18), GlassSurfaceDrawable.DANGER, NIGHT, false);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(14), dp(12), dp(14), dp(4));

        TextView title = new TextView(this);
        title.setText("SysTrace 审计台");
        title.setTextColor(TXT);
        title.setTextSize(24);
        LinearLayout trow = new LinearLayout(this);
        trow.setOrientation(LinearLayout.HORIZONTAL);
        trow.setGravity(Gravity.CENTER_VERTICAL);
        trow.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        // 我的标记：独立的工具入口，不混进日志分类标签
        TextView marksBtn = chipView("我的标记", false);
        marksBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showMarks(); }
        });
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.rightMargin = dp(6);
        trow.addView(marksBtn, mlp);
        GearView cog = new GearView(this, ACCENT, true, 0.66f);
        cog.setBackground(glassRipple(20, GlassSurfaceDrawable.GLASS, Motion.rippleColor(ACCENT)));
        cog.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ignorePanel();
            }
        });
        trow.addView(cog, new LinearLayout.LayoutParams(dp(38), dp(38)));
        // 选择模式右上角「✕」：一键取消全部勾选，不依赖滚回选中行
        pickClearTop = new TextView(this);
        pickClearTop.setText("✕");
        pickClearTop.setTextSize(15);
        pickClearTop.setTextColor(ACCENT);
        pickClearTop.setGravity(Gravity.CENTER);
        pickClearTop.setIncludeFontPadding(false);
        pickClearTop.setContentDescription("取消全部勾选");
        pickClearTop.setBackground(glassRipple(20, GlassSurfaceDrawable.TONAL, Motion.rippleColor(ACCENT)));
        LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(dp(36), dp(36));
        xlp.leftMargin = dp(6);
        pickClearTop.setLayoutParams(xlp);
        pickClearTop.setVisibility(View.GONE);
        pickClearTop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { clearAllPicked(); }
        });
        trow.addView(pickClearTop);
        head.addView(trow);

        status = new TextView(this);
        status.setTextColor(DIM);
        status.setTextSize(11);
        status.setPadding(0, dp(3), 0, 0);
        status.setText("正在读取…");
        status.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (lossN + gapN > 0) showLossSheet();
            }
        });
        head.addView(status);
        root.addView(head);

        catDock = new LiquidGlassDock(this, CATS, NAMES, cat);
        catDock.setOnPickListener(new LiquidGlassDock.OnPickListener() {
            @Override public void onPick(String code) {
                if (code == null) return;
                boolean changed = !code.equals(cat);
                cat = code;
                repaintChips();
                if (changed) apply();
                if (listWrap != null) {
                    listWrap.animate().cancel();
                    listWrap.setAlpha(1f);
                    listWrap.animate().translationX(0f).setDuration(110)
                            .setInterpolator(new DecelerateInterpolator()).start();
                }
            }
        });
        catDock.setOnPreviewListener(new LiquidGlassDock.OnPreviewListener() {
            @Override public void onPreview(String code, int dir) {
                previewCategory(code, dir);
            }
            @Override public void onPreviewCancel(String code) {
                cancelPreview(code);
            }
        });
        LinearLayout catRow = new LinearLayout(this);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        catRow.setGravity(Gravity.CENTER_VERTICAL);
        catRow.addView(catDock, new LinearLayout.LayoutParams(0, dp(78), 1f));
        searchBall = new SearchBallView(this);
        Motion.press(searchBall);
        searchBall.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setSearchBoxOpen(!searchBoxOpen, true); }
        });
        LinearLayout.LayoutParams ballLp = new LinearLayout.LayoutParams(dp(54), dp(54));
        ballLp.leftMargin = dp(2);
        ballLp.rightMargin = dp(14);
        catRow.addView(searchBall, ballLp);
        root.addView(catRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(78)));

        LinearLayout sbox = new LinearLayout(this);
        searchBox = sbox;
        sbox.setOrientation(LinearLayout.VERTICAL);
        sbox.setBackground(glass(24, GlassSurfaceDrawable.GLASS));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0);
        slp.leftMargin = dp(14);
        slp.rightMargin = dp(14);
        slp.bottomMargin = dp(8);
        sbox.setLayoutParams(slp);
        sbox.setVisibility(View.GONE);

        LinearLayout srow = new LinearLayout(this);
        srow.setOrientation(LinearLayout.HORIZONTAL);
        srow.setGravity(Gravity.CENTER_VERTICAL);

        search = new EditText(this);
        search.setHint("搜索：关键字 / 包名 / 分类 / PID …");
        search.setTextSize(14);
        search.setTextColor(TXT);
        search.setHintTextColor(DIM);
        search.setSingleLine(true);
        search.setBackground(null);
        search.setPadding(dp(20), dp(12), dp(6), dp(12));
        srow.addView(search, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        scopeBtn = new TextView(this);
        scopeBtn.setText(SCOPES[scope] + " ▾");
        scopeBtn.setTextSize(12);
        scopeBtn.setTextColor(ON_TONAL);
        scopeBtn.setGravity(Gravity.CENTER);
        scopeBtn.setPadding(dp(13), dp(8), dp(13), dp(8));
        scopeBtn.setBackground(glassRipple(24, GlassSurfaceDrawable.TONAL, Motion.rippleColor(ON_TONAL)));
        Motion.press(scopeBtn);
        LinearLayout.LayoutParams mblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mblp.rightMargin = dp(8);
        scopeBtn.setLayoutParams(mblp);
        scopeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleSearchPanel(searchPanel.getVisibility() != View.VISIBLE);
            }
        });
        srow.addView(scopeBtn);
        sbox.addView(srow);

        searchPanel = new LinearLayout(this);
        searchPanel.setOrientation(LinearLayout.VERTICAL);
        searchPanel.setPadding(dp(16), 0, dp(16), dp(12));
        searchPanel.setVisibility(View.GONE);
        sbox.addView(searchPanel);

        // 上：搜索模式（写个词就行，不用记 cat:/pkg:）
        HorizontalScrollView hsModes = new HorizontalScrollView(this);
        hsModes.setHorizontalScrollBarEnabled(false);
        modesRow = new LinearLayout(this);
        modesRow.setOrientation(LinearLayout.HORIZONTAL);
        modesRow.setPadding(0, dp(2), 0, dp(4));
        hsModes.addView(modesRow);
        searchPanel.addView(hsModes);

        // 中：时间条
        timeLbl = new TextView(this);
        timeLbl.setTextSize(11);
        timeLbl.setTextColor(DIM);
        timeLbl.setPadding(dp(2), dp(6), dp(2), dp(2));
        searchPanel.addView(timeLbl);
        timeBar = new TimeBar(this);
        timeBar.setRange(tb1, tb2);
        LinearLayout.LayoutParams tblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56));
        searchPanel.addView(timeBar, tblp);

        // 下：其他（排除词 / 一键清空）
        LinearLayout exRow = new LinearLayout(this);
        exRow.setOrientation(LinearLayout.HORIZONTAL);
        exRow.setGravity(Gravity.CENTER_VERTICAL);
        exRow.setPadding(0, dp(6), 0, 0);
        exclEt = new EditText(this);
        exclEt.setHint("排除词（空格分隔，命中就隐藏）");
        exclEt.setTextSize(12);
        exclEt.setTextColor(TXT);
        exclEt.setHintTextColor(DIM);
        exclEt.setSingleLine(true);
        exclEt.setBackground(glass(20, GlassSurfaceDrawable.INPUT));
        exclEt.setPadding(dp(14), dp(9), dp(14), dp(9));
        exRow.addView(exclEt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView clr = chipView("清空", false);
        clr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (exclEt != null) exclEt.setText("");
                tb1 = 0;
                tb2 = 23;
                if (timeBar != null) timeBar.setRange(0, 23);
                if (timeLbl != null) timeLbl.setText(tbText());
                updateSearchBall();
                scheduleSearch();
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(8);
        clr.setLayoutParams(clp);
        exRow.addView(clr);
        searchPanel.addView(exRow);

        root.addView(sbox);

        groupRowRef = new LinearLayout(this);
        groupRowRef.setOrientation(LinearLayout.HORIZONTAL);
        groupRowRef.setGravity(Gravity.CENTER_VERTICAL);
        groupRowRef.setPadding(dp(14), dp(2), dp(14), dp(4));
        groupChipData = groupChip("数据 \u25be");
        groupChipView = groupChip("视图 \u25be");
        groupChipAnalyze = groupChip("分析 \u25be");
        groupRowRef.addView(groupChipData);
        groupRowRef.addView(groupChipView);
        groupRowRef.addView(groupChipAnalyze);
        View refreshSpacer = new View(this);
        groupRowRef.addView(refreshSpacer, new LinearLayout.LayoutParams(0, 1, 1f));
        refreshBtn = new RefreshButtonView(this);
        Motion.press(refreshBtn);
        refreshBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (refreshBtn != null) refreshBtn.spin();
                load();
            }
        });
        LinearLayout.LayoutParams refreshLp = new LinearLayout.LayoutParams(dp(46), dp(46));
        refreshLp.leftMargin = dp(6);
        refreshLp.rightMargin = dp(4);
        groupRowRef.addView(refreshBtn, refreshLp);
        groupChipData.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleGroup(0); }
        });
        groupChipView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleGroup(1); }
        });
        groupChipAnalyze.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleGroup(2); }
        });
        root.addView(groupRowRef);

        groupPanel = new LinearLayout(this);
        groupPanel.setOrientation(LinearLayout.VERTICAL);
        groupPanel.setBackground(new GlassSurfaceDrawable(dp(24), GlassSurfaceDrawable.GLASS, NIGHT, false));
        groupPanel.setPadding(0, dp(3), 0, dp(3));
        groupPanel.setVisibility(View.GONE);
        LinearLayout.LayoutParams gplp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gplp.leftMargin = dp(14);
        gplp.rightMargin = dp(14);
        gplp.bottomMargin = dp(6);
        groupPanel.setLayoutParams(gplp);
        CurvedFadeScrollView ghs = new CurvedFadeScrollView(this);
        groupBar = new LinearLayout(this);
        groupBar.setOrientation(LinearLayout.HORIZONTAL);
        groupBar.setGravity(Gravity.CENTER_VERTICAL);
        groupBar.setPadding(dp(10), dp(6), dp(10), dp(6));
        ghs.addView(groupBar);
        groupPanel.addView(ghs, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(groupPanel);

        exclEt.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence x, int a, int b, int c) { }

            @Override
            public void onTextChanged(CharSequence x, int a, int b, int c) { }

            @Override
            public void afterTextChanged(android.text.Editable e) {
                scheduleSearch();
            }
        });
        timeBar.setOnChange(new Runnable() {
            @Override
            public void run() {
                tb1 = timeBar.a();
                tb2 = timeBar.b();
                if (timeLbl != null) timeLbl.setText(tbText());
                updateSearchBall();
                scheduleSearch();
            }
        });
        paintModes();
        if (timeLbl != null) timeLbl.setText(tbText());

        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence x, int a, int b, int c) { }

            @Override
            public void onTextChanged(CharSequence x, int a, int b, int c) { }

            @Override
            public void afterTextChanged(android.text.Editable e) {
                ui.removeCallbacks(searchApply);
                ui.postDelayed(searchApply, 260);
                updateSearchBall();
            }
        });

        list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setCacheColorHint(0);
        list.setPadding(0, 0, 0, dp(92));
        list.setClipToPadding(false);
        adapter = new RowAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= MainActivity.this.view.size()) return;
                Object o = MainActivity.this.view.get(position);
                if (o instanceof Fold) {
                    Fold f = (Fold) o;
                    if (f.n() == 1) detail(f.top(), view);
                    else foldDetail(f);
                } else detail((Row) o, view);
            }
        });
        // 长按：不进详情也能直接做事（应用信息 / 只看这个包 / 只看这个 pid / 前后 10 秒 / 复制）
        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(android.widget.AbsListView v, int s) { }
            @Override public void onScroll(android.widget.AbsListView v, int a, int b, int c) {
                if (glassDock != null) glassDock.refreshBackdrop();
            }
        });
        list.setOnItemLongClickListener(new android.widget.AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(android.widget.AdapterView<?> parent, View v, int position, long id) {
                if (position < 0 || position >= MainActivity.this.view.size()) return false;
                Object o = MainActivity.this.view.get(position);
                quickMenu(o instanceof Fold ? ((Fold) o).top() : (Row) o);
                return true;
            }
        });
        emptyView = new TextView(this);
        emptyView.setTextSize(13);
        emptyView.setTextColor(DIM);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setLineSpacing(dp(4), 1f);
        emptyView.setPadding(dp(36), dp(30), dp(36), dp(30));
        emptyView.setVisibility(View.GONE);

        lossBanner = new TextView(this);
        lossBanner.setTextSize(11);
        lossBanner.setTextColor(RISK);
        lossBanner.setSingleLine(true);
        lossBanner.setEllipsize(TextUtils.TruncateAt.END);
        lossBanner.setPadding(dp(14), dp(8), dp(14), dp(8));
        lossBanner.setBackground(glass(18, GlassSurfaceDrawable.DANGER));
        lossBanner.setVisibility(View.GONE);
        lossBanner.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { showLossSheet(); }
        });
        LinearLayout.LayoutParams lblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lblp.leftMargin = dp(14); lblp.rightMargin = dp(14);
        lblp.topMargin = dp(2); lblp.bottomMargin = dp(2);
        root.addView(lossBanner, lblp);

        pickBar = new LinearLayout(this);
        pickBar.setOrientation(LinearLayout.VERTICAL);
        pickBar.setPadding(dp(12), dp(10), dp(12), dp(10));
        pickBar.setBackground(glass(22, GlassSurfaceDrawable.GLASS));
        pickBar.setVisibility(View.GONE);
        pickInfo = new TextView(this);
        pickInfo.setTextSize(12);
        pickInfo.setTextColor(ACCENT);
        pickInfo.setMaxLines(2);
        pickInfo.setPadding(dp(10), dp(7), dp(10), dp(7));
        pickInfo.setBackground(glassRipple(18, GlassSurfaceDrawable.TONAL, Motion.rippleColor(ACCENT)));
        pickInfo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPicked(); }
        });
        pickBar.addView(pickInfo, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout pickBtns = new LinearLayout(this);
        pickBtns.setOrientation(LinearLayout.HORIZONTAL);
        pickBtns.setGravity(Gravity.CENTER_VERTICAL);
        pickBtns.setPadding(0, dp(4), 0, 0);
        TextView pCopy = chipView("复制", false);
        pCopy.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { copyPicked(); }
        });
        pickBtns.addView(pCopy);
        TextView pIgn = chipView("忽略", false);
        pIgn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { ignorePicked(); }
        });
        pickBtns.addView(pIgn);
        TextView pInv = chipView("反选", false);
        pInv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { invertPicked(); }
        });
        pickBtns.addView(pInv);
        TextView pClr = chipView("清除", false);
        pClr.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { clearAllPicked(); }
        });
        pickBtns.addView(pClr);
        TextView pAi = chipView("AI 分析", false);
        pAi.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                List<Row> rs = pickedRowsInShown();
                if (rs.isEmpty()) { toast("还没有勾选任何行"); return; }
                aiAnalyzeRows("多选日志", rs);
            }
        });
        pickBtns.addView(pAi);
        pickBar.addView(pickBtns, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pblp.leftMargin = dp(14); pblp.rightMargin = dp(14);
        pblp.topMargin = dp(2); pblp.bottomMargin = dp(4);
        root.addView(pickBar, pblp);

        // ---- 回放控制条（点底栏「回放」出现）----
        replayBar = new LinearLayout(this);
        replayBar.setOrientation(LinearLayout.VERTICAL);
        replayBar.setPadding(dp(14), dp(10), dp(14), dp(10));
        replayBar.setBackground(glass(22, GlassSurfaceDrawable.GLASS));
        replayBar.setVisibility(View.GONE);
        replayLbl = new TextView(this);
        replayLbl.setTextSize(11);
        replayLbl.setTextColor(ACCENT);
        replayLbl.setSingleLine(true);
        replayLbl.setEllipsize(TextUtils.TruncateAt.END);
        replayBar.addView(replayLbl);
        LinearLayout rr = new LinearLayout(this);
        rr.setOrientation(LinearLayout.HORIZONTAL);
        rr.setGravity(Gravity.CENTER_VERTICAL);
        replayPlay = chipView("\u25b6 播放", false);
        replayPlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleReplayPlay(); }
        });
        rr.addView(replayPlay);
        replaySeek = new android.widget.SeekBar(this);
        replaySeek.setMax(1000);
        styleGlassSeek(replaySeek);
        replaySeek.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && replayOn) {
                    replayT = snapReplayTime(replayProgressToTime(progress));
                    updateReplayLbl();
                    ui.removeCallbacks(replayScrubApply);
                    ui.postDelayed(replayScrubApply, 80);
                }
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) {
                replaySeeking = true;
                if (replayPlaying) {
                    // 拖动时只停止播放，不在这里回写旧进度，否则手指会被拉回去
                    replayPlaying = false;
                    ui.removeCallbacks(replayTick);
                    ui.removeCallbacks(replayScrubApply);
                    updateReplayBtns();
                }
            }
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) {
                replaySeeking = false;
                ui.removeCallbacks(replayScrubApply);
                if (replayOn) {
                    replayT = snapReplayTime(replayT);
                    updateReplayLbl();
                    if (replaySeek != null) replaySeek.setProgress(replayTimeToProgress(replayT));
                    apply();
                }
            }
        });
        LinearLayout.LayoutParams rslp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rslp.leftMargin = dp(6);
        rslp.rightMargin = dp(6);
        rr.addView(replaySeek, rslp);
        replaySpeed = chipView("1\u00d7", false);
        replaySpeed.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cycleReplayRate(); }
        });
        rr.addView(replaySpeed);
        TextView rExit = chipView("退出", false);
        rExit.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { endReplay(); }
        });
        rr.addView(rExit);
        replayBar.addView(rr);
        LinearLayout.LayoutParams rblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rblp.leftMargin = dp(14); rblp.rightMargin = dp(14);
        rblp.topMargin = dp(2); rblp.bottomMargin = dp(4);
        root.addView(replayBar, rblp);

        listWrap = new FrameLayout(this);
        listWrap.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        listWrap.addView(emptyView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        listWrap.setLayoutParams(llp);
        root.addView(listWrap);

        // 旧的底部两行按钮已收进顶部分组胶囊，高频 4 项放进底部悬浮玻璃胶囊

        final Button src = glassAction("源：实时", false);
        srcBtn = src;
        src.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                merged = !merged;
                ((Button) v).setText(merged ? "源：全量" : "源：实时");
                if (glassDock != null) glassDock.setSourceFull(merged);
                load();
            }
        });
        Button pause = action("暂停采集");
        pauseBtn = pause;
        pause.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (collectPaused) {
                    // 恢复采集：先乐观更新界面和流体云，再用 root 真恢复，最后按状态文件校准
                    collectActionPendingUntil = System.currentTimeMillis() + 8000;
                    collectPaused = false;
                    paused = false;
                    updatePauseBtn();
                    tickStatus();
                    if (islandOn) IslandService.notifyLocalState(MainActivity.this, false);
                    toast("正在恢复后台采集…");
                    runRootBg("sh " + MODULE + "/bin/control.sh resume", 12, new Done() {
                        @Override
                        public void done(String out) {
                            StatusReader.Status st = StatusReader.read(MainActivity.this);
                            boolean ok = (out != null && out.contains("running")) || (st.ok && !st.paused);
                            if (ok) {
                                collectActionPendingUntil = System.currentTimeMillis() + 2500;
                                collectPaused = false;
                                paused = false;
                                updatePauseBtn();
                                tickStatus();
                                if (islandOn) IslandService.notifyLocalState(MainActivity.this, false);
                                toast("后台采集已恢复");
                                load();
                            } else {
                                collectActionPendingUntil = 0;
                                boolean actualPaused = st.ok ? st.paused : true;
                                collectPaused = actualPaused;
                                paused = actualPaused;
                                updatePauseBtn();
                                tickStatus();
                                if (islandOn) IslandService.notifyLocalState(MainActivity.this, actualPaused);
                                toast("恢复采集超时，请重试或检查 root");
                            }
                        }
                    });
                    return;
                }
                if (paused) {
                    // 只是全库检索后的刷新暂停
                    paused = false;
                    updatePauseBtn();
                    load();
                    return;
                }
                // 真暂停：杀掉 watchdog 与所有采集进程，并留下标记，开机也不自启
                collectActionPendingUntil = System.currentTimeMillis() + 8000;
                collectPaused = true;
                paused = true;
                updatePauseBtn();
                tickStatus();
                if (islandOn) IslandService.notifyLocalState(MainActivity.this, true);
                toast("正在停止后台采集…");
                runRootBg("sh " + MODULE + "/bin/control.sh pause", 12, new Done() {
                    @Override
                    public void done(String out) {
                        StatusReader.Status st = StatusReader.read(MainActivity.this);
                        boolean ok = (out != null && out.contains("paused")) || (st.ok && st.paused);
                        if (ok) {
                            collectActionPendingUntil = System.currentTimeMillis() + 2500;
                            toast("后台采集已停止（重启也不会自启）");
                        } else {
                            collectActionPendingUntil = 0;
                            collectPaused = false;
                            paused = false;
                            updatePauseBtn();
                            tickStatus();
                            if (islandOn) IslandService.notifyLocalState(MainActivity.this, false);
                            toast("停止失败，请检查 root");
                            load();
                        }
                    }
                });
            }
        });
        Button merge = glassAction("合并", false);
        merge.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toast("开始合并…");
                runRootBg("sh " + MODULE + "/bin/merge.sh", new Done() {
                    @Override
                    public void done(String out) {
                        toast(out != null && out.contains("No such file") ? "合并失败" : "合并完成，已切到全量");
                        merged = true;
                        if (srcBtn != null) srcBtn.setText("源：全量");
                        if (glassDock != null) glassDock.setSourceFull(true);
                        load();
                    }
                });
            }
        });
        Button state = glassAction("体检", false);
        state.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runRootBg("sh " + MODULE + "/bin/health.sh 2>&1", 15, new Done() {
                    @Override
                    public void done(String out) {
                        showText("体检", out);
                    }
                });
            }
        });
        Button export = action("导出");
        export.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                export();
            }
        });
        Button allSearch = glassAction("全库检索", true);
        allSearch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                fullSearchDialog();
            }
        });
        Button aiCur = glassAction("AI 分析", false);
        aiCur.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                List<Row> pickedNow = pickedRowsInShown();
                if (!pickedNow.isEmpty()) {
                    aiAnalyzeRows("已选日志", pickedNow);
                    return;
                }
                if (shown.isEmpty()) { toast("当前列表没有记录"); return; }
                final List<Row> vis = visibleRowsOnScreen();
                final int total = shown.size();
                TextView tip = new TextView(MainActivity.this);
                tip.setText("选择要发给 AI 的范围：\n\n"
                        + "· 当前屏幕：" + vis.size() + " 条（更省 token，只分析眼前看到的）\n"
                        + "· 全局分析：当前筛选列表共 " + total + " 条，自动压缩到最多 "
                        + AI_MAX_ROWS + " 条 / " + AI_MAX_CHARS + " 字符\n\n"
                        + "不会自动上传全量日志，只发送你选中的范围。");
                tip.setTextSize(12);
                tip.setTextColor(TXT);
                tip.setLineSpacing(dp(3), 1f);
                tip.setPadding(dp(2), dp(4), dp(2), dp(4));
                MaxScroll sc = new MaxScroll(MainActivity.this,
                        (int) (getResources().getDisplayMetrics().heightPixels * 0.35f));
                sc.addView(tip);
                sheetShow("AI 分析范围", "按需选择，控制 token 消耗", ACCENT, sc,
                        new String[]{"当前屏幕 (" + vis.size() + " 条)", "全局分析"}, new Runnable[]{
                                new Runnable() {
                                    @Override public void run() {
                                        if (vis.isEmpty()) { toast("当前屏幕没有可见记录"); return; }
                                        aiAnalyzeRows("当前屏幕可见日志", vis);
                                    }
                                },
                                new Runnable() {
                                    @Override public void run() {
                                        aiAnalyzeRows("当前显示列表", shown);
                                    }
                                }
                        }, 0);
            }
        });
        Button dash = action("统计");
        dash.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dashboard();
            }
        });
        Button diff = glassAction("差异", false);
        diff.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                diffReport();
            }
        });
        Button priv = glassAction("隐私", false);
        priv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                privacyTimeline();
            }
        });
        Button replay = glassAction("回放", false);
        replay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleReplay();
            }
        });
        Button fold = glassAction(foldOn ? "折叠：开" : "折叠：关", false);
        foldBtn = fold;
        fold.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                foldOn = !foldOn;
                foldBtn.setText(foldOn ? "折叠：开" : "折叠：关");
                apply();
            }
        });

        Button ign = glassAction(ignoreOn ? "忽略：开" : "忽略：关", false);
        ignoreBtn = ign;
        ign.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ignorePanel();
            }
        });
        groupItems = new View[][]{
                {allSearch, dash, merge, state},
                {fold, ign},
                {aiCur, diff, priv}
        };

        FrameLayout container = new FrameLayout(this);
        container.setBackground(new AmbientBgDrawable(NIGHT));
        container.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        glassDock = new FloatingGlassDock(this);
        glassDock.setBackdrop(listWrap);
        glassDock.setOnActionListener(new FloatingGlassDock.OnActionListener() {
            @Override public void onAction(int index) {
                if (index == FloatingGlassDock.ACT_COLLECT && pauseBtn != null) pauseBtn.performClick();
                else if (index == FloatingGlassDock.ACT_REPLAY && replay != null) replay.performClick();
                else if (index == FloatingGlassDock.ACT_SRC && src != null) src.performClick();
                else if (index == FloatingGlassDock.ACT_EXPORT && export != null) export.performClick();
            }
        });
        glassDock.setCollectState(collectPaused, paused);
        glassDock.setSourceFull(merged);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(104), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        container.addView(glassDock, dlp);
        setContentView(container);

        if (Build.VERSION.SDK_INT >= 29) {
            container.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                    int top = in.getSystemWindowInsetTop() > 0 ? in.getSystemWindowInsetTop() : dp(28);
                    int bottom = in.getSystemWindowInsetBottom();
                    root.setPadding(0, top, 0, bottom);
                    if (glassDock != null) {
                        boolean ime = bottom > dp(140);
                        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) glassDock.getLayoutParams();
                        lp.bottomMargin = ime ? 0 : bottom;
                        glassDock.setLayoutParams(lp);
                        glassDock.setVisibility(ime ? View.GONE : View.VISIBLE);
                    }
                    return in;
                }
            });
        } else {
            root.setPadding(0, dp(24), 0, 0);
        }
    }

    /** 顶部分组胶囊里的小圆角标签，样式跟搜索框右边的范围按钮一致 */
    private TextView groupChip(String label) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(12);
        t.setTextColor(ON_TONAL);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), dp(8), dp(14), dp(8));
        t.setBackground(glassRipple(24, GlassSurfaceDrawable.GLASS, Motion.rippleColor(ON_TONAL)));
        Motion.press(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        t.setLayoutParams(lp);
        return t;
    }

    private void toggleGroup(int idx) {
        if (openGroup == idx) {
            collapseGroup();
            return;
        }
        if (groupItems == null || groupPanel == null || groupBar == null) return;
        final boolean wasOpen = openGroup >= 0;
        openGroup = idx;
        groupBar.removeAllViews();
        for (View item : groupItems[idx]) {
            if (item == null) continue;
            if (item.getParent() instanceof ViewGroup) ((ViewGroup) item.getParent()).removeView(item);
            groupBar.addView(item);
        }
        paintGroupChips();
        if (groupAnim != null) { groupAnim.cancel(); groupAnim = null; }
        int w = getResources().getDisplayMetrics().widthPixels - dp(28);
        groupPanel.setVisibility(View.VISIBLE);
        groupPanel.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        final int full = groupPanel.getMeasuredHeight();
        final ViewGroup.LayoutParams lp = groupPanel.getLayoutParams();
        final int startH = wasOpen ? Math.max(0, groupPanel.getHeight()) : 0;
        lp.height = startH;
        groupPanel.setLayoutParams(lp);
        ValueAnimator va = ValueAnimator.ofInt(startH, full);
        va.setDuration(240);
        va.setInterpolator(new DecelerateInterpolator(1.6f));
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                lp.height = (Integer) a.getAnimatedValue();
                groupPanel.setLayoutParams(lp);
            }
        });
        va.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                if (openGroup == idx) {
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    groupPanel.setLayoutParams(lp);
                }
            }
        });
        groupAnim = va;
        va.start();
    }

    private void collapseGroup() {
        ui.removeCallbacks(collapseRunnable);
        if (openGroup < 0) return;
        openGroup = -1;
        paintGroupChips();
        if (groupPanel == null || groupPanel.getVisibility() != View.VISIBLE) return;
        if (groupAnim != null) { groupAnim.cancel(); groupAnim = null; }
        final ViewGroup.LayoutParams lp = groupPanel.getLayoutParams();
        final int startH = Math.max(0, groupPanel.getHeight());
        ValueAnimator va = ValueAnimator.ofInt(startH, 0);
        va.setDuration(240);
        va.setInterpolator(new DecelerateInterpolator(1.6f));
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                lp.height = (Integer) a.getAnimatedValue();
                groupPanel.setLayoutParams(lp);
            }
        });
        va.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                if (openGroup < 0 && groupPanel != null) {
                    lp.height = 0;
                    groupPanel.setLayoutParams(lp);
                    groupPanel.setVisibility(View.GONE);
                }
            }
        });
        groupAnim = va;
        va.start();
    }

    private void paintGroupChips() {
        TextView[] chips = {groupChipData, groupChipView, groupChipAnalyze};
        for (int i = 0; i < chips.length; i++) {
            if (chips[i] == null) continue;
            boolean on = i == openGroup;
            chips[i].setTextColor(on ? ACCENT : ON_TONAL);
            chips[i].setBackground(glassRipple(24,
                    on ? GlassSurfaceDrawable.SELECTED : GlassSurfaceDrawable.GLASS,
                    Motion.rippleColor(on ? ACCENT : ON_TONAL)));
        }
    }

    private boolean pointInView(View v, float rawX, float rawY) {
        if (v == null || v.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        return rawX >= loc[0] && rawX <= loc[0] + v.getWidth()
                && rawY >= loc[1] && rawY <= loc[1] + v.getHeight();
    }

    private boolean groupTouch(MotionEvent ev) {
        int act = ev.getActionMasked();
        if (swallowGroupTouch) {
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) swallowGroupTouch = false;
            return true;
        }
        if (groupPanel == null || groupPanel.getVisibility() != View.VISIBLE) return false;
        if (act == MotionEvent.ACTION_DOWN) {
            gDownX = ev.getRawX();
            gDownY = ev.getRawY();
            boolean inPanel = pointInView(groupPanel, gDownX, gDownY);
            boolean inRow = pointInView(groupRowRef, gDownX, gDownY);
            collapseArmed = inPanel;
            if (!inPanel && !inRow) {
                collapseGroup();
                swallowGroupTouch = true;
                return true;
            }
        } else if (act == MotionEvent.ACTION_MOVE && collapseArmed) {
            if (Math.hypot(ev.getRawX() - gDownX, ev.getRawY() - gDownY) > dp(14)) collapseArmed = false;
        } else if (act == MotionEvent.ACTION_UP) {
            if (collapseArmed) {
                collapseArmed = false;
                ui.removeCallbacks(collapseRunnable);
                ui.postDelayed(collapseRunnable, 160);
            }
        } else if (act == MotionEvent.ACTION_CANCEL) {
            collapseArmed = false;
        }
        return false;
    }

    private void repaintChips() {
        if (catDock != null) catDock.setSelectedCat(cat);
    }

    /** 液态玻璃拖到新分类上方：顶部条数 + 下方日志立刻切换，列表从滑动方向推入 */
    private void previewCategory(String code, int dir) {
        if (code == null || code.equals(cat)) return;
        cat = code;
        apply();
        if (listWrap != null) {
            final int d = dir >= 0 ? 1 : -1;
            listWrap.animate().cancel();
            listWrap.setAlpha(1f);
            listWrap.setTranslationX(d * dp(26));
            listWrap.animate().translationX(0f).setDuration(155)
                    .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        }
    }

    private void cancelPreview(String code) {
        if (code != null && !code.equals(cat)) {
            cat = code;
            apply();
        }
        if (listWrap != null) {
            listWrap.animate().cancel();
            listWrap.setAlpha(1f);
            listWrap.animate().translationX(0f).setDuration(120)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
        repaintChips();
    }

    // ---------------- 数据 ----------------

    static final Pattern PKG_RE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+");
    static final Pattern PKG_IN_DETAIL = Pattern.compile(
            "(?:^|[;\\s])(?:req|pkg|package|cuid|by)=([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)");
    static final String[] DANGER_PERMS = {
            "CAMERA", "RECORD_AUDIO", "READ_SMS", "SEND_SMS", "READ_CONTACTS", "WRITE_CONTACTS",
            "READ_CALL_LOG", "WRITE_CALL_LOG", "CALL_PHONE", "READ_PHONE_STATE", "READ_PHONE_NUMBERS",
            "ACCESS_FINE_LOCATION", "ACCESS_BACKGROUND_LOCATION", "ACCESS_COARSE_LOCATION",
            "MANAGE_EXTERNAL_STORAGE", "QUERY_ALL_PACKAGES", "REQUEST_INSTALL_PACKAGES",
            "SYSTEM_ALERT_WINDOW", "PACKAGE_USAGE_STATS", "BODY_SENSORS", "ANSWER_PHONE_CALLS",
            "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "READ_MEDIA_AUDIO", "POST_NOTIFICATIONS"
    };


    /** 折叠后的一簇：同一个 类别+动作+目标 连续出现多次 */

    interface Done {
        void done(String out);
    }

    private void markOp(final String cmd, final int timeoutSec, final Done done) {
        MARK_OPS.execute(new Runnable() {
            @Override public void run() {
                final String out = RootShell.execFresh(cmd, timeoutSec);
                if (done != null) {
                    ui.post(new Runnable() {
                        @Override public void run() { done.done(out); }
                    });
                }
            }
        });
    }

    private void runRootBg(final String cmd, final Done done) {
        runRootBg(cmd, 120, done);
    }

    private void runRootBg(final String cmd, final int timeoutSec, final Done done) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String out = RootShell.execFresh(cmd, timeoutSec);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        done.done(out);
                    }
                });
            }
        }).start();
    }

    static String sh(String cmd) {
        return RootShell.exec(cmd);
    }

    static String sh(String cmd, long timeoutMs) {
        return RootShell.exec(cmd, timeoutMs);
    }

    /** 常驻 su shell：读线程 + 队列 + 单条命令超时，命令卡死不会再拖住后面的操作 */

    /**
     * 确认 su 真的能用：Magisk 31 里勾选就是永久授权，不会每次弹窗，所以这里不做“等用户点允许”的假设，
     * 只做握手 + 诊断：su 返回 0 才算通；被拒绝就立刻说清楚；没响应就说明响应慢并继续重试。
     */
    private boolean ensureRoot(long waitMs) {
        if (rootReady) return true;
        long deadline = System.currentTimeMillis() + waitMs;
        int tries = 0;
        while (System.currentTimeMillis() < deadline) {
            tries++;
            long t0 = System.currentTimeMillis();
            String u = RootShell.exec("id -u", Math.max(4000L, Math.min(20000L, deadline - System.currentTimeMillis())));
            lastRootMs = System.currentTimeMillis() - t0;
            lastRootOut = u == null ? "" : u.trim();
            if (lastRootOut.startsWith("0")) {
                rootReady = true;
                statusOverride = null;
                ui.post(new Runnable() { public void run() { tickStatus(); } });
                return true;
            }
            boolean denied = lastRootOut.contains("denied") || lastRootOut.contains("not allowed")
                    || lastRootOut.contains("Permission denied");
            if (denied) {
                // Magisk 已经明确拒绝：不要死等，下一轮刷新再试
                rootReady = false;
                statusOverride = "Magisk 拒绝了本应用的 su：到超级用户里把 SysTrace 审计台改成「允许」";
                ui.post(new Runnable() { public void run() { tickStatus(); } });
                RootShell.close();
                return false;
            }
            final int n = tries;
            statusOverride = n <= 2
                    ? "正在连接 root 服务…（" + lastRootMs + " ms）"
                    : "root 服务没响应，正在重试第 " + n + " 次…";
            ui.post(new Runnable() { public void run() { tickStatus(); } });
            RootShell.close();
            try { Thread.sleep(900L); } catch (InterruptedException ignored) { }
        }
        rootReady = false;
        statusOverride = "root 服务无响应（最近 " + lastRootMs + " ms）：检查 Magisk 是否正常、本应用是否在超级用户里允许";
        ui.post(new Runnable() { public void run() { tickStatus(); } });
        return false;
    }

    /** 一次性把 su、模块、日志文件的状态摊开，出问题时不用靠猜 */
    private void rootCheck() {
        toast("自检中…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                long t0 = System.currentTimeMillis();
                String id = RootShell.exec("id -u", 15000);
                long ms = System.currentTimeMillis() - t0;
                String ver = RootShell.exec("magisk -v 2>/dev/null", 8000);
                String cnt = RootShell.exec("wc -l < " + LIVE + " 2>/dev/null", 15000);
                String size = RootShell.exec("stat -c %s " + LIVE + " 2>/dev/null", 8000);
                String probe = RootShell.exec("tail -n 3 " + LIVE + " 2>/dev/null | wc -c", 15000);
                String shownTxt = "-";
                try { shownTxt = lastRaw + " 行 / 界面 " + shown.size() + " 行"; } catch (Throwable ignored) { }
                String pids = RootShell.exec("ls /data/adb/systrace/run/*.pid 2>/dev/null | wc -l", 8000);
                String st = RootShell.exec("sh " + MODULE + "/bin/control.sh status 2>/dev/null", 8000);
                String gs = RootShell.exec("cat /data/system/systrace/guard.state 2>/dev/null", 8000);
                String go = RootShell.exec("cat /data/system/systrace/GUARD_OFF 2>/dev/null", 8000);
                String integ = RootShell.exec("awk -F'\\t' '$7==\"SYS\" && $8==\"LOSS\"{l++; d=$10} $7==\"SYS\" && $8==\"GAP\"{g++} END{printf \"LOSS ×%d · GAP ×%d\", l+0, g+0; if(d!=\"\") printf \"（最近 %s）\", d}' " + LIVE + " 2>/dev/null", 8000);
                final boolean tripped = go != null && go.trim().length() > 0;
                final String msg = "su（id -u）：" + (id == null || id.trim().length() == 0 ? "空 —— su 没起来或被拒" : id.trim())
                        + "\n本次耗时：" + ms + " ms" + (lastRootMs >= 0 ? "（上次 " + lastRootMs + " ms）" : "")
                        + "\nMagisk：" + (ver == null || ver.trim().length() == 0 ? "未返回" : ver.trim())
                        + "\n采集状态：" + (st == null ? "?" : st.trim())
                        + "\n读入/显示：" + shownTxt
                        + "\n采集进程：" + (pids == null ? "?" : pids.trim()) + " 个"
                        + "\n日志行数：" + (cnt == null || cnt.trim().length() == 0 ? "读不到" : cnt.trim())
                        + "\n日志路径：" + LIVE
                        + "\n文件大小：" + (size == null || size.trim().length() == 0 ? "读不到" : size.trim() + " 字节")
                        + "\n末 3 行直读：" + (probe == null || probe.trim().length() == 0 ? "0 字节（su 读不到文件）" : probe.trim() + " 字节")
                        + "\n最近一次读取：" + (lastReadMs < 0 ? "-" : lastReadMs + " ms / " + Math.max(lastReadBytes, 0) + " 字符")
                        + "\n守卫状态：" + (tripped ? "已熔断 —— system_server 侧没挂载" : "正常")
                        + "\n守卫计数：" + (gs == null || gs.trim().length() == 0 ? "-" : gs.trim())
                        + "\n数据完整性（本开机）：" + (lossN + gapN == 0 ? "无 LOSS / GAP 记录"
                                : ("LOSS ×" + lossN + " · GAP ×" + gapN + "（队列溢出丢行 / 采集断档）"))
                        + "\n数据完整性（全文件）：" + (integ == null || integ.trim().length() == 0 ? "-" : integ.trim());
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        TextView tv = new TextView(MainActivity.this);
                        tv.setText(msg);
                        tv.setTextSize(13);
                        tv.setTextColor(TXT);
                        tv.setLineSpacing(dp(4), 1f);
                        tv.setTextIsSelectable(true);
                        Runnable reset = new Runnable() {
                            @Override
                            public void run() {
                                RootShell.exec("rm -f /data/system/systrace/GUARD_OFF /data/system/systrace/guard.state", 10000);
                                toast("已复位保险丝，重启手机后生效");
                            }
                        };
                        sheetShow("root 自检", "上面的数字就是这次进不来时该看的东西", TXT, tv,
                                tripped ? new String[]{"复位保险丝", "知道了"} : new String[]{"知道了"},
                                tripped ? new Runnable[]{reset, null} : new Runnable[]{null}, 0);
                    }
                });
            }
        }).start();
    }

    /** 通用机型可能把实时日志降级到 /data/local/tmp 或 /data/misc，进界面时解析一次真实路径 */
    private void resolveLive() {
        String out = RootShell.execFresh("for f in /data/system/systrace/live.tsv /data/local/tmp/systrace/live.tsv /data/misc/systrace/live.tsv /data/adb/systrace/live.tsv; do [ -s \"$f\" ] && echo \"$f\" && exit 0; done", 8);
        if (out == null) return;
        out = out.trim();
        if (out.startsWith("/") && out.indexOf('\n') < 0) LIVE = out;
    }

    private File cacheFile(boolean srcMerged) {
        return new File(getFilesDir(), srcMerged ? "cache_merged.tsv" : "cache_live.tsv");
    }

    /** 只取末尾 max 行，避免把整个超大日志写进缓存 */
    private static String lastLines(String s, int max) {
        if (s == null || s.length() == 0) return "";
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '\n') end--;
        if (end == 0) return "";
        int pos = end;
        int count = 0;
        while (count < max) {
            int p = s.lastIndexOf('\n', pos - 1);
            if (p < 0) return s.substring(0, end) + "\n";
            pos = p;
            count++;
        }
        return s.substring(pos + 1, end) + "\n";
    }

    /** 成功读到日志后把末段存到应用私有目录，下次打开或 root 慢时先垫底显示 */
    private void saveCache(boolean srcMerged, String out) {
        try {
            String keep = lastLines(out, srcMerged ? CACHE_MERGED_LINES : CACHE_LIVE_LINES);
            if (keep.length() == 0) return;
            File f = cacheFile(srcMerged);
            File tmp = new File(getFilesDir(), f.getName() + ".tmp");
            FileOutputStream fo = new FileOutputStream(tmp);
            try {
                fo.write(keep.getBytes("UTF-8"));
            } finally {
                try { fo.close(); } catch (Throwable ignored) { }
            }
            if (!tmp.renameTo(f)) {
                f.delete();
                tmp.renameTo(f);
            }
        } catch (Throwable ignored) { }
    }

    /** 打开应用时先用上次成功读取的内容显示，不等 root；后台刷新成功后会无缝替换 */
    private void loadCache(final boolean srcMerged) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                File f = cacheFile(srcMerged);
                if (!f.exists() || f.length() <= 0) return;
                StringBuilder sb = new StringBuilder((int) Math.min(f.length(), 4 * 1024 * 1024));
                BufferedReader br = null;
                try {
                    br = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
                    String ln;
                    while ((ln = br.readLine()) != null) sb.append(ln).append('\n');
                } catch (Throwable ignored) {
                    return;
                } finally {
                    if (br != null) try { br.close(); } catch (Throwable ignored) { }
                }
                final List<Row> rows = parse(sb.toString());
                if (rows.isEmpty()) return;
                final int raw = rows.size();
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!all.isEmpty() || fullMode) return;
                        statusOverride = "已显示上次缓存，正在后台刷新…";
                        all.clear();
                        all.addAll(rows);
                        lastRaw = raw;
                        rebuildKnown();
                        apply();
                        tickStatus();
                    }
                });
            }
        }, "systrace-cache").start();
    }

    private void load() {
        if (loading) return;
        loading = true;
        loadStartAt = System.currentTimeMillis();
        final boolean srcMerged = merged;
        final String file = srcMerged ? MERGED : LIVE;
        int w = limRead < 0 ? (srcMerged ? 8000 : 6000) : limRead;
        if (w <= 0 || w > 300000) w = 300000;   // “不限”也给内存留条命，别一次把上百 MB 塞进字符串
        final int want = w;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    readInto(srcMerged, file, want);
                } catch (Throwable t) {
                    final String msg = t.getClass().getSimpleName()
                            + (t.getMessage() == null ? "" : "：" + t.getMessage());
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            loading = false;
                            statusOverride = "读取异常（已自动重置）：" + msg;
                            tickStatus();
                        }
                    });
                }
            }
        }).start();
    }

    /** 真正干活：常驻 shell 读不到就换独立 su 进程再读一次，任何失败都不留白屏 */
    private void readInto(final boolean srcMerged, final String file, final int want) {
        if (!ensureRoot(8000L)) {
            ui.post(new Runnable() { public void run() { loading = false; } });
            return;
        }
        String cmd = "if [ -s " + file + " ]; then tail -n " + want + " " + file
                + " 2>/dev/null; else echo __MISSING__; fi";
        String out = "";
        // 正常读 6000 行只要几十毫秒；单条最多等 6 秒，避免 su 挂起时界面一白就是半分钟
        for (int attempt = 0; attempt < 2; attempt++) {
            long rt = System.currentTimeMillis();
            out = sh(cmd, 6000L);
            lastReadMs = System.currentTimeMillis() - rt;
            if (out != null && out.trim().length() > 0 && !out.startsWith("__MISSING__")) break;
            RootShell.close();
            if (attempt == 0) {
                try { Thread.sleep(400L); } catch (InterruptedException ignored) { }
            }
        }
        lastReadBytes = out == null ? 0 : out.length();
        if (out == null || out.trim().length() == 0 || out.startsWith("__MISSING__")) {
            // 常驻 shell 被上一条命令污染时，这里用独立的 su 进程绕过去（同样限时 6 秒）
            String alt = RootShell.execFresh(cmd, 6);
            lastReadBytes = alt == null ? lastReadBytes : alt.length();
            if (alt != null && alt.trim().length() > 0 && !alt.startsWith("__MISSING__")) out = alt;
        }
        if (out == null) out = "";
        final boolean missing = out.startsWith("__MISSING__");
        if (missing || out.trim().length() == 0) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    loading = false;
                    if (missing) {
                        if (srcMerged) {
                            merged = false;
                            if (srcBtn != null) srcBtn.setText("源：实时");
                            if (glassDock != null) glassDock.setSourceFull(false);
                            toast("全量文件还没生成，已切回实时（可点「合并」生成）");
                            load();
                        } else {
                            rootReady = false;
                            statusOverride = "读不到日志（读到 " + Math.max(lastReadBytes, 0) + " 字符）：采集可能刚停，稍后自动重试";
                            tickStatus();
                            if (all.isEmpty()) loadCache(srcMerged);
                        }
                    } else {
                        // 读超时：保留上一次的内容，不把已有列表清空；没有内容时先拿缓存垫底
                        statusOverride = all.isEmpty()
                                ? "读取超时（root 响应慢）：稍后自动重试"
                                : "root 响应慢：当前显示的是上次成功结果，稍后自动重试";
                        tickStatus();
                        if (all.isEmpty()) loadCache(srcMerged);
                    }
                }
            });
            return;
        }
        List<Row> rows;
        try {
            rows = parse(out);
        } catch (Throwable t) {
            // 单行格式异常不该让整页陪葬：逐行容错再解析一遍
            rows = new ArrayList<>();
            for (String line : out.split("\n")) {
                try {
                    Row r = Row.of(line);
                    if (r != null) rows.add(r);
                } catch (Throwable ignored) { }
            }
        }
        saveCache(srcMerged, out);
        final List<Row> fr = rows;
        final int raw = rows.size();
        fullMode = false;
        ui.post(new Runnable() {
            @Override
            public void run() {
                statusOverride = null;
                all.clear();
                all.addAll(fr);
                lastRaw = raw;
                loading = false;
                rebuildKnown();
                apply();
            }
        });
    }

    private static List<Row> parse(String out) {
        List<Row> rows = new ArrayList<>();
        if (out == null) return rows;
        for (String line : out.split("\n")) {
            if (line.length() < 20) continue;
            Row r = Row.of(line);
            if (r != null) rows.add(r);
        }
        // 模块缓冲补写可能让旧时间戳的行落在文件末尾：统一按时间升序，回放/实时列表才不会被旧行顶在最上面
        Collections.sort(rows, new Comparator<Row>() {
            @Override public int compare(Row a, Row b) { return Long.compare(a.epoch, b.epoch); }
        });
        return rows;
    }

    /** 「进程」页签：PRC 分类 + 模块记在 EVT 下的进程生死事件 */
    static boolean isProcRow(Row r) {
        if (r == null) return false;
        if ("PRC".equals(r.cat)) return true;
        if (!"EVT".equals(r.cat) || r.act == null) return false;
        return r.act.startsWith("am_proc") || "am_kill".equals(r.act);
    }

    // ================= 左滑勾选 / 导出所选 / 丢失可见 =================

    private boolean itemPicked(Object o) {
        if (o instanceof Fold) {
            for (Row r : ((Fold) o).rows) if (picked.contains(r.raw)) return true;
            return false;
        }
        return o instanceof Row && picked.contains(((Row) o).raw);
    }

    private void togglePickByPos(int pos) {
        if (pos < 0 || pos >= view.size()) return;
        Boolean was = itemPickedObj(view.get(pos));
        if (was == null) return;
        if (pickAnchor >= 0 && pickAnchor < view.size() && pickAnchor != pos && was != pickMode) {
            // 和上一行是相反节奏：把「锚点 → 这一行」整段刷成同一状态（MT 式区间勾选 / 区间取消）
            setPickedRange(Math.min(pickAnchor, pos), Math.max(pickAnchor, pos), pickMode);
        } else {
            // 单独切换这一行（折叠组整组切换），并开启新的一批
            boolean target = !was;
            setPickedItem(view.get(pos), target);
            pickMode = target;
        }
        pickAnchor = pos;
        keepAnchor = true;
        apply();
    }

    /** true=整项已勾，false=整项未勾，null=既不是 Row 也不是 Fold */
    private Boolean itemPickedObj(Object o) {
        if (o instanceof Fold) {
            List<Row> rs = ((Fold) o).rows;
            if (rs.isEmpty()) return null;
            for (Row r : rs) if (!picked.contains(r.raw)) return false;
            return true;
        }
        if (o instanceof Row) return picked.contains(((Row) o).raw);
        return null;
    }

    private void setPickedItem(Object o, boolean on) {
        if (o instanceof Fold) {
            for (Row r : ((Fold) o).rows) {
                if (on) picked.add(r.raw); else picked.remove(r.raw);
            }
        } else if (o instanceof Row) {
            Row r = (Row) o;
            if (on) picked.add(r.raw); else picked.remove(r.raw);
        }
    }

    private void setPickedRange(int from, int to, boolean on) {
        for (int i = Math.max(0, from); i <= to && i < view.size(); i++) setPickedItem(view.get(i), on);
    }

    /** 按列表顺序（新的在上），只包含当前显示里还在勾选中的行 */
    private List<Row> pickedRowsInShown() {
        List<Row> out = new ArrayList<>();
        if (picked.isEmpty()) return out;
        for (Row r : shown) if (picked.contains(r.raw)) out.add(r);
        return out;
    }

    private String pickSummary() {
        List<Row> rs = pickedRowsInShown();
        if (rs.isEmpty()) return "已选 0 行";
        Set<String> pkgs = new HashSet<>();
        for (Row r : rs) {
            String p = r.pkg();
            if (p != null && p.length() > 0) pkgs.add(p);
        }
        // 用时间列本身取首尾（shown 新的在上，首=最新 尾=最早），不依赖 epoch 列是否准确
        String a = rs.get(0).ts == null ? "" : rs.get(0).ts;
        String b = rs.get(rs.size() - 1).ts == null ? "" : rs.get(rs.size() - 1).ts;
        String tf = "";
        if (a.length() >= 19 && b.length() >= 19) {
            if (a.substring(0, 10).equals(b.substring(0, 10))) {
                tf = a.substring(11, 19) + "–" + b.substring(11, 19);
            } else {
                tf = a.substring(5, 10) + " " + a.substring(11, 16) + "–" + b.substring(5, 10) + " " + b.substring(11, 16);
            }
        }
        return "已选 " + rs.size() + " 行"
                + (pkgs.isEmpty() ? "" : " · " + pkgs.size() + " 包")
                + (tf.length() > 0 ? " · " + tf : "");
    }

    private void recountLoss() {
        lossN = 0;
        gapN = 0;
        String bootNow = all.isEmpty() ? "" : all.get(all.size() - 1).boot;
        for (Row r : all) {
            if (!"SYS".equals(r.cat)) continue;
            if (bootNow != null && bootNow.length() > 0 && !bootNow.equals(r.boot)) continue;
            if ("LOSS".equals(r.act)) lossN++;
            else if ("GAP".equals(r.act)) gapN++;
        }
    }

    private void showLossSheet() {
        List<Row> rows = new ArrayList<>();
        String bootNow = all.isEmpty() ? "" : all.get(all.size() - 1).boot;
        for (Row r : all) {
            if (!"SYS".equals(r.cat)) continue;
            if (bootNow != null && bootNow.length() > 0 && !bootNow.equals(r.boot)) continue;
            if ("LOSS".equals(r.act) || "GAP".equals(r.act)) rows.add(r);
        }
        if (rows.isEmpty()) { toast("本开机没有 LOSS / GAP 记录"); return; }
        showRows("丢失与断档", "本开机 LOSS ×" + lossN + " · GAP ×" + gapN + "（点一条看详情）", rows, RISK, null, null, -1);
    }

    /** 点「已选 … · 查看所选」：列出当前所有勾选中的行，点任意一条看详情 */
    private void showPicked() {
        final List<Row> rs = pickedRowsInShown();
        if (rs.isEmpty()) { toast("还没有勾选任何行"); return; }
        showRows("已选记录", "共 " + rs.size() + " 行 · 点开看详情", rs, ACCENT,
                new String[]{"复制所选", "清空勾选"}, new Runnable[]{
                        new Runnable() {
                            @Override public void run() { copyPicked(); }
                        },
                        new Runnable() {
                            @Override public void run() { clearAllPicked(); }
                        }
                }, 0);
    }

    private void copyPicked() {
        List<Row> rs = pickedRowsInShown();
        if (rs.isEmpty()) { toast("还没有勾选任何行"); return; }
        StringBuilder sb = new StringBuilder();
        for (Row r : rs) sb.append(r.raw).append('\n');
        copy(sb.toString());
    }

    /** 反选：在当前显示（过滤/搜索/折叠后）的行里，已勾的取消、没勾的勾上 */
    private void invertPicked() {
        if (shown.isEmpty()) { toast("当前没有可反选的行"); return; }
        // 先算好新集合再整体替换：若边遍历边 remove/add，同一 raw 的重复行会互相抵消
        Set<String> next = new HashSet<>();
        for (int i = 0; i < shown.size(); i++) {
            String k = shown.get(i).raw;
            if (!picked.contains(k)) next.add(k);
        }
        picked.clear();
        picked.addAll(next);
        pickAnchor = -1;
        pickMode = false;
        apply();
        toast("已反选：现在已选 " + pickedRowsInShown().size() + " 行");
    }

    private void ignorePicked() {
        List<Row> rs = pickedRowsInShown();
        if (rs.isEmpty()) { toast("还没有勾选任何行"); return; }
        int add = 0;
        for (Row r : rs) {
            String rule = (r.cat == null ? "" : r.cat) + "|" + (r.act == null ? "" : r.act) + "|" + (r.target == null ? "" : r.target);
            if (!ignoreRules.contains(rule)) { ignoreRules.add(rule); add++; }
        }
        saveIgnore();
        ignoreOn = true;
        sp.edit().putBoolean("ignore.on", true).apply();
        picked.clear();
        refreshIgnoreBtn();
        apply();
        toast("已加入忽略 " + add + " 条规则（只隐藏，日志不动）");
    }

    /** 左滑勾选的行卡片容器：手势在 MainActivity.dispatchTouchEvent 里统一识别，卡片只负责跟手与回弹 */
    static final class SwipeRow extends FrameLayout {
        int pos = -1;
        View cardView;
        TextView swipeHint;

        SwipeRow(Context c) {
            super(c);
        }

        void springBack() {
            View card = cardView != null ? cardView : getChildAt(0);
            if (card != null) {
                card.animate().translationX(0f).setDuration(180)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }
            if (swipeHint != null) swipeHint.animate().alpha(0f).setDuration(120).start();
        }
    }

    private SwipeRow swRow;
    private Row swTargetRow;
    private boolean swTracking, swConsumed;
    private float swDownX, swDownY;

    /** 在 Activity 层识别「列表行上的左滑」：不打扰 ListView 的单击/长按/链接，只有横向左滑时接管并取消原手势 */
    private boolean swipeTouch(MotionEvent ev) {
        int a = ev.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            swConsumed = false;
            swTracking = true;
            swRow = null;
            swTargetRow = null;
            swDownX = ev.getX();
            swDownY = ev.getY();
            return false;   // 交给原来的点击/链接/滚动流程
        }
        if (swConsumed && swRow != null) {
            if (a == MotionEvent.ACTION_MOVE) {
                float dx = ev.getX() - swDownX;
                float lim = dp(80);
                View card = swRow.cardView;
                if (card != null) {
                    float tx = Math.max(-lim, Math.min(lim, dx * 0.65f));
                    card.setTranslationX(tx);
                    if (swRow.swipeHint != null) {
                        if (tx > 0) swRow.swipeHint.setAlpha(Math.min(1f, tx / dp(56)));
                        else swRow.swipeHint.setAlpha(0f);
                    }
                }
                return true;
            }
            if (a == MotionEvent.ACTION_UP) {
                float dx = ev.getX() - swDownX;
                int pos = swRow.pos;
                Row target = swTargetRow;
                swRow.springBack();
                swConsumed = false;
                swRow = null;
                swTargetRow = null;
                if (dx <= -dp(56)) togglePickByPos(pos);
                else if (dx >= dp(64)) quickMarkRow(target);
                return true;
            }
            if (a == MotionEvent.ACTION_CANCEL) {
                swRow.springBack();
                swConsumed = false;
                swRow = null;
                return true;
            }
        }
        if (a == MotionEvent.ACTION_MOVE && swTracking && list != null
                && (sheetDlg == null || !sheetDlg.isShowing())) {
            float dx = ev.getX() - swDownX, dy = ev.getY() - swDownY;
            int slop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
            if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                SwipeRow hit = null;
                int[] loc = new int[2];
                float rawY = ev.getRawY();
                for (int i = 0; i < list.getChildCount(); i++) {
                    View ch = list.getChildAt(i);
                    if (!(ch instanceof SwipeRow)) continue;
                    ch.getLocationOnScreen(loc);
                    if (rawY >= loc[1] && rawY < loc[1] + ch.getHeight()) { hit = (SwipeRow) ch; break; }
                }
                if (hit != null) {
                    swRow = hit;
                    swTargetRow = rowAtPos(hit.pos);
                    swConsumed = true;
                    swTracking = false;
                    MotionEvent cancel = MotionEvent.obtain(ev);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);   // 原手势作废：点击/长按/包名链接都不会触发
                    cancel.recycle();
                    float d0 = ev.getX() - swDownX;
                    View card = hit.cardView;
                    if (hit.swipeHint != null) {
                        Row hr = swTargetRow;
                        boolean mk = hr != null && markedKeys.contains(hr.raw);
                        hit.swipeHint.setText(mk ? "取消" : "★");
                        hit.swipeHint.setTextSize(mk ? 12 : 20);
                        hit.swipeHint.setTextColor(mk ? DIM : ACCENT);
                        hit.swipeHint.setAlpha(0f);
                    }
                    if (card != null) {
                        float lim = dp(80);
                        float tx = Math.max(-lim, Math.min(lim, d0 * 0.65f));
                        card.setTranslationX(tx);
                        if (hit.swipeHint != null && tx > 0) {
                            hit.swipeHint.setAlpha(Math.min(1f, tx / dp(56)));
                        }
                    }
                    return true;
                }
            }
            if (Math.abs(dy) > slop) swTracking = false;   // 竖向滚动交还 ListView
        }
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) swTracking = false;
        return false;
    }

    /** 一键取消全部勾选：清空 selected、复位区间锚点/选择模式，并退出「只看所选」 */
    private void clearAllPicked() {
        picked.clear();
        pickAnchor = -1;
        pickMode = false;
        onlyPicked = false;
        apply();
    }

    /** 列表项锚点：普通行取 raw；折叠组取最旧一行的 raw（新日志只会从前面并入，不影响这个尾巴） */
    private static String itemAnchorRaw(Object o) {
        if (o instanceof Row) return ((Row) o).raw;
        if (o instanceof Fold) {
            List<Row> rs = ((Fold) o).rows;
            if (rs == null || rs.isEmpty()) return null;
            return rs.get(rs.size() - 1).raw;
        }
        return null;
    }

    private static boolean itemContainsRaw(Object o, String raw) {
        if (raw == null) return false;
        if (o instanceof Row) return raw.equals(((Row) o).raw);
        if (o instanceof Fold) {
            List<Row> rs = ((Fold) o).rows;
            if (rs != null) for (Row r : rs) if (raw.equals(r.raw)) return true;
        }
        return false;
    }

    private void apply() {
        if (!keepAnchor) {
            pickAnchor = -1; pickMode = false;
        }
        keepAnchor = false;
        String raw = search == null ? "" : search.getText().toString().trim();
        Q q = Q.parse(effQuery());
        shown.clear();
        ignoredN = 0;
        List<Row> cand = new ArrayList<>();
        if (watchOnly && watch.isEmpty()) watchOnly = false;
        if (onlyPicked && picked.isEmpty()) onlyPicked = false;
        for (int i = all.size() - 1; i >= 0; i--) {      // 新的在上
            Row r = all.get(i);
            if (replayOn && r.epoch > replayT) continue;   // 回放：只显示当前时刻之前的事件
            if (!"ALL".equals(cat)) {
                if ("RISK".equals(cat)) {
                    if (r.danger() == null) continue;
                } else if ("ERR".equals(cat)) {
                    if (!r.isErr()) continue;
                } else if ("PRC".equals(cat)) {
                    if (!isProcRow(r)) continue;      // 进程生死事件模块记在 EVT 下，这里并进「进程」
                } else if (!cat.equals(r.cat)) continue;
            }
            if (!q.match(r)) continue;
            if (watchOnly && !followed(r)) continue;
            if (ignoreOn && ignored(r)) {
                ignoredN++;
                continue;
            }
            cand.add(r);
        }

        // 勾选只保留还在当前过滤结果里的行：被过滤藏起来 / 滚出读取窗口的自动失效
        // pickN 按「行」计（与 pickSummary / 导出条数一致）；picked 用 raw 去重，重复行只算一个 key
        if (!picked.isEmpty()) {
            Set<String> liveKeys = new HashSet<>();
            for (Row r : cand) liveKeys.add(r.raw);
            picked.retainAll(liveKeys);
            if (picked.isEmpty()) {
                pickAnchor = -1;
                pickMode = false;
                if (onlyPicked) onlyPicked = false;   // 勾选清空 → 「只看所选」自动退出
            }
        }
        if (onlyPicked) {
            for (Row r : cand) if (picked.contains(r.raw)) shown.add(r);
        } else {
            shown.addAll(cand);
        }
        pickN = 0;
        for (Row r : shown) if (picked.contains(r.raw)) pickN++;
        if (picked.isEmpty()) { pickN = 0; pickAnchor = -1; pickMode = false; }
        recountLoss();
        if (pickBar != null) {
            if (pickN > 0) {
                pickBar.setVisibility(View.VISIBLE);
                pickInfo.setText(pickSummary() + " · 查看所选 ›");
            } else {
                pickBar.setVisibility(View.GONE);
            }
        }
        if (pickClearTop != null) pickClearTop.setVisibility(pickN > 0 ? View.VISIBLE : View.GONE);
        if (lossBanner != null) {
            if (lossN + gapN > 0) {
                lossBanner.setText("⚠ 本开机有数据丢失/断档：LOSS ×" + lossN + " · GAP ×" + gapN + "　查看 ›");
                lossBanner.setVisibility(View.VISIBLE);
            } else {
                lossBanner.setVisibility(View.GONE);
            }
        }

        // 刷新前记录当前阅读锚点：停在顶部时继续跟随最新；已经往下翻看旧记录时，
        // 按「屏幕上第一条记录的原始行」而不是行号恢复位置，新日志从上方加入才不会把画面顶跑。
        final int fp = list.getFirstVisiblePosition();
        View topChild = list.getChildAt(0);
        final int off = topChild == null ? 0 : topChild.getTop();
        final boolean wasAtTop = fp <= 0 && (topChild == null || off >= list.getPaddingTop() - 1);
        final String anchorRaw = (!wasAtTop && fp >= 0 && fp < view.size()) ? itemAnchorRaw(view.get(fp)) : null;

        // 折叠：只合并「连续出现」的同 类别+动作+目标，避免把不同时段的记录混在一起
        view.clear();
        if (!foldOn) {
            view.addAll(shown);
        } else {
            Fold cur = null;
            String key = null;
            for (Row r : shown) {
                String k = r.cat + "|" + r.act + "|" + r.target;
                if (cur != null && k.equals(key)) {
                    cur.rows.add(r);
                } else {
                    cur = new Fold();
                    cur.rows.add(r);
                    key = k;
                    view.add(cur);
                }
            }
            List<Object> flat = new ArrayList<>();
            for (Object o : view) {
                if (o instanceof Fold && ((Fold) o).n() == 1) flat.add(((Fold) o).top());
                else flat.add(o);
            }
            view.clear();
            view.addAll(flat);
        }
        int restorePos = -1;
        if (anchorRaw != null) {
            for (int i = 0; i < view.size(); i++) {
                if (itemContainsRaw(view.get(i), anchorRaw)) {
                    restorePos = i;
                    break;
                }
            }
        }
        adapter.notifyDataSetChanged();
        if (wasAtTop) {
            list.setSelection(0);                              // 停在顶部：继续跟随最新
        } else if (restorePos >= 0) {
            list.setSelectionFromTop(restorePos, off);         // 正在翻旧记录：钉住同一条原日志，画面不动
        } else {
            list.setSelection(0);                              // 原锚点已被过滤/移出窗口：回到顶部，避免随机乱跳
        }

        if (emptyView != null) {
            if (!shown.isEmpty()) {
                emptyView.setVisibility(View.GONE);
            } else {
                String hint;
                if (lastRaw == 0) {
                    hint = merged ? "全量文件为空\n先点「合并」生成一份" : "读不到日志\n确认模块在跑、并已给本应用 root";
                } else if ("KRN".equals(cat)) {
                    hint = "本开机周期没有内核异常\n（只记录 avc 拒绝、OOM、thermal、panic、watchdog 这类）";
                } else if ("FRM".equals(cat)) {
                    hint = "没有命中白名单的框架活动\n（启动进程、ANR、窗口、安装、权限拒绝才记录）";
                } else if ("EVT".equals(cat)) {
                    hint = "没有事件流记录\n（events 缓冲区为空，或采集器还没写入）";
                } else if (raw.length() > 0) {
                    hint = "没有匹配「" + search.getText().toString().trim() + "」的记录";
                } else {
                    hint = "这个分类还没有记录";
                }
                emptyView.setText(hint);
                emptyView.setVisibility(View.VISIBLE);
            }
        }

        String boot = all.isEmpty() ? "-" : all.get(all.size() - 1).boot;
        if (lastRaw == 0) {
            statusHead = "";
            status.setText(merged ? "全量文件为空，点「合并」生成一份" : "读不到日志：确认模块在跑、并已给本应用 root");
            return;
        }
        String src = fullMode ? "全库搜索" : (merged ? "全量(合并)" : "实时(Hook)");
        String foldInfo = foldOn ? (" · 折叠 " + view.size() + " 行") : "";
        String qInfo = "";
        if (scope > 0 && raw.length() > 0) qInfo += " · 模式 " + SCOPES[scope];
        if (tb1 != 0 || tb2 != 23) qInfo += String.format(Locale.US, " · %02d–%02d 点", tb1, tb2) + (tb1 > tb2 ? " 跨天" : "");
        String pickInfoTxt = pickN > 0 ? (" · 已选 " + pickN + " 行（只导所选）") : "";
        String lossInfo = (lossN + gapN) > 0 ? (" · ⚠ LOSS ×" + lossN + " · GAP ×" + gapN) : "";
        String modeInfo = (onlyPicked ? " · 只看所选" : "") + (watchOnly ? " · 只看关注" : "")
                + (replayOn ? (" · 回放 " + replayRate + "×") : "");
        statusHead = src + " · 读取 " + lastRaw + " 条 · 显示 " + shown.size()
                + " 条" + (ignoredN > 0 ? (" · 忽略 " + ignoredN) : "") + foldInfo + qInfo
                + pickInfoTxt + modeInfo + lossInfo + " · boot " + boot;
        tickStatus();
    }

    /** 自适应高度滚动区：内容少就短，超过上限才出现滚动 */
    private static class MaxScroll extends android.widget.ScrollView {
        private final int maxH;

        MaxScroll(android.content.Context c, int maxH) {
            super(c);
            this.maxH = maxH;
        }

        @Override
        protected void onMeasure(int w, int h) {
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
        }
    }

    private void detail(final Row r) {
        detail(r, null);
    }

    /** pid 0/- 表示该来源根本没有用户态进程（内核、网络连接表） */
    private String numLabel(String v) {
        if (v == null || v.length() == 0) return "—";
        if ("0".equals(v) || "-".equals(v) || "65535".equals(v)) return "—";
        return v;
    }

    private String uidLabel(Row r) {
        String uid = r.uid;
        if (uid == null || uid.length() == 0 || "-".equals(uid)) return "—";
        int u;
        try { u = Integer.parseInt(uid); } catch (Throwable t) { return uid; }
        if ("KRN".equals(r.cat)) return "—（内核态无 uid）";
        if (u <= 0) return uid + ("NET".equals(r.cat) ? "（未标注）" : "（root/内核）");
        if (u < 10000) return uid + "（系统 uid）";
        try {
            String[] ps = getPackageManager().getPackagesForUid(u);
            if (ps != null && ps.length > 0 && ps[0] != null && ps[0].length() > 0) {
                String name = ps[0];
                int max = 28;
                if (name.length() > max) name = name.substring(0, max) + "…";
                return uid + "（" + name + "）";
            }
        } catch (Throwable ignored) {
        }
        return uid;
    }

    private String procLabel(Row r) {
        String p = r.proc;
        boolean none = p == null || p.length() == 0 || "-".equals(p);
        if ("KRN".equals(r.cat)) return "内核（内核态，没有用户态进程）";
        if ("NET".equals(r.cat)) {
            if (none) return "网络栈（连接记录，无 pid）";
            if (p.startsWith("uid:")) return "网络栈（" + p + "，无 pid）";
            return p + "（连接记录，无 pid）";
        }
        if (!none) return p;
        if ("2636".equals(r.pid)) return "system_server";
        return "未记录（日志源未带进程，或该进程已退出）";
    }

    private void field(LinearLayout box, String label, String value, boolean mono) {
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(11);
        l.setTextColor(DIM);
        l.setPadding(0, dp(12), 0, dp(3));
        box.addView(l);

        TextView v = new TextView(this);
        v.setTextSize(13);
        v.setTextColor(TXT);
        v.setLineSpacing(dp(2), 1f);
        if (mono) {
            v.setTypeface(Typeface.MONOSPACE);
            // 细节里的包名也直接可点；不再开「整段可选」，避免抢走点击
            linkPkgs(v, value == null || value.length() == 0 ? "—" : value);
        } else {
            v.setText(value == null || value.length() == 0 ? "—" : value);
            v.setTextIsSelectable(true);
        }
        box.addView(v);
    }

    /** 包名字段：可点击的胶囊，点一下跳到系统「应用信息」页 */
    private void fieldPkg(LinearLayout box, String label, String value, String pkg) {
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(11);
        l.setTextColor(DIM);
        l.setPadding(0, dp(12), 0, dp(3));
        box.addView(l);
        box.addView(pkgChip(pkg, value));
    }

    /** 包名胶囊：波纹 + 按压回弹，外部跳转用 ↗ 提示 */
    private TextView pkgChip(String pkg, String label) {
        TextView v = new TextView(this);
        String show = label == null || label.length() == 0 ? pkg : label;
        v.setText(show + "  ↗");
        v.setTextSize(13);
        v.setTextColor(ACCENT);
        v.setTypeface(Typeface.MONOSPACE);
        v.setLineSpacing(dp(2), 1f);
        v.setPadding(dp(13), dp(9), dp(13), dp(9));
        v.setBackground(glassRipple(24, GlassSurfaceDrawable.TONAL, Motion.rippleColor(ACCENT)));
        Motion.press(v);
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAppInfo(pkg);
            }
        });
        return v;
    }

    /** 归纳当前记录里真实出现过的包名（对象/进程/细节里的 req= 等），用于把自由文本里的包名变成可点 */
    private void rebuildKnown() {
        try {
            Set<String> s = new HashSet<>();
            for (Row r : all) {
                String a = r.targetPkg();
                if (a != null) s.add(a);
                String b = r.procPkg();
                if (b != null) s.add(b);
                String c = r.detailPkg();
                if (c != null) s.add(c);
            }
            knownPkg.clear();
            knownPkg.addAll(s);
        } catch (Throwable ignored) {
        }
    }

    /** 把文本里确实是包名的片段套上 span：点击跳应用信息。不在已知包名集合里的一律不动，避免误判 */
    private CharSequence linkable(CharSequence text) {
        if (text == null) return "";
        SpannableString s = new SpannableString(text);
        try {
            Matcher m = PKG_RE.matcher(s);
            while (m.find()) {
                final String p = m.group();
                if (!knownPkg.contains(p)) continue;
                // 被截断/仍在延续的包名不当作包名：右边还有 .xxx 或字符、或者是省略号
                int st = m.start(), en = m.end();
                if (en < s.length()) {
                    char nc = s.charAt(en);
                    if (nc == '.' || nc == '…' || Character.isLetterOrDigit(nc)) continue;
                }
                if (st > 0 && s.charAt(st - 1) == '.') continue;
                s.setSpan(new ClickableSpan() {
                    @Override
                    public void onClick(View w) {
                        openAppInfo(p);
                    }

                    @Override
                    public void updateDrawState(android.text.TextPaint ds) {
                        ds.setColor(ACCENT);
                        ds.setUnderlineText(false);
                    }
                }, m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        } catch (Throwable ignored) {
        }
        return s;
    }

    /** 所有可点包名的 TextView 都打这个标记，触摸命中原生拦截 */
    private static final String LINK_TAG = "systrace.pkglinks";

    /**
     * 文本里所有已知包名都变成可点（列表行、面板正文通用）。
     * 触摸不走 View 自己的监听器（列表行会抢事件），统一在窗口层做命中测试：
     * 按在包名上就跳应用信息，按在别处完全不干预——行点击、按压回弹、滑动照旧。
     */
    private void linkPkgs(TextView tv, CharSequence text) {
        tv.setText(linkable(text));
        tv.setHighlightColor(0x00000000);
        tv.setTag(LINK_TAG);
    }

    /** 命中测试：只认包名文字本身的字形范围（不再整行宽度都算），fire 时跳应用信息 */
    private boolean hitPkg(TextView tv, float vx, float vy, boolean fire) {
        try {
            android.text.Layout lay = tv.getLayout();
            CharSequence t = tv.getText();
            if (lay == null || !(t instanceof Spanned)) return false;
            float x = vx - tv.getTotalPaddingLeft() + tv.getScrollX();
            float y = vy - tv.getTotalPaddingTop() + tv.getScrollY();
            if (y < 0 || y > lay.getHeight()) return false;
            Spanned sp2 = (Spanned) t;
            ClickableSpan[] cs = sp2.getSpans(0, t.length(), ClickableSpan.class);
            if (cs.length == 0) return false;
            android.graphics.Path path = new android.graphics.Path();
            android.graphics.RectF bb = new android.graphics.RectF();
            for (int i = 0; i < cs.length; i++) {
                int st = sp2.getSpanStart(cs[i]), en = sp2.getSpanEnd(cs[i]);
                if (st < 0 || en <= st) continue;
                path.reset();
                lay.getSelectionPath(st, en, path);
                if (path.isEmpty()) continue;
                path.computeBounds(bb, true);
                // 只给 2dp 容差：包名左右空白、行尾空白一律不算命中
                if (x >= bb.left - dp(3) && x <= bb.right + dp(3)
                        && y >= bb.top - dp(4) && y <= bb.bottom + dp(4)) {
                    if (fire) {
                        if (DBG) android.util.Log.d("SysTrace", "hit pkg " + st + "-" + en);
                        cs[i].onClick(tv);
                    }
                    return true;
                }
            }
            return false;
        } catch (Throwable e) {
            if (DBG) android.util.Log.d("SysTrace", "hit err " + e);
            return false;
        }
    }

    private static final boolean DBG = false;

    /** 找出手指下面那个可点包名的 TextView（只认可见、已显示、带标记的） */
    private TextView findLinkView(View root, float rx, float ry) {
        try {
            if (root == null || !root.isShown()) return null;
            if (root instanceof TextView && LINK_TAG.equals(root.getTag())) {
                int[] loc = new int[2];
                root.getLocationOnScreen(loc);
                if (rx >= loc[0] && rx <= loc[0] + root.getWidth()
                        && ry >= loc[1] && ry <= loc[1] + root.getHeight()) {
                    return (TextView) root;
                }
                return null;
            }
            if (root instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) root;
                for (int i = g.getChildCount() - 1; i >= 0; i--) {
                    TextView t = findLinkView(g.getChildAt(i), rx, ry);
                    if (t != null) return t;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private TextView linkTarget;
    private float linkDownX, linkDownY;
    private long linkDownAt;

    /**
     * 包名点击的统一拦截：
     * DOWN 只记下候选，不抢事件；手指没怎么移动、且 UP 落在包名上，才吃掉这次点击去跳转。
     */
    private boolean pkgTouch(MotionEvent ev, View root) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                linkDownX = ev.getRawX();
                linkDownY = ev.getRawY();
                linkDownAt = android.os.SystemClock.uptimeMillis();
                linkTarget = pkgTap ? findLinkView(root, linkDownX, linkDownY) : null;
                return false;
            case MotionEvent.ACTION_MOVE:
                if (linkTarget != null
                        && (Math.abs(ev.getRawX() - linkDownX) > dp(10)
                        || Math.abs(ev.getRawY() - linkDownY) > dp(10))) {
                    linkTarget = null;
                }
                return false;
            case MotionEvent.ACTION_UP: {
                final TextView t = linkTarget;
                linkTarget = null;
                if (t == null) return false;
                // 按住太久是在等长按菜单，不算点击，避免想开菜单却跳去设置
                if (android.os.SystemClock.uptimeMillis() - linkDownAt > 380) return false;
                int[] loc = new int[2];
                t.getLocationOnScreen(loc);
                return hitPkg(t, ev.getRawX() - loc[0], ev.getRawY() - loc[1], true);
            }
            case MotionEvent.ACTION_CANCEL:
                linkTarget = null;
                return false;
            default:
                return false;
        }
    }

    /** 吃掉点击后补一个 CANCEL，让原来的行/按钮把按压态收回去 */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (groupTouch(ev)) return true;
        if (swipeTouch(ev)) return true;
        if (pkgTouch(ev, getWindow().getDecorView())) {
            if (DBG) android.util.Log.d("SysTrace", "link consumed up");
            MotionEvent c = MotionEvent.obtain(ev);
            c.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(c);
            c.recycle();
            return true;
        }
        return super.dispatchTouchEvent(ev);
    }

    /** 走同一套包名点击逻辑的弹窗（弹窗有自己的 Window，得单独拦） */
    private final class LinkDialog extends android.app.Dialog {
        LinkDialog(Context c) {
            super(c);
        }

        LinkDialog(Context c, int theme) {
            super(c, theme);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            if (pkgTouch(ev, getWindow().getDecorView())) {
                MotionEvent cc = MotionEvent.obtain(ev);
                cc.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cc);
                cc.recycle();
                return true;
            }
            return super.dispatchTouchEvent(ev);
        }
    }

    /** 跳到系统「应用信息」页 */
    private void openAppInfo(String pkg) {
        if (pkg == null || pkg.length() == 0) return;
        try {
            Intent it = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            it.setData(Uri.parse("package:" + pkg));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
        } catch (Throwable t) {
            toast("打不开应用信息：" + pkg);
        }
    }

    /** 小号信息胶囊（pid / uid），点一下按它筛 */
    private TextView metaChip(String label, final Runnable act) {
        TextView v = new TextView(this);
        v.setText(label);
        v.setTextSize(11);
        v.setTextColor(ON_TONAL);
        v.setTypeface(Typeface.MONOSPACE);
        v.setPadding(dp(12), dp(7), dp(12), dp(7));
        v.setBackground(glassRipple(24, GlassSurfaceDrawable.TONAL, Motion.rippleColor(ACCENT)));
        Motion.press(v);
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View w) {
                act.run();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        v.setLayoutParams(lp);
        return v;
    }

    /** 只看这个 pid 的全部记录 */
    private void onlyPid(String pid) {
        List<Row> hits = new ArrayList<>();
        for (Row r : all) if (pid.equals(r.pid)) hits.add(r);
        final List<Row> rows = hits;
        showRows("只看 pid " + pid, rows.size() + " 条 · 当前窗口", rows, ACCENT,
                new String[]{"复制"}, new Runnable[]{
                        new Runnable() {
                            @Override
                            public void run() {
                                StringBuilder z = new StringBuilder();
                                for (Row r : rows) z.append(lineOf(r)).append('\n');
                                copy(z.toString());
                            }
                        }
                }, 0);
    }

    /** 只看这个 uid 的全部记录 */
    private void onlyUid(String uid) {
        List<Row> hits = new ArrayList<>();
        for (Row r : all) if (uid.equals(r.uid)) hits.add(r);
        final List<Row> rows = hits;
        showRows("只看 uid " + uid, rows.size() + " 条 · 当前窗口", rows, ACCENT,
                new String[]{"复制"}, new Runnable[]{
                        new Runnable() {
                            @Override
                            public void run() {
                                StringBuilder z = new StringBuilder();
                                for (Row r : rows) z.append(lineOf(r)).append('\n');
                                copy(z.toString());
                            }
                        }
                }, 0);
    }

    /** 长按快捷菜单：不进详情也能直接做事 */
    private void quickMenu(final Row r) {
        String p = r.targetPkg();
        if (p == null) p = r.detailPkg();
        if (p == null) p = r.procPkg();
        final String pkg = p;
        String[] life = lifeOf(r);
        int pidInt = -1;
        try { pidInt = Integer.parseInt(life != null ? life[0] : r.pid); } catch (Throwable ignored) { }
        final String pid = (pidInt > 0 && pidInt != 65535) ? String.valueOf(pidInt) : null;
        final String pidProc = life != null ? life[1] : r.proc;

        List<String> labels = new ArrayList<>();
        if (pkg != null) {
            labels.add("打开应用信息");
            labels.add("App 档案");
        }
        if (pid != null) {
            labels.add("只看 pid " + pid);
            labels.add("进程时间线");
        }
        if (pid != null) labels.add("勾选同 pid 全部");
        if (pkg != null) labels.add("勾选同包全部");
        labels.add("勾选同类别全部");
        final String wpEntry = pkg != null ? ("pkg:" + pkg) : watchKey(r);
        final String wpLabel = pkg != null ? ("包 " + pkg) : (r.cat + " · " + clip(r.target, 20));
        labels.add(watch.contains(wpEntry) ? "★ 取消关注" : "★ 关注（标星高亮）");
        labels.add("忽略这类");
        labels.add("前后 10 秒");
        labels.add("复制原始行");

        final String[] arr = labels.toArray(new String[0]);
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle(r.cat + " · " + clip(r.act, 28));
        b.setItems(arr, new android.content.DialogInterface.OnClickListener() {
            @Override
            public void onClick(android.content.DialogInterface d, int which) {
                String pick = arr[which];
                if ("打开应用信息".equals(pick)) openAppInfo(pkg);
                else if ("App 档案".equals(pick)) dossier(pkg);
                else if (pick != null && pick.startsWith("只看 pid ")) onlyPid(pid);
                else if ("进程时间线".equals(pick)) timeline(pid, pidProc);
                else if ("勾选同 pid 全部".equals(pick)) pickByCond(0, r);
                else if ("勾选同包全部".equals(pick)) pickByCond(1, r);
                else if ("勾选同类别全部".equals(pick)) pickByCond(2, r);
                else if (pick != null && pick.startsWith("★ ")) toggleWatch(wpEntry, wpLabel);
                else if ("忽略这类".equals(pick)) addIgnore(r);
                else if ("前后 10 秒".equals(pick)) context(r);
                else if ("复制原始行".equals(pick)) copy(r.raw);
                d.dismiss();
            }
        });
        AlertDialog ad = b.create();
        ad.show();
        applyGlassBlur(ad.getWindow(), 9);
    }

    /** 详情：底部面板（Material bottom sheet），自下而上滑入 */
    private void detail(final Row r, final View anchor) {
        // 流体云标记带 [ref=epoch]：直接定位并打开当时被标记的那条原始日志，
        // 这样详情里的 AI 解读 / 前后 10 秒 / 复制原始行都是针对真正的原事件
        if (r != null && "SYS".equals(r.cat) && "MARK".equals(r.act) && r.refEpoch > 0) {
            toast("正在定位标记的日志…");
            final long ep = r.refEpoch;
            final String cmd = "for f in " + LIVE + " " + MERGED + " " + MARKS + "; do [ -s \"$f\" ] || continue; "
                    + "r=$(awk -F'\\t' -v e=" + ep
                    + " '($2+0)==e && !($7==\"SYS\" && $8==\"MARK\") {print; exit}' \"$f\" 2>/dev/null); "
                    + "[ -n \"$r\" ] && { printf '%s' \"$r\"; break; }; done";
            runRootBg(cmd, new Done() {
                @Override public void done(String out) {
                    List<Row> hit = parse(out);
                    if (!hit.isEmpty()) detailActual(hit.get(0), anchor);
                    else {
                        toast("标记对应的原日志已不在了，显示标记详情");
                        detailActual(r, anchor);
                    }
                }
            });
            return;
        }
        detailActual(r, anchor);
    }

    /** 真正绘制详情面板（标记行会在 detail() 里先解析到它指向的原日志） */
    private void detailActual(final Row r, final View anchor) {
        if (sheetDlg != null && sheetDlg.isShowing()) {
            try {
                sheetDlg.dismiss();
            } catch (Throwable ignored) {
            }
        }
        final android.app.Dialog dlg = new LinkDialog(this, android.R.style.Theme_Translucent_NoTitleBar);
        final String markB64 = rawB64(r.raw);
        final boolean[] starOn = {false};
        final boolean[] starTouched = {false};
        final boolean[] starPendingOff = {false};
        Motion.DragSheet sheet = new Motion.DragSheet(this, dlg);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setClipChildren(false);
        sheet.setClipToPadding(false);

        // 卡片本体（圆角白底）；外层 sheet 顶部留一条透明带，让横条上方也能按住下拉
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(glassTop(30, GlassSurfaceDrawable.SHEET));
        card.setPadding(dp(20), dp(10), dp(20), dp(26));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);

        View grab = glassGrab();
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(42), dp(5));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        glp.topMargin = dp(6);
        glp.bottomMargin = dp(18);
        head.addView(grab, glp);

        TextView title = new TextView(this);
        title.setText(r.act);
        title.setTextSize(19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(COLOR.containsKey(r.cat) ? COLOR.get(r.cat) : TXT);
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView star = new TextView(this);
        star.setText("☆");
        star.setTextSize(24);
        star.setTextColor(DIM);
        star.setGravity(Gravity.CENTER);
        star.setContentDescription("标记这条日志");
        star.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                starTouched[0] = true;
                if (!starOn[0]) {
                    starOn[0] = true;
                    starPendingOff[0] = false;
                    star.setText("★");
                    star.setTextColor(ACCENT);
                    if (markB64.length() > 0) {
                        markOp("sh " + MODULE + "/bin/mark.sh add " + markB64, 8, new Done() {
                            @Override public void done(String out) {
                                if (out == null || !(out.contains("added") || out.contains("exists"))) {
                                    if (starOn[0]) {
                                        starOn[0] = false;
                                        star.setText("☆");
                                        star.setTextColor(DIM);
                                    }
                                    toast("标记失败：请检查 root");
                                } else {
                                    markedKeys.add(r.raw);
                                    if (adapter != null) adapter.notifyDataSetChanged();
                                }
                            }
                        });
                    }
                } else {
                    // 先只熄星，等退出详情页时才真正删除，给手误留一次点回来恢复的机会
                    starOn[0] = false;
                    starPendingOff[0] = true;
                    star.setText("☆");
                    star.setTextColor(DIM);
                    toast("已取消标记，离开详情后生效；再点星星可恢复");
                }
            }
        });
        titleRow.addView(star, new LinearLayout.LayoutParams(dp(48), dp(48)));
        head.addView(titleRow);
        if (markB64.length() > 0) {
            markOp("sh " + MODULE + "/bin/mark.sh has " + markB64, 4, new Done() {
                @Override public void done(String out) {
                    if (starTouched[0]) return;
                    boolean yes = out != null && out.toLowerCase(Locale.US).contains("yes");
                    starOn[0] = yes;
                    star.setText(yes ? "★" : "☆");
                    star.setTextColor(yes ? ACCENT : DIM);
                    if (yes) markedKeys.add(r.raw); else markedKeys.remove(r.raw);
                    if (adapter != null) adapter.notifyDataSetChanged();
                }
            });
        }

        TextView sub = new TextView(this);
        sub.setText(r.cat + " · " + r.ts);
        sub.setTextSize(11);
        sub.setTextColor(DIM);
        sub.setPadding(0, dp(4), 0, dp(10));
        head.addView(sub);
        card.addView(head);

        final String tp = r.targetPkg();
        final String dp = r.detailPkg();
        final String pp = r.procPkg();
        final String pkg = tp != null ? tp : (dp != null ? dp : pp);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        if (tp != null) fieldPkg(body, "对象", r.target, tp);
        else field(body, "对象", r.target, false);
        field(body, "细节", detailForDisplay(r), true);
        if (r.detail != null && r.detail.endsWith("…")) {
            TextView rawBtn = chipView("查看 raw 完整原文", false);
            rawBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Motion.sheetOut(dlg);
                    rawLookup(r);
                }
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(6);
            body.addView(rawBtn, rlp);
        }
        if (pp != null) fieldPkg(body, "进程", r.proc, pp);
        else field(body, "进程", procLabel(r), false);

        // pid / uid 也是可点的：点一下筛出同 pid / 同 uid 的全部记录
        String[] life = lifeOf(r);
        int pidInt = -1;
        try { pidInt = Integer.parseInt(life != null ? life[0] : r.pid); } catch (Throwable ignored) { }
        final String lifeProc = life != null ? life[1] : null;
        int uidInt = -1;
        try { uidInt = Integer.parseInt(r.uid); } catch (Throwable ignored) { }
        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.HORIZONTAL);
        meta.setPadding(0, dp(8), 0, 0);
        // AI 解读放第一个，避免被 pid/uid/时间线/关注 挤到横向滚动区外面
        meta.addView(metaChip("AI 解读", new Runnable() {
            @Override
            public void run() {
                dlg.dismiss();
                aiExplain(r);
            }
        }));
        if (pidInt > 0 && pidInt != 65535) {
            final String pv = String.valueOf(pidInt);
            meta.addView(metaChip("pid " + pv, new Runnable() {
                @Override
                public void run() {
                    dlg.dismiss();
                    onlyPid(pv);
                }
            }));
        }
        if (uidInt >= 0) {
            final String uv = String.valueOf(uidInt);
            meta.addView(metaChip("uid " + uidLabel(r), new Runnable() {
                @Override
                public void run() {
                    dlg.dismiss();
                    onlyUid(uv);
                }
            }));
        }
        if (pidInt > 0 && pidInt != 65535) {
            final String pv = String.valueOf(pidInt);
            meta.addView(metaChip("时间线", new Runnable() {
                @Override
                public void run() {
                    dlg.dismiss();
                    timeline(pv, lifeProc != null ? lifeProc : r.proc);
                }
            }));
        }
        String bcat = r.cat == null ? "" : r.cat;
        if ("ACT".equals(bcat) || "PRC".equals(bcat) || "WIN".equals(bcat) || "SVC".equals(bcat)
                || "EVT".equals(bcat) || "FRM".equals(bcat) || "JOB".equals(bcat) || "ALM".equals(bcat)) {
            meta.addView(metaChip("因果链", new Runnable() {
                @Override
                public void run() {
                    dlg.dismiss();
                    causalChain(r);
                }
            }));
        }
        final String dvEntry = pkg != null ? ("pkg:" + pkg) : watchKey(r);
        final String dvLabel = pkg != null ? ("包 " + pkg) : (bcat + " · " + clip(r.target, 20));
        meta.addView(metaChip(watch.contains(dvEntry) ? "已关注 ★" : "关注", new Runnable() {
            @Override
            public void run() {
                dlg.dismiss();
                toggleWatch(dvEntry, dvLabel);
            }
        }));
        meta.addView(metaChip("忽略这类", new Runnable() {
            @Override
            public void run() {
                dlg.dismiss();
                addIgnore(r);
            }
        }));
        if (meta.getChildCount() > 0) {
            HorizontalScrollView mh = new HorizontalScrollView(this);
            mh.setHorizontalScrollBarEnabled(false);
            mh.addView(meta);
            body.addView(mh);
        }
        field(body, "开机", r.boot, false);
        MaxScroll sc = new MaxScroll(this, (int) (getResources().getDisplayMetrics().heightPixels * 0.40f));
        sc.addView(body);
        card.addView(sc);
        sheet.setScroll(sc);

        LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.HORIZONTAL);
        acts.setPadding(0, dp(12), 0, dp(2));

        Button bCopy = action("复制原始行", true);
        bCopy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copy(r.raw);
                Motion.sheetOut(dlg);
            }
        });
        Button ctx = action("前后 10 秒");
        ctx.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                context(r);
            }
        });
        Button bPkg = null;
        if (pkg != null) {
            bPkg = action("看这个包");
            bPkg.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dlg.dismiss();
                    dossier(pkg);
                }
            });
        }
        // 三个动作排在同一行、等宽铺满；没有包名时自动变两个
        View[] rowBtns = bPkg != null ? new View[]{bPkg, ctx, bCopy} : new View[]{ctx, bCopy};
        for (int i = 0; i < rowBtns.length; i++) {
            Button b = (Button) rowBtns[i];
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = (i == rowBtns.length - 1) ? 0 : dp(8);
            b.setLayoutParams(lp);
            acts.addView(b);
        }
        card.addView(acts);

        final View scrim = new View(this);
        scrim.setBackgroundColor(0xFF0A1220);
        scrim.setAlpha(0f);
        scrim.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Motion.sheetOut(dlg);
            }
        });
        sheet.setScrim(scrim);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(24);
        sheet.addView(card, cardLp);

        FrameLayout pane = new FrameLayout(this);
        pane.addView(new DialogBackdropView(this, getWindow().getDecorView()), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pane.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams paneLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        paneLp.gravity = Gravity.BOTTOM;
        pane.addView(sheet, paneLp);

        dlg.setContentView(pane);
        android.view.Window w = dlg.getWindow();
        applyGlassWindow(w);
        dlg.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
            @Override
            public boolean onKey(android.content.DialogInterface di, int code, android.view.KeyEvent ev) {
                if (code == android.view.KeyEvent.KEYCODE_BACK
                        && ev.getAction() == android.view.KeyEvent.ACTION_UP) {
                    Motion.sheetOut(dlg);
                    return true;
                }
                return false;
            }
        });
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface di) {
                if (sheetDlg == dlg) sheetDlg = null;
                if (starPendingOff[0] && markB64.length() > 0) {
                    starPendingOff[0] = false;
                    markOp("sh " + MODULE + "/bin/mark.sh del " + markB64, 8, new Done() {
                        @Override public void done(String out) {
                            markedKeys.remove(r.raw);
                            if (adapter != null) adapter.notifyDataSetChanged();
                            toast("已取消该标记");
                        }
                    });
                }
            }
        });
        dlg.show();
        sheetDlg = dlg;
        if (w != null) w.getDecorView().setTag(sheet);
        Motion.sheetIn(dlg);
    }

    /** 通用底部面板：和详情同一套拖拽/点横条关闭的动效，供统计/差异/档案/上下文共用 */
    private void sheetShow(String title, String sub, int titleColor, View content,
                           String[] labels, Runnable[] runs, int primary) {
        sheetShow(title, sub, titleColor, content, labels, runs, primary, null, null);
    }

    private void sheetShow(String title, String sub, int titleColor, View content,
                           String[] labels, Runnable[] runs, int primary, final Runnable onDismiss) {
        sheetShow(title, sub, titleColor, content, labels, runs, primary, onDismiss, null);
    }

    private void sheetShow(String title, String sub, int titleColor, View content,
                           String[] labels, Runnable[] runs, int primary, final Runnable onDismiss,
                           String titleStats) {
        if (sheetDlg != null && sheetDlg.isShowing()) {
            try { sheetDlg.dismiss(); } catch (Throwable ignored) { }
        }
        final android.app.Dialog dlg = new LinkDialog(this);
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dlg.setCanceledOnTouchOutside(true);

        Motion.DragSheet sheet = new Motion.DragSheet(this, dlg);
        sheet.setClipChildren(false);
        sheet.setScroll(Motion.findScrollable(content));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(glassTop(30, GlassSurfaceDrawable.SHEET));
        card.setPadding(dp(20), dp(10), dp(20), dp(24));

        View grab = glassGrab();
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(42), dp(5));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        glp.topMargin = dp(6);
        glp.bottomMargin = dp(16);
        card.addView(grab, glp);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(19);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(titleColor);
        if (titleStats != null && titleStats.length() > 0) {
            LinearLayout titleRow = new LinearLayout(this);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            titleRow.addView(t, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView st = new TextView(this);
            st.setText(titleStats);
            st.setTextSize(11);
            st.setTextColor(DIM);
            st.setPadding(dp(6), 0, 0, 0);
            titleRow.addView(st, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(titleRow);
        } else {
            card.addView(t);
        }

        if (sub != null && sub.length() > 0) {
            TextView s2 = new TextView(this);
            s2.setText(sub);
            s2.setTextSize(11);
            s2.setTextColor(DIM);
            s2.setPadding(0, dp(4), 0, dp(10));
            card.addView(s2);
        }

        // 保留内容自带的 LayoutParams（ListView 固定高度）；否则 WRAP_CONTENT 会把底部按钮挤出屏幕
        if (content.getLayoutParams() != null) {
            card.addView(content);
        } else {
            card.addView(content, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        if (labels != null && labels.length > 0) {
            LinearLayout acts = new LinearLayout(this);
            acts.setOrientation(LinearLayout.HORIZONTAL);
            acts.setPadding(0, dp(12), 0, 0);
            for (int i = 0; i < labels.length; i++) {
                Button b = action(labels[i], primary == i);
                final int idx = i;
                b.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Motion.sheetOut(dlg);
                        final Runnable run = (runs != null && idx < runs.length) ? runs[idx] : null;
                        if (run != null) ui.postDelayed(run, 200);
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.rightMargin = (i == labels.length - 1) ? 0 : dp(8);
                b.setLayoutParams(lp);
                acts.addView(b);
            }
            card.addView(acts);
        }

        final View scrim = new View(this);
        scrim.setBackgroundColor(0xFF0A1220);
        scrim.setAlpha(0f);
        scrim.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Motion.sheetOut(dlg);
            }
        });
        sheet.setScrim(scrim);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(24);
        sheet.addView(card, cardLp);

        FrameLayout pane = new FrameLayout(this);
        pane.addView(new DialogBackdropView(this, getWindow().getDecorView()), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pane.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams paneLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        paneLp.gravity = Gravity.BOTTOM;
        pane.addView(sheet, paneLp);

        dlg.setContentView(pane);
        android.view.Window w = dlg.getWindow();
        applyGlassWindow(w);
        dlg.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
            @Override
            public boolean onKey(android.content.DialogInterface di, int code, android.view.KeyEvent ev) {
                if (code == android.view.KeyEvent.KEYCODE_BACK
                        && ev.getAction() == android.view.KeyEvent.ACTION_UP) {
                    Motion.sheetOut(dlg);
                    return true;
                }
                return false;
            }
        });
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface di) {
                if (sheetDlg == dlg) sheetDlg = null;
                if (onDismiss != null) onDismiss.run();
            }
        });
        dlg.show();
        sheetDlg = dlg;
        if (w != null) w.getDecorView().setTag(sheet);
        Motion.sheetIn(dlg);
    }

    // ---------------- 新增：App 档案 / 全库检索 / 统计 ----------------

    private static String clip(String s, int n) {
        if (s == null) return "";
        s = s.replace('\n', ' ');
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }

    private static String sq(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private String lineOf(Row r) {
        String t = r.ts != null && r.ts.length() >= 19 ? r.ts.substring(11, 19) : (r.ts == null ? "" : r.ts);
        StringBuilder z = new StringBuilder();
        z.append(t).append(' ').append(r.cat).append(' ').append(r.act).append(' ').append(clip(r.target, 40));
        if (r.detail != null && r.detail.length() > 0) z.append("  ").append(clip(r.detail, 70));
        return z.toString();
    }

    private TextView sectionLabel(String s) {
        return sectionLabel(s, true);
    }

    private TextView sectionLabel(String s, boolean topPad) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(11);
        t.setTextColor(DIM);
        t.setPadding(dp(2), dp(topPad ? 10 : 6), dp(2), dp(4));
        return t;
    }

    /** 一行可点的「名称 + 右侧数量」 */
    private View linkRow(String name, String right, int color, final Runnable act) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(13), dp(10), dp(13), dp(10));
        row.setBackground(glassRipple(18, GlassSurfaceDrawable.SUBTLE, Motion.rippleColor(TXT)));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(3);
        rlp.bottomMargin = dp(3);
        row.setLayoutParams(rlp);

        TextView l = new TextView(this);
        l.setText(name);
        l.setTextSize(13);
        l.setTypeface(Typeface.DEFAULT_BOLD);
        l.setTextColor(color);
        row.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView rr = new TextView(this);
        rr.setText(right);
        rr.setTextSize(12);
        rr.setTextColor(DIM);
        row.addView(rr);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Motion.press(v);
                act.run();
            }
        });
        return row;
    }

    private void scheduleSearch() {
        ui.removeCallbacks(searchApply);
        ui.postDelayed(searchApply, 200);
    }

    private String tbText() {
        if (tb1 == 0 && tb2 == 23) return "时间范围：全天（拖两端圆点改范围，可以跨过 23 点）";
        if (tb1 > tb2) return String.format(Locale.US, "时间范围：%02d:00 – 次日 %02d:59（跨天）", tb1, tb2);
        return String.format(Locale.US, "时间范围：%02d:00 – %02d:59", tb1, tb2);
    }

    private void paintModes() {
        if (modesRow == null) return;
        modesRow.removeAllViews();
        for (int i = 0; i < SCOPES.length; i++) {
            final int idx = i;
            TextView t = chipView(SCOPES[i], scope == i);
            t.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    scope = idx;
                    sp.edit().putInt("q.scope", idx).apply();
                    if (scopeBtn != null) scopeBtn.setText(SCOPES[idx] + " ▾");
                    paintModes();
                    updateSearchBall();
                    scheduleSearch();
                }
            });
            modesRow.addView(t);
        }
    }

    /** 面板展开/收起：高度做一次真正的过渡，不是直接跳出来 */
    private void toggleSearchPanel(final boolean open) {
        if (searchPanel == null) return;
        if (open == (searchPanel.getVisibility() == View.VISIBLE)) return;
        int w = getResources().getDisplayMetrics().widthPixels - dp(28);
        searchPanel.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        final int full = searchPanel.getMeasuredHeight();
        final ViewGroup.LayoutParams lp = searchPanel.getLayoutParams();
        if (open) {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(searchPanel.getWindowToken(), 0);
            searchPanel.setVisibility(View.VISIBLE);
            lp.height = 0;
            searchPanel.setLayoutParams(lp);
        }
        if (searchPanelAnim != null) { searchPanelAnim.cancel(); searchPanelAnim = null; }
        ValueAnimator va = ValueAnimator.ofInt(open ? 0 : searchPanel.getHeight(), open ? full : 0);
        va.setDuration(240);
        va.setInterpolator(new DecelerateInterpolator(1.6f));
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                lp.height = (Integer) a.getAnimatedValue();
                searchPanel.setLayoutParams(lp);
            }
        });
        va.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator a) {
                lp.height = open ? ViewGroup.LayoutParams.WRAP_CONTENT : 0;
                searchPanel.setLayoutParams(lp);
                if (!open) searchPanel.setVisibility(View.GONE);
            }
        });
        searchPanelAnim = va;
        va.start();
    }

    /** 搜索框收起/展开：从分类胶囊右侧的小球高度动画放出来，像套娃一样可再展开「关键字」面板 */
    private void setSearchBoxOpen(final boolean open, boolean animate) {
        if (searchBox == null) return;
        if (open == searchBoxOpen) return;
        searchBoxOpen = open;
        if (searchBall != null) searchBall.setExpanded(open);
        if (searchBoxAnim != null) { searchBoxAnim.cancel(); searchBoxAnim = null; }
        final ViewGroup.LayoutParams lp = searchBox.getLayoutParams();
        if (!open) {
            collapseSearchPanelInstant();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(searchBox.getWindowToken(), 0);
            if (search != null) search.clearFocus();
        }
        if (!animate) {
            lp.height = open ? ViewGroup.LayoutParams.WRAP_CONTENT : 0;
            searchBox.setLayoutParams(lp);
            searchBox.setVisibility(open ? View.VISIBLE : View.GONE);
            if (open) focusSearchAndShowIme();
            updateSearchBall();
            return;
        }
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int w = screenW - dp(28);
        searchBox.setVisibility(View.VISIBLE);
        searchBox.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int full = searchBox.getMeasuredHeight();
        int startH = open ? 0 : Math.max(0, searchBox.getHeight());
        lp.height = startH;
        searchBox.setLayoutParams(lp);
        ValueAnimator va = ValueAnimator.ofInt(startH, open ? full : 0);
        va.setDuration(240);
        va.setInterpolator(new DecelerateInterpolator(1.6f));
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                lp.height = (Integer) a.getAnimatedValue();
                searchBox.setLayoutParams(lp);
            }
        });
        va.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                lp.height = open ? ViewGroup.LayoutParams.WRAP_CONTENT : 0;
                searchBox.setLayoutParams(lp);
                if (!open) searchBox.setVisibility(View.GONE);
                else focusSearchAndShowIme();
                updateSearchBall();
            }
        });
        searchBoxAnim = va;
        va.start();
        updateSearchBall();
    }

    private void collapseSearchPanelInstant() {
        if (searchPanel == null) return;
        if (searchPanelAnim != null) { searchPanelAnim.cancel(); searchPanelAnim = null; }
        ViewGroup.LayoutParams plp = searchPanel.getLayoutParams();
        plp.height = 0;
        searchPanel.setLayoutParams(plp);
        searchPanel.setVisibility(View.GONE);
    }

    private void focusSearchAndShowIme() {
        if (search == null) return;
        search.requestFocus();
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (!searchBoxOpen || search == null) return;
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT);
            }
        }, 120);
    }

    private void updateSearchBall() {
        if (searchBall == null) return;
        boolean active = search != null && search.getText() != null && search.getText().length() > 0;
        if (scope != 0) active = true;
        if (exclEt != null && exclEt.getText() != null && exclEt.getText().length() > 0) active = true;
        if (tb1 != 0 || tb2 != 23) active = true;
        searchBall.setFilterActive(active);
    }

    /** 界面上的模式 / 时间条 / 排除词 → 拼成 Q 认识的查询串，语法照样能用 */
    private String effQuery() {
        String t = search == null ? "" : search.getText().toString().trim();
        StringBuilder sb = new StringBuilder(t);
        if (scope > 0 && t.length() > 0) {
            boolean has = t.contains("pkg:") || t.contains("cat:") || t.contains("cats:")
                    || t.contains("pid:") || t.contains("uid:");
            if (!has) {
                String[] tk = t.split("\\s+");
                StringBuilder rest = new StringBuilder();
                for (int i = 1; i < tk.length; i++) rest.append(' ').append(tk[i]);
                String pre = scope == 1 ? "pkg:" : scope == 2 ? "cat:" : scope == 3 ? "pid:" : "uid:";
                sb = new StringBuilder(pre + tk[0] + rest);
            }
        }
        String ex = exclEt == null ? "" : exclEt.getText().toString().trim();
        if (ex.length() > 0) {
            for (String w : ex.split("\\s+")) if (w.length() > 0) sb.append(" -").append(w);
        }
        if (tb1 != 0 || tb2 != 23) sb.append(" @").append(tb1).append('-').append(tb2);
        return sb.toString();
    }

    /** 一条记录：时间 + 分类 + 动作 + 对象 / 细节，点开详情 */
    private View recordRow(final Row r) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(13), dp(10), dp(13), dp(10));
        box.setBackground(glassRipple(18, GlassSurfaceDrawable.SUBTLE, Motion.rippleColor(TXT)));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(3);
        rlp.bottomMargin = dp(3);
        box.setLayoutParams(rlp);

        String t = r.ts != null && r.ts.length() >= 19 ? r.ts.substring(11, 19) : (r.ts == null ? "" : r.ts);
        TextView l1 = new TextView(this);
        linkPkgs(l1, t + "  " + r.cat + " " + r.act + " " + clip(r.target, 34));
        l1.setTextSize(12);
        l1.setTextColor(TXT);
        l1.setMaxLines(1);
        l1.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(l1);

        if (r.detail != null && r.detail.length() > 0) {
            TextView l2 = new TextView(this);
            linkPkgs(l2, clip(detailForDisplay(r), 110));
            l2.setTextSize(10);
            l2.setTextColor(DIM);
            l2.setMaxLines(2);
            l2.setEllipsize(TextUtils.TruncateAt.END);
            l2.setPadding(0, dp(2), 0, 0);
            box.addView(l2);
        }

        box.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                detail(r);
            }
        });
        return box;
    }

    /** 通用列表面板：一组行，点开详情 */
    private void showRows(String title, String sub, final List<Row> rows, int color,
                          String[] labels, Runnable[] runs, int primary) {
        BaseAdapter ad = new BaseAdapter() {
            @Override
            public int getCount() { return rows.size(); }
            @Override
            public Object getItem(int i) { return rows.get(i); }
            @Override
            public long getItemId(int i) { return i; }
            @Override
            public View getView(int i, View cv, ViewGroup parent) {
                LinearLayout box;
                TextView l1, l2;
                if (cv == null) {
                    box = new LinearLayout(MainActivity.this);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setPadding(dp(14), dp(9), dp(14), dp(9));
                    box.setBackground(MainActivity.this.glass(16, GlassSurfaceDrawable.SUBTLE));
                    l1 = new TextView(MainActivity.this);
                    l1.setTextSize(11);
                    l1.setTextColor(TXT);
                    l1.setMaxLines(1);
                    l1.setEllipsize(TextUtils.TruncateAt.END);
                    box.addView(l1);
                    l2 = new TextView(MainActivity.this);
                    l2.setTextSize(10);
                    l2.setTextColor(DIM);
                    l2.setMaxLines(2);
                    l2.setEllipsize(TextUtils.TruncateAt.END);
                    l2.setPadding(0, dp(2), 0, 0);
                    box.addView(l2);
                    box.setTag(new TextView[]{l1, l2});
                } else {
                    box = (LinearLayout) cv;
                    TextView[] pair = (TextView[]) box.getTag();
                    l1 = pair[0];
                    l2 = pair[1];
                }
                Row r = rows.get(i);
                String t = r.ts != null && r.ts.length() >= 19 ? r.ts.substring(11, 19) : (r.ts == null ? "" : r.ts);
                linkPkgs(l1, t + "  " + r.cat + " " + r.act + " " + clip(r.target, 36));
                linkPkgs(l2, clip(r.detail, 120));
                return box;
            }
        };
        ListView lv = new ListView(this);
        lv.setDivider(null);
        lv.setDividerHeight(0);
        lv.setAdapter(ad);
        lv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                listHeight(rows.size())));
        lv.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < rows.size()) detail(rows.get(position));
            }
        });
        final String listTitle = title;
        String[] lbs = labels;
        Runnable[] rns = runs;
        int pri = primary;
        if (rows != null && !rows.isEmpty()) {
            int n = lbs == null ? 0 : lbs.length;
            lbs = new String[n + 1];
            rns = new Runnable[n + 1];
            if (labels != null) System.arraycopy(labels, 0, lbs, 0, n);
            if (runs != null) System.arraycopy(runs, 0, rns, 0, Math.min(n, runs.length));
            lbs[n] = "AI 解读";
            rns[n] = new Runnable() {
                @Override public void run() {
                    aiAnalyzeRows(listTitle + " · 列表", rows);
                }
            };
            if (pri < 0) pri = n;
        }
        sheetShow(title, sub, color, lv, lbs, rns, pri);
    }

    /** 一个包在「当前窗口」里的全部行为：分类统计 + 最近 40 条 */
    private void dossier(final String pkg) {
        final String low = pkg.toLowerCase(Locale.US);
        List<Row> hit = new ArrayList<>();
        final Map<String, Integer> cats = new HashMap<>();
        for (int i = all.size() - 1; i >= 0; i--) {
            Row r = all.get(i);
            boolean m = pkg.equalsIgnoreCase(r.pkg())
                    || (r.target != null && r.target.toLowerCase(Locale.US).contains(low))
                    || (r.detail != null && r.detail.toLowerCase(Locale.US).contains(low))
                    || (r.proc != null && r.proc.toLowerCase(Locale.US).contains(low));
            if (!m) continue;
            hit.add(r);
            Integer c = cats.get(r.cat);
            cats.put(r.cat, c == null ? 1 : c + 1);
        }
        final StringBuilder sb = new StringBuilder();
        sb.append("包名：").append(pkg).append('\n');
        sb.append("当前窗口命中：").append(hit.size()).append(" 条\n\n分类：\n");
        List<Map.Entry<String, Integer>> es = new ArrayList<>(cats.entrySet());
        Collections.sort(es, new Comparator<Map.Entry<String, Integer>>() {
            @Override
            public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                return b.getValue() - a.getValue();
            }
        });
        for (Map.Entry<String, Integer> e : es) {
            sb.append("  ").append(e.getKey()).append("  ").append(e.getValue()).append('\n');
        }
        sb.append("\n最近记录：\n");
        final List<Row> hits = new ArrayList<>(hit);
        Collections.reverse(hits);
        int n = limOther <= 0 ? hits.size() : Math.min(hits.size(), limOther);
        for (int i = hits.size() - n; i < hits.size(); i++) {
            Row r = hits.get(i);
            sb.append(lineOf(r)).append('\n');
        }
        if (hit.isEmpty()) sb.append("（当前窗口里没有它的记录，试试切到全量或全库检索）\n");

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        TextView head = new TextView(this);
        head.setText("包名：" + pkg + "\n当前窗口命中：" + hit.size() + " 条");
        head.setTextSize(11);
        head.setTextColor(DIM);
        head.setLineSpacing(dp(2), 1f);
        head.setPadding(dp(2), dp(4), dp(2), dp(12));
        box.addView(head);

        box.addView(pkgChip(pkg, "包名：" + pkg));

        box.addView(sectionLabel("分类 · 点一下看这一类"));

        for (final Map.Entry<String, Integer> e : es) {
            final int cc = COLOR.containsKey(e.getKey()) ? COLOR.get(e.getKey()) : TXT;
            box.addView(linkRow(e.getKey(), e.getValue() + " 条", cc, new Runnable() {
                @Override
                public void run() {
                    List<Row> sub = new ArrayList<>();
                    for (Row r : hits) if (r.cat.equals(e.getKey())) sub.add(r);
                    showRows(e.getKey() + " · " + pkg, sub.size() + " 条 · 当前窗口", sub, cc,
                            new String[]{"复制"}, new Runnable[]{
                                    new Runnable() {
                                        @Override
                                        public void run() {
                                            StringBuilder z = new StringBuilder();
                                            for (Row r : sub) z.append(lineOf(r)).append('\n');
                                            copy(z.toString());
                                        }
                                    }
                            }, 0);
                }
            }));
        }

        box.addView(sectionLabel("最近记录 · 点开看详情"));

        for (int i = hits.size() - n; i < hits.size(); i++) {
            final Row r = hits.get(i);
            box.addView(recordRow(r));
        }

        if (hit.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("当前窗口里没有它的记录，试试切到全量或全库检索");
            none.setTextSize(12);
            none.setTextColor(DIM);
            none.setPadding(dp(14), dp(10), dp(14), dp(16));
            box.addView(none);
        }

        MaxScroll sc = new MaxScroll(this, (int) (getResources().getDisplayMetrics().heightPixels * 0.50f));
        sc.addView(box);

        final String pkgF = pkg;
        final String dossierSummary = sb.toString();
        sheetShow("App 档案", pkg, ACCENT, sc,
                new String[]{"复制", "只看它", "AI 解读"}, new Runnable[]{
                        new Runnable() {
                            @Override
                            public void run() {
                                copy(dossierSummary);
                            }
                        },
                        new Runnable() {
                            @Override
                            public void run() {
                                final StringBuilder z = new StringBuilder();
                                for (Row r : hits) z.append(lineOf(r)).append('\n');
                                showRows("只看它 · " + pkgF, hits.size() + " 条 · 当前窗口", hits, ACCENT,
                                        new String[]{"复制"}, new Runnable[]{
                                                new Runnable() {
                                                    @Override
                                                    public void run() { copy(z.toString()); }
                                                }
                                        }, 0);
                            }
                        },
                        new Runnable() {
                            @Override
                            public void run() {
                                aiAnalyze("App 档案 · " + pkgF, dossierSummary);
                            }
                        }
                }, 1);
    }

    private int lastLimit = 0;

    private static String rawB64(String raw) {
        if (raw == null) return "";
        try {
            return android.util.Base64.encodeToString(raw.getBytes("UTF-8"), android.util.Base64.NO_WRAP);
        } catch (Throwable t) {
            return "";
        }
    }

    private Row rowAtPos(int pos) {
        if (pos < 0 || pos >= view.size()) return null;
        Object o = view.get(pos);
        if (o instanceof Fold) return ((Fold) o).top();
        return o instanceof Row ? (Row) o : null;
    }

    /** 从 marks.tsv 底账同步「已标记」集合，用来在列表显示 ★，以及避免重复标记 */
    private void refreshMarkedKeys() {
        runRootBg("sh " + MODULE + "/bin/marks.sh 2>/dev/null", 20, new Done() {
            @Override public void done(String out) {
                if (out == null || (out.length() == 0 && !rootReady)) return;
                Set<String> ns = new HashSet<>();
                for (String line : out.split("\n")) {
                    if (line.length() > 0) ns.add(line);
                }
                markedKeys.clear();
                markedKeys.addAll(ns);
                if (adapter != null) adapter.notifyDataSetChanged();
            }
        });
    }

    /** 右滑快捷标记/取消：未标记→标记；已标记→再右滑一次直接取消，不用进详情页 */
    private void quickMarkRow(final Row target) {
        final Row r = target;
        if (r == null || r.raw == null || r.raw.length() == 0) return;
        if ("SYS".equals(r.cat) && "MARK".equals(r.act)) {
            toast("这是标记记录本身");
            return;
        }
        final String b64 = rawB64(r.raw);
        if (b64.length() == 0) return;
        if (markedKeys.contains(r.raw)) {
            markOp("sh " + MODULE + "/bin/mark.sh del " + b64, 8, new Done() {
                @Override public void done(String out) {
                    boolean ok = out != null && out.contains("removed");
                    if (!ok) {
                        toast("取消标记失败：请检查 root");
                        return;
                    }
                    markedKeys.remove(r.raw);
                    if (adapter != null) adapter.notifyDataSetChanged();
                    toast("已取消标记");
                }
            });
            return;
        }
        markOp("sh " + MODULE + "/bin/mark.sh add " + b64, 8, new Done() {
            @Override public void done(String out) {
                boolean ok = out != null && (out.contains("added") || out.contains("exists"));
                if (!ok) {
                    toast("标记失败：请检查 root");
                    return;
                }
                boolean existed = out.contains("exists");
                markedKeys.add(r.raw);
                if (adapter != null) adapter.notifyDataSetChanged();
                toast(existed ? "已标记过 · 可在「我的标记」查看" : "已标记 · 可在「我的标记」查看");
            }
        });
    }

    /** 我的标记专用面板：左滑选择（支持区间选择）、右上角「取消标记」直接删、AI 解读只读所选 */
    private void showMarksManage(final List<Row> initial) {
        if (sheetDlg != null && sheetDlg.isShowing()) {
            try { sheetDlg.dismiss(); } catch (Throwable ignored) { }
        }
        final List<Row> marks = new ArrayList<>(initial);
        final android.app.Dialog dlg = new LinkDialog(this);
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dlg.setCanceledOnTouchOutside(true);
        Motion.DragSheet sheet = new Motion.DragSheet(this, dlg);
        sheet.setClipChildren(false);
        sheet.setClipToPadding(false);

        final Set<String> sel = new HashSet<>();
        final int[] anchor = {-1};
        final boolean[] pickMode = {false};

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(glassTop(30, GlassSurfaceDrawable.SHEET));
        card.setPadding(dp(20), dp(10), dp(20), dp(24));

        View grab = glassGrab();
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(42), dp(5));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        glp.topMargin = dp(6);
        glp.bottomMargin = dp(12);
        card.addView(grab, glp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("我的标记");
        title.setTextSize(19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ACCENT);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView cancelBtn = new TextView(this);
        cancelBtn.setText("取消标记");
        cancelBtn.setTextSize(12);
        cancelBtn.setGravity(Gravity.CENTER);
        cancelBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        cancelBtn.setBackground(glassRipple(22, GlassSurfaceDrawable.DANGER, Motion.rippleColor(RISK)));
        Motion.press(cancelBtn);
        cancelBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.rightMargin = dp(6);
        head.addView(cancelBtn, clp);
        final TextView clearBtn = new TextView(this);
        clearBtn.setText("✕");
        clearBtn.setTextSize(13);
        clearBtn.setGravity(Gravity.CENTER);
        clearBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
        clearBtn.setTextColor(DIM);
        clearBtn.setBackground(glassRipple(22, GlassSurfaceDrawable.GLASS, Motion.rippleColor(DIM)));
        Motion.press(clearBtn);
        clearBtn.setVisibility(View.GONE);
        head.addView(clearBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(head);

        final TextView sub = new TextView(this);
        sub.setTextSize(11);
        sub.setTextColor(DIM);
        sub.setPadding(0, dp(4), 0, dp(8));
        card.addView(sub);

        final BaseAdapter ad = new BaseAdapter() {
            @Override public int getCount() { return marks.size(); }
            @Override public Object getItem(int i) { return marks.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View cv, ViewGroup parent) {
                FrameLayout wrap;
                LinearLayout box;
                TextView l1, l2;
                if (cv == null) {
                    wrap = new FrameLayout(MainActivity.this);
                    box = new LinearLayout(MainActivity.this);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setPadding(dp(12), dp(8), dp(12), dp(8));
                    FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    blp.setMargins(0, dp(2), 0, dp(2));
                    box.setLayoutParams(blp);
                    l1 = new TextView(MainActivity.this);
                    l1.setTextSize(11);
                    l1.setTextColor(TXT);
                    l1.setMaxLines(1);
                    l1.setEllipsize(TextUtils.TruncateAt.END);
                    box.addView(l1);
                    l2 = new TextView(MainActivity.this);
                    l2.setTextSize(10);
                    l2.setTextColor(DIM);
                    l2.setMaxLines(2);
                    l2.setEllipsize(TextUtils.TruncateAt.END);
                    l2.setPadding(0, dp(2), 0, 0);
                    box.addView(l2);
                    wrap.addView(box);
                    wrap.setTag(new Object[]{box, l1, l2});
                } else {
                    wrap = (FrameLayout) cv;
                    Object[] tag = (Object[]) wrap.getTag();
                    box = (LinearLayout) tag[0];
                    l1 = (TextView) tag[1];
                    l2 = (TextView) tag[2];
                }
                Row r = marks.get(i);
                boolean on = sel.contains(r.raw);
                wrap.setTranslationX(0f);
                box.setBackground(on ? rowGlassMarkSel : rowGlass);
                String t = r.ts != null && r.ts.length() >= 19 ? r.ts.substring(11, 19) : (r.ts == null ? "" : r.ts);
                linkPkgs(l1, t + "  " + r.cat + " " + r.act + " " + clip(r.target, 36));
                linkPkgs(l2, clip(r.detail, 120));
                return wrap;
            }
        };

        final ListView lv = new ListView(this);
        lv.setDivider(null);
        lv.setDividerHeight(0);
        lv.setCacheColorHint(0);
        lv.setAdapter(ad);
        lv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, listHeight(marks.size())));
        sheet.setScroll(lv);

        final Runnable updateUi = new Runnable() {
            @Override public void run() {
                int n = sel.size();
                boolean picking = n > 0;
                cancelBtn.setVisibility(picking ? View.VISIBLE : View.GONE);
                clearBtn.setVisibility(picking ? View.VISIBLE : View.GONE);
                cancelBtn.setTextColor(RISK);
                cancelBtn.setEnabled(true);
                sub.setText("共 " + marks.size() + " 条 · " + (picking
                        ? "已选 " + n + " 条 · 再左滑可切换，右上角直接取消标记或点 ✕ 退出多选"
                        : "已长期保存 · 左滑选择"));
                ad.notifyDataSetChanged();
            }
        };
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sel.clear();
                anchor[0] = -1;
                pickMode[0] = false;
                updateUi.run();
            }
        });

        final boolean[] suppressClick = {false};
        final float[] downX = {0f}, downY = {0f};
        final boolean[] tracking = {false}, consumed = {false};
        final View[] touchChild = {null};
        final int[] touchPos = {-1};

        lv.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override public void onItemClick(android.widget.AdapterView<?> parent, View v, int position, long id) {
                if (suppressClick[0]) { suppressClick[0] = false; return; }
                if (position >= 0 && position < marks.size()) detail(marks.get(position));
            }
        });
        final class MarksPick {
            void toggle(int pos) {
                if (pos < 0 || pos >= marks.size()) return;
                Row r = marks.get(pos);
                boolean was = sel.contains(r.raw);
                if (anchor[0] >= 0 && anchor[0] < marks.size() && anchor[0] != pos && was != pickMode[0]) {
                    int a = Math.min(anchor[0], pos), b = Math.max(anchor[0], pos);
                    for (int i = a; i <= b; i++) {
                        if (pickMode[0]) sel.add(marks.get(i).raw); else sel.remove(marks.get(i).raw);
                    }
                } else {
                    if (was) sel.remove(r.raw); else sel.add(r.raw);
                    pickMode[0] = !was;
                }
                anchor[0] = pos;
            }
        }
        final MarksPick pickState = new MarksPick();

        lv.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent ev) {
                int act = ev.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) {
                    downX[0] = ev.getX(); downY[0] = ev.getY();
                    tracking[0] = true; consumed[0] = false;
                    touchChild[0] = null; touchPos[0] = -1;
                    return false;
                }
                if (consumed[0] && touchChild[0] != null) {
                    if (act == MotionEvent.ACTION_MOVE) {
                        float dx = ev.getX() - downX[0];
                        float tx = Math.max(-dp(70), Math.min(0f, dx * 0.65f));
                        touchChild[0].setTranslationX(tx);
                        return true;
                    }
                    if (act == MotionEvent.ACTION_UP) {
                        float dx = ev.getX() - downX[0];
                        View ch = touchChild[0];
                        int p = touchPos[0];
                        consumed[0] = false; touchChild[0] = null; touchPos[0] = -1;
                        ch.animate().translationX(0f).setDuration(140).start();
                        if (dx <= -dp(48)) {
                            suppressClick[0] = true;
                            ui.postDelayed(new Runnable() { @Override public void run() { suppressClick[0] = false; } }, 260);
                            pickState.toggle(p);
                            updateUi.run();
                        }
                        return true;
                    }
                    if (act == MotionEvent.ACTION_CANCEL) {
                        if (touchChild[0] != null) touchChild[0].animate().translationX(0f).setDuration(120).start();
                        consumed[0] = false; touchChild[0] = null; touchPos[0] = -1;
                        return true;
                    }
                }
                if (act == MotionEvent.ACTION_MOVE && tracking[0]) {
                    float dx = ev.getX() - downX[0], dy = ev.getY() - downY[0];
                    int slop = android.view.ViewConfiguration.get(MainActivity.this).getScaledTouchSlop();
                    if (dx < -slop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        View hit = null; int hitIndex = -1;
                        int[] loc = new int[2];
                        float rawY = ev.getRawY();
                        for (int i = 0; i < lv.getChildCount(); i++) {
                            View ch = lv.getChildAt(i);
                            ch.getLocationOnScreen(loc);
                            if (rawY >= loc[1] && rawY < loc[1] + ch.getHeight()) {
                                hit = ch; hitIndex = lv.getFirstVisiblePosition() + i; break;
                            }
                        }
                        if (hit != null && hitIndex >= 0 && hitIndex < marks.size()) {
                            consumed[0] = true; tracking[0] = false;
                            touchChild[0] = hit; touchPos[0] = hitIndex;
                            float d0 = ev.getX() - downX[0];
                            hit.setTranslationX(Math.max(-dp(70), Math.min(0f, d0 * 0.65f)));
                            MotionEvent cancel = MotionEvent.obtain(ev);
                            cancel.setAction(MotionEvent.ACTION_CANCEL);
                            lv.onTouchEvent(cancel);
                            cancel.recycle();
                            return true;
                        }
                    }
                    if (Math.abs(dy) > slop) tracking[0] = false;
                }
                if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) tracking[0] = false;
                return false;
            }
        });

        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (sel.isEmpty()) { toast("先左滑选择要取消的标记"); return; }
                final List<Row> chosen = new ArrayList<>();
                for (Row r : marks) if (sel.contains(r.raw)) chosen.add(r);
                if (chosen.isEmpty()) return;
                final StringBuilder cmd = new StringBuilder();
                for (Row r : chosen) {
                    String b = rawB64(r.raw);
                    if (b.length() == 0) continue;
                    cmd.append("sh ").append(MODULE).append("/bin/mark.sh del ").append(b).append("; ");
                }
                if (cmd.length() == 0) return;
                cancelBtn.setEnabled(false);
                final int n = chosen.size();
                markOp(cmd.toString(), 20, new Done() {
                    @Override public void done(String out) {
                        if (out == null || out.trim().length() == 0) {
                            cancelBtn.setEnabled(true);
                            toast("取消标记失败：请检查 root");
                            return;
                        }
                        for (Row r : chosen) {
                            markedKeys.remove(r.raw);
                            for (int i = marks.size() - 1; i >= 0; i--) {
                                if (marks.get(i).raw.equals(r.raw)) marks.remove(i);
                            }
                        }
                        sel.clear(); anchor[0] = -1; pickMode[0] = false;
                        if (adapter != null) adapter.notifyDataSetChanged();
                        toast("已取消 " + n + " 个标记");
                        if (!dlg.isShowing()) return;
                        if (marks.isEmpty()) {
                            Motion.sheetOut(dlg);
                        } else {
                            cancelBtn.setEnabled(true);
                            updateUi.run();
                        }
                    }
                });
            }
        });

        card.addView(lv);

        LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.HORIZONTAL);
        acts.setPadding(0, dp(12), 0, 0);
        Button bCopy = action("复制全部");
        bCopy.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                StringBuilder sb = new StringBuilder();
                for (Row r : marks) sb.append(r.raw).append('\n');
                copy(sb.toString());
            }
        });
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp1.rightMargin = dp(8);
        acts.addView(bCopy, lp1);
        Button bAi = action("AI 解读", true);
        bAi.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final boolean hasSel = !sel.isEmpty();
                final List<Row> aiRows = new ArrayList<>();
                for (Row r : marks) if (!hasSel || sel.contains(r.raw)) aiRows.add(r);
                final String scene = hasSel ? "我的标记 · 多选" : "我的标记 · 全部";
                Motion.sheetOut(dlg);
                ui.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (aiRows.isEmpty()) { toast("没有可分析的内容"); return; }
                        aiAnalyzeRows(scene, aiRows);
                    }
                }, 200);
            }
        });
        acts.addView(bAi, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(acts);

        final View scrim = new View(this);
        scrim.setBackgroundColor(0xFF0A1220);
        scrim.setAlpha(0f);
        scrim.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Motion.sheetOut(dlg); }
        });
        sheet.setScrim(scrim);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(24);
        sheet.addView(card, cardLp);

        FrameLayout pane = new FrameLayout(this);
        pane.addView(new DialogBackdropView(this, getWindow().getDecorView()), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pane.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams paneLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        paneLp.gravity = Gravity.BOTTOM;
        pane.addView(sheet, paneLp);

        dlg.setContentView(pane);
        android.view.Window w = dlg.getWindow();
        applyGlassWindow(w);
        dlg.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
            @Override
            public boolean onKey(android.content.DialogInterface di, int code, android.view.KeyEvent ev) {
                if (code == android.view.KeyEvent.KEYCODE_BACK
                        && ev.getAction() == android.view.KeyEvent.ACTION_UP) {
                    Motion.sheetOut(dlg);
                    return true;
                }
                return false;
            }
        });
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface di) {
                if (sheetDlg == dlg) sheetDlg = null;
            }
        });
        dlg.show();
        sheetDlg = dlg;
        if (w != null) w.getDecorView().setTag(sheet);
        Motion.sheetIn(dlg);
        updateUi.run();
    }

    /** 我的标记：marks.sh 汇总长期底账与当前 live，并给每条标记补上「当时最新」事件，按时间倒序弹出 */
    private void showMarks() {
        toast("读取标记…");
        final String cmd = "sh " + MODULE + "/bin/marks.sh 2>/dev/null | tail -n 500";
        runRootBg(cmd, new Done() {
            @Override
            public void done(String out) {
                final List<Row> rows = parse(out);
                Collections.reverse(rows);
                if (rows.isEmpty()) {
                    showText("我的标记", "", "还没有标记。\n在流体云展开卡片里点「标记」，这里就会多一条。");
                    return;
                }
                showMarksManage(rows);
            }
        });
    }

    private void fullSearchDialog() {
        final String q = search.getText().toString().trim();
        if (q.length() == 0) {
            toast("先在搜索框输入关键词，再点「全库检索」");
            return;
        }
        TextView hint = new TextView(this);
        hint.setText("在整份日志（含历史合并文件）里找这个关键词，先选时间范围，再定返回上限。");
        hint.setTextSize(12);
        hint.setTextColor(DIM);
        hint.setLineSpacing(dp(2), 1f);
        hint.setPadding(dp(2), dp(4), dp(2), dp(8));
        sheetShow("全库检索", q, ACCENT, hint,
                new String[]{"近 1 小时", "今天", "全部时间"},
                new Runnable[]{
                        new Runnable() {
                            @Override
                            public void run() { askLimit(q, 0); }
                        },
                        new Runnable() {
                            @Override
                            public void run() { askLimit(q, 1); }
                        },
                        new Runnable() {
                            @Override
                            public void run() { askLimit(q, 2); }
                        }
                }, 1);
    }

    /** 第二步：让用户自己定返回上限，0 = 不限 */
    private void askLimit(final String q, final int range) {
        final EditText et = new EditText(this);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setText(String.valueOf(lastLimit));
        et.setHint("0 = 不限");
        et.setSelectAllOnFocus(true);
        et.setTextSize(16);
        et.setTextColor(TXT);
        et.setHintTextColor(DIM);
        et.setBackground(glass(22, GlassSurfaceDrawable.INPUT));
        et.setPadding(dp(20), dp(14), dp(20), dp(14));

        String rn = range == 0 ? "近 1 小时" : (range == 1 ? "今天" : "全部时间");
        sheetShow("最多返回多少条", rn + " · 0 表示不限", TXT, et,
                new String[]{"开始检索"}, new Runnable[]{
                        new Runnable() {
                            @Override
                            public void run() {
                                int lim;
                                try {
                                    lim = Integer.parseInt(et.getText().toString().trim());
                                } catch (Throwable t) {
                                    toast("请输入数字，0 表示不限");
                                    return;
                                }
                                if (lim < 0) lim = 0;
                                lastLimit = lim;
                                runFullSearch(q, range, lim);
                            }
                        }
                }, 0);
    }

    private void runFullSearch(final String q, int range, int limit) {
        final String file = merged ? MERGED : LIVE;
        long since = System.currentTimeMillis() - 3600L * 1000L;
        String cond;
        if (range == 0) cond = "($2+0)>=" + since;
        else if (range == 1) cond = "substr($1,1,10)==d";
        else cond = "1";
        String prog = "BEGIN{q=tolower(q)} {if (index(tolower($0),q)==0) next; if (!(" + cond + ")) next; print}";
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        String tail = limit > 0 ? (" | head -n " + limit) : "";
        final String cmd = "awk -F'\\t' -v q=" + sq(q) + " -v d=" + sq(today) + " '"
                + prog + "' " + file + " 2>/dev/null" + tail;
        toast(limit > 0 ? ("正在检索（最多 " + limit + " 条）…") : "正在检索全部，可能较慢…");
        runRootBg(cmd, new Done() {
            @Override
            public void done(String out) {
                List<Row> rows = parse(out);
                all.clear();
                all.addAll(rows);
                lastRaw = rows.size();
                fullMode = true;
                paused = true;
                updatePauseBtn();
                rebuildKnown();
                apply();
                toast(rows.isEmpty() ? "全库没有命中" : ("全库命中 " + rows.size() + " 条，已暂停刷新"));
            }
        });
    }

    private static int mixColor(int a, int b, float f) {
        f = Math.max(0f, Math.min(1f, f));
        int aa = 0xFF;
        int r = (int) (((a >> 16) & 0xFF) * (1 - f) + ((b >> 16) & 0xFF) * f);
        int g = (int) (((a >> 8) & 0xFF) * (1 - f) + ((b >> 8) & 0xFF) * f);
        int bl = (int) ((a & 0xFF) * (1 - f) + (b & 0xFF) * f);
        return (aa << 24) | (r << 16) | (g << 8) | bl;
    }

    /** 统计条形的玻璃糖条：同色系纵向渐变 + 白色高光边 */
    private Drawable glassBar(int color) {
        int base = (color & 0x00FFFFFF) | 0xFF000000;
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{mixColor(base, 0xFFFFFFFF, 0.46f), base, mixColor(base, 0xFF000000, 0.16f)});
        g.setCornerRadius(dp(5));
        g.setStroke(dp(1), NIGHT ? 0x66FFFFFF : 0x99FFFFFF);
        return g;
    }

    private LinearLayout barRow(String label, int val, int max, int color, final Runnable act) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), dp(5), dp(2), dp(5));
        if (act != null) {
            GradientDrawable rbg = new GradientDrawable();
            rbg.setColor(0x00000000);
            rbg.setCornerRadius(dp(8));
            row.setBackground(Motion.ripple(rbg, Motion.rippleColor(TXT), dp(8)));
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Motion.press(v);
                    act.run();
                }
            });
        }

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(10);
        l.setTextColor(DIM);
        l.setWidth(dp(64));
        row.addView(l);

        View bar = new View(this);
        int w = max <= 0 ? 0 : (int) (dp(130) * (float) val / max);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Math.max(w, val > 0 ? dp(2) : 0), dp(9));
        blp.rightMargin = dp(6);
        bar.setLayoutParams(blp);
        bar.setBackground(glassBar(color));
        row.addView(bar);

        TextView v = new TextView(this);
        v.setText(String.valueOf(val));
        v.setTextSize(10);
        v.setTextColor(TXT);
        row.addView(v);
        return row;
    }

    private void dashboard() {
        toast("统计中…");
        final String cmd = "f=/data/adb/systrace/merged/latest.tsv; [ -s \"$f\" ] || f=/data/system/systrace/live.tsv; "
                + "awk -F'\\t' -v d=$(date +%F) 'substr($1,1,10)==d {if ($7 !~ /^(ACT|PRC|PKG|PER|OPS|SET|WIN|SYS|EVT|FRM|KRN|NET|NTF|CLP|EXE)$/) next; t++; c[$7]++; h=substr($1,12,2)+0; hc[h]++; "
                + "if ($6!=\"\") pc[$6]++} END{printf \"T\\t%d\\n\", t; for (k in c) printf \"C\\t%s\\t%d\\n\", k, c[k]; "
                + "for (i=0;i<24;i++) printf \"H\\t%d\\t%d\\n\", i, hc[i]+0; for (k in pc) printf \"P\\t%s\\t%d\\n\", k, pc[k]}' \"$f\" 2>/dev/null; "
                + "awk -F'\\t' -v d=$(date +%F) 'substr($1,1,10)==d && $7==\"SYS\" && ($8==\"GAP\" || $8==\"RECOVER\" || $8==\"BOOT\") {print \"S\\t\"$1\"\\t\"$8\"\\t\"$9\"\\t\"$10}' \"$f\" 2>/dev/null | tail -n 8";
        runRootBg(cmd, new Done() {
            @Override
            public void done(String out) {
                showDashboard(out);
            }
        });
    }

    private void showDashboard(String out) {
        int total = 0;
        final Map<String, Integer> cats = new HashMap<>();
        final int[] hours = new int[24];
        final Map<String, Integer> pkgs = new HashMap<>();
        final List<String> sysLines = new ArrayList<>();
        for (String line : (out == null ? "" : out).split("\n")) {
            String[] f = line.split("\t");
            if (f.length < 2) continue;
            try {
                if ("T".equals(f[0])) total = Integer.parseInt(f[1]);
                else if ("C".equals(f[0]) && f.length >= 3) cats.put(f[1], Integer.parseInt(f[2]));
                else if ("H".equals(f[0]) && f.length >= 3) {
                    int h = Integer.parseInt(f[1]);
                    if (h >= 0 && h < 24) hours[h] = Integer.parseInt(f[2]);
                } else if ("P".equals(f[0]) && f.length >= 3) pkgs.put(f[1], Integer.parseInt(f[2]));
                else if ("S".equals(f[0]) && f.length >= 4) sysLines.add(line.substring(2));
            } catch (Throwable ignored) { }
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(8), dp(14), dp(4));

        TextView head = new TextView(this);
        head.setText("今天共 " + total + " 条");
        head.setTextColor(TXT);
        head.setTextSize(14);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(head);

        TextView c1 = new TextView(this);
        c1.setText("\n分类（点条形看明细）");
        c1.setTextColor(DIM);
        c1.setTextSize(11);
        box.addView(c1);
        int maxC = 1;
        for (int v : cats.values()) maxC = Math.max(maxC, v);
        List<Map.Entry<String, Integer>> ce = new ArrayList<>(cats.entrySet());
        Collections.sort(ce, new Comparator<Map.Entry<String, Integer>>() {
            @Override
            public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                return b.getValue() - a.getValue();
            }
        });
        for (final Map.Entry<String, Integer> e : ce) {
            final Integer col = COLOR.get(e.getKey());
            box.addView(barRow(e.getKey(), e.getValue(), maxC, col == null ? DIM : col, new Runnable() {
                @Override
                public void run() {
                    drillCat(e.getKey());
                }
            }));
        }

        TextView c2 = new TextView(this);
        c2.setText("\n按小时（00-23，点条形看明细）");
        c2.setTextColor(DIM);
        c2.setTextSize(11);
        box.addView(c2);
        int maxH = 1;
        for (int v : hours) maxH = Math.max(maxH, v);
        for (int i = 0; i < 24; i++) {
            final int hh = i;
            box.addView(barRow(String.format(Locale.US, "%02d", i), hours[i], maxH, ACCENT, new Runnable() {
                @Override
                public void run() {
                    drillHour(hh);
                }
            }));
        }

        TextView c3 = new TextView(this);
        c3.setText("\n活跃进程 Top 12");
        c3.setTextColor(DIM);
        c3.setTextSize(11);
        box.addView(c3);
        List<Map.Entry<String, Integer>> pe = new ArrayList<>(pkgs.entrySet());
        Collections.sort(pe, new Comparator<Map.Entry<String, Integer>>() {
            @Override
            public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                return b.getValue() - a.getValue();
            }
        });
        LinearLayout procBox = new LinearLayout(this);
        procBox.setOrientation(LinearLayout.VERTICAL);
        int shown = Math.min(pe.size(), 12);
        if (shown == 0) {
            TextView none = new TextView(this);
            none.setText("（无）");
            none.setTextSize(10);
            none.setTextColor(DIM);
            procBox.addView(none);
        }
        int put = 0;
        for (int i = 0; i < pe.size() && put < 12; i++) {
            final Map.Entry<String, Integer> e = pe.get(i);
            final String pk = e.getKey();
            if (pk == null || pk.length() == 0 || "-".equals(pk)) continue;
            put++;
            if (PKG_RE.matcher(pk).matches()) {
                procBox.addView(linkRow(clip(pk, 46), String.valueOf(e.getValue()), ACCENT, new Runnable() {
                    @Override
                    public void run() {
                        openAppInfo(pk);
                    }
                }));
            } else {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(dp(12), dp(9), dp(12), dp(9));
                TextView pv = new TextView(this);
                pv.setText(clip(pk, 46));
                pv.setTextSize(13);
                pv.setTextColor(DIM);
                pv.setTypeface(Typeface.MONOSPACE);
                row.addView(pv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView pn = new TextView(this);
                pn.setText(String.valueOf(e.getValue()));
                pn.setTextSize(12);
                pn.setTextColor(DIM);
                row.addView(pn);
                procBox.addView(row);
            }
        }
        box.addView(procBox);

        TextView c4 = new TextView(this);
        c4.setText("\n数据完整度");
        c4.setTextColor(DIM);
        c4.setTextSize(11);
        box.addView(c4);
        StringBuilder ib = new StringBuilder();
        if (sysLines.isEmpty()) {
            ib.append("今天没有 GAP / 恢复记录（采集器全在线）");
        } else {
            for (String s : sysLines) {
                String[] f = s.split("\t", -1);
                String t = f[0].length() >= 19 ? f[0].substring(11, 19) : f[0];
                ib.append(t).append("  ").append(f[1]).append(' ').append(f[2]);
                if (f.length > 3) ib.append(' ').append(clip(f[3], 60));
                ib.append('\n');
            }
        }
        TextView il = new TextView(this);
        il.setText(ib.toString());
        il.setTextColor(TXT);
        il.setTextSize(10);
        il.setTypeface(Typeface.MONOSPACE);
        box.addView(il);

        MaxScroll sc = new MaxScroll(this, (int) (getResources().getDisplayMetrics().heightPixels * 0.55f));
        sc.addView(box);
        final StringBuilder ai = new StringBuilder();
        ai.append("今日统计（").append(new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()))
                .append("）\n总条数：").append(total).append("\n\n分类统计：\n");
        for (Map.Entry<String, Integer> e : ce) {
            ai.append("  ").append(e.getKey()).append(' ').append(e.getValue()).append('\n');
        }
        ai.append("\n按小时分布（只列非零）：\n");
        for (int i = 0; i < 24; i++) {
            if (hours[i] > 0) ai.append(String.format(Locale.US, "%02d", i)).append("时 ").append(hours[i]).append('\n');
        }
        ai.append("\n活跃进程/来源 Top 12：\n");
        for (int i = 0, pc = 0; i < pe.size() && pc < 12; i++) {
            Map.Entry<String, Integer> e = pe.get(i);
            ai.append("  ").append(e.getKey()).append(' ').append(e.getValue()).append('\n');
            pc++;
        }
        ai.append("\n数据完整度：\n").append(ib.toString());
        sheetShow("今日统计", "按天汇总 · 只读日志文件", ACCENT, sc,
                new String[]{"刷新", "AI 解读"}, new Runnable[]{
                        new Runnable() {
                            @Override
                            public void run() { dashboard(); }
                        },
                        new Runnable() {
                            @Override
                            public void run() { aiAnalyze("今日统计", ai.toString()); }
                        }
                }, 1);
    }

    /** 差异报告：今天 vs 昨天（只读合并文件，任意一天都能比） */
    private void diffReport() {
        toast("对比今天和昨天…");
        final String cmd = "f=/data/adb/systrace/merged/latest.tsv; [ -s \"$f\" ] || f=/data/system/systrace/live.tsv; "
                + "awk -F'\\t' '{if ($7 !~ /^(ACT|PRC|PKG|PER|OPS|SET|WIN|SYS|EVT|FRM|KRN|NET|NTF|CLP|EXE)$/) next; d=substr($1,1,10); c=$7; a=$8; t=$9; n[d]++; cc[d SUBSEP c]++; "
                + "if(c==\"PKG\" && a ~ /INSTALL/){p=t; sub(/:.*/,\"\",p); pk[d SUBSEP p]=1} "
                + "if(c==\"PER\" && a ~ /GRANT/){g[d]++} "
                + "if(c==\"SET\" && a ~ /^PUT/){k[d SUBSEP t]=1} } "
                + "END{for(x in n) print \"N\\t\"x\"\\t\"n[x]; "
                + "for(x in cc){split(x,q,SUBSEP); print \"C\\t\"q[1]\"\\t\"q[2]\"\\t\"cc[x]} "
                + "for(x in pk){split(x,q,SUBSEP); print \"P\\t\"q[1]\"\\t\"q[2]} "
                + "for(d in g) print \"G\\t\"d\"\\t\"g[d]; "
                + "for(x in k){split(x,q,SUBSEP); print \"K\\t\"q[1]\"\\t\"q[2]}}' \"$f\" 2>/dev/null";
        runRootBg(cmd, new Done() {
            @Override
            public void done(String out) {
                showDiff(out == null ? "" : out);
            }
        });
    }

    private void showDiff(String out) {
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.DAY_OF_YEAR, -1);
        String yest = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.getTime());

        final Map<String, Integer> total = new HashMap<>();
        final Map<String, Map<String, Integer>> cats = new HashMap<>();
        final Map<String, Set<String>> pkgs = new HashMap<>();
        final Map<String, Set<String>> keys = new HashMap<>();
        final Map<String, Integer> grants = new HashMap<>();

        for (String line : out.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length < 3) continue;
            try {
                if ("N".equals(f[0])) {
                    total.put(f[1], Integer.parseInt(f[2]));
                } else if ("C".equals(f[0]) && f.length >= 4) {
                    Map<String, Integer> m = cats.get(f[1]);
                    if (m == null) { m = new HashMap<>(); cats.put(f[1], m); }
                    m.put(f[2], Integer.parseInt(f[3]));
                } else if ("P".equals(f[0]) && f.length >= 3) {
                    Set<String> ss = pkgs.get(f[1]);
                    if (ss == null) { ss = new HashSet<>(); pkgs.put(f[1], ss); }
                    ss.add(f[2]);
                } else if ("G".equals(f[0])) {
                    grants.put(f[1], Integer.parseInt(f[2]));
                } else if ("K".equals(f[0]) && f.length >= 3) {
                    Set<String> ss = keys.get(f[1]);
                    if (ss == null) { ss = new HashSet<>(); keys.put(f[1], ss); }
                    ss.add(f[2]);
                }
            } catch (Throwable ignored) { }
        }

        int tt = total.containsKey(today) ? total.get(today) : 0;
        int ty = total.containsKey(yest) ? total.get(yest) : 0;
        final StringBuilder sb = new StringBuilder();
        sb.append("今天 ").append(today).append("    昨天 ").append(yest).append("\n\n");
        sb.append("总量：").append(fmt(tt)).append(" / ").append(fmt(ty)).append("  ").append(pct(tt, ty)).append("\n");

        Map<String, Integer> ct = cats.get(today);
        Map<String, Integer> cy = cats.get(yest);
        if (ct == null) ct = new HashMap<>();
        if (cy == null) cy = new HashMap<>();
        Set<String> allCats = new TreeSet<>();
        allCats.addAll(ct.keySet());
        allCats.addAll(cy.keySet());
        final Map<String, Integer> ft = ct;
        List<String> ordered = new ArrayList<>(allCats);
        Collections.sort(ordered, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                int va = ft.containsKey(a) ? ft.get(a) : 0;
                int vb = ft.containsKey(b) ? ft.get(b) : 0;
                return vb - va;
            }
        });
        for (String c : ordered) {
            int a = ct.containsKey(c) ? ct.get(c) : 0;
            int b = cy.containsKey(c) ? cy.get(c) : 0;
            if (a == 0 && b == 0) continue;
            sb.append(String.format(Locale.US, "%-4s %6s / %-6s %s\n", c, fmt(a), fmt(b), pct(a, b)));
        }

        Set<String> pt = pkgs.containsKey(today) ? pkgs.get(today) : new HashSet<String>();
        Set<String> py = pkgs.containsKey(yest) ? pkgs.get(yest) : new HashSet<String>();
        Set<String> fresh = new TreeSet<>(pt);
        fresh.removeAll(py);
        sb.append("\n新装应用：今天 ").append(pt.size()).append(" 个，昨天 ").append(py.size()).append(" 个");
        if (!fresh.isEmpty()) {
            knownPkg.addAll(fresh);   // 新装包名也要可点
            sb.append("\n今天新出现的：").append(fresh.size()).append(" 个")
                    .append(fresh.size() > 12 ? "（下面列前 12 个）" : "（列表见下）");
        }

        int gt = grants.containsKey(today) ? grants.get(today) : 0;
        int gy = grants.containsKey(yest) ? grants.get(yest) : 0;
        sb.append("\n\n权限授予：").append(fmt(gt)).append(" / ").append(fmt(gy)).append("  ").append(pct(gt, gy));

        int kt = keys.containsKey(today) ? keys.get(today).size() : 0;
        int ky = keys.containsKey(yest) ? keys.get(yest).size() : 0;
        sb.append("\n设置写入键：").append(fmt(kt)).append(" 个 / ").append(fmt(ky)).append(" 个  ").append(pct(kt, ky));

        if (ty == 0) sb.append("\n\n（昨天没有数据：合并文件可能只从今天开始，或设备昨天没开机）");

        TextView tv = new TextView(this);
        linkPkgs(tv, sb.toString());
        tv.setTextSize(11);
        tv.setTextColor(TXT);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setPadding(dp(2), dp(4), dp(2), dp(4));
        LinearLayout diffBox = new LinearLayout(this);
        diffBox.setOrientation(LinearLayout.VERTICAL);
        diffBox.addView(tv);
        if (!fresh.isEmpty()) {
            int i = 0;
            for (String p : fresh) {
                if (i++ >= 12) break;
                final String fp = p;
                diffBox.addView(linkRow(clip(fp, 46), "新装", ACCENT, new Runnable() {
                    @Override
                    public void run() {
                        openAppInfo(fp);
                    }
                }));
            }
        }
        MaxScroll sc = new MaxScroll(this, (int) (getResources().getDisplayMetrics().heightPixels * 0.55f));
        sc.addView(diffBox);
        sheetShow("差异报告", "今天 vs 昨天", ACCENT, sc,
                new String[]{"复制", "AI 解读"}, new Runnable[]{
                        new Runnable() {
                            @Override
                            public void run() { copy(sb.toString()); }
                        },
                        new Runnable() {
                            @Override
                            public void run() { aiAnalyze("差异报告 · 今天 vs 昨天", sb.toString()); }
                        }
                }, 1);
    }

    private static String fmt(int n) {
        return String.format(Locale.US, "%,d", n);
    }

    private static String pct(int a, int b) {
        if (b == 0) return "—";
        int p = Math.round((a - b) * 100f / b);
        return (p >= 0 ? "+" : "") + p + "%";
    }

    /** 这条记录前后 10 秒发生了什么：直接扫整份文件，不受列表窗口限制 */
    private void context(final Row r) {
        if (r.epoch <= 0) {
            toast("这条记录没有毫秒时间戳");
            return;
        }
        final String file = merged ? MERGED : LIVE;
        long a = r.epoch - 10000L;
        long b = r.epoch + 10000L;
        final String cmd = "awk -F'\\t' -v a=" + a + " -v b=" + b
                + " '($2+0)>=a && ($2+0)<=b {print}' " + file + " 2>/dev/null | sort -k2,2n | head -n "
                + (limOther <= 0 ? 1000000 : limOther);
        toast("读取前后 10 秒…");
        runRootBg(cmd, new Done() {
            @Override
            public void done(String out) {
                List<Row> rows = parse(out);
                showCtx(rows, r, true);
            }
        });
    }

    /** 上下文列表：折叠或原始，点任意一行都能进详情 */
    private void showCtx(final List<Row> rows, final Row base, final boolean fold) {
        final List<Object> items = ctxItems(rows, base, fold);
        ListView lv = new ListView(this);
        Motion.listIn(lv, this);
        lv.setDivider(null);
        lv.setDividerHeight(0);
        lv.setCacheColorHint(BG);
        lv.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() { return items.size(); }

            @Override
            public Object getItem(int i) { return items.get(i); }

            @Override
            public long getItemId(int i) { return i; }

            @Override
            public View getView(int i, View cv, ViewGroup parent) {
                LinearLayout box;
                TextView l1, l2;
                if (cv == null) {
                    box = new LinearLayout(MainActivity.this);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setPadding(dp(14), dp(7), dp(14), dp(7));
                    l1 = new TextView(MainActivity.this);
                    l1.setTextSize(11);
                    l1.setTextColor(TXT);
                    l1.setMaxLines(1);
                    l1.setEllipsize(TextUtils.TruncateAt.END);
                    box.addView(l1);
                    l2 = new TextView(MainActivity.this);
                    l2.setTextSize(10);
                    l2.setTextColor(DIM);
                    l2.setMaxLines(2);
                    l2.setEllipsize(TextUtils.TruncateAt.END);
                    l2.setPadding(0, dp(2), 0, 0);
                    box.addView(l2);
                    box.setTag(new TextView[]{l1, l2});
                } else {
                    box = (LinearLayout) cv;
                    TextView[] pair = (TextView[]) box.getTag();
                    l1 = pair[0];
                    l2 = pair[1];
                }
                Object o = items.get(i);
                if (o instanceof Fold) {
                    Fold f = (Fold) o;
                    Row a = f.top();
                    Row z = f.rows.get(f.n() - 1);
                    String head = ctxTime(a) + "–" + ctxTime(z) + "  ×" + f.n() + "  "
                            + a.cat + " " + a.act + " " + clip(a.target, 34);
                    String d1 = a.detail == null ? "" : a.detail;
                    String d2 = z.detail == null ? "" : z.detail;
                    linkPkgs(l1, head);
                    l1.setTextColor(ACCENT);
                    linkPkgs(l2, clip(d1.equals(d2) ? d2 : (clip(d1, 30) + " → " + clip(d2, 70)), 120));
                } else {
                    Row r = (Row) o;
                    boolean isBase = r.raw.equals(base.raw);
                    linkPkgs(l1, (isBase ? "▶ " : "") + ctxTime(r) + "  "
                            + r.cat + " " + r.act + " " + clip(r.target, 34));
                    l1.setTextColor(isBase ? ACCENT : TXT);
                    linkPkgs(l2, clip(r.detail, 120));
                }
                return box;
            }
        });

        int groups = 0;
        for (Object o : items) if (o instanceof Fold) groups++;
        String title = fold
                ? ("前后 10 秒 · " + ctxTime(base) + " · " + rows.size() + " 条/" + items.size() + " 组")
                : ("原始 · 未折叠 · " + rows.size() + " 条");
        lv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                listHeight(items.size())));
        lv.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= items.size()) return;
                Object o = items.get(position);
                if (o instanceof Fold) foldDetail((Fold) o);
                else detail((Row) o);
            }
        });
        sheetShow(fold ? "前后 10 秒" : "前后 10 秒 · 原始", title, ACCENT, lv,
                new String[]{fold ? "展开原始" : "折叠显示", "复制", "AI 解读"},
                new Runnable[]{
                        new Runnable() {
                            @Override
                            public void run() { showCtx(rows, base, !fold); }
                        },
                        new Runnable() {
                            @Override
                            public void run() { copy(ctxText(rows, base, fold)); }
                        },
                        new Runnable() {
                            @Override
                            public void run() {
                                aiAnalyze("前后 10 秒 · " + base.cat + " " + base.act, ctxText(rows, base, false));
                            }
                        }
                }, 0);
    }

    /** 把 20 秒内的行切成 单条/折叠组；基准行永远单独一组 */
    private List<Object> ctxItems(List<Row> rows, Row base, boolean fold) {
        List<List<Row>> groups = new ArrayList<>();
        for (Row x : rows) {
            if (fold && !groups.isEmpty()) {
                List<Row> g = groups.get(groups.size() - 1);
                Row p = g.get(g.size() - 1);
                boolean baseEdge = p.raw.equals(base.raw) || x.raw.equals(base.raw);
                if (!baseEdge && sameCtx(p, x)) {
                    g.add(x);
                    continue;
                }
            }
            List<Row> g = new ArrayList<>();
            g.add(x);
            groups.add(g);
        }
        List<Object> items = new ArrayList<>();
        for (List<Row> g : groups) {
            if (g.size() == 1) {
                items.add(g.get(0));
            } else {
                Fold f = new Fold();
                f.rows.addAll(g);
                items.add(f);
            }
        }
        return items;
    }

    private static String ctxTime(Row x) {
        return x.ts.length() >= 19 ? x.ts.substring(11, 19) : x.ts;
    }

    private static boolean sameCtx(Row a, Row b) {
        return a.cat.equals(b.cat) && a.act.equals(b.act) && a.target.equals(b.target);
    }

    /** 前后 10 秒的文本：fold=true 时把连续同 类别+动作+目标 合成一行；基准行永远单独一行 */
    private String ctxText(List<Row> rows, Row base, boolean fold) {
        StringBuilder sb = new StringBuilder();
        sb.append("基准：").append(base.ts).append(' ').append(base.cat).append(' ').append(base.act)
                .append(' ').append(clip(base.target, 50)).append("\n\n");

        List<List<Row>> groups = new ArrayList<>();
        for (Row x : rows) {
            if (fold && !groups.isEmpty()) {
                List<Row> g = groups.get(groups.size() - 1);
                Row p = g.get(g.size() - 1);
                boolean baseEdge = p.raw.equals(base.raw) || x.raw.equals(base.raw);
                if (!baseEdge && sameCtx(p, x)) {
                    g.add(x);
                    continue;
                }
            }
            List<Row> g = new ArrayList<>();
            g.add(x);
            groups.add(g);
        }

        for (List<Row> g : groups) {
            Row f = g.get(0);
            Row l = g.get(g.size() - 1);
            boolean me = false;
            for (Row y : g) if (y.raw.equals(base.raw)) me = true;
            sb.append(me ? "▶ " : "  ").append(ctxTime(f));
            if (g.size() > 1) sb.append('–').append(ctxTime(l)).append("  ×").append(g.size());
            sb.append(' ').append(l.cat).append(' ').append(l.act).append(' ').append(clip(l.target, 42));

            String d;
            if (g.size() == 1) {
                d = l.detail;
            } else {
                String d1 = f.detail == null ? "" : f.detail;
                String d2 = l.detail == null ? "" : l.detail;
                d = d1.equals(d2) ? d2 : (clip(d1, 32) + " → " + clip(d2, 54));
            }
            if (d != null && d.length() > 0) sb.append("  ").append(clip(d, 120));
            sb.append('\n');
        }
        if (rows.isEmpty()) sb.append("（这 20 秒里没有别的记录）\n");
        sb.append("\n共 ").append(rows.size()).append(" 条");
        if (fold && groups.size() < rows.size()) sb.append(" · 折叠为 ").append(groups.size()).append(" 组");
        return sb.toString();
    }

    /** 点折叠行：展开这一簇的每一次记录，每条还能再点进详情/上下文 */
    private void foldDetail(final Fold f) {
        final Row top = f.top();
        final ListView lv = new ListView(this);
        Motion.listIn(lv, this);
        lv.setDivider(null);
        lv.setDividerHeight(0);
        lv.setCacheColorHint(BG);
        lv.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() {
                return f.rows.size();
            }

            @Override
            public Object getItem(int i) {
                return f.rows.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View cv, ViewGroup parent) {
                LinearLayout box;
                TextView l1, l2;
                if (cv == null) {
                    box = new LinearLayout(MainActivity.this);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setPadding(dp(14), dp(6), dp(14), dp(6));
                    l1 = new TextView(MainActivity.this);
                    l1.setTextSize(11);
                    l1.setTextColor(TXT);
                    l1.setMaxLines(1);
                    l1.setEllipsize(TextUtils.TruncateAt.END);
                    box.addView(l1);
                    l2 = new TextView(MainActivity.this);
                    l2.setTextSize(10);
                    l2.setTextColor(DIM);
                    l2.setMaxLines(1);
                    l2.setEllipsize(TextUtils.TruncateAt.END);
                    l2.setPadding(0, dp(2), 0, 0);
                    box.addView(l2);
                    box.setTag(new TextView[]{l1, l2});
                } else {
                    box = (LinearLayout) cv;
                    TextView[] pair = (TextView[]) box.getTag();
                    l1 = pair[0];
                    l2 = pair[1];
                }
                Row r = f.rows.get(i);
                l1.setText(ctxTime(r) + "   " + clip(r.detail, 90));
                l2.setText(r.proc + "  uid=" + r.uid);
                return box;
            }
        });

        lv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                listHeight(f.rows.size())));
        lv.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= f.rows.size()) return;
                detail(f.rows.get(position));
            }
        });
        sheetShow(f.n() + " 次 · " + top.cat, top.act + " " + clip(top.target, 48), ACCENT, lv,
                new String[]{"复制全部"}, new Runnable[]{
                        new Runnable() {
                            @Override
                            public void run() {
                                StringBuilder all = new StringBuilder();
                                for (Row x : f.rows) all.append(x.raw).append('\n');
                                copy(all.toString());
                            }
                        }
                }, 0);
    }

    /** NTF 的 t= 空值明确显示为未记录，避免误以为被截断 */
    private static String detailForDisplay(Row r) {
        String d = r.detail == null ? "" : r.detail;
        if ("NTF".equals(r.cat)) {
            if (d.equals("t=") || d.endsWith(";t=")) d = d + "（未记录）";
            d = d.replace(";t=;", ";t=（未记录）;");
        }
        return d;
    }

    // ================= raw 原文回查 =================
    private void rawLookup(final Row r) {
        toast("正在查 raw 原文…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String out = rawLookupSync(r);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        showRawResult(r, out);
                    }
                });
            }
        }).start();
    }

    private static String rawLookupSync(Row r) {
        String cat = r.cat == null ? "" : r.cat;
        if (!("KRN".equals(cat) || "FRM".equals(cat) || "EVT".equals(cat))) return "@@NORAW@@";
        if (r.boot == null || !r.boot.matches("[0-9a-fA-F]{4,32}")) return "@@NOFILE@@";
        String detail = r.detail == null ? "" : r.detail;
        String probe = null;
        if ("KRN".equals(cat)) {
            Matcher m = Pattern.compile("audit\\([0-9]+\\.[0-9]+:[0-9]+\\)").matcher(detail);
            if (m.find()) probe = m.group();
        }
        String base = detail.endsWith("…") ? detail.substring(0, detail.length() - 1) : detail;
        String alt = null;
        if (base.length() > 0) {
            if (probe == null) probe = base.substring(0, Math.min(base.length(), 80));
            alt = base.substring(0, Math.min(base.length(), 32));
        }
        if (probe == null || probe.length() == 0) return "@@NOFILE@@";
        String fileExpr;
        if ("KRN".equals(cat)) fileExpr = "/data/adb/systrace/raw/kernel-" + r.boot + ".log*";
        else if ("FRM".equals(cat)) fileExpr = "/data/adb/systrace/raw/framework-" + r.boot + ".log";
        else fileExpr = "/data/adb/systrace/raw/events-" + r.boot + ".log";
        StringBuilder cmd = new StringBuilder();
        cmd.append("for f in ").append(fileExpr).append("; do [ -f \"$f\" ] || continue; ");
        cmd.append("o=$(grep -m1 -F -- ").append(sq(probe)).append(" \"$f\" 2>/dev/null); ");
        if (alt != null && !alt.equals(probe)) {
            cmd.append("[ -n \"$o\" ] || o=$(grep -m1 -F -- ").append(sq(alt)).append(" \"$f\" 2>/dev/null); ");
        }
        cmd.append("if [ -n \"$o\" ]; then printf '%s\\n' \"$o\"; exit 0; fi; done; echo @@NOFILE@@");
        String out = RootShell.execFresh(cmd.toString(), 15);
        return out == null ? "" : out.trim();
    }

    private void showRawResult(Row r, String out) {
        if (out == null) out = "";
        if (out.startsWith("@@NORAW@@")) {
            showText("raw 完整原文", r.cat + " · " + r.act,
                    "这条日志没有更完整的 raw 副本：\n"
                    + "· SET / PER / OPS：state-<boot>.tsv 落盘时本身按 200 字节截断；\n"
                    + "· SYS 等 Hook 行：超过 1200 字符在写盘前已截断，没有另存原文。\n\n"
                    + "live.tsv 里这条就是当前能拿到的最全内容。");
            return;
        }
        if (out.length() == 0 || out.startsWith("@@NOFILE@@")) {
            showText("raw 完整原文", r.cat + " · " + r.act,
                    "没有在 raw 文件里找到对应的原文。\n可能原因：该开机 raw 已轮转清理，或原始行格式与 live 不一致。");
            return;
        }
        showCopyable("raw 完整原文", "来自 raw 原始日志 · " + r.cat + " · " + r.act, out, "复制全文");
    }

    private void showCopyable(String title, String sub, final String body, String copyLabel) {
        TextView tv = new TextView(this);
        tv.setText(body == null || body.length() == 0 ? "（无）" : body);
        tv.setTextSize(11);
        tv.setTextColor(TXT);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setLineSpacing(dp(4), 1f);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(2), dp(4), dp(2), dp(4));
        MaxScroll sc = new MaxScroll(this, (int) (getResources().getDisplayMetrics().heightPixels * 0.55f));
        sc.addView(tv);
        sheetShow(title, sub, ACCENT, sc, new String[]{copyLabel, "AI 解读"}, new Runnable[]{
                new Runnable() {
                    @Override
                    public void run() {
                        copy(body);
                    }
                },
                new Runnable() {
                    @Override
                    public void run() {
                        aiAnalyze("完整原文 · " + title, body);
                    }
                }
        }, 0);
    }

    // ================= 通知标题配置 =================
    private void setNotifyBodyConfig(final boolean on) {
        final String val = on ? "1" : "0";
        new Thread(new Runnable() {
            @Override
            public void run() {
                String cmd = "f=/data/system/systrace/config.ini; mkdir -p /data/system/systrace 2>/dev/null; "
                        + "touch \"$f\" 2>/dev/null; tmp=\"$f.tmp.$$\"; "
                        + "grep -v '^notify_body=' \"$f\" > \"$tmp\" 2>/dev/null; "
                        + "printf 'notify_body=" + val + "\\n' >> \"$tmp\"; "
                        + "mv -f \"$tmp\" \"$f\" && chmod 644 \"$f\" 2>/dev/null; echo OK";
                final String out = RootShell.execFresh(cmd, 10);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        boolean ok = out != null && out.contains("OK");
                        toast(ok ? ("通知标题记录已" + (on ? "开启" : "关闭") + "，重启手机后生效")
                                : "写入 config.ini 失败");
                    }
                });
            }
        }).start();
    }

    // ================= AI 解读 =================
    private EditText aiField(String hint, String value, boolean password) {
        EditText et = new EditText(this);
        et.setTextSize(13);
        et.setTextColor(TXT);
        et.setHint(hint);
        et.setHintTextColor(DIM);
        et.setSingleLine(true);
        et.setBackground(glass(20, GlassSurfaceDrawable.INPUT));
        et.setPadding(dp(14), dp(10), dp(14), dp(10));
        if (password) {
            et.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        } else {
            et.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        }
        if (value != null) et.setText(value);
        return et;
    }

    private TextView aiLabel(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(11);
        t.setTextColor(DIM);
        t.setPadding(dp(2), dp(10), dp(2), dp(4));
        return t;
    }

    private void aiSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(2), dp(2), dp(2), dp(2));
        TextView hint = new TextView(this);
        hint.setText("OpenAI 兼容的 Chat Completions 接口。默认填的是 DeepSeek；也可以换成别的服务，只要填对接口地址和模型名。\n"
                + "Key 只保存在本机 App 私有存储，不写进日志；点「AI 解读/AI 分析」时只发送你当前选择分析的范围（单条、多选、当前列表或当前面板内容），不自动上传全量日志。");
        hint.setTextSize(12);
        hint.setTextColor(DIM);
        hint.setLineSpacing(dp(3), 1f);
        hint.setPadding(0, 0, 0, dp(4));
        box.addView(hint);
        box.addView(aiLabel("接口地址（https，填到 /v1 或完整 /chat/completions 均可）"));
        final EditText etUrl = aiField(AiExplain.DEFAULT_URL, AiExplain.url(sp), false);
        box.addView(etUrl);
        box.addView(aiLabel("模型名"));
        final EditText etModel = aiField(AiExplain.DEFAULT_MODEL, AiExplain.model(sp), false);
        box.addView(etModel);
        box.addView(aiLabel("API Key"));
        final EditText etKey = aiField("sk-...", AiExplain.key(sp), true);
        box.addView(etKey);
        MaxScroll sc = new MaxScroll(this, (int) (getResources().getDisplayMetrics().heightPixels * 0.52f));
        sc.addView(box);
        sheetShow("AI 解读设置", "自带 Key · 只存在本机", ACCENT, sc,
                new String[]{"保存", "取消"}, new Runnable[]{
                        new Runnable() {
                            @Override
                            public void run() {
                                String u = etUrl.getText().toString().trim();
                                if (u.length() == 0) u = AiExplain.DEFAULT_URL;
                                String m = etModel.getText().toString().trim();
                                if (m.length() == 0) m = AiExplain.DEFAULT_MODEL;
                                String k = etKey.getText().toString().trim();
                                sp.edit().putString("ai.url", u).putString("ai.model", m).putString("ai.key", k).apply();
                                if (!u.startsWith("https://")) {
                                    toast("已保存，但接口地址必须以 https:// 开头");
                                } else if (k.length() == 0) {
                                    toast("已保存（API Key 为空，AI 解读还不能用）");
                                } else {
                                    toast("AI 配置已保存");
                                }
                            }
                        },
                        new Runnable() {
                            @Override
                            public void run() { }
                        }
                }, 0);
    }

    private static final int AI_MAX_ROWS = 120;
    private static final int AI_MAX_CHARS = 12000;

    private void aiExplain(final Row r) {
        aiAnalyze("单条日志 · " + r.cat + " " + r.act, AiExplain.prompt(r));
    }

    private static String fmtAiElapsed(long ms) {
        if (ms < 0) ms = 0;
        return String.format(Locale.US, "%.1f 秒", ms / 1000f);
    }

    /** 标题旁的小括号：优先显示接口真实 usage；没有时明确写「约」 */
    private static String aiStatsText(AiExplain.Usage u, long elapsedMs) {
        String tm = fmtAiElapsed(elapsedMs);
        if (u != null && u.totalTokens > 0) {
            return u.estimated
                    ? "（约 " + u.totalTokens + " token · 耗时 " + tm + "）"
                    : "（已消耗 " + u.totalTokens + " token · 耗时 " + tm + "）";
        }
        return "（耗时 " + tm + "）";
    }

    /** 统一的 AI 请求入口：流式接收边生成边显示；「停止生成」立即断开连接并保留已生成部分；关闭面板也会立即中断 */
    private void aiAnalyze(final String scene, final String rawContent) {
        if (!AiExplain.configured(sp)) {
            toast("先填写模型名和 API Key");
            aiSettings();
            return;
        }
        if (activeAi != null) {
            AiExplain.Request old = activeAi;
            activeAi = null;
            old.cancel();
        }
        final String model = AiExplain.model(sp);
        final String content = capAiText(rawContent);
        final String sceneF = scene;
        final long startMs = System.currentTimeMillis();
        if (sheetDlg != null && sheetDlg.isShowing()) {
            try { sheetDlg.dismiss(); } catch (Throwable ignored) { }
        }
        final android.app.Dialog dlg = new LinkDialog(this);
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dlg.setCanceledOnTouchOutside(true);
        Motion.DragSheet sheet = new Motion.DragSheet(this, dlg);
        sheet.setClipChildren(false);
        sheet.setClipToPadding(false);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(glassTop(30, GlassSurfaceDrawable.SHEET));
        card.setPadding(dp(20), dp(10), dp(20), dp(24));

        View grab = glassGrab();
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(42), dp(5));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        glp.topMargin = dp(6);
        glp.bottomMargin = dp(12);
        card.addView(grab, glp);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("AI 解读");
        title.setTextSize(19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ACCENT);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final TextView statsTv = new TextView(this);
        statsTv.setText("（已用 0.0 秒）");
        statsTv.setTextSize(11);
        statsTv.setTextColor(DIM);
        statsTv.setPadding(dp(6), 0, 0, 0);
        titleRow.addView(statsTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(titleRow);

        TextView sub = new TextView(this);
        sub.setText(model + " · " + scene + " · 提交 " + content.length() + " 字符（只发送当前范围）");
        sub.setTextSize(11);
        sub.setTextColor(DIM);
        sub.setPadding(0, dp(4), 0, dp(8));
        card.addView(sub);

        final MaxScroll sc = new MaxScroll(this, (int) (getResources().getDisplayMetrics().heightPixels * 0.45f));
        final TextView tv = new TextView(this);
        tv.setText("正在等待 " + model + " 开始回答…\n\n回答会实时显示在这里；可随时点「停止生成」，已生成的部分会保留。");
        tv.setTextSize(14);
        tv.setTextColor(TXT);
        tv.setLineSpacing(dp(4), 1f);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(2), dp(4), dp(2), dp(4));
        sc.addView(tv);
        sheet.setScroll(sc);
        card.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Button stopBtn = action("停止生成", false);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(12);
        stopBtn.setLayoutParams(blp);
        card.addView(stopBtn);

        final View scrim = new View(this);
        scrim.setBackgroundColor(0xFF0A1220);
        scrim.setAlpha(0f);
        scrim.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Motion.sheetOut(dlg); }
        });
        sheet.setScrim(scrim);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(24);
        sheet.addView(card, cardLp);

        FrameLayout pane = new FrameLayout(this);
        pane.addView(new DialogBackdropView(this, getWindow().getDecorView()), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pane.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams paneLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        paneLp.gravity = Gravity.BOTTOM;
        pane.addView(sheet, paneLp);
        dlg.setContentView(pane);
        android.view.Window w = dlg.getWindow();
        applyGlassWindow(w);
        dlg.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
            @Override
            public boolean onKey(android.content.DialogInterface di, int code, android.view.KeyEvent ev) {
                if (code == android.view.KeyEvent.KEYCODE_BACK
                        && ev.getAction() == android.view.KeyEvent.ACTION_UP) {
                    Motion.sheetOut(dlg);
                    return true;
                }
                return false;
            }
        });

        final AiExplain.Request[] reqRef = new AiExplain.Request[1];
        final StringBuilder aiBuf = new StringBuilder();
        final boolean[] stopHandled = {false};
        final Runnable ticker = new Runnable() {
            @Override public void run() {
                if (!dlg.isShowing()) return;
                statsTv.setText("（已用 " + fmtAiElapsed(System.currentTimeMillis() - startMs)
                        + (aiBuf.length() > 0 ? " · 生成中" : " · 等待中") + "）");
                ui.postDelayed(this, 200);
            }
        };

        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface di) {
                ui.removeCallbacks(ticker);
                if (sheetDlg == dlg) sheetDlg = null;
                if (!stopHandled[0] && reqRef[0] != null && activeAi == reqRef[0]) {
                    activeAi = null;
                    reqRef[0].cancel();
                    toast("已停止生成");
                }
            }
        });

        stopBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (reqRef[0] == null || activeAi != reqRef[0]) {
                    Motion.sheetOut(dlg);
                    return;
                }
                final String partial = aiBuf.toString();
                final long elapsed = System.currentTimeMillis() - startMs;
                final AiExplain.Usage est = AiExplain.estimateUsage(sceneF, content, partial);
                activeAi = null;
                stopHandled[0] = true;
                ui.removeCallbacks(ticker);
                reqRef[0].cancel();                  // 立刻关闭流和连接，不等完整回答回来
                Motion.sheetOut(dlg);
                ui.postDelayed(new Runnable() {
                    @Override public void run() {
                        showAiStopped(sceneF, content, model, partial, est, elapsed);
                    }
                }, 220);
            }
        });

        dlg.show();
        sheetDlg = dlg;
        if (w != null) w.getDecorView().setTag(sheet);
        Motion.sheetIn(dlg);
        ui.postDelayed(ticker, 200);

        AiExplain.Request req = AiExplain.explainStream(sp, scene, content, new AiExplain.StreamCallback() {
            @Override
            public void onDelta(final String fullText, final String delta) {
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (reqRef[0] == null || activeAi != reqRef[0]) return;
                        aiBuf.setLength(0);
                        aiBuf.append(fullText);
                        tv.setText(fullText + "▍");
                        sc.post(new Runnable() {
                            @Override public void run() { sc.fullScroll(View.FOCUS_DOWN); }
                        });
                    }
                });
            }

            @Override
            public void onDone(final String text, final String error, final boolean canceled,
                               final AiExplain.Usage usage) {
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (reqRef[0] == null || activeAi != reqRef[0]) return;
                        final long elapsed = System.currentTimeMillis() - startMs;
                        activeAi = null;
                        stopHandled[0] = true;
                        ui.removeCallbacks(ticker);
                        Motion.sheetOut(dlg);
                        ui.postDelayed(new Runnable() {
                            @Override public void run() {
                                showAiResult(sceneF, content, model, text, error, usage, elapsed);
                            }
                        }, 220);
                    }
                });
            }
        });
        reqRef[0] = req;
        activeAi = req;
    }

    /** 用户主动停止时展示已经生成的部分，不把半截回答丢掉 */
    private void showAiStopped(final String scene, final String content, final String model,
                               final String partial, final AiExplain.Usage usage, final long elapsedMs) {
        final String p = partial == null ? "" : partial.trim();
        final String stats = aiStatsText(usage, elapsedMs);
        String body = p.length() > 0
                ? p + "\n\n———\n已停止生成，以上为已生成部分。"
                : "已停止生成，服务器尚未返回任何内容。";
        TextView tv = new TextView(this);
        tv.setText(body);
        tv.setTextSize(14);
        tv.setTextColor(TXT);
        tv.setLineSpacing(dp(4), 1f);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(2), dp(4), dp(2), dp(4));
        MaxScroll sc = new MaxScroll(this, (int) (getResources().getDisplayMetrics().heightPixels * 0.50f));
        sc.addView(tv);
        if (p.length() > 0) {
            sheetShow("AI 解读 · 已停止", "已中断生成 · " + model, ACCENT, sc,
                    new String[]{"复制已生成", "重新分析"}, new Runnable[]{
                            new Runnable() {
                                @Override public void run() { copy(p); }
                            },
                            new Runnable() {
                                @Override public void run() { aiAnalyze(scene, content); }
                            }
                    }, 0, null, stats);
        } else {
            sheetShow("AI 解读 · 已停止", "已中断生成 · " + model, ACCENT, sc,
                    new String[]{"重新分析", "关闭"}, new Runnable[]{
                            new Runnable() {
                                @Override public void run() { aiAnalyze(scene, content); }
                            },
                            new Runnable() {
                                @Override public void run() { }
                            }
                    }, 0, null, stats);
        }
    }

    private void aiAnalyzeRows(final String scene, final List<Row> rows) {
        if (rows == null || rows.isEmpty()) {
            toast("没有可分析的内容");
            return;
        }
        aiAnalyze(scene + " · " + rows.size() + " 条", aiRowsText(scene, rows));
    }

    private String capAiText(String s) {
        if (s == null) return "";
        s = s.trim();
        if (s.length() <= AI_MAX_CHARS) return s;
        return s.substring(0, AI_MAX_CHARS) + "\n…（内容过长，已截断，仅发送前 " + AI_MAX_CHARS + " 字符）";
    }

    /** 只取当前屏幕真正可见的日志，避免底部「AI 分析」把整个几千条列表都发出去 */
    private List<Row> visibleRowsOnScreen() {
        List<Row> rs = new ArrayList<>();
        if (list == null || view.isEmpty()) return rs;
        int first = Math.max(0, list.getFirstVisiblePosition());
        int last = Math.min(view.size() - 1, list.getLastVisiblePosition());
        for (int i = first; i <= last && rs.size() < 80; i++) {
            Object o = view.get(i);
            if (o instanceof Fold) {
                for (Row r : ((Fold) o).rows) {
                    if (rs.size() >= 80) break;
                    rs.add(r);
                }
            } else if (o instanceof Row) {
                rs.add((Row) o);
            }
        }
        return rs;
    }

    /** 把一组日志整理成 AI 可读材料：总体概览 + 时间范围 + 分类统计 + 从新到旧的明细（带长度与条数上限） */
    private String aiRowsText(final String scene, final List<Row> rows) {
        StringBuilder sb = new StringBuilder();
        int total = rows == null ? 0 : rows.size();
        sb.append(scene).append("：共 ").append(total).append(" 条\n");
        if (total == 0) return sb.toString();
        List<Row> sorted = new ArrayList<>(rows);
        Collections.sort(sorted, new Comparator<Row>() {
            @Override
            public int compare(Row a, Row b) {
                if (a.epoch == b.epoch) return 0;
                return a.epoch > b.epoch ? -1 : 1;
            }
        });
        final Map<String, Integer> cats = new HashMap<>();
        final Set<String> pkgs = new HashSet<>();
        String minTs = null, maxTs = null;
        for (Row r : sorted) {
            String c = r.cat == null ? "?" : r.cat;
            Integer n = cats.get(c);
            cats.put(c, n == null ? 1 : n + 1);
            String p = r.pkg();
            if (p != null && p.length() > 0) pkgs.add(p);
            if (r.ts != null && (minTs == null || r.ts.compareTo(minTs) < 0)) minTs = r.ts;
            if (r.ts != null && (maxTs == null || r.ts.compareTo(maxTs) > 0)) maxTs = r.ts;
        }
        sb.append("时间范围：").append(minTs == null ? "-" : minTs).append(" ~ ")
                .append(maxTs == null ? "-" : maxTs).append('\n');
        List<Map.Entry<String, Integer>> ce = new ArrayList<>(cats.entrySet());
        Collections.sort(ce, new Comparator<Map.Entry<String, Integer>>() {
            @Override
            public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                return b.getValue() - a.getValue();
            }
        });
        sb.append("分类统计：");
        for (int i = 0; i < ce.size(); i++) {
            if (i > 0) sb.append(" · ");
            sb.append(ce.get(i).getKey()).append(' ').append(ce.get(i).getValue());
        }
        sb.append("\n涉及包名数：").append(pkgs.size()).append('\n');
        sb.append("\n记录明细（从新到旧；字段：时间 | 分类 | 动作 | 对象 | 细节）：\n");
        int sent = 0, skipped = 0;
        for (Row r : sorted) {
            String line = r.ts + " | " + r.cat + " | " + r.act + " | " + clip(r.target, 72)
                    + " | " + clip(r.detail, 150);
            if (sent >= AI_MAX_ROWS || sb.length() + line.length() > AI_MAX_CHARS - 160) {
                skipped++;
                continue;
            }
            sb.append(line).append('\n');
            sent++;
        }
        if (skipped > 0) {
            sb.append("…另有 ").append(skipped).append(" 条因条数/长度上限未发送。\n");
        }
        return sb.toString();
    }

    private void showAiResult(final String scene, final String content, final String model,
                              final String text, final String error,
                              final AiExplain.Usage usage, final long elapsedMs) {
        final String sub = "AI 生成，仅供参考 · " + model;
        final String stats = aiStatsText(usage, elapsedMs);
        if (error != null) {
            final String part = text == null ? "" : text.trim();
            final boolean hasPart = part.length() > 0;
            TextView tv = new TextView(this);
            tv.setText(hasPart ? part + "\n\n———\n生成中断：" + error
                    : "解读失败：" + error + "\n\n检查接口地址、模型名、API Key 或网络后再试。");
            tv.setTextSize(hasPart ? 14 : 13);
            tv.setTextColor(TXT);
            tv.setLineSpacing(dp(3), 1f);
            tv.setPadding(dp(2), dp(4), dp(2), dp(4));
            tv.setTextIsSelectable(hasPart);
            MaxScroll sc = new MaxScroll(this, (int) (getResources().getDisplayMetrics().heightPixels * 0.45f));
            sc.addView(tv);
            if (hasPart) {
                sheetShow("AI 解读 · 已中断", model, ACCENT, sc,
                        new String[]{"复制已生成", "重试", "关闭"}, new Runnable[]{
                                new Runnable() {
                                    @Override
                                    public void run() { copy(part); }
                                },
                                new Runnable() {
                                    @Override
                                    public void run() { aiAnalyze(scene, content); }
                                },
                                new Runnable() {
                                    @Override
                                    public void run() { }
                                }
                        }, 0, null, stats);
            } else {
                sheetShow("AI 解读失败", model, ACCENT, sc,
                        new String[]{"重试", "关闭"}, new Runnable[]{
                                new Runnable() {
                                    @Override
                                    public void run() { aiAnalyze(scene, content); }
                                },
                                new Runnable() {
                                    @Override
                                    public void run() { }
                                }
                        }, 0, null, stats);
            }
            return;
        }
        TextView tv = new TextView(this);
        tv.setText(text == null ? "" : text);
        tv.setTextSize(14);
        tv.setTextColor(TXT);
        tv.setLineSpacing(dp(4), 1f);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(2), dp(4), dp(2), dp(4));
        MaxScroll sc = new MaxScroll(this, (int) (getResources().getDisplayMetrics().heightPixels * 0.50f));
        sc.addView(tv);
        sheetShow("AI 解读", sub, ACCENT, sc,
                new String[]{"复制解读", "重试"}, new Runnable[]{
                        new Runnable() {
                            @Override
                            public void run() { copy(text == null ? "" : text); }
                        },
                        new Runnable() {
                            @Override
                            public void run() { aiAnalyze(scene, content); }
                        }
                }, 0, null, stats);
    }

    private void copy(String s) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("systrace", s));
            toast("已复制");
        } catch (Throwable t) {
            toast("复制失败");
        }
    }

    private void showText(String title, String body) {
        TextView tv = new TextView(this);
        tv.setText(body == null || body.length() == 0 ? "（无输出）" : body);
        tv.setTextSize(11);
        tv.setTextColor(TXT);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(2), dp(4), dp(2), dp(4));
        MaxScroll sc = new MaxScroll(this, (int) (getResources().getDisplayMetrics().heightPixels * 0.55f));
        sc.addView(tv);
        final String fTitle = title;
        final String fBody = body == null ? "" : body;
        if (fBody.trim().length() > 0) {
            sheetShow(title, null, TXT, sc, new String[]{"AI 解读"}, new Runnable[]{
                    new Runnable() {
                        @Override public void run() {
                            aiAnalyze("面板内容 · " + fTitle, fBody);
                        }
                    }
            }, 0);
        } else {
            sheetShow(title, null, TXT, sc, null, null, -1);
        }
    }

    // ================= 导出 / 分享 =================

    private void export() {
        if (shown.isEmpty()) {
            toast("没有可导出的行");
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(2), dp(4), dp(2), dp(2));
        final int pkN = pickN;
        TextView hint = new TextView(this);
        hint.setTextSize(12);
        hint.setTextColor(DIM);
        hint.setLineSpacing(dp(3), 1f);
        final EditText et;
        if (pkN > 0) {
            hint.setText("已左滑勾选 " + pkN + " 行，只导出这 " + pkN + " 行（下面的条数不生效）。\n"
                    + pickSummary() + "\n被搜索/分类过滤隐藏的行不算在内；左滑取消，或清除勾选。");
            box.addView(hint);
            et = null;   // 勾选模式下不读写导出条数
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(10), 0, dp(2));
            TextView c1 = chipView("复制所选", false);
            c1.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { copyPicked(); }
            });
            row.addView(c1);
            TextView c2 = chipView("忽略所选", false);
            c2.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (sheetDlg != null) Motion.sheetOut(sheetDlg);
                    ignorePicked();
                }
            });
            row.addView(c2);
            TextView c3 = chipView("清除勾选", false);
            c3.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    picked.clear();
                    onlyPicked = false;
                    apply();
                    export();   // 重开弹层，提示恢复成未勾选状态
                }
            });
            row.addView(c3);
            TextView c4 = chipView(onlyPicked ? "退出只看所选" : "只看所选", false);
            c4.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (onlyPicked) {
                        onlyPicked = false;
                    } else {
                        onlyPicked = true;
                    }
                    if (sheetDlg != null) Motion.sheetOut(sheetDlg);
                    apply();
                    toast(onlyPicked ? "只看所选：点勾选条的「清除」即恢复显示全部" : "已恢复显示全部");
                }
            });
            row.addView(c4);
            HorizontalScrollView hrow = new HorizontalScrollView(MainActivity.this);
            hrow.setHorizontalScrollBarEnabled(false);
            hrow.addView(row);
            box.addView(hrow);
        } else {
            hint.setText("当前显示 " + shown.size() + " 行，导多少自己填（0 = 全部）。\n在列表里左滑任意一行即可勾选，只导出勾中的行（没勾就默认全部）。\nCSV 可以直接丢进 Excel，JSON 方便脚本处理。");
            box.addView(hint);
            TextView lbl = new TextView(this);
            lbl.setText("导出条数");
            lbl.setTextSize(11);
            lbl.setTextColor(DIM);
            lbl.setPadding(dp(2), dp(10), dp(2), dp(4));
            box.addView(lbl);
            et = numField(limExport);
            box.addView(et);
        }
        box.addView(switchRow("附带 raw 原始日志（打包成 ZIP）", expRaw,
                new GlassSwitch.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(boolean on) {
                        expRaw = on;
                        sp.edit().putBoolean("exp.raw", on).apply();
                    }
                }));
        TextView rawNote = new TextView(this);
        rawNote.setText("开启后导出为 ZIP：包含导出文件 + 所导出行涉及开机的 raw 原始日志（events / framework / kernel / state，存在的才打包；旧开机 raw 可能已轮转）。");
        rawNote.setTextSize(10);
        rawNote.setTextColor(DIM);
        rawNote.setLineSpacing(dp(2), 1f);
        rawNote.setPadding(dp(2), 0, dp(2), dp(4));
        box.addView(rawNote);
        sheetShow("导出", pkN > 0 ? ("已选 " + pkN + " 行，只导所选") : "选一种格式（没勾选 = 按条数导）", ACCENT, box,
                new String[]{"TSV", "CSV", "JSON"}, new Runnable[]{
                        new Runnable() {
                            @Override
                            public void run() { exportGo(et, "tsv"); }
                        },
                        new Runnable() {
                            @Override
                            public void run() { exportGo(et, "csv"); }
                        },
                        new Runnable() {
                            @Override
                            public void run() { exportGo(et, "json"); }
                        }
                }, 1);
    }

    private void exportGo(EditText et, String fmt) {
        if (picked.isEmpty()) {
            int v = limExport;
            try {
                if (et != null) v = Integer.parseInt(et.getText().toString().trim());
            } catch (Throwable ignored) { }
            if (v < 0) v = 0;
            limExport = v;
            sp.edit().putInt("lim.export", v).apply();
        }
        exportAs(fmt, expRaw);
    }

    private void exportAs(final String fmt, final boolean withRaw) {
        if (shown.isEmpty()) {
            toast("没有可导出的行");
            return;
        }
        final List<Row> onlyPicked = pickedRowsInShown();
        final boolean pickedMode = !onlyPicked.isEmpty();
        final List<Row> src = pickedMode ? onlyPicked : shown;
        final int n = pickedMode ? src.size() : (limExport <= 0 ? shown.size() : Math.min(shown.size(), limExport));
        final String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        final String baseName = "systrace-" + stamp;
        final String name = baseName + "." + fmt;
        final String mime = "csv".equals(fmt) ? "text/csv"
                : ("json".equals(fmt) ? "application/json" : "text/tab-separated-values");
        toast(withRaw ? ("正在导出 " + n + " 行并打包 raw…") : ("正在导出 " + n + " 行…"));
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    StringBuilder sb = new StringBuilder(n * 170);
                    if ("csv".equals(fmt)) {
                        sb.append("time,epoch,boot,pid,uid,process,cat,act,target,detail\n");
                        for (int i = 0; i < n; i++) {
                            Row r = src.get(i);
                            sb.append(csv(r.ts)).append(',').append(r.epoch).append(',')
                                    .append(csv(r.boot)).append(',').append(csv(r.pid)).append(',')
                                    .append(csv(r.uid)).append(',').append(csv(r.proc)).append(',')
                                    .append(csv(r.cat)).append(',').append(csv(r.act)).append(',')
                                    .append(csv(r.target)).append(',').append(csv(r.detail)).append('\n');
                        }
                    } else if ("json".equals(fmt)) {
                        sb.append("[\n");
                        for (int i = 0; i < n; i++) {
                            Row r = src.get(i);
                            if (i > 0) sb.append(",\n");
                            sb.append("{\"time\":\"").append(jesc(r.ts))
                                    .append("\",\"epoch\":").append(r.epoch)
                                    .append(",\"boot\":\"").append(jesc(r.boot))
                                    .append("\",\"pid\":\"").append(jesc(r.pid))
                                    .append("\",\"uid\":\"").append(jesc(r.uid))
                                    .append("\",\"process\":\"").append(jesc(r.proc))
                                    .append("\",\"cat\":\"").append(jesc(r.cat))
                                    .append("\",\"act\":\"").append(jesc(r.act))
                                    .append("\",\"target\":\"").append(jesc(r.target))
                                    .append("\",\"detail\":\"").append(jesc(r.detail)).append("\"}");
                        }
                        sb.append("\n]\n");
                    } else {
                        for (int i = 0; i < n; i++) sb.append(src.get(i).raw).append('\n');
                    }
                    File dir = new File(getCacheDir(), "share");
                    if (!dir.exists()) dir.mkdirs();
                    final File cache = new File(dir, name);
                    FileOutputStream fo = new FileOutputStream(cache);
                    fo.write(sb.toString().getBytes("UTF-8"));
                    fo.close();
                    final File result;
                    final String resultName;
                    final int rawCount;
                    if (withRaw) {
                        final File zf = new File(dir, baseName + "-raw.zip");
                        rawCount = buildRawZip(zf, cache, fmt, src, n, stamp);
                        result = zf;
                        resultName = zf.getName();
                    } else {
                        result = cache;
                        resultName = name;
                        rawCount = 0;
                    }
                    sh("mkdir -p /sdcard/Download/SysTrace && cp -f '" + result.getAbsolutePath()
                            + "' '/sdcard/Download/SysTrace/" + resultName + "' && chmod 0644 '/sdcard/Download/SysTrace/" + resultName + "'");
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            TextView tv = new TextView(MainActivity.this);
                            tv.setText("/sdcard/Download/SysTrace/" + resultName + "\n\n"
                                    + n + " 行 · " + fmt.toUpperCase(Locale.US) + (pickedMode ? " · 仅所选" : "")
                                    + (withRaw ? (" · ZIP 附带 raw " + rawCount + " 个文件") : ""));
                            tv.setTextSize(12);
                            tv.setTextColor(TXT);
                            tv.setTypeface(Typeface.MONOSPACE);
                            tv.setLineSpacing(dp(3), 1f);
                            tv.setPadding(dp(2), dp(6), dp(2), dp(6));
                            sheetShow("导出完成", null, ACCENT, tv,
                                    new String[]{"分享"}, new Runnable[]{
                                            new Runnable() {
                                                @Override
                                                public void run() { shareExport(result, withRaw ? "application/zip" : mime); }
                                            }
                                    }, 0);
                        }
                    });
                } catch (final Throwable t) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            toast("导出失败：" + t);
                        }
                    });
                }
            }
        }).start();
    }

    /** 把导出文件和所导出行涉及开机的 raw 日志打成一个 ZIP；返回实际打入的 raw 文件数 */
    private int buildRawZip(File zipFile, File exportedData, String fmt, List<Row> src, int n, String stamp) throws Exception {
        LinkedHashSet<String> boots = new LinkedHashSet<>();
        for (int i = 0; i < n; i++) {
            String b = src.get(i).boot;
            if (b != null && b.matches("[0-9a-fA-F]{4,32}")) boots.add(b);
        }
        File expDir = new File(getCacheDir(), "expraw/" + stamp);
        deleteRec(expDir);
        expDir.mkdirs();
        StringBuilder cmd = new StringBuilder();
        cmd.append("dst=").append(sq(expDir.getAbsolutePath())).append("; src=/data/adb/systrace/raw; mkdir -p \"$dst\"; ");
        cmd.append("uid=$(stat -c %u ").append(sq(getFilesDir().getParentFile().getAbsolutePath())).append(" 2>/dev/null); uid=${uid:-10505}; ");
        cmd.append("for b in ");
        for (String b : boots) cmd.append(b).append(' ');
        cmd.append("; do ");
        cmd.append("for p in events-$b.log framework-$b.log kernel-$b.log state-$b.tsv; do ");
        cmd.append("if [ -f \"$src/$p\" ]; then cp -f \"$src/$p\" \"$dst/$p\" 2>/dev/null && chown $uid:$uid \"$dst/$p\" 2>/dev/null; chmod 600 \"$dst/$p\" 2>/dev/null; fi; done; ");
        cmd.append("if [ ! -f \"$src/kernel-$b.log\" ] && [ -f \"$src/kernel-$b.log.old\" ]; then ");
        cmd.append("cp -f \"$src/kernel-$b.log.old\" \"$dst/kernel-$b.log.old\" 2>/dev/null && chown $uid:$uid \"$dst/kernel-$b.log.old\" 2>/dev/null; chmod 600 \"$dst/kernel-$b.log.old\" 2>/dev/null; fi; ");
        cmd.append("done; echo DONE");
        RootShell.execFresh(cmd.toString(), 45);

        File[] raws = expDir.listFiles();
        StringBuilder manifest = new StringBuilder();
        manifest.append("SysTrace 导出包\n生成: ").append(new Date().toString()).append('\n');
        manifest.append("导出格式: ").append(fmt.toUpperCase(Locale.US)).append('\n');
        manifest.append("导出行数: ").append(n).append('\n');
        manifest.append("涉及开机: ").append(boots).append("\n\n");
        manifest.append("raw 说明：\n");
        manifest.append("- events / framework / kernel 是采集前原始行，完整未截断；\n");
        manifest.append("- state-<boot>.tsv 本身按 200 字节截断，没有更原始副本；\n");
        manifest.append("- 旧开机 raw 可能已轮转清理，这里只包含当前仍存在的文件。\n");

        ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(zipFile)));
        try {
            zos.putNextEntry(new ZipEntry("export." + fmt));
            FileInputStream in = new FileInputStream(exportedData);
            try {
                byte[] buf = new byte[8192];
                int k;
                while ((k = in.read(buf)) > 0) zos.write(buf, 0, k);
            } finally {
                in.close();
            }
            zos.closeEntry();

            int rawCount = 0;
            if (raws != null) {
                java.util.Arrays.sort(raws, new Comparator<File>() {
                    @Override
                    public int compare(File a, File b) {
                        return a.getName().compareTo(b.getName());
                    }
                });
                for (File f : raws) {
                    if (f == null || !f.isFile()) continue;
                    manifest.append("- raw/").append(f.getName()).append('\n');
                    zos.putNextEntry(new ZipEntry("raw/" + f.getName()));
                    BufferedInputStream bin = new BufferedInputStream(new FileInputStream(f));
                    try {
                        byte[] buf = new byte[16384];
                        int k;
                        while ((k = bin.read(buf)) > 0) zos.write(buf, 0, k);
                    } finally {
                        bin.close();
                    }
                    zos.closeEntry();
                    rawCount++;
                }
            }
            zos.putNextEntry(new ZipEntry("README.txt"));
            zos.write(manifest.toString().getBytes("UTF-8"));
            zos.closeEntry();
            return rawCount;
        } finally {
            try {
                zos.close();
            } catch (Throwable ignored) {
            }
            deleteRec(expDir);
        }
    }

    private static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] cs = f.listFiles();
            if (cs != null) for (File c : cs) deleteRec(c);
        }
        try {
            f.delete();
        } catch (Throwable ignored) {
        }
    }

    private static String csv(String v) {
        String s = v == null ? "" : v;
        if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    private static String jesc(String v) {
        if (v == null) return "";
        StringBuilder b = new StringBuilder(v.length() + 8);
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format(Locale.US, "\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.toString();
    }

    private void shareExport(File f, String mime) {
        try {
            Uri u = Uri.parse("content://com.systrace.hook.share/" + Uri.encode(f.getName()));
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(mime);
            i.putExtra(Intent.EXTRA_STREAM, u);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "分享导出文件"));
        } catch (Throwable t) {
            toast("分享失败：" + t);
        }
    }

    // ================= 忽略规则 =================

    private void loadIgnore() {
        ignoreRules.clear();
        String raw = sp == null ? "" : sp.getString("ignore.rules", "");
        if (raw == null) return;
        for (String line : raw.split("\n")) {
            line = line.trim();
            if (line.length() > 0 && !ignoreRules.contains(line)) ignoreRules.add(line);
        }
    }

    /** 把已知高频键补进忽略名单：只在列表里隐藏，日志本身照记，删掉规则立刻回来。 */
    private void seedNoiseRules() {
        if (sp.getInt("ignore.seed.ver", 0) >= 3) return;
        // 第三条：流体云每秒刷新会让本应用自己的 NTF POST 出现在列表里；只在界面隐藏，
        // 原始 live.tsv 照常保留（关掉「忽略」或删规则即可看到），通知出问题时有日志可查。
        String[] def = {"SET||eyeprotect_display_cct", "SET||colorful_engine_system_clock_time",
                "NTF|POST|com.systrace.hook"};
        boolean added = false;
        for (String r : def) {
            if (!ignoreRules.contains(r)) {
                ignoreRules.add(r);
                added = true;
            }
        }
        if (added) saveIgnore();
        ignoreOn = true;
        sp.edit().putBoolean("ignore.on", true).putInt("ignore.seed.ver", 3).apply();
    }

    private void saveIgnore() {
        StringBuilder sb = new StringBuilder();
        for (String r : ignoreRules) sb.append(r).append('\n');
        sp.edit().putString("ignore.rules", sb.toString()).apply();
    }

    /** 规则格式 cat|act|target：后两段是包含匹配，空表示不限 */
    private boolean ignored(Row r) {
        for (int i = 0; i < ignoreRules.size(); i++) {
            String[] p = ignoreRules.get(i).split("\\|", -1);
            if (p.length < 3) continue;
            if (p[0].length() > 0 && !"*".equals(p[0]) && !p[0].equals(r.cat)) continue;
            String act = r.act == null ? "" : r.act.toLowerCase(Locale.US);
            if (p[1].length() > 0 && !act.contains(p[1].toLowerCase(Locale.US))) continue;
            String tg = r.target == null ? "" : r.target.toLowerCase(Locale.US);
            if (p[2].length() > 0 && !tg.contains(p[2].toLowerCase(Locale.US))) continue;
            return true;
        }
        return false;
    }

    private void addIgnore(Row r) {
        String rule = (r.cat == null ? "" : r.cat) + "|"
                + (r.act == null ? "" : r.act) + "|" + (r.target == null ? "" : r.target);
        if (!ignoreRules.contains(rule)) ignoreRules.add(rule);
        saveIgnore();
        ignoreOn = true;
        sp.edit().putBoolean("ignore.on", true).apply();
        refreshIgnoreBtn();
        apply();
        toast("已加入忽略：" + r.cat + " · " + clip(r.act, 16)
                + (r.target != null && r.target.length() > 0 ? " · " + clip(r.target, 18) : ""));
    }

    private void refreshIgnoreBtn() {
        if (ignoreBtn != null) ignoreBtn.setText(ignoreOn ? "忽略：开" : "忽略：关");
    }

    private View switchRow(String label, boolean on, final GlassSwitch.OnCheckedChangeListener l) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(9), dp(10), dp(9));
        row.setBackground(glass(18, GlassSurfaceDrawable.SUBTLE));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(3);
        rlp.bottomMargin = dp(3);
        row.setLayoutParams(rlp);

        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(14);
        t.setTextColor(TXT);
        row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final GlassSwitch sw = new GlassSwitch(this, on);
        sw.setOnCheckedChangeListener(l);
        row.addView(sw);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sw.toggle();
            }
        });
        return row;
    }

    private interface IntSink { void set(int v); }

    /** 只收数字的小输入框：导出、上限都用它，默认值就是当前生效值 */
    private EditText numField(int v) {
        EditText et = new EditText(this);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setText(String.valueOf(v));
        et.setSelectAllOnFocus(true);
        et.setTextSize(15);
        et.setTextColor(TXT);
        et.setBackground(glass(22, GlassSurfaceDrawable.INPUT));
        et.setPadding(dp(20), dp(12), dp(20), dp(12));
        return et;
    }

    /** 一行「说明 + 数字框」，改完立刻存盘，0 = 不限 */
    private View numRow(String label, int value, final String key, final IntSink sink) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2), dp(3), dp(2), dp(3));

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(13);
        l.setTextColor(TXT);
        row.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final EditText et = new EditText(this);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setText(String.valueOf(value));
        et.setTextSize(13);
        et.setTextColor(TXT);
        et.setGravity(Gravity.CENTER);
        et.setSelectAllOnFocus(true);
        et.setBackground(glass(18, GlassSurfaceDrawable.INPUT));
        et.setPadding(dp(6), dp(7), dp(6), dp(7));
        row.addView(et, new LinearLayout.LayoutParams(dp(92), ViewGroup.LayoutParams.WRAP_CONTENT));
        et.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence x, int a, int b, int c) { }

            @Override
            public void onTextChanged(CharSequence x, int a, int b, int c) { }

            @Override
            public void afterTextChanged(android.text.Editable e) {
                String t = e.toString().trim();
                if (t.length() == 0) return;
                int v;
                try {
                    v = Integer.parseInt(t);
                } catch (Throwable x) {
                    return;
                }
                if (v < 0) v = 0;
                sp.edit().putInt(key, v).apply();
                sink.set(v);
            }
        });
        return row;
    }

    private void ignorePanel() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(2), dp(2), dp(2), dp(2));

        TextView hint = new TextView(this);
        hint.setText("规则命中的行只是从列表里隐藏，日志本身一条不动；关掉开关立刻全部回来。\n默认已放 eyeprotect_display_cct、colorful_engine_system_clock_time 两条高频键，点下面的规则即可删除。");
        hint.setTextSize(12);
        hint.setTextColor(DIM);
        hint.setLineSpacing(dp(3), 1f);
        hint.setPadding(0, 0, 0, dp(6));
        box.addView(hint);

        box.addView(switchRow("忽略规则", ignoreOn, new GlassSwitch.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(boolean on) {
                ignoreOn = on;
                sp.edit().putBoolean("ignore.on", on).apply();
                refreshIgnoreBtn();
                apply();
            }
        }));
        box.addView(switchRow("包名单击跳转", pkgTap, new GlassSwitch.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(boolean on) {
                pkgTap = on;
                sp.edit().putBoolean("pkg.tap", on).apply();
                toast(on ? "点包名直接跳应用信息" : "包名不再接管单击，长按记录仍可打开应用信息");
            }
        }));

        box.addView(switchRow("每行右上角显示齿轮", rowGear, new GlassSwitch.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(boolean on) {
                rowGear = on;
                sp.edit().putBoolean("row.gear", on).apply();
                adapter.notifyDataSetChanged();
                toast(on ? "点齿轮直接看这条的详情" : "齿轮已关，整行点击照旧");
            }
        }));
        box.addView(switchRow("系统流体云（实时活动）", islandOn, new GlassSwitch.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(boolean on) {
                islandOn = on;
                sp.edit().putBoolean("island.on", on).apply();
                if (on) {
                    IslandService.enableWithGuide(MainActivity.this);
                } else {
                    IslandService.disable(MainActivity.this);
                    toast("系统流体云已关闭");
                }
            }
        }));
        box.addView(switchRow("只看关注名单（★ 标星）", watchOnly, new GlassSwitch.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(boolean on) {
                watchOnly = on;
                sp.edit().putBoolean("watch.only", on).apply();
                if (on && watch.isEmpty()) toast("关注名单为空：长按记录 → ★ 关注，或详情里的「关注」");
                apply();
            }
        }));

        box.addView(sectionLabel("通知标题 / AI 解读", false));
        box.addView(switchRow("记录通知标题（最多 60 字，重启后生效）", notifyBodyCfg,
                new GlassSwitch.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(boolean on) {
                        notifyBodyCfg = on;
                        setNotifyBodyConfig(on);
                    }
                }));
        TextView aiSet = chipView("AI 解读设置（接口 / 模型 / Key）", false);
        aiSet.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                aiSettings();
            }
        });
        box.addView(aiSet);
        TextView aiNote = new TextView(this);
        aiNote.setText("AI 解读只在你点详情里的「AI 解读」时发送这一条日志到你填的接口；Key 只存本机 App 私有存储，不写进日志。");
        aiNote.setTextSize(10);
        aiNote.setTextColor(DIM);
        aiNote.setLineSpacing(dp(2), 1f);
        aiNote.setPadding(dp(2), dp(2), dp(2), dp(6));
        box.addView(aiNote);

        box.addView(sectionLabel("排查", false));
        TextView chk = chipView("root 自检（su / 模块 / 日志）", false);
        chk.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                rootCheck();
            }
        });
        box.addView(chk);
        TextView diag = chipView("一键诊断包（zip 打包并分享）", false);
        diag.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                makeDiag();
            }
        });
        box.addView(diag);

        box.addView(sectionLabel("条数上限（0 = 不限，改完立刻生效）", false));
        box.addView(numRow("读取最近的日志行", limRead < 0 ? (merged ? 8000 : 6000) : limRead, "lim.read", new IntSink() {
            @Override
            public void set(int v) { limRead = v; }
        }));
        box.addView(numRow("导出条数", limExport, "lim.export", new IntSink() {
            @Override
            public void set(int v) { limExport = v; }
        }));
        box.addView(numRow("统计下钻条数", limDrill, "lim.drill", new IntSink() {
            @Override
            public void set(int v) { limDrill = v; }
        }));
        box.addView(numRow("前后 10 秒 / 时间线", limOther, "lim.other", new IntSink() {
            @Override
            public void set(int v) { limOther = v; }
        }));

        box.addView(sectionLabel("规则（点一条即删除）"));
        if (ignoreRules.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("还没有规则。长按任意记录 → 「忽略这类」，或详情面板里的「忽略这类」胶囊。");
            none.setTextSize(11);
            none.setTextColor(DIM);
            none.setLineSpacing(dp(2), 1f);
            none.setPadding(dp(2), dp(2), dp(2), dp(6));
            box.addView(none);
        } else {
            for (final String rule : new ArrayList<>(ignoreRules)) {
                String[] p = rule.split("\\|", -1);
                String c0 = p.length > 0 && p[0].length() > 0 ? p[0] : "*";
                String a0 = p.length > 1 && p[1].length() > 0 ? clip(p[1], 18) : "*";
                String t0 = p.length > 2 && p[2].length() > 0 ? clip(p[2], 26) : "*";
                box.addView(linkRow(c0 + " · " + a0 + " · " + t0, "删除", TXT, new Runnable() {
                    @Override
                    public void run() {
                        ignoreRules.remove(rule);
                        saveIgnore();
                        apply();
                        ignorePanel();
                    }
                }));
            }
        }

        box.addView(sectionLabel("关注名单（点一条即取消关注）"));
        if (watch.isEmpty()) {
            TextView wn = new TextView(this);
            wn.setText("还没有关注。长按任意记录或打开详情 →「关注」，列表里该包/该目标会带 ★ 高亮，并可开启「只看关注名单」。");
            wn.setTextSize(11);
            wn.setTextColor(DIM);
            wn.setLineSpacing(dp(2), 1f);
            wn.setPadding(dp(2), dp(2), dp(2), dp(6));
            box.addView(wn);
        } else {
            for (final String w : new ArrayList<>(watch)) {
                String show = w.startsWith("pkg:") ? ("★ 包 " + w.substring(4))
                        : ("★ " + w.substring(w.indexOf(':') + 1).replace("|", " · "));
                box.addView(linkRow(show, "移除", TXT, new Runnable() {
                    @Override
                    public void run() {
                        watch.remove(w);
                        saveWatch();
                        apply();
                        ignorePanel();
                    }
                }));
            }
        }

        MaxScroll sc = new MaxScroll(this, (int) (getResources().getDisplayMetrics().heightPixels * 0.52f));
        sc.addView(box);
        sheetShow("偏好与忽略", null, ACCENT, sc,
                new String[]{"清空全部", "完成"}, new Runnable[]{
                        new Runnable() {
                            @Override
                            public void run() {
                                ignoreRules.clear();
                                saveIgnore();
                                apply();
                                toast("忽略规则已清空");
                            }
                        },
                        new Runnable() {
                            @Override
                            public void run() {
                                apply();
                            }
                        }
                }, 1);
    }

    // ================= 新功能：条件勾选 / 只看所选 / 关注名单 / 因果链 / 隐私时间线 / 诊断包 / 回放 =================

    private static String effPid(Row r) {
        if (r == null) return null;
        String[] life = lifeOf(r);
        int p = -1;
        try { p = Integer.parseInt(life != null ? life[0] : r.pid); } catch (Throwable ignored) { }
        return (p > 0 && p != 65535) ? String.valueOf(p) : null;
    }

    private static String pkgOf(Row r) {
        if (r == null) return null;
        String p = r.targetPkg();
        if (p == null) p = r.detailPkg();
        if (p == null) p = r.procPkg();
        return p;
    }

    /** 长按菜单「选同 pid / 同包 / 同类别全部」：把当前显示里符合条件的行全部加进勾选 */
    private void pickByCond(int kind, Row r) {
        String pid = effPid(r);
        String pkg = pkgOf(r);
        String c = r.cat;
        int add = 0;
        for (Row x : shown) {
            boolean hit;
            if (kind == 0) hit = pid != null && pid.equals(effPid(x));
            else if (kind == 1) hit = pkg != null && pkg.equalsIgnoreCase(String.valueOf(pkgOf(x)));
            else hit = c != null && c.equals(x.cat);
            if (hit && picked.add(x.raw)) add++;
        }
        apply();
        toast("已加选 " + add + " 行（当前已选 " + pickN + " 行）");
    }

    private void loadWatch() {
        watch.clear();
        String raw = sp == null ? "" : sp.getString("watch.list", "");
        if (raw == null) return;
        for (String l : raw.split("\n")) {
            l = l.trim();
            if (l.length() > 0) watch.add(l);
        }
    }

    private void saveWatch() {
        StringBuilder sb = new StringBuilder();
        for (String w : watch) sb.append(w).append('\n');
        sp.edit().putString("watch.list", sb.toString()).apply();
    }

    private static String watchKey(Row r) {
        return "key:" + (r.cat == null ? "" : r.cat) + "|" + (r.target == null ? "" : r.target);
    }

    private boolean followed(Row r) {
        if (r == null || watch.isEmpty()) return false;
        String p = pkgOf(r);
        if (p != null && watch.contains("pkg:" + p)) return true;
        String pp = r.procPkg();
        if (pp != null && watch.contains("pkg:" + pp)) return true;
        return watch.contains(watchKey(r));
    }

    private void toggleWatch(String entry, String label) {
        boolean on;
        if (watch.contains(entry)) { watch.remove(entry); on = false; }
        else { watch.add(entry); on = true; }
        saveWatch();
        apply();
        toast((on ? "已关注：" : "已取消关注：") + label);
    }

    /** 因果链：点 ACT/PRC/WIN/SVC/EVT/FRM/JOB/ALM 行，看 ±2 秒内同 pid / 同包 / 同组件的相关事件（近似归因） */
    private void causalChain(final Row base) {
        if (base == null) return;
        if (base.epoch <= 0) { toast("这条记录没有时间戳，无法拼因果链"); return; }
        long lo = base.epoch - 2000L, hi = base.epoch + 2000L;
        String bpid = effPid(base);
        String bpkg = pkgOf(base);
        String bcomp = (base.target != null && base.target.indexOf('/') > 0) ? base.target : null;
        List<Row> rel = new ArrayList<>();
        int cap = limOther <= 0 ? 2000 : Math.max(4, limOther);
        int relatedCats = 0;
        for (Row x : all) {
            if (x == base) { rel.add(x); continue; }
            if (x.epoch < lo || x.epoch > hi) continue;
            String xc = x.cat == null ? "" : x.cat;
            if (!("ACT".equals(xc) || "PRC".equals(xc) || "WIN".equals(xc) || "SVC".equals(xc)
                    || "EVT".equals(xc) || "FRM".equals(xc) || "JOB".equals(xc) || "ALM".equals(xc))) continue;
            boolean m = false;
            if (bpid != null && bpid.equals(effPid(x))) m = true;
            if (!m && bpkg != null) {
                String xk = pkgOf(x);
                if (bpkg.equalsIgnoreCase(String.valueOf(xk))) m = true;
                if (!m) {
                    String hay = (x.target == null ? "" : x.target) + "\t"
                            + (x.detail == null ? "" : x.detail) + "\t" + (x.proc == null ? "" : x.proc);
                    if (hay.contains(bpkg)) m = true;
                }
            }
            if (!m && bcomp != null && bcomp.equals(x.target)) m = true;
            if (m) {
                rel.add(x);
                if (rel.size() >= cap) break;
            }
        }
        Collections.sort(rel, new Comparator<Row>() {
            @Override
            public int compare(Row a, Row b) {
                if (a.epoch != b.epoch) return a.epoch < b.epoch ? -1 : 1;
                return 0;
            }
        });
        final List<Row> rows = rel;
        showRows("因果链 · ±2 秒", "起点 " + base.cat + " " + base.act + " · 同 pid/同包/同组件 · " + rows.size() + " 条（近似归因）",
                rows, ACCENT, new String[]{"复制"}, new Runnable[]{
                        new Runnable() {
                            @Override
                            public void run() {
                                StringBuilder sb = new StringBuilder();
                                for (Row x : rows) sb.append(x.raw).append('\n');
                                copy(sb.toString());
                            }
                        }
                }, 0);
    }

    /** 隐私时间线：把窗口内 CLP/NTF/PER 按 App 聚合 + 可看全部事件 */
    private void privacyTimeline() {
        if (all.isEmpty()) { toast("当前窗口没有数据"); return; }
        LinkedHashMap<String, int[]> agg = new LinkedHashMap<>();
        final List<Row> ev = new ArrayList<>();
        int cr = 0, cw = 0, ntf = 0, per = 0;
        for (int i = all.size() - 1; i >= 0; i--) {
            Row r = all.get(i);
            String c = r.cat == null ? "" : r.cat;
            boolean ic = "CLP".equals(c), in = "NTF".equals(c), ip = "PER".equals(c);
            if (!ic && !in && !ip) continue;
            ev.add(r);
            String p = pkgOf(r);
            if (p == null || p.length() == 0) p = clip(r.target == null ? "未知" : r.target, 28);
            int[] cc = agg.get(p);
            if (cc == null) { cc = new int[4]; agg.put(p, cc); }
            if (ic) {
                boolean w = "WRITE".equalsIgnoreCase(r.act)
                        || (r.detail != null && r.detail.toUpperCase(Locale.US).contains("WRITE"));
                if (w) { cc[1]++; cw++; } else { cc[0]++; cr++; }
            } else if (in) { cc[2]++; ntf++; }
            else {
                if (r.act != null && r.act.toUpperCase(Locale.US).contains("GRANT")) { cc[3]++; per++; }
            }
        }
        if (ev.isEmpty()) { toast("当前窗口没有剪贴板/通知/权限（CLP/NTF/PER）记录"); return; }
        List<java.util.Map.Entry<String, int[]>> list = new ArrayList<>(agg.entrySet());
        Collections.sort(list, new Comparator<java.util.Map.Entry<String, int[]>>() {
            @Override
            public int compare(java.util.Map.Entry<String, int[]> a, java.util.Map.Entry<String, int[]> b) {
                return sum4(b.getValue()) - sum4(a.getValue());
            }
        });
        StringBuilder sb = new StringBuilder();
        sb.append("窗口内：剪贴板 读 ").append(cr).append(" · 写 ").append(cw)
                .append(" · 通知 ").append(ntf).append(" · 授权 ").append(per)
                .append("（共 ").append(ev.size()).append(" 条）\n\n");
        int lim = 40;
        int n = 0;
        for (java.util.Map.Entry<String, int[]> e : list) {
            if (n++ >= lim) break;
            int[] cc = e.getValue();
            sb.append(e.getKey()).append("\n    剪贴板 读 ").append(cc[0]).append(" / 写 ").append(cc[1])
                    .append(" · 通知 ").append(cc[2]).append(" · 授权 ").append(cc[3]).append('\n');
        }
        if (list.size() > lim) sb.append("…还有 ").append(list.size() - lim).append(" 个包\n");
        TextView tv = new TextView(this);
        tv.setTextSize(12);
        tv.setTextColor(TXT);
        tv.setLineSpacing(dp(3), 1f);
        tv.setPadding(dp(2), dp(4), dp(2), dp(4));
        linkPkgs(tv, sb.toString());
        MaxScroll sc = new MaxScroll(this, (int) (getResources().getDisplayMetrics().heightPixels * 0.50f));
        sc.addView(tv);
        final List<Row> evRows = new ArrayList<>(ev);
        final String privSummary = sb.toString();
        sheetShow("隐私时间线", "剪贴板 CLP · 通知 NTF · 权限 PER · 当前加载窗口", ACCENT, sc,
                new String[]{"看全部事件", "AI 解读"}, new Runnable[]{
                        new Runnable() {
                            @Override
                            public void run() {
                                showRows("隐私事件", evRows.size() + " 条（CLP/NTF/PER）", evRows, ACCENT,
                                        null, null, -1);
                            }
                        },
                        new Runnable() {
                            @Override
                            public void run() {
                                aiAnalyze("隐私时间线", privSummary + "\n\n" + aiRowsText("隐私事件明细", evRows));
                            }
                        }
                }, 1);
    }

    private static int sum4(int[] a) {
        return a[0] + a[1] + a[2] + a[3];
    }

    /** 一键诊断包：live 末段 + hook.log + guard.state + module.prop + set.cfg + config.ini + control + merge.log 打成 zip */
    private void makeDiag() {
        toast("正在打包诊断包…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
                    final String name = "systrace-diag-" + stamp + ".zip";
                    File dir = new File(getCacheDir(), "share");
                    if (!dir.exists()) dir.mkdirs();
                    final File out = new File(dir, name);
                    java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new FileOutputStream(out));
                    StringBuilder meta = new StringBuilder();
                    meta.append("SysTrace 诊断包\n生成: ").append(new Date().toString()).append('\n');
                    meta.append("app: ").append(getPackageName()).append(" 6.62\n");
                    meta.append("device: ").append(android.os.Build.MANUFACTURER).append(' ')
                            .append(android.os.Build.MODEL).append(" android ").append(android.os.Build.VERSION.RELEASE).append('\n');
                    meta.append("live: ").append(LIVE).append("\n");
                    meta.append("merged: ").append(MERGED).append("\n");
                    putZip(zos, "meta.txt", meta.toString());
                    putZip(zos, "live-tail.tsv", sh("tail -n 2000 " + LIVE + " 2>/dev/null", 15000));
                    putZip(zos, "hook.log", sh("tail -n 200 /data/adb/systrace/hook.log 2>/dev/null", 8000));
                    putZip(zos, "guard.state", sh("cat /data/system/systrace/guard.state 2>/dev/null; echo; ls -l /data/system/systrace/GUARD_OFF 2>/dev/null", 8000));
                    putZip(zos, "module.prop", sh("cat " + MODULE + "/module.prop 2>/dev/null", 8000));
                    putZip(zos, "set.cfg", sh("cat /data/system/systrace/set.cfg 2>/dev/null", 8000));
                    putZip(zos, "config.ini", sh("cat /data/adb/systrace/config.ini 2>/dev/null", 8000));
                    putZip(zos, "control.txt", sh("sh " + MODULE + "/bin/control.sh status 2>/dev/null; echo; sh " + MODULE + "/bin/control.sh guard 2>/dev/null", 10000));
                    putZip(zos, "merge.log", sh("tail -n 60 /data/adb/systrace/merge.log 2>/dev/null", 8000));
                    zos.close();
                    sh("mkdir -p /sdcard/Download/SysTrace && cp -f '" + out.getAbsolutePath()
                            + "' '/sdcard/Download/SysTrace/" + name + "' && chmod 0644 '/sdcard/Download/SysTrace/" + name + "'");
                    final long size = out.length();
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            TextView tv = new TextView(MainActivity.this);
                            tv.setText("/sdcard/Download/SysTrace/" + name + "\n\n"
                                    + (size / 1024) + " KB · live 末 2000 行 + hook.log + guard.state + module.prop + set.cfg + config.ini + control + merge.log");
                            tv.setTextSize(12);
                            tv.setTextColor(TXT);
                            tv.setTypeface(Typeface.MONOSPACE);
                            tv.setLineSpacing(dp(3), 1f);
                            tv.setPadding(dp(2), dp(4), dp(2), dp(4));
                            sheetShow("诊断包已生成", "已同时保存到 Download/SysTrace", ACCENT, tv,
                                    new String[]{"分享"}, new Runnable[]{
                                            new Runnable() {
                                                @Override
                                                public void run() {
                                                    shareExport(out, "application/zip");
                                                }
                                            }
                                    }, 0);
                        }
                    });
                } catch (final Throwable t) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            toast("诊断包生成失败：" + t);
                        }
                    });
                }
            }
        }).start();
    }

    private static void putZip(java.util.zip.ZipOutputStream zos, String name, String content) {
        try {
            zos.putNextEntry(new java.util.zip.ZipEntry(name));
            zos.write((content == null ? "" : content).getBytes("UTF-8"));
            zos.closeEntry();
        } catch (Throwable ignored) {
        }
    }

    // ---- 回放模式 ----

    private void updateReplayLbl() {
        if (replayLbl == null) return;
        replayLbl.setText("回放 " + replayFmt.format(new Date(replayT)) + "  ·  范围 "
                + replayFmt.format(new Date(replayMin)) + " – " + replayFmt.format(new Date(replayMax)));
    }

    private void updateReplayBtns() {
        if (replayPlay != null) replayPlay.setText(replayPlaying ? "\u23f8 暂停" : "\u25b6 播放");
        if (replaySpeed != null) replaySpeed.setText(replayRate + "\u00d7");
    }

    private void toggleReplay() {
        if (replayOn) { endReplay(); return; }
        // 范围用真实最小/最大时间，保证回放起点和终点覆盖全部记录，不再用分位数截掉两端
        long min = Long.MAX_VALUE, max = Long.MIN_VALUE;
        int cnt = 0;
        List<Long> evs = new ArrayList<>();
        for (Row r : all) {
            if (r.epoch > 0) {
                if (r.epoch < min) min = r.epoch;
                if (r.epoch > max) max = r.epoch;
                evs.add(r.epoch);
                cnt++;
            }
        }
        if (cnt < 2 || max <= min) { toast("数据跨度不足，无法回放"); return; }
        Collections.sort(evs);
        replayEvents = new long[evs.size()];
        for (int i = 0; i < evs.size(); i++) replayEvents[i] = evs.get(i);
        buildReplaySegments();
        replayOn = true;
        replayPlaying = false;
        replaySeeking = false;
        replayRate = 1;
        replayMin = min;
        replayMax = max;
        replayT = min;
        replayFrame = 0;
        replayLastTick = 0;
        if (replayBar != null) replayBar.setVisibility(View.VISIBLE);
        if (replaySeek != null) replaySeek.setProgress(0);
        updateReplayLbl();
        updateReplayBtns();
        apply();
        toast("回放模式：范围 " + replayFmt.format(new Date(replayMin)) + " – "
                + replayFmt.format(new Date(replayMax)) + "，可拖进度条或点播放（1×/5×/30×/120×/600×，空档自动跳过）");
    }

    private void endReplay() {
        replayPlaying = false;
        replaySeeking = false;
        replayOn = false;
        ui.removeCallbacks(replayTick);
        ui.removeCallbacks(replayScrubApply);
        if (replayBar != null) replayBar.setVisibility(View.GONE);
        apply();
        toast("已退出回放");
    }

    private void toggleReplayPlay() {
        if (!replayOn) return;
        if (replayPlaying) {
            replayPlaying = false;
            ui.removeCallbacks(replayTick);
            ui.removeCallbacks(replayScrubApply);
            if (!replaySeeking) {
                // 暂停时把时间对齐到此刻最新一条日志，避免标签比列表快一截
                replayT = snapReplayTime(replayT);
                updateReplayLbl();
                if (replaySeek != null) replaySeek.setProgress(replayTimeToProgress(replayT));
                apply();
            }
        } else {
            if (replayT >= replayMax) replayT = replayMin;
            replayPlaying = true;
            replayLastTick = 0;
            ui.removeCallbacks(replayTick);
            ui.postDelayed(replayTick, 50);
        }
        updateReplayBtns();
    }

    private void cycleReplayRate() {
        if (replayRate == 1) replayRate = 5;
        else if (replayRate == 5) replayRate = 30;
        else if (replayRate == 30) replayRate = 120;
        else if (replayRate == 120) replayRate = 600;
        else replayRate = 1;
        updateReplayBtns();
        if (replayOn && !replayPlaying) apply();
    }

    private final Runnable replayScrubApply = new Runnable() {
        @Override public void run() {
            if (replayOn && !replayPlaying) apply();
        }
    };

    private final Runnable replayTick = new Runnable() {
        @Override
        public void run() {
            if (!replayOn || !replayPlaying) return;
            long now = System.currentTimeMillis();
            long dt = replayLastTick <= 0 ? 100 : Math.min(1000, now - replayLastTick);
            replayLastTick = now;
            long rate = Math.max(1, replayRate);
            long target = replayT + dt * rate;
            boolean jumped = false;
            if (target >= replayMax) {
                replayT = replayMax;
                replayPlaying = false;
                updateReplayBtns();
            } else {
                long next = nextReplayEventAfter(replayT);
                // 时间已经进入空档，且按当前倍速要等超过 0.8 秒才到下一条日志：直接跳到下一条事件，
                // 不让人对着不动的列表等几分钟（空档里的时间本身没有任何记录）
                if (next > 0 && next > target && (next - target) > rate * REPLAY_MAX_GAP_WAIT_MS) {
                    replayT = Math.min(next, replayMax);
                    jumped = true;
                } else {
                    replayT = target;
                }
            }
            if (replaySeek != null) replaySeek.setProgress(replayTimeToProgress(replayT));
            updateReplayLbl();
            replayFrame++;
            if (jumped || replayFrame % 2 == 0 || !replayPlaying) apply();
            if (replayPlaying) ui.postDelayed(this, 100);
        }
    };

    /** 查找严格大于 t 的下一条事件时间；没有则返回 -1 */
    private long nextReplayEventAfter(long t) {
        long[] ev = replayEvents;
        if (ev == null || ev.length == 0) return -1;
        int lo = 0, hi = ev.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (ev[mid] <= t) lo = mid + 1;
            else hi = mid;
        }
        return lo < ev.length ? ev[lo] : -1;
    }

    /** 把回放时间吸附到不晚于 t 的最近一条日志时间，让标签和列表顶部保持一致 */
    private long snapReplayTime(long t) {
        long[] ev = replayEvents;
        if (ev == null || ev.length == 0) return t;
        int lo = 0, hi = ev.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (ev[mid] <= t) lo = mid + 1;
            else hi = mid;
        }
        if (lo == 0) return replayMin;
        return ev[lo - 1];
    }

    /** 把回放事件切成「有日志的连续时间块」，中间超过 10 秒的纯空档不计入进度条宽度 */
    private void buildReplaySegments() {
        long[] ev = replayEvents;
        List<Long> starts = new ArrayList<>();
        List<Long> ends = new ArrayList<>();
        if (ev != null && ev.length > 0) {
            long s = ev[0], last = ev[0];
            for (int i = 1; i < ev.length; i++) {
                if (ev[i] - last > REPLAY_GAP_COMPRESS_MS) {
                    starts.add(s); ends.add(last);
                    s = ev[i];
                }
                last = ev[i];
            }
            starts.add(s); ends.add(last);
        }
        int n = starts.size();
        replaySegStart = new long[n];
        replaySegEnd = new long[n];
        replaySegCum = new long[n];
        long total = 0;
        for (int i = 0; i < n; i++) {
            long a = starts.get(i), b = ends.get(i);
            replaySegStart[i] = a;
            replaySegEnd[i] = b;
            long w = Math.max(b - a, REPLAY_MIN_SEG_WEIGHT_MS);
            total += Math.max(1L, w);
            replaySegCum[i] = total;
        }
        replaySegTotal = Math.max(1L, total);
    }

    /** 进度条 0..1000 → 时间（空档不占宽度，所以不会落到 6 小时空窗里再吸回开头） */
    private long replayProgressToTime(int progress) {
        long[] st = replaySegStart;
        if (st == null || st.length == 0) {
            return replayMin + (replayMax - replayMin) * Math.max(0, Math.min(1000, progress)) / 1000L;
        }
        int p = Math.max(0, Math.min(1000, progress));
        if (p <= 0) return st[0];
        if (p >= 1000) return replaySegEnd[st.length - 1];
        long target = replaySegTotal * p / 1000L;
        int lo = 0, hi = replaySegCum.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (replaySegCum[mid] <= target) lo = mid + 1;
            else hi = mid;
        }
        if (lo >= st.length) lo = st.length - 1;
        long cumBefore = lo == 0 ? 0 : replaySegCum[lo - 1];
        long a = replaySegStart[lo], b = replaySegEnd[lo];
        long w = replaySegCum[lo] - cumBefore;
        if (b <= a || w <= 0) return a;
        long off = Math.max(0, Math.min(w - 1, target - cumBefore));
        return a + (b - a) * off / w;
    }

    /** 时间 → 进度条 0..1000（与 replayProgressToTime 同一套压缩空档坐标） */
    private int replayTimeToProgress(long t) {
        long[] st = replaySegStart;
        if (st == null || st.length == 0) {
            return (int) Math.max(0, Math.min(1000,
                    (t - replayMin) * 1000L / Math.max(1L, replayMax - replayMin)));
        }
        int n = st.length;
        if (t <= st[0]) return 0;
        if (t >= replaySegEnd[n - 1]) return 1000;
        int seg = n - 1;
        int lo = 0, hi = n - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (st[mid] <= t) { seg = mid; lo = mid + 1; }
            else hi = mid - 1;
        }
        if (t > replaySegEnd[seg]) t = replaySegEnd[seg];
        long cumBefore = seg == 0 ? 0 : replaySegCum[seg - 1];
        long w = replaySegCum[seg] - cumBefore;
        long a = replaySegStart[seg], b = replaySegEnd[seg];
        long off = b <= a ? 0 : (t - a) * w / (b - a);
        long pos = cumBefore + Math.max(0, Math.min(w, off));
        return (int) Math.max(0, Math.min(1000, pos * 1000L / replaySegTotal));
    }

    // ================= 搜索语法 =================

    /** cat:FRM[,SET]  pkg:包名  pid:123  uid:10161  -排除词  @09:00-10:00  其余为普通关键字 */
    /** 24 小时双端时间条：拖两端圆点选范围，点轨道就近跳，抬起就生效 */

    /** 齿轮图标：Canvas 画出来，按下缩一下，固定大小，不怕被文字抢走点击 */


    // ================= 统计下钻 =================

    private void drillCat(String c) {
        drill(true, c);
    }

    private void drillHour(int h) {
        drill(false, String.valueOf(h));
    }

    private void drill(final boolean byCat, final String key) {
        toast("筛选中…");
        final String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        String prog = byCat
                ? "substr($1,1,10)==d && $7==\"" + key + "\""
                : "substr($1,1,10)==d && (substr($1,12,2)+0)==" + key;
        final int cap = limDrill <= 0 ? 1000000 : limDrill;
        final String cmd = "f=" + MERGED + "; [ -s \"$f\" ] || f=" + LIVE + "; "
                + "awk -F'\\t' -v d=" + sq(today) + " '" + prog + "' \"$f\" 2>/dev/null | tail -n " + cap;
        runRootBg(cmd, new Done() {
            @Override
            public void done(String out) {
                final List<Row> rows = parse(out);
                Collections.reverse(rows);
                if (rows.isEmpty()) {
                    toast(byCat ? ("今天还没有 " + key + " 的记录") : ("今天 " + key + " 点没有记录"));
                    return;
                }
                String title = byCat ? ("分类 " + key + " · 今天") : ("今天 " + key + " 点");
                Integer col = byCat ? COLOR.get(key) : Integer.valueOf(ACCENT);
                showRows(title, "最近 " + rows.size() + " 条（上限 " + (limDrill <= 0 ? "不限" : String.valueOf(limDrill)) + "）· 点开看详情", rows,
                        col == null ? DIM : col.intValue(),
                        new String[]{"复制全部"}, new Runnable[]{
                                new Runnable() {
                                    @Override
                                    public void run() {
                                        StringBuilder sb = new StringBuilder();
                                        for (Row r : rows) sb.append(r.raw).append('\n');
                                        copy(sb.toString());
                                    }
                                }
                        }, 0);
            }
        });
    }

    // ================= 进程时间线 =================

    /** 进程生死记录的 detail 形如 [userId, pid, processName, uid, ...]：真正被拉起/结束的是里面的 pid，不是行的 pid（那是 system_server） */
    private static String[] lifeOf(Row r) {
        if (r == null || r.detail == null) return null;
        Matcher m = Pattern.compile("^\\[(\\d+),(\\d+),([^,\\]]+)(?:,([^,\\]]+))?").matcher(r.detail);
        if (!m.find()) return null;
        String a = m.group(3);
        String name = (a != null && a.matches("\\d+")) ? m.group(4) : a;   // start 行第 3 段是 uid，第 4 段才是进程名
        return new String[]{m.group(2), name};
    }

    private void timeline(final String pid, final String proc) {
        if (pid == null) return;
        toast("读取进程生死记录…");
        final String cmd = "f=" + MERGED + "; [ -s \"$f\" ] || f=" + LIVE + "; "
                + "b=$(cut -c1-8 /proc/sys/kernel/random/boot_id); "
                + "awk -F'\\t' -v p=" + sq(pid) + " -v b=\"$b\""
                + " '$3==b && ($4==p || index($10, \",\" p \",\")>0) && ($8==\"am_proc_start\"||$8==\"am_proc_bound\"||$8==\"am_proc_died\"||$8==\"am_kill\") {print}' \"$f\" 2>/dev/null | tail -n " + (limOther <= 0 ? 1000000 : limOther);
        runRootBg(cmd, new Done() {
            @Override
            public void done(String out) {
                List<Row> rows = parse(out);
                Collections.sort(rows, new Comparator<Row>() {
                    @Override
                    public int compare(Row a, Row b) {
                        return a.epoch < b.epoch ? -1 : (a.epoch > b.epoch ? 1 : 0);
                    }
                });
                StringBuilder sb = new StringBuilder();
                sb.append("进程  ").append(proc == null || proc.length() == 0 ? "-" : clip(proc, 44))
                        .append("\npid   ").append(pid).append('\n');
                if (rows.isEmpty()) {
                    sb.append("\n本次开机内没有这个 pid 的生死记录。\n（跨开机的旧记录已按 boot 过滤，pid 会被复用）");
                } else {
                    long start = 0;
                    String startTs = null;
                    int segs = 0;
                    long total = 0;
                    for (Row r : rows) {
                        boolean died = "am_proc_died".equals(r.act) || "am_kill".equals(r.act);
                        if (!died) {
                            if (start <= 0) {
                                start = r.epoch;
                                startTs = r.ts;
                            }
                        } else if (start > 0) {
                            long d = Math.max(0, r.epoch - start);
                            total += d;
                            segs++;
                            sb.append('\n').append(tm(startTs)).append("  启动\n  → ")
                                    .append(tm(r.ts)).append("  结束").append(diedNote(r))
                                    .append("    存活 ").append(dur(d));
                            start = 0;
                            startTs = null;
                        }
                    }
                    if (start > 0) {
                        long d = Math.max(0, System.currentTimeMillis() - start);
                        total += d;
                        segs++;
                        sb.append('\n').append(tm(startTs)).append("  启动\n  → 仍在运行")
                                .append("    至今 ").append(dur(d));
                    }
                    sb.append("\n\n共 ").append(segs).append(" 段 · 累计存活 ").append(dur(total))
                            .append(" · 记录 ").append(rows.size()).append(" 条");
                }
                showText("进程时间线", "pid " + pid, sb.toString());
            }
        });
    }

    private static String tm(String iso) {
        if (iso == null) return "--:--:--";
        return iso.length() >= 19 ? iso.substring(11, 19) : iso;
    }

    private static String diedNote(Row r) {
        if ("am_kill".equals(r.act)) {
            String d = r.detail == null ? "" : r.detail;
            if (d.length() > 0) return "（被杀：" + clip(d, 26) + "）";
            return "（被杀）";
        }
        return "（自然结束）";
    }

    private static String dur(long ms) {
        long s = ms / 1000;
        long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        if (h > 0) return h + "h" + m + "m";
        if (m > 0) return m + "m" + sec + "s";
        return sec + "s";
    }

    private void showText(String title, String sub, String body) {
        TextView tv = new TextView(this);
        tv.setText(body == null || body.length() == 0 ? "（无）" : body);
        tv.setTextSize(11);
        tv.setTextColor(TXT);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setLineSpacing(dp(4), 1f);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(2), dp(4), dp(2), dp(4));
        MaxScroll sc = new MaxScroll(this, (int) (getResources().getDisplayMetrics().heightPixels * 0.55f));
        sc.addView(tv);
        final String fTitle = title;
        final String fSub = sub == null ? "" : sub;
        final String fBody = body == null ? "" : body;
        if (fBody.trim().length() > 0) {
            sheetShow(title, sub, ACCENT, sc, new String[]{"AI 解读"}, new Runnable[]{
                    new Runnable() {
                        @Override public void run() {
                            aiAnalyze("面板内容 · " + fTitle + (fSub.length() > 0 ? " · " + fSub : ""), fBody);
                        }
                    }
            }, 0);
        } else {
            sheetShow(title, sub, ACCENT, sc, null, null, -1);
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ---------------- 列表 ----------------

    private final class RowAdapter extends BaseAdapter {
        @Override public void notifyDataSetChanged() {
            super.notifyDataSetChanged();
            if (glassDock != null) glassDock.refreshBackdrop();
        }

        @Override
        public int getCount() {
            return view.size();
        }

        @Override
        public Object getItem(int i) {
            return view.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int i, View cv, ViewGroup parent) {
            SwipeRow wrap;
            LinearLayout box;
            TextView l1, l2;
            GearView gear;
            if (cv == null) {
                wrap = new SwipeRow(MainActivity.this);
                wrap.setLayoutParams(new AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                TextView markHint = new TextView(MainActivity.this);
                markHint.setText("★");
                markHint.setTextSize(20);
                markHint.setTextColor(ACCENT);
                markHint.setGravity(Gravity.CENTER);
                markHint.setAlpha(0f);
                FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT);
                hp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
                hp.leftMargin = dp(10);
                wrap.addView(markHint, hp);
                wrap.swipeHint = markHint;
                box = new LinearLayout(MainActivity.this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(dp(14), dp(11), dp(14), dp(11));
                box.setBackground(rowGlass);
                FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cp.setMargins(dp(12), dp(4), dp(12), dp(4));
                box.setLayoutParams(cp);
                TypedValue sel = new TypedValue();
                getTheme().resolveAttribute(android.R.attr.selectableItemBackground, sel, true);
                if (sel.resourceId != 0) box.setForeground(getDrawable(sel.resourceId));

                l1 = new TextView(MainActivity.this);
                l1.setTextSize(12);
                l1.setTextColor(TXT);
                l1.setMaxLines(1);
                l1.setEllipsize(TextUtils.TruncateAt.END);

                l1.setPadding(0, 0, dp(24), 0);
                box.addView(l1);
                gear = new GearView(MainActivity.this, DIM, false, 0.60f);
                gear.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Object t = v.getTag();
                        if (!(t instanceof Integer)) return;
                        int pos = (Integer) t;
                        if (pos < 0 || pos >= view.size()) return;
                        Object o = view.get(pos);
                        if (o instanceof Fold && ((Fold) o).n() > 1) foldDetail((Fold) o);
                        else detail(o instanceof Fold ? ((Fold) o).top() : (Row) o);
                    }
                });

                l2 = new TextView(MainActivity.this);
                l2.setTextSize(10);
                l2.setTextColor(DIM);
                l2.setMaxLines(1);
                l2.setEllipsize(TextUtils.TruncateAt.END);
                l2.setPadding(0, dp(3), 0, 0);
                box.addView(l2);

                wrap.addView(box);                     // 先铺提示星，再铺卡片，齿轮后加，否则被卡片背景盖住
                wrap.cardView = box;
                FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(dp(30), dp(30));
                gp.gravity = Gravity.TOP | Gravity.END;
                gp.topMargin = dp(2);
                gp.rightMargin = dp(10);
                wrap.addView(gear, gp);
                wrap.setTag(new Object[]{box, l1, l2, gear});
            } else {
                wrap = (SwipeRow) cv;
                Object[] tag = (Object[]) wrap.getTag();
                box = (LinearLayout) tag[0];
                l1 = (TextView) tag[1];
                l2 = (TextView) tag[2];
                gear = (GearView) tag[3];
            }

            Row r;
            int cnt = 0;
            Object item = view.get(i);
            if (item instanceof Fold) {
                Fold f = (Fold) item;
                r = f.top();
                cnt = f.n();
            } else {
                r = (Row) item;
            }
            wrap.pos = i;
            boolean sel = itemPicked(item);
            box.setBackground(sel ? rowGlassSel : rowGlass);
            box.setTranslationX(0f);
            if (wrap.swipeHint != null) wrap.swipeHint.setAlpha(0f);

            int c = COLOR.containsKey(r.cat) ? COLOR.get(r.cat) : TXT;
            if (r.isErr()) c = COLOR.get("ERR");
            String dg = r.danger();

            String time = r.ts.length() >= 19 ? r.ts.substring(11, 19) : r.ts;
            SpannableStringBuilder sb = new SpannableStringBuilder();
            int a;
            if (sel) {
                a = sb.length();
                sb.append("✓ ");
                sb.setSpan(new ForegroundColorSpan(ACCENT), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new StyleSpan(Typeface.BOLD), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (followed(r)) {
                a = sb.length();
                sb.append("★ ");
                sb.setSpan(new ForegroundColorSpan(COLOR.get("OPS")), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new StyleSpan(Typeface.BOLD), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (markedKeys.contains(r.raw)) {
                a = sb.length();
                sb.append("★ ");
                sb.setSpan(new ForegroundColorSpan(ACCENT), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new StyleSpan(Typeface.BOLD), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            a = sb.length();
            sb.append(time).append(' ');
            sb.setSpan(new ForegroundColorSpan(DIM), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (dg != null) {
                a = sb.length();
                sb.append('⚠').append(dg).append(' ');
                sb.setSpan(new ForegroundColorSpan(RISK), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new StyleSpan(Typeface.BOLD), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            a = sb.length();
            sb.append(r.cat);
            sb.setSpan(new ForegroundColorSpan(c), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new StyleSpan(Typeface.BOLD), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            a = sb.length();
            sb.append(' ').append(r.act);
            sb.setSpan(new ForegroundColorSpan(DIM), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            a = sb.length();
            sb.append(' ').append(r.target);
            sb.setSpan(new ForegroundColorSpan(TXT), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (cnt > 1) {
                a = sb.length();
                sb.append("  ×").append(String.valueOf(cnt));
                sb.setSpan(new ForegroundColorSpan(COLOR.get("PRC")), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new StyleSpan(Typeface.BOLD), a, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            l1.setText(sb);
            linkPkgs(l1, sb);

            l2.setTextColor(dg != null ? RISK : DIM);
            linkPkgs(l2, r.detail.length() == 0 ? "—" : r.detail);

            gear.setTag(i);
            gear.setVisibility(rowGear ? View.VISIBLE : View.GONE);
            return wrap;
        }
    }
}
