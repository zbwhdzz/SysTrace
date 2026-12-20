# 解析 logcat -v epoch 输出 -> 10 列规范 TSV
# 入参：-v cat=EVT|FRM  -v bid=<bootid>  -v off=<秒偏移>  -v tzs=<+0800>
# 改进：
#   1) 用 am_proc_start 建立 pid -> 进程名/uid 映射，回填第 5/6 列（以前写死 "-"）
#   2) 没见过的 pid 兜底读 /proc/<pid>/comm 与 /proc/<pid>/status（只读一次并缓存）
#   3) 亮屏/熄屏/锁屏事件映射成直观动作 SCREEN_ON / SCREEN_OFF / UNLOCK / LOCK

NF < 5 { next }

{
    e = $1 + 0
    if (e < 1000000000) next          # 跳过 "--------- beginning of xxx"

    pid = $2 + 0
    msg = $0
    sub(/^ *[0-9.]+ +[0-9]+ +[0-9]+ +[A-Z] +/, "", msg)
    if (msg == $0) next

    tag = msg
    sub(/:.*/, "", tag)
    body = msg
    sub(/^[^:]*: */, "", body)
    body = cut(body, 400)

    # am_proc_start: [user,pid,uid,processName,type,component] -> 记进映射表
    if (tag == "am_proc_start" && body ~ /^\[/) {
        s = body
        gsub(/[][]/, "", s)
        n = split(s, a, ",")
        if (n >= 4 && a[2] + 0 > 0) {
            mapUid[a[2] + 0] = a[3] + 0
            mapProc[a[2] + 0] = a[4]
        }
    }

    uidcol = "-"
    proccol = "-"
    if (pid > 0) {
        if (pid in mapProc) {
            uidcol = mapUid[pid]
            proccol = mapProc[pid]
        } else {
            proccol = procOf(pid)
            uidcol = uidOf(pid)
        }
    }

    # 事件动作改名：亮屏/熄屏/解锁/锁屏
    outact = tag
    if (tag == "screen_toggled" || tag == "power_screen_state") {
        outact = screenAct(tag, body)
        body = "tag=" tag ";state=" body
    } else if (tag ~ /^keyguard_/) {
        outact = keyguardAct(tag)
        body = "tag=" tag ";state=" body
    }

    ms = int(e * 1000 + 0.5)
    ep = sprintf("%.0f", ms)
    printf "%s\t%s\t%s\t%d\t%s\t%s\t%s\t%s\t%s\t%s\n", \
        isotime(int(e), ms % 1000), ep, bid, pid, uidcol, esc(proccol), \
        cat, outact, tgt(tag, body), esc(body)
}

function screenAct(tag, body,   b, s, a, n) {
    # power_screen_state 的 state=[1,0,...]=亮屏 / [0,2,...]=熄屏，第一位才是屏幕状态；
    # 不能按整串里有没有 0 判断，否则 [1,0,0,0,141] 会被误判成 SCREEN_OFF。
    if (tag == "power_screen_state" && body ~ /^\[/) {
        s = body
        gsub(/[][]/, "", s)
        split(s, a, ",")
        if (a[1] + 0 == 1) return "SCREEN_ON"
        if (a[1] + 0 == 0) return "SCREEN_OFF"
    }
    b = tolower(body)
    if (b ~ /(^|[^a-z0-9])0($|[^a-z0-9])/ || b ~ /off|sleep/) return "SCREEN_OFF"
    return "SCREEN_ON"
}

function keyguardAct(tag) {
    if (tag ~ /hidden|done|cancel|dismiss/) return "UNLOCK"
    if (tag ~ /shown|show/) return "LOCK"
    return "KEYGUARD"
}

# 读 /proc/<pid>/comm 作为进程名（只读一次）
function procOf(p,   f, line) {
    if (p in missProc) return "-"
    if (p in cacheProc) return cacheProc[p]
    f = "/proc/" p "/comm"
    if ((getline line < f) > 0) {
        close(f)
        gsub(/[ \t]/, "_", line)
        if (length(line) > 0) { cacheProc[p] = line; return line }
    }
    close(f)
    missProc[p] = 1
    return "-"
}

# 读 /proc/<pid>/status 的 Uid 行，只读一次
function uidOf(p,   f, line, n, a) {
    if (p in missUid) return "-"
    if (p in cacheUid) return cacheUid[p]
    f = "/proc/" p "/status"
    while ((getline line < f) > 0) {
        if (line ~ /^Uid:/) {
            split(line, a, /[ \t]+/)
            close(f)
            cacheUid[p] = a[2]
            return a[2]
        }
    }
    close(f)
    missUid[p] = 1
    return "-"
}

# 事件缓冲区（-b events）body 形如 [0,123,456,com.foo/.Bar,...]，把组件/包名捞出来当 target；
# 框架流 body 是普通文本（Start proc 1234:com.foo/u0a1 for content provider {com.foo/com.foo.P}）
function tgt(tag, body,   n, a, i, s) {
    if (body ~ /^\[/) {
        gsub(/[][]/, "", body)
        n = split(body, a, ",")
        # 1) 带斜杠的组件优先：com.foo/.Bar
        for (i = 1; i <= n; i++)
            if (a[i] ~ /^[A-Za-z0-9_.]+\/[A-Za-z0-9_.$]+$/) return a[i]
        # 2) 包名 / 进程名：com.foo、com.foo:remote
        for (i = 1; i <= n; i++)
            if (a[i] ~ /^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+(:[A-Za-z0-9_.]+)?$/) return a[i]
        return "-"
    }
    i = index(body, "{")
    if (i > 0) {
        s = substr(body, i + 1)
        if (match(s, /[A-Za-z0-9_.]+\/[A-Za-z0-9_.$]+/)) return substr(s, RSTART, RLENGTH)
    }
    if (match(body, /Start proc [0-9]+:[A-Za-z0-9_.]+/)) {
        s = substr(body, RSTART, RLENGTH)
        sub(/^Start proc [0-9]+:/, "", s)
        return s
    }
    if (match(body, /(ANR in|Force stop|Killing|Process) [A-Za-z0-9_.]+/)) {
        s = substr(body, RSTART, RLENGTH)
        sub(/^[A-Za-z]+( [a-z]+)? /, "", s)
        return s
    }
    return "-"
}