package com.systrace.hook.ui;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;

/**
 * 自带 Key 的日志解读：只把用户点开的那一条记录发到用户自己填写的 OpenAI 兼容接口。
 * Key 只保存在 App 私有 SharedPreferences，不写日志、不拼进 URL。
 */
final class AiExplain {
    static final String DEFAULT_URL = "https://api.deepseek.com/v1/chat/completions";
    static final String DEFAULT_MODEL = "deepseek-chat";

    private AiExplain() {
    }

    interface Callback {
        void done(String text, String error);
    }

    static String url(SharedPreferences sp) {
        String s = sp.getString("ai.url", "");
        if (s == null || s.trim().length() == 0) return DEFAULT_URL;
        return s.trim();
    }

    static String model(SharedPreferences sp) {
        String s = sp.getString("ai.model", "");
        if (s == null || s.trim().length() == 0) return DEFAULT_MODEL;
        return s.trim();
    }

    static String key(SharedPreferences sp) {
        String s = sp.getString("ai.key", "");
        return s == null ? "" : s.trim();
    }

    static boolean configured(SharedPreferences sp) {
        return key(sp).length() > 0;
    }

    /** 允许填完整 /chat/completions、填到 /v1、或只填域名，统一补成 chat/completions 地址 */
    static String endpoint(String raw) {
        String u = raw == null ? "" : raw.trim();
        if (u.length() == 0) u = DEFAULT_URL;
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (!u.startsWith("https://")) return u;
        if (u.endsWith("/chat/completions")) return u;
        if (u.endsWith("/v1")) return u + "/chat/completions";
        return u + "/v1/chat/completions";
    }

    static String prompt(Row r) {
        StringBuilder sb = new StringBuilder();
        sb.append("时间：").append(r.ts).append('\n');
        sb.append("开机ID：").append(r.boot).append('\n');
        sb.append("进程：").append(r.proc).append("（pid=").append(r.pid)
                .append(", uid=").append(r.uid).append("）\n");
        sb.append("分类：").append(r.cat).append(" · 动作：").append(r.act).append('\n');
        sb.append("对象：").append(r.target).append('\n');
        sb.append("细节：").append(r.detail == null ? "" : r.detail).append('\n');
        return sb.toString();
    }

    /** 给所有 AI 解读共用的系统提示词：说明 SysTrace 背景、日志格式、用户主动操作的正常情况，以及统一回答框架 */
    static final String SYSTEM_PROMPT =
            "你是安卓系统日志分析助手，服务于用户自己安装的本地审计工具 SysTrace（Magisk + LSPosed，依赖 root，用于查看系统活动，不参与恶意行为）。\n"
            + "日志通常为 10 列 TSV：时间、epochMs、boot、pid、uid、进程、分类、动作、对象(target)、细节(detail)。\n"
            + "分类：EVT 系统事件；FRM 框架日志；KRN 内核；SET 系统设置写入；ACT 活动起停；PRC 进程生死；PKG 安装包；PER 权限；OPS AppOps；WIN 窗口；SVC 服务；ALM 闹钟；JOB 任务；PWR 电源/锁屏；NTF 通知；CLP 剪贴板；NET 网络；EXE 执行；SYS 审计工具自身系统行。\n"
            + "重要前提（避免误判）：\n"
            + "- 用户会主动使用 root、LSPosed、模块和系统调试工具，很多权限授予、系统设置写入、模块加载、进程/服务起停是用户自己的调试或测试行为，不要仅凭 root、系统级、敏感权限就判定为异常或恶意。\n"
            + "- 以下通常是 SysTrace 自己产生的正常行：SYS 分类下的 BOOT/START/PAUSE/RESUME/MARK/RECOVER/GAP/LOSS/HOOK_*；NTF POST com.systrace.hook ch=systrace_live（流体云通知刷新）；SVC START com.systrace.hook/.ui.IslandService（点流体云标记按钮）；涉及 com.systrace.hook 的窗口/权限行；uid 10505。\n"
            + "- 因果链按同 pid/包/组件/±2 秒窗口归集，是近似归因，不代表绝对因果；统计与差异只基于提交的汇总或窗口数据。\n"
            + "回答框架：\n"
            + "1. 先一句话给结论（发生了什么、或整体是否正常）。\n"
            + "2. 再给 3-6 条短句：谁对谁做了什么；涉及的应用/组件/设置项有什么用；属于正常还是值得注意及理由；可能原因或下一步建议。\n"
            + "3. 多条日志/上下文/因果链：先总览时间顺序和重复模式，再挑关键异常；统计/差异：先讲总体趋势，再讲变化最大的项。\n"
            + "4. 用通俗中文，解释专业名词；不堆砌原日志；不夸大风险。\n"
            + "5. 字段截断（末尾…）、缺失或数据不足时明确说无法确定，不要编造。";

    /** 一次可取消的 AI 请求句柄：取消时断开连接，回调不再回传结果 */
    static final class Request {
        private volatile HttpURLConnection conn;
        private volatile InputStream input;
        private volatile boolean canceled;

        synchronized void bind(HttpURLConnection c) {
            if (canceled) {
                try { c.disconnect(); } catch (Throwable ignored) { }
            } else {
                conn = c;
            }
        }

        synchronized void bindInput(InputStream in) {
            if (canceled) {
                try { in.close(); } catch (Throwable ignored) { }
            } else {
                input = in;
            }
        }

        synchronized void release(HttpURLConnection c) {
            if (conn == c) conn = null;
        }

        void cancel() {
            canceled = true;
            HttpURLConnection c;
            InputStream in;
            synchronized (this) {
                c = conn; conn = null;
                in = input; input = null;
            }
            if (in != null) {
                try { in.close(); } catch (Throwable ignored) { }
            }
            if (c != null) {
                try { c.disconnect(); } catch (Throwable ignored) { }
            }
        }

        boolean isCanceled() { return canceled; }
    }

    static final class Usage {
        final int promptTokens;
        final int completionTokens;
        final int totalTokens;
        final boolean estimated;

        Usage(int p, int c, int t, boolean est) {
            promptTokens = p;
            completionTokens = c;
            totalTokens = t;
            estimated = est;
        }
    }

    interface StreamCallback {
        void onDelta(String fullText, String delta);
        void onDone(String text, String error, boolean canceled, Usage usage);
    }

    /** 粗略估算 token：接口没返回 usage（例如中途停止）时用，界面会明确标成估算 */
    static int estimateTokens(String s) {
        if (s == null || s.length() == 0) return 0;
        int cjk = 0, other = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if ((ch >= 0x2E80 && ch <= 0x9FFF) || (ch >= 0xF900 && ch <= 0xFAFF)
                    || (ch >= 0xFF00 && ch <= 0xFFEF)) cjk++;
            else other++;
        }
        return (int) Math.ceil(cjk * 0.7 + other / 4.0);
    }

    static Usage estimateUsage(String scene, String content, String output) {
        String sc = scene == null ? "" : scene;
        String in = SYSTEM_PROMPT + "\n" + sceneGuide(sc) + "\n" + (content == null ? "" : content);
        int p = estimateTokens(in);
        int c = estimateTokens(output == null ? "" : output);
        return new Usage(p, c, p + c, true);
    }

    static Request explain(final SharedPreferences sp, final Row r, final Callback cb) {
        return explainText(sp, "单条日志", prompt(r), cb);
    }

    /** 每个页面/入口的专属任务说明：不只给场景名，还明确告诉模型当前该看什么、怎么回答 */
    static String sceneGuide(String scene) {
        String s = scene == null ? "" : scene;
        if (s.contains("今日统计") || s.startsWith("统计")) {
            return "解读这份今日统计：先一句话概括今天总量与整体活跃度，再说明主要分类占比和峰值小时，点出最活跃或异常的应用/来源，最后说明数据完整度与有无 GAP/LOSS；不要逐项复述所有数字。";
        }
        if (s.contains("差异报告")) {
            return "解读这份今天 vs 昨天的差异报告：先一句话总结整体变化方向与幅度，再列出增加最多、减少最多的分类/对象/进程，结合时间说明可能原因，并区分正常波动与值得注意的异常；只基于报告数据，不编造。";
        }
        if (s.contains("隐私时间线")) {
            return "解读这份隐私时间线：聚焦剪贴板 CLP、通知 NTF、权限 PER、当前加载窗口等隐私相关记录，按应用/权限/时间归纳主要行为与集中点，指出值得注意或需要确认的项；提醒这是用户自己的本地审计数据，部分内容可能截断，不要仅凭敏感权限就判恶意。";
        }
        if (s.contains("因果链")) {
            return "解读这条因果链（±2 秒近似归因）：先说明主事件是什么，再按时间顺序梳理同 pid/包/组件附近的前置动作与后续结果，区分直接相关与可能只是并发的记录；强调这是近似归因不是绝对因果，没有明显因果就直说。";
        }
        if (s.contains("前后 10 秒")) {
            return "解读这组「前后 10 秒」上下文：以标▶或标题中的中心事件为锚点，按时间顺序说明事件前发生了什么、中心事件做了什么、之后有什么结果；指出可能触发它的前置动作、受影响的组件/设置，以及无关噪声；不要把时间接近强行说成因果。";
        }
        if (s.contains("完整原文") || s.toLowerCase().contains("raw")) {
            return "解读这条 raw 原始日志：按 10 列字段说明时间、进程/pid/uid、分类/动作、对象、细节分别代表什么，检查字段是否缺失或被截断（末尾…或空值），再说明这条记录的含义、正常还是值得注意；不要补全不存在的字段。";
        }
        if (s.contains("App 档案")) {
            return "解读这份应用档案：先一句话概括这个包的整体活动，再分点说明安装/更新、权限、组件/进程/服务、近期活动与关注点；结合用户会主动调试、使用 root/LSPosed 的前提，不要把系统级或权限行为直接判恶意。";
        }
        if (s.contains("体检")) {
            return "解读这份自检/体检结果：先指出总体是否健康，再按严重程度列出异常项、可能原因和可执行的排查/修复建议；正常项一句话带过。";
        }
        if (s.contains("进程时间线")) {
            return "解读这份进程时间线：概括该 pid 在时间范围内的生命周期（启动、活动、退出/异常），指出关键转折点、关联应用和值得注意的行为。";
        }
        if (s.contains("丢失") || s.contains("断档")) {
            return "解读这份丢失与断档列表：说明 LOSS/GAP 的类型、发生时间与数量，评估对审计数据完整性的影响，区分队列溢出丢行与采集中断，并给出是否需要处理的建议。";
        }
        if (s.contains("单条日志")) {
            return "解读这一条日志：先用一句话说清发生了什么，再按「谁对谁做了什么 / 对象或设置项有什么作用 / 正常还是值得注意及理由 / 可能原因或建议」分点解释；如果属于用户主动调试、SysTrace 自身或系统正常行为要明确说明。";
        }
        if (s.contains("多选日志")) {
            return "解读这组多选日志：先一句话总览勾选记录的整体情况（条数、时间跨度、主要分类/应用），再归纳重复模式或最值得注意的几条及原因，挑出可能需要进一步查看的项；不要逐条复述全部记录，没有异常也要说明。";
        }
        if (s.contains("当前显示列表")) {
            return "解读当前界面显示/筛选出的日志列表：先一句话概括整体情况（条数、时间范围、主导分类与进程），再总结规律、重复事件和最值得注意的几条，指出用户当前视图反映的主要活动；不要逐条复述，数据不足或截断要说明。";
        }
        if (s.contains("我的标记")) {
            return "解读我的标记列表：这些是用户主动打星或点流体云标记而长期保存的原日志；先总览条数、时间与涉及应用，再逐条或归类说明每次标记时的关键行为/关注点，帮助用户回忆起为什么关注它们。";
        }
        if (s.contains("已选记录")) {
            return "解读已选记录列表：先概括勾选了哪些类型、时间段和应用的记录，再指出其中主要行为与最值得注意的项。";
        }
        if (s.contains("只看 pid") || s.contains("只看 uid") || s.contains("只看它")) {
            return "解读这份按进程/uid/应用过滤出的窗口日志：先概括该对象的总体活动，再按时间或分类总结主要行为、频率、异常点和关联组件。";
        }
        if (s.contains("列表") || s.contains("事件")) {
            return "解读这份列表：先一句话总览条数以及时间/分类/应用分布，再总结重复规律和最值得注意的几条及理由，不要逐条罗列全部内容。";
        }
        return "解读这份面板或文本内容：先说明它是什么、整体是否正常或有哪些关键信息，再分点指出重点、异常/风险点（如有）和下一步建议；不臆测缺失内容。";
    }

    /** 通用的 AI 解读：scene 描述用户从哪个页面/操作提交，content 是日志、多选列表、因果链、统计或面板文本；返回可取消句柄 */
    static Request explainText(final SharedPreferences sp, final String scene, final String content, final Callback cb) {
        final Request req = new Request();
        final String rawUrl = url(sp);
        final String model = model(sp);
        final String apiKey = key(sp);
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection c = null;
                try {
                    if (apiKey.length() == 0) {
                        if (!req.isCanceled()) cb.done(null, "还没有填写 API Key");
                        return;
                    }
                    if (!rawUrl.startsWith("https://")) {
                        if (!req.isCanceled()) cb.done(null, "接口地址必须以 https:// 开头");
                        return;
                    }
                    String ep = endpoint(rawUrl);
                    URL url = new URL(ep);
                    c = (HttpURLConnection) url.openConnection();
                    req.bind(c);
                    if (req.isCanceled()) return;
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(45000);
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    c.setRequestProperty("Accept", "application/json");
                    c.setRequestProperty("Authorization", "Bearer " + apiKey);
                    c.setRequestProperty("User-Agent", "SysTrace/6.92");

                    JSONObject body = new JSONObject();
                    body.put("model", model);
                    body.put("stream", false);
                    body.put("temperature", 0.2);
                    JSONArray msgs = new JSONArray();
                    JSONObject sys = new JSONObject();
                    sys.put("role", "system");
                    sys.put("content", SYSTEM_PROMPT);
                    msgs.put(sys);
                    JSONObject usr = new JSONObject();
                    usr.put("role", "user");
                    String sc = scene == null ? "SysTrace 页面内容" : scene;
                    usr.put("content", "【分析场景】" + sc
                            + "\n【本场景任务】" + sceneGuide(sc)
                            + "\n\n【提交内容】\n" + (content == null ? "" : content)
                            + "\n\n请严格按【本场景任务】和系统提示里的回答框架，用中文解读上面的内容。");
                    msgs.put(usr);
                    body.put("messages", msgs);

                    byte[] outb = body.toString().getBytes("UTF-8");
                    OutputStream os = c.getOutputStream();
                    if (req.isCanceled()) return;
                    os.write(outb);
                    os.flush();
                    os.close();
                    if (req.isCanceled()) return;

                    int code = c.getResponseCode();
                    if (req.isCanceled()) return;
                    InputStream is = (code >= 200 && code < 300) ? c.getInputStream() : c.getErrorStream();
                    String resp = readAll(is);
                    if (req.isCanceled()) return;
                    if (code < 200 || code >= 300) {
                        String msg = resp;
                        try {
                            JSONObject er = new JSONObject(resp);
                            JSONObject e = er.optJSONObject("error");
                            if (e != null && e.optString("message").length() > 0) msg = e.optString("message");
                        } catch (Throwable ignored) {
                        }
                        if (msg != null && msg.length() > 400) msg = msg.substring(0, 400) + "…";
                        cb.done(null, "HTTP " + code + "：" + (msg == null ? "" : msg));
                        return;
                    }
                    JSONObject jo = new JSONObject(resp);
                    JSONArray ch = jo.optJSONArray("choices");
                    String text = null;
                    if (ch != null && ch.length() > 0) {
                        JSONObject m = ch.getJSONObject(0).optJSONObject("message");
                        if (m != null) text = m.optString("content", "");
                    }
                    if (text == null || text.trim().length() == 0) {
                        text = jo.optString("output_text", "");
                    }
                    if (text == null || text.trim().length() == 0) {
                        cb.done(null, "接口返回里没有 choices[0].message.content，请确认是 OpenAI 兼容的 /chat/completions 接口");
                        return;
                    }
                    cb.done(text.trim(), null);
                } catch (SocketTimeoutException te) {
                    if (!req.isCanceled()) cb.done(null, "请求超时：检查网络或接口地址");
                } catch (Throwable th) {
                    if (!req.isCanceled()) {
                        String msg = th.getMessage();
                        cb.done(null, "请求失败：" + th.getClass().getSimpleName()
                                + (msg != null && msg.length() > 0 ? " - " + msg : ""));
                    }
                } finally {
                    if (c != null) {
                        req.release(c);
                        try { c.disconnect(); } catch (Throwable ignored) { }
                    }
                }
            }
        }, "SysTraceAI");
        worker.setDaemon(true);
        worker.start();
        return req;
    }

    /** 流式请求：边收边显示；取消时直接关闭流和连接，让服务端停止继续生成，不会等完整答案回来再丢弃 */
    static Request explainStream(final SharedPreferences sp, final String scene, final String content, final StreamCallback cb) {
        final Request req = new Request();
        final String rawUrl = url(sp);
        final String model = model(sp);
        final String apiKey = key(sp);
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection c = null;
                StringBuilder full = new StringBuilder();
                Usage usage = null;
                try {
                    if (apiKey.length() == 0) {
                        cb.onDone(null, "还没有填写 API Key", false, null);
                        return;
                    }
                    if (!rawUrl.startsWith("https://")) {
                        cb.onDone(null, "接口地址必须以 https:// 开头", false, null);
                        return;
                    }
                    URL url = new URL(endpoint(rawUrl));
                    c = (HttpURLConnection) url.openConnection();
                    req.bind(c);
                    if (req.isCanceled()) return;
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(60000);
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    c.setRequestProperty("Accept", "text/event-stream, application/json");
                    c.setRequestProperty("Authorization", "Bearer " + apiKey);
                    c.setRequestProperty("User-Agent", "SysTrace/6.94");

                    JSONObject body = new JSONObject();
                    body.put("model", model);
                    body.put("stream", true);
                    JSONObject sopts = new JSONObject();
                    sopts.put("include_usage", true);
                    body.put("stream_options", sopts);
                    body.put("temperature", 0.2);
                    JSONArray msgs = new JSONArray();
                    JSONObject sys = new JSONObject();
                    sys.put("role", "system");
                    sys.put("content", SYSTEM_PROMPT);
                    msgs.put(sys);
                    JSONObject usr = new JSONObject();
                    usr.put("role", "user");
                    String sc = scene == null ? "SysTrace 页面内容" : scene;
                    usr.put("content", "【分析场景】" + sc
                            + "\n【本场景任务】" + sceneGuide(sc)
                            + "\n\n【提交内容】\n" + (content == null ? "" : content)
                            + "\n\n请严格按【本场景任务】和系统提示里的回答框架，用中文解读上面的内容。");
                    msgs.put(usr);
                    body.put("messages", msgs);
                    byte[] outb = body.toString().getBytes("UTF-8");
                    OutputStream os = c.getOutputStream();
                    if (req.isCanceled()) return;
                    os.write(outb);
                    os.flush();
                    os.close();
                    if (req.isCanceled()) return;

                    int code = c.getResponseCode();
                    if (req.isCanceled()) return;
                    if (code < 200 || code >= 300) {
                        String resp = readAll(c.getErrorStream());
                        if (req.isCanceled()) return;
                        String msg = resp;
                        try {
                            JSONObject er = new JSONObject(resp);
                            JSONObject e = er.optJSONObject("error");
                            if (e != null && e.optString("message").length() > 0) msg = e.optString("message");
                        } catch (Throwable ignored) { }
                        if (msg != null && msg.length() > 400) msg = msg.substring(0, 400) + "…";
                        cb.onDone(null, "HTTP " + code + "：" + (msg == null ? "" : msg), false, null);
                        return;
                    }
                    InputStream is = c.getInputStream();
                    req.bindInput(is);
                    if (req.isCanceled()) return;
                    java.io.BufferedReader br = new java.io.BufferedReader(
                            new java.io.InputStreamReader(is, "UTF-8"));
                    String line;
                    boolean geminiChunk = false;
                    while ((line = br.readLine()) != null) {
                        if (req.isCanceled()) return;
                        String t = line.trim();
                        if (t.length() == 0 || t.startsWith(":")) continue;

                        // 少数兼容接口忽略 stream:true，直接返回一个完整 JSON
                        if (t.startsWith("{") && !t.startsWith("data:")) {
                            StringBuilder jb = new StringBuilder(t);
                            String l2;
                            while ((l2 = br.readLine()) != null) {
                                if (req.isCanceled()) return;
                                jb.append('\n').append(l2);
                            }
                            JSONObject jo = new JSONObject(jb.toString());
                            Usage u0 = parseUsage(jo);
                            String txt = extractContent(jo);
                            if (req.isCanceled()) return;
                            if (txt == null || txt.length() == 0) {
                                cb.onDone(null, "接口返回里没有内容", false, u0);
                                return;
                            }
                            cb.onDelta(txt, txt);
                            if (!req.isCanceled()) cb.onDone(txt, null, false, u0);
                            return;
                        }

                        if (!t.startsWith("data:")) continue;
                        String data = t.substring(5).trim();
                        if (data.length() == 0) continue;
                        if ("[DONE]".equals(data)) break;
                        JSONObject jo;
                        try { jo = new JSONObject(data); } catch (Throwable pe) { continue; }
                        Usage uNow = parseUsage(jo);
                        if (uNow != null) usage = uNow;
                        JSONObject er = jo.optJSONObject("error");
                        if (er != null && er.optString("message").length() > 0) {
                            if (!req.isCanceled()) cb.onDone(full.length() > 0 ? full.toString() : null, er.optString("message"), false, usage);
                            return;
                        }
                        JSONArray ch = jo.optJSONArray("choices");
                        if (ch == null || ch.length() == 0) continue;
                        JSONObject choice = ch.optJSONObject(0);
                        if (choice == null) continue;
                        String piece = null;
                        JSONObject delta = choice.optJSONObject("delta");
                        if (delta != null && delta.has("content") && !delta.isNull("content")) {
                            piece = delta.optString("content", "");
                        }
                        if (piece == null || piece.length() == 0) {
                            JSONObject msg = choice.optJSONObject("message");
                            if (msg != null) piece = msg.optString("content", "");
                        }
                        if (piece != null && piece.length() > 0) {
                            full.append(piece);
                            if (req.isCanceled()) return;
                            cb.onDelta(full.toString(), piece);
                        }
                    }
                    if (req.isCanceled()) return;
                    String out = full.toString().trim();
                    if (out.length() == 0) {
                        cb.onDone(null, "接口没有返回生成内容（可能不支持流式，或模型名/接口地址不对）", false, usage);
                        return;
                    }
                    cb.onDone(out, null, false, usage);
                } catch (SocketTimeoutException te) {
                    if (!req.isCanceled()) {
                        String part = full.toString().trim();
                        if (part.length() > 0) cb.onDone(part, "生成中断：等待超时", false, usage);
                        else cb.onDone(null, "请求超时：检查网络或接口地址", false, usage);
                    }
                } catch (Throwable th) {
                    if (!req.isCanceled()) {
                        String msg = th.getMessage();
                        String err = "请求失败：" + th.getClass().getSimpleName()
                                + (msg != null && msg.length() > 0 ? " - " + msg : "");
                        String part = full.toString().trim();
                        if (part.length() > 0) cb.onDone(part, err, false, usage);
                        else cb.onDone(null, err, false, usage);
                    }
                } finally {
                    if (c != null) {
                        req.release(c);
                        try { c.disconnect(); } catch (Throwable ignored) { }
                    }
                }
            }
        }, "SysTraceAI");
        worker.setDaemon(true);
        worker.start();
        return req;
    }

    private static Usage parseUsage(JSONObject jo) {
        JSONObject u = jo == null ? null : jo.optJSONObject("usage");
        if (u == null) return null;
        int p = u.optInt("prompt_tokens", 0);
        int c = u.optInt("completion_tokens", 0);
        int t = u.optInt("total_tokens", p + c);
        if (t <= 0 && p <= 0 && c <= 0) return null;
        if (t <= 0) t = p + c;
        return new Usage(p, c, t, false);
    }

    private static String extractContent(JSONObject jo) {
        JSONArray ch = jo.optJSONArray("choices");
        if (ch != null && ch.length() > 0) {
            JSONObject choice = ch.optJSONObject(0);
            if (choice != null) {
                JSONObject msg = choice.optJSONObject("message");
                if (msg != null) {
                    String s = msg.optString("content", "");
                    if (s.length() > 0) return s;
                }
                JSONObject delta = choice.optJSONObject("delta");
                if (delta != null) {
                    String s = delta.optString("content", "");
                    if (s.length() > 0) return s;
                }
            }
        }
        return jo.optString("output_text", "");
    }

    private static String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) {
            bos.write(buf, 0, n);
            if (bos.size() > 512 * 1024) break;
        }
        try {
            is.close();
        } catch (Throwable ignored) {
        }
        return new String(bos.toByteArray(), "UTF-8");
    }
}
