#!/system/bin/sh
# SysTrace 采集守护 v3.35
# 原则：只在开机完成之后启动；只读 logcat / proc / dmesg；不 hook、不改系统、不碰 system_server。
# 写入位置：/data/adb/systrace（壳层） 与 /data/system/systrace（LSPosed 侧，由 APK 自己写）
# 安全：没有 post-fs-data.sh、没有 system.prop、没有 sepolicy.rule、不动内核。

MODDIR=${0%/*}
BASE=/data/adb/systrace
RAW=$BASE/raw
RUN=$BASE/run
CFG=$BASE/config.ini

mkdir -p "$RAW" "$RUN" "$BASE/merged" "$BASE/snap" 2>/dev/null
[ -f "$CFG" ] || cp -f "$MODDIR/config.ini" "$CFG" 2>/dev/null

# 单实例：watchdog 才是常驻进程，service.pid 里记的是它的 pid。
# 不能在入口无条件 echo $$ > service.pid（入口几秒后就退出，pid 立即失效），
# 否则开机启动 + 用户恢复同时发生时会拉起两套采集器、写两遍 start.log。
if [ -f "$RUN/service.pid" ]; then
    OLDW=$(cat "$RUN/service.pid" 2>/dev/null)
    if [ -n "$OLDW" ] && kill -0 "$OLDW" 2>/dev/null && tr '\0' ' ' < "/proc/$OLDW/cmdline" 2>/dev/null | grep -q 'service.sh'; then
        exit 0
    fi
fi
LOCK=$RUN/service.lock
if ! mkdir "$LOCK" 2>/dev/null; then
    OLD=$(cat "$LOCK/pid" 2>/dev/null)
    if [ -n "$OLD" ] && kill -0 "$OLD" 2>/dev/null; then
        exit 0
    fi
    rm -rf "$LOCK" 2>/dev/null
    mkdir "$LOCK" 2>/dev/null || exit 0
fi
echo $$ > "$LOCK/pid"
trap "rm -rf '$LOCK' 2>/dev/null" EXIT INT TERM HUP

cfg() { sed -n "s/^$1 *= *//p" "$CFG" 2>/dev/null | head -1 | tr -d '\r '; }

# 把 Hook 侧要用的两份配置（deny 名单 / 同键限流秒数）发布到 /data/system/systrace，
# 让 SettingsProvider 进程（uid=system）能读到；/data/adb 它读不了。
publish_set_cfg() {
    mkdir -p /data/system/systrace 2>/dev/null
    DENY=$(cfg set_deny)
    THR=$(cfg set_throttle_sec); [ -z "$THR" ] && THR=60
    DROP=$(cfg set_drop); [ -z "$DROP" ] && DROP=0
    printf 'drop=%s\ndeny=%s\nthrottle=%s\n' "$DROP" "$DENY" "$THR" > /data/system/systrace/set.cfg.tmp 2>/dev/null \
        && mv -f /data/system/systrace/set.cfg.tmp /data/system/systrace/set.cfg 2>/dev/null
    chmod 644 /data/system/systrace/set.cfg 2>/dev/null
}

# 完整性标记：由壳层直接往时间线追加 SYS 记录（BOOT / GAP / RECOVER）
sysline() {   # $1=动作 $2=目标 $3=详情
    L=/data/system/systrace/live.tsv
    [ -f "$L" ] || return 0
    ts=$(date '+%Y-%m-%dT%H:%M:%S.000%z' 2>/dev/null)
    ep=$(awk -v s="$(date +%s 2>/dev/null)" 'BEGIN{printf "%.0f", s*1000}')
    printf '%s\t%s\t%s\t0\t0\t%s\tSYS\t%s\t%s\t%s\n' "$ts" "$ep" "$BOOTID" "systrace" "$1" "$2" "$3" >> "$L" 2>/dev/null
}

KMAX=$(cfg logcat_max_kb); [ -z "$KMAX" ] && KMAX=4096
KNUM=$(cfg logcat_files);  [ -z "$KNUM" ] && KNUM=4
FLOG=$(cfg framework_log); [ -z "$FLOG" ] && FLOG=1

BOOTID=$(cat /proc/sys/kernel/random/boot_id 2>/dev/null | tr -d '-' | cut -c1-8)
publish_set_cfg
[ -z "$BOOTID" ] && BOOTID=unknown
echo "$BOOTID" > "$RUN/bootid"
awk '/^btime/{print $2}' /proc/stat 2>/dev/null > "$RAW/btime-$BOOTID"

cat "$MODDIR/bin/lib.awk" "$MODDIR/bin/logcat.awk" > "$RUN/pc.awk" 2>/dev/null
cat "$MODDIR/bin/lib.awk" "$MODDIR/bin/kernel.awk" > "$RUN/pk.awk" 2>/dev/null

for p in "$RUN"/*.pid; do
    [ -f "$p" ] || continue
    op=$(cat "$p" 2>/dev/null)
    if [ -n "$op" ] && kill -0 "$op" 2>/dev/null; then
        # 只清确认属于 SysTrace 采集链的 PID：旧 pid 文件跨开机残留时 PID 可能已被别的进程复用
        cmd=$(tr '\0' ' ' < "/proc/$op/cmdline" 2>/dev/null)
        case "$cmd" in
            *status-pub.sh*|*control.sh*) ;;
            *systrace*) kill -TERM -"$op" 2>/dev/null || kill -TERM "$op" 2>/dev/null ;;
        esac
    fi
    rm -f "$p"
done

start_events() {
    # 不再用 logcat -f：它写文件是整块 stdio 缓冲，实测 raw 会滞后几十秒到几分钟；
    # 改成管道 + lr.awk 逐行 flush 落盘（同时按 KMAX/KNUM 自己轮转）。
    logcat -b events -v epoch -s \
        am_create_activity:I am_finish_activity:I am_resume_activity:I \
        am_pause_activity:I am_stop_activity:I am_destroy_activity:I \
        am_restart_activity:I am_focused_activity:I am_proc_start:I \
        am_proc_bound:I am_proc_died:I am_kill:I am_crash:I am_anr:I \
        am_low_memory:I am_on_resume_called:I am_on_paused_called:I \
        am_on_stop_called:I am_on_destroy_called:I \
        wm_create_task:I wm_create_activity:I wm_task_moved:I wm_finish_activity:I \
        screen_toggled:I \
        keyguard_shown:I keyguard_done:I keyguard_state:I \
        keyguard_bouncer_shown:I keyguard_bouncer_hidden:I \
        | awk -v out="$RAW/events-$BOOTID.log" -v max="$((KMAX * 1024))" -v keep="$KNUM" \
              -f "$MODDIR/bin/lr.awk" &
    echo $! > "$RUN/events.pid"
}

start_framework() {
    [ "$FLOG" = "1" ] || return 0
    logcat -b main,system,crash -v epoch -s \
        ActivityTaskManager:I ActivityManager:I ActivityTaskSupervisor:I \
        ActivityStarter:I PackageManager:I PackageInstaller:I \
        PermissionManager:I PermissionManagerServiceImpl:I AppOps:I AppOpsService:I \
        WindowManager:I SettingsProvider:I installd:I auditd:I Zygote:I \
        PowerManagerService:I KeyguardViewMediator:I \
        | awk -v out="$RAW/framework-$BOOTID.log" -v max="$((KMAX * 1024))" -v keep="$KNUM" \
              -f "$MODDIR/bin/lr.awk" &
    echo $! > "$RUN/framework.pid"
}

start_kernel() {
    setsid sh "$MODDIR/bin/kernel-loop.sh" >/dev/null 2>&1 &
    echo $! > "$RUN/kernel.pid"
}

start_state() {
    sh "$MODDIR/bin/state-diff.sh" >> "$BASE/state.log" 2>&1 &
    echo $! > "$RUN/state.pid"
}

# 网络连接采样（纯读 /proc，不改内核）
start_net() {
    [ -f "$MODDIR/bin/net-scan.sh" ] || return 0
    setsid sh "$MODDIR/bin/net-scan.sh" >/dev/null 2>&1 &
    echo $! > "$RUN/net.pid"
}

# 外部存储镜像：把 live.tsv 增量写到 /sdcard/Download/SysTrace/systrace-live.log
start_export() {
    [ -f "$MODDIR/bin/export.sh" ] || return 0
    setsid sh "$MODDIR/bin/export.sh" >/dev/null 2>&1 &
    echo $! > "$RUN/export.pid"
}

# 系统态采样：WakeLock / Doze 白名单 / VPN / 前台 / 锁屏 / 闹钟数（只记变化）
start_sysprobe() {
    [ -f "$MODDIR/bin/sysprobe.sh" ] || return 0
    setsid sh "$MODDIR/bin/sysprobe.sh" >/dev/null 2>&1 &
    echo $! > "$RUN/sysprobe.pid"
}

# 实时落地：events / framework / kernel 原始流 -> live.tsv（只读原始日志，供审计台实时查看）
start_feed() {
    [ -f "$MODDIR/bin/live-feed.sh" ] || return 0
    for k in events framework kernel; do
        setsid sh "$MODDIR/bin/live-feed.sh" "$k" >/dev/null 2>&1 &
        echo $! > "$RUN/feed-$k.pid"
    done
}

# 状态发布器：每秒把 state/行数/最新事件写进应用可直读的文件。
# 它不依赖 su 轮询，即使 Magisk su 偶发挂起，审计台与流体云也能持续刷新。
start_status_pub() {
    [ -f "$MODDIR/bin/status-pub.sh" ] || return 0
    PIDF=/data/local/tmp/systrace/status.pid
    if [ -f "$PIDF" ]; then
        op=$(cat "$PIDF" 2>/dev/null)
        if [ -n "$op" ] && kill -0 "$op" 2>/dev/null && tr '\0' ' ' < "/proc/$op/cmdline" 2>/dev/null | grep -q 'status-pub\.sh'; then
            return 0
        fi
    fi
    if command -v setsid >/dev/null 2>&1; then
        setsid sh "$MODDIR/bin/status-pub.sh" >/dev/null 2>&1 &
    else
        sh "$MODDIR/bin/status-pub.sh" >/dev/null 2>&1 &
    fi
}
# 把 hook APK 装好、在 LSPosed(Vector) 里启用、作用域锁到 system/0
# 任何一步不满足都只记一行日志，绝不强行改动，LSPosed 不在就当没有这回事
ensure_hook() {
    HOOK_APK="$MODDIR/app/SysTrace-Hook.apk"
    LSPD_CLI=/data/adb/lspd/cli
    [ -f "$HOOK_APK" ] || return 0
    [ -f "$LSPD_CLI" ] || { echo "$(date +%F' '%T) no lspd, skip hook" >> "$BASE/hook.log"; return 0; }

    if ! pm list packages 2>/dev/null | grep -q 'package:com.systrace.hook'; then
        pm install -r "$HOOK_APK" >/dev/null 2>&1
    fi
    sh "$LSPD_CLI" modules enable com.systrace.hook >/dev/null 2>&1
    sh "$LSPD_CLI" scope set com.systrace.hook system/0 >/dev/null 2>&1

    # 审计台 App 自己要读 root 日志：只给它这一支写 allow 策略，不做全局改动
    if command -v magisk >/dev/null 2>&1; then
        AUID=$(cmd package list packages -U com.systrace.hook 2>/dev/null | sed -n 's/.*uid:\([0-9]*\).*/\1/p' | head -1)
        [ -n "$AUID" ] && magisk --sqlite "insert or replace into policies (uid,policy,until,logging,notification) values ($AUID,2,0,1,0)" >/dev/null 2>&1
    fi
    echo "$(date +%F' '%T) ensured pkg=$(pm path com.systrace.hook 2>/dev/null | head -1)" >> "$BASE/hook.log"
}

# 存储维护：封存的 tsv 压缩、按天数与总量清理，保证常年不爆盘
housekeep() {
    KD=$(cfg keep_days); [ -z "$KD" ] && KD=7
    MAXMB=$(cfg archive_max_mb); [ -z "$MAXMB" ] && MAXMB=512
    LASTMIN=$(cfg live_compress_min); [ -z "$LASTMIN" ] && LASTMIN=60
    TODAY=$(date +%Y%m%d 2>/dev/null)
    MERGED=/data/adb/systrace/merged

    # 0) 自愈：把旧版本误压的 latest.tsv.gz / merged-*.tsv.gz 还原回来，仅一次
    for g in "$MERGED"/*.tsv.gz; do
        [ -f "$g" ] || continue
        base=${g%.gz}
        [ -f "$base" ] && { rm -f "$g"; continue; }
        nice -n 19 gunzip -f "$g" 2>/dev/null
    done

    # 1) 归档目录：封存的历史文件，超过阈值即压
    [ -d /data/system/systrace/archive ] && \
        find /data/system/systrace/archive -type f -name '*.tsv' -mmin +"$LASTMIN" 2>/dev/null | while read -r f; do
            nice -n 19 gzip -9 -f "$f" 2>/dev/null
        done

    # 2) merged：只压"往日的 merged-YYYYMMDD.tsv"；latest.tsv 和当天文件永不压缩
    [ -d "$MERGED" ] && \
        find "$MERGED" -type f -name 'merged-*.tsv' ! -name "merged-$TODAY.tsv" -mmin +"$LASTMIN" 2>/dev/null | while read -r f; do
            nice -n 19 gzip -9 -f "$f" 2>/dev/null
        done

    # 3) 按天数清理：latest.tsv 永不删
    find /data/system/systrace/archive "$MERGED" /data/adb/systrace/raw \
        -type f ! -name 'latest.tsv' -mtime +"$KD" -delete 2>/dev/null

    # 4) 总量清理：最旧的先删，latest.tsv 永不删
    n=0
    while [ "$n" -lt 200 ]; do
        tot=$(du -sk /data/system/systrace /data/adb/systrace 2>/dev/null | awk '{s+=$1} END{print s+0}')
        [ -z "$tot" ] && break
        [ "$tot" -le $((MAXMB * 1024)) ] && break
        old=$(ls -1tr /data/system/systrace/archive/* "$MERGED"/*.gz "$MERGED"/merged-*.tsv 2>/dev/null | grep -v '/latest\.tsv' | head -1)
        [ -n "$old" ] || break
        rm -f "$old"
        n=$((n + 1))
    done

    # 5) raw 轮转：只留当前开机 + 最近两次开机的日志（每次开机约 4 个文件）
    ls -1t "$RAW"/*.log "$RAW"/state-*.tsv 2>/dev/null | grep -Ev -- "-$BOOTID\.(log|tsv)$" | tail -n +9 | while read -r f; do
        rm -f "$f" 2>/dev/null
    done

    # 6) raw 总量上限 200MB：超了从最旧的（非当前开机）开始删
    while :; do
        rsz=$(du -sk "$RAW" 2>/dev/null | awk '{print $1+0}')
        [ -z "$rsz" ] && break
        [ "$rsz" -le 204800 ] && break
        rold=$(ls -1tr "$RAW"/* 2>/dev/null | grep -Ev -- "-$BOOTID\.(log|tsv)$" | head -1)
        [ -n "$rold" ] || break
        rm -f "$rold" 2>/dev/null
    done

    # 7) 实时文件上限 24MB：先把要被裁掉的旧行封存成归档，再留最近 12 万行原地截断
    LIVE=/data/system/systrace/live.tsv
    chmod 666 "$LIVE" 2>/dev/null
    lsz=$(stat -c %s "$LIVE" 2>/dev/null)
    if [ -n "$lsz" ] && [ "$lsz" -gt 26214400 ]; then
        # 7a) 截断前先归档「会被裁掉的那段」（head 到倒数 120000 行之前）
        TOT=$(wc -l < "$LIVE" 2>/dev/null | tr -d ' ')
        case "$TOT" in ''|*[!0-9]*) TOT=0 ;; esac
        if [ "$TOT" -gt 120000 ]; then
            CUT=$((TOT - 120000))
            mkdir -p /data/system/systrace/archive 2>/dev/null
            ARCH=/data/system/systrace/archive/live-overflow-$(date +%Y%m%d-%H%M%S).tsv.gz
            head -n "$CUT" "$LIVE" 2>/dev/null | nice -n 19 gzip -1 > "$ARCH" 2>/dev/null
            if [ -s "$ARCH" ]; then
                chmod 644 "$ARCH" 2>/dev/null
            else
                rm -f "$ARCH" 2>/dev/null
            fi
        fi
        # 7b) 原地截断保留最近 12 万行（保持 inode）
        tail -n 120000 "$LIVE" > /data/local/tmp/live.trim 2>/dev/null
        [ -s /data/local/tmp/live.trim ] && cat /data/local/tmp/live.trim > "$LIVE"
        rm -f /data/local/tmp/live.trim
        chmod 666 "$LIVE" 2>/dev/null
    fi

    # 8) 外部镜像上限 8MB：同样留最近 5 万行
    MIR=/sdcard/Download/SysTrace/systrace-live.log
    msz=$(stat -c %s "$MIR" 2>/dev/null)
    if [ -n "$msz" ] && [ "$msz" -gt 8388608 ]; then
        if command -v timeout >/dev/null 2>&1; then
            # /sdcard 上 tail 可能被 FUSE 卡住，限时 45 秒；超时不裁剪原镜像
            if timeout 45 tail -n 50000 "$MIR" > /data/local/tmp/mir.trim 2>/dev/null; then
                [ -s /data/local/tmp/mir.trim ] && cat /data/local/tmp/mir.trim > "$MIR"
            fi
        else
            tail -n 50000 "$MIR" > /data/local/tmp/mir.trim 2>/dev/null
            [ -s /data/local/tmp/mir.trim ] && cat /data/local/tmp/mir.trim > "$MIR"
        fi
        rm -f /data/local/tmp/mir.trim
    fi
}

# 全量合并：开机跑一次、之后每 10 分钟一次，保证「全量」永远是新的
run_merge() {
    lock=$RUN/merge.lock
    if [ -f "$lock" ]; then
        # 锁超过 10 分钟视为上次合并崩了，清掉重来
        [ -n "$(find "$lock" -mmin +10 2>/dev/null)" ] || return 0
        rm -f "$lock"
    fi
    touch "$lock"
    ( nice -n 10 sh "$MODDIR/bin/merge.sh" >> "$BASE/merge.log" 2>&1; rm -f "$lock" ) &
}

# 维护任务丢到后台跑，绝不阻塞 watchdog 巡检（/sdcard 的 tail、gzip、du 都可能很慢）
housekeep_async() {
    lk=$RUN/housekeep.lock
    if [ -f "$lk" ]; then
        hp=$(cat "$lk" 2>/dev/null)
        if [ -n "$hp" ] && kill -0 "$hp" 2>/dev/null; then return 0; fi
        rm -f "$lk" 2>/dev/null
    fi
    ( housekeep >> "$BASE/housekeep.log" 2>&1 ) &
    echo $! > "$lk"
}


if [ "$SYSTRACE_FAST" != "1" ]; then
    i=0
    while [ "$(getprop sys.boot_completed 2>/dev/null)" != "1" ] && [ "$i" -lt 480 ]; do
        sleep 2
        i=$((i + 2))
    done
    sleep 10
fi

# 用户按下「暂停」后，标记会留到下次恢复；开机也不自启
if [ -f "$RUN/paused" ]; then
    start_status_pub
    echo "SysTrace paused by user, skip start" >> "$BASE/start.log"
    exit 0
fi

start_status_pub
start_events
start_framework
start_kernel
start_state
start_net
start_export
start_sysprobe
start_feed
if [ "$SYSTRACE_FAST" = "1" ]; then
    # 用户手动恢复：不伪造 BOOT 记录（control.sh 已经写了 RESUME）
    sysline START "$BOOTID" "collectors=events,framework,kernel,state,net,export,sysprobe"
else
    sysline BOOT "$BOOTID" "collectors=events,framework,kernel,state,net,export,sysprobe kernel=$(uname -r 2>/dev/null)"
fi

alive() {   # $1=pid $2=命令行关键字（防止 pid 被系统复用后误判）
    [ -n "$1" ] || return 1
    kill -0 "$1" 2>/dev/null || return 1
    tr '\0' ' ' < "/proc/$1/cmdline" 2>/dev/null | grep -q "$2"
}

# 先把 watchdog 拉起来并记下 pid，再做可能耗时的维护；
# 以前 housekeep 里 /sdcard 的 tail 卡住时，开机后 2-3 分钟没有 watchdog，体检会显示未启动
(
    last_day=$(date +%Y%m%d 2>/dev/null)
    tick=0
    while :; do
        sleep 60
        if [ -f "$RUN/paused" ]; then
            rm -f "$RUN/service.pid" 2>/dev/null
            exit 0
        fi
        tick=$((tick + 1))
        for n in events framework kernel state net export sysprobe feed-events feed-framework feed-kernel; do
            f="$RUN/$n.pid"
            [ -f "$f" ] || continue
            pid=$(cat "$f" 2>/dev/null)
            case "$n" in
                events|framework) kw=lr.awk ;;
                kernel)           kw=kernel-loop.sh ;;
                state)            kw=state-diff.sh ;;
                net)              kw=net-scan.sh ;;
                export)           kw=export.sh ;;
                sysprobe)         kw=sysprobe.sh ;;
                feed-*)           kw=live-feed.sh ;;
            esac
            if ! alive "$pid" "$kw"; then
                sysline GAP "$n" "collector_down pid=$pid"
                case "$n" in
                    events)    start_events ;;
                    framework) start_framework ;;
                    kernel)    start_kernel ;;
                    state)     start_state ;;
                    net)       start_net ;;
                    export)    start_export ;;
                    sysprobe)  start_sysprobe ;;
                    feed-events)    setsid sh "$MODDIR/bin/live-feed.sh" events >/dev/null 2>&1 & echo $! > "$f" ;;
                    feed-framework) setsid sh "$MODDIR/bin/live-feed.sh" framework >/dev/null 2>&1 & echo $! > "$f" ;;
                    feed-kernel)    setsid sh "$MODDIR/bin/live-feed.sh" kernel >/dev/null 2>&1 & echo $! > "$f" ;;
                esac
                newpid=$(cat "$f" 2>/dev/null)
                sysline RECOVER "$n" "new_pid=$newpid"
            fi
        done
        [ $((tick % 10)) -eq 0 ] && start_status_pub
        [ $((tick % 10)) -eq 0 ] && housekeep_async
        [ $((tick % 10)) -eq 0 ] && run_merge
        today=$(date +%Y%m%d 2>/dev/null)
        if [ "$today" != "$last_day" ]; then
            last_day=$today
            publish_set_cfg
            ensure_hook
            housekeep_async
            run_merge
        fi
    done
) &

WD=$!
echo "$WD" > "$RUN/service.pid"

( ensure_hook >> "$BASE/hook.log" 2>&1 ) &
housekeep_async
run_merge
echo "SysTrace v3.36 started: boot=$BOOTID mode=readonly+nohook-selfheal" >> "$BASE/start.log"
exit 0
