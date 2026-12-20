#!/system/bin/sh
# SysTrace 采集开关（独立版，不依赖 common.sh）
# 用法：sh control.sh pause|resume|status|restart
BASE=/data/adb/systrace
RUN=$BASE/run
MODDIR=${0%/*}
[ -f "$MODDIR/service.sh" ] || MODDIR=/data/adb/modules/systrace
PAUSED=$RUN/paused
LIVE=/data/system/systrace/live.tsv
mkdir -p "$RUN" 2>/dev/null

FLAG_DIRS="/data/system/systrace /data/local/tmp/systrace /data/misc/systrace"

sysline() {
    [ -f "$LIVE" ] || return 0
    ts=$(date '+%Y-%m-%dT%H:%M:%S.000%z' 2>/dev/null)
    # 不用 shell 算式：mksh 的 $(( )) 是 32 位，ep*1000 会溢出成 1970 年的时间
    ep=$(awk -v s="$(date +%s 2>/dev/null)" 'BEGIN{printf "%.0f", s*1000}' 2>/dev/null); [ -z "$ep" ] && ep=0
    line=$(printf '%s\t%s\t%s\t0\t0\t%s\tSYS\t%s\t%s\t%s' \
        "$ts" "$ep" "$(cat "$RUN/bootid" 2>/dev/null)" systrace "$1" "$2" "$3")
    printf '%s\n' "$line" >> "$LIVE" 2>/dev/null
}

# 采集进程识别：只杀 SysTrace 自己的采集链（含漏网的 tail/awk/logcat），绝不动 status-pub 和 control 自身
collector_pids() {
    ps -A -o PID,ARGS 2>/dev/null \
        | grep -E 'live-feed\.sh|run/lf-.*\.awk|bin/lr\.awk|tail .* -F /data/adb/systrace/raw/|logcat -b (events|main,system,crash) -v epoch|kernel-loop\.sh|state-diff\.sh|net-scan\.sh|export\.sh|sysprobe\.sh|service\.sh' \
        | grep -v grep | awk '{print $1}'
}

lock_ctl() {
    i=0
    while ! mkdir "$RUN/ctl.lock" 2>/dev/null; do
        i=$((i + 1))
        [ "$i" -gt 40 ] && rm -rf "$RUN/ctl.lock" 2>/dev/null
        sleep 0.1 2>/dev/null || sleep 1
    done
}
unlock_ctl() { rmdir "$RUN/ctl.lock" 2>/dev/null; }

# 快速停掉全部采集进程：先并行 TERM，0.4 秒后 KILL，再扫一遍按名字兜底。
# 旧版逐个 kill_pid 每个 sleep 1 秒，12 个进程要 13 秒，App/胶囊超时会把脚本拦腰杀掉，
# 结果状态文件写成了 paused、state/net/sysprobe 却还在跑。这里总耗时 <1 秒，且能清掉历史残留。
kill_collectors_fast() {
    pids=""
    for f in "$RUN"/*.pid; do
        [ -f "$f" ] || continue
        p=$(cat "$f" 2>/dev/null)
        if [ -n "$p" ] && kill -0 "$p" 2>/dev/null; then
            cmd=$(tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null)
            case "$cmd" in
                *status-pub.sh*|*control.sh*) ;;
                *systrace*) pids="$pids $p" ;;
            esac
        fi
        rm -f "$f" 2>/dev/null
    done
    for p in $(collector_pids); do
        case " $pids " in
            *" $p "*) ;;
            *) pids="$pids $p" ;;
        esac
    done
    [ -z "$(echo $pids)" ] && return 0
    for p in $pids; do
        kill -TERM -"$p" 2>/dev/null || kill -TERM "$p" 2>/dev/null
    done
    sleep 0.4 2>/dev/null || sleep 1
    for p in $pids; do
        kill -KILL -"$p" 2>/dev/null || kill -KILL "$p" 2>/dev/null
    done
    # 组杀后可能还有 0.4 秒内新冒出的 awk/tail，按名字再扫一次
    for p in $(collector_pids); do
        kill -KILL "$p" 2>/dev/null
    done
    return 0
}

ensure_status_pub() {
    PIDF=/data/local/tmp/systrace/status.pid
    if [ -f "$PIDF" ]; then
        OLD=$(cat "$PIDF" 2>/dev/null)
        if [ -n "$OLD" ] && kill -0 "$OLD" 2>/dev/null && tr '\0' ' ' < "/proc/$OLD/cmdline" 2>/dev/null | grep -q 'status-pub\.sh'; then
            return 0
        fi
    fi
    if [ -f "$MODDIR/bin/status-pub.sh" ]; then
        if command -v setsid >/dev/null 2>&1; then
            setsid sh "$MODDIR/bin/status-pub.sh" >/dev/null 2>&1 &
        else
            sh "$MODDIR/bin/status-pub.sh" >/dev/null 2>&1 &
        fi
    fi
}

do_pause() {
    : > "$PAUSED"
    for d in $FLAG_DIRS; do
        mkdir -p "$d" 2>/dev/null
        : > "$d/paused" 2>/dev/null
    done
    sysline PAUSE "-" "用户暂停采集"
    lock_ctl
    kill_collectors_fast
    unlock_ctl
    # 状态发布器不是采集器：暂停时保留它，让审计台/流体云 1 秒内看到「已暂停」
    ensure_status_pub
    echo paused
}

do_resume() {
    rm -f "$PAUSED" 2>/dev/null
    for d in $FLAG_DIRS; do rm -f "$d/paused" 2>/dev/null; done
    sysline RESUME "-" "用户恢复采集"
    ensure_status_pub
    if [ -f "$RUN/service.pid" ] && kill -0 "$(cat "$RUN/service.pid" 2>/dev/null)" 2>/dev/null \
        && tr '\0' ' ' < "/proc/$(cat "$RUN/service.pid" 2>/dev/null)/cmdline" 2>/dev/null | grep -q 'service\.sh'; then
        echo running
        return 0
    fi
    # 恢复前先清掉上次半暂停/崩溃留下的残留采集进程，避免同时跑两套
    lock_ctl
    kill_collectors_fast
    unlock_ctl
    # SYSTRACE_FAST=1：用户手动恢复不走开机那套「等 10 秒」，采集器立刻起来
    if command -v setsid >/dev/null 2>&1; then
        SYSTRACE_FAST=1 setsid sh "$MODDIR/service.sh" >/dev/null 2>&1 &
    else
        SYSTRACE_FAST=1 sh "$MODDIR/service.sh" >/dev/null 2>&1 &
    fi
    echo running
}

# 兜底：状态文件说 paused 时，由 status-pub 定期调用，清掉任何漏网采集进程
do_enforce_pause() {
    if [ ! -f "$PAUSED" ]; then echo running; return 0; fi
    lock_ctl
    if [ -f "$PAUSED" ]; then
        kill_collectors_fast
        unlock_ctl
        echo paused
        return 0
    fi
    unlock_ctl
    echo running
}

do_status() {
    if [ -f "$PAUSED" ]; then echo paused; else echo running; fi
}

do_guard_status() {
    st=$(cat /data/system/systrace/guard.state 2>/dev/null)
    [ -z "$st" ] && st="无记录"
    if [ -f /data/system/systrace/GUARD_OFF ]; then
        echo "tripped | $st"
    else
        echo "normal | $st"
    fi
}

do_guard_reset() {
    rm -f /data/system/systrace/GUARD_OFF /data/system/systrace/guard.state 2>/dev/null
    echo "reset | 重启手机后生效"
}

scan_mark_ctx() {
    # 找到打点前最近一条有效事件：当前事件 epoch + 可读摘要
    # 排除通知自身、getTopApplicationInfo 权限拒绝、IslandService 自启动、SYS 事件
    awk -F'\t' '
        NF>=10 {
            c=$7; a=$8
            if (c=="NTF" && a=="POST" && $9=="com.systrace.hook" && index($10,"ch=systrace_live")>0) next
            if (c=="FRM" && a=="ActivityManager" && index($10,"Permission Denial: getTopApplicationInfo")>0) next
            if (c=="SVC" && $9=="com.systrace.hook/.ui.IslandService") next
            if (c=="SYS") next
            t=$1; if (length(t)>=19) t=substr(t,12,8)
            s=t " " c " · " a
            if ($9!="" && $9!="-") { g=$9; if (length(g)>48) g=substr(g,1,47) "…"; s=s " · " g }
            ep=$2; ctx=s; raw=$0
        }
        END { if (ctx!="") { print ep; print ctx; print raw } }
    '
}

do_mark() {
    # 输出：epoch / 摘要 / 原始 10 列事件行；原事件行会长期存入 marks.tsv（即使 live 轮转也能打开）
    info=$(tail -n 20000 "$LIVE" 2>/dev/null | scan_mark_ctx)
    [ -z "$info" ] && info=$(scan_mark_ctx < "$LIVE" 2>/dev/null)
    if [ -n "$info" ]; then
        rep=$(printf '%s\n' "$info" | awk 'NR==1{print; exit}')
        ctx=$(printf '%s\n' "$info" | awk 'NR==2{print; exit}')
        raw=$(printf '%s\n' "$info" | awk 'NR>=3{print}')
        sysline MARK "-" "流体云标记 · 当时最新 $ctx [ref=$rep]"
        if [ -n "$raw" ]; then
            grep -F -x -q "$raw" "$BASE/marks.tsv" 2>/dev/null || printf '%s\n' "$raw" >> "$BASE/marks.tsv" 2>/dev/null
        fi
    else
        sysline MARK "-" "流体云标记"
    fi
    echo marked
}

case "$1" in
    pause|stop)   do_pause ;;
    resume|start) do_resume ;;
    mark)         do_mark ;;
    restart)      do_pause; sleep 1; do_resume ;;
    status)       do_status ;;
    guard-status) do_guard_status ;;
    guard-reset)  do_guard_reset ;;
    enforce-pause) do_enforce_pause ;;
    *) echo "usage: control.sh pause|resume|mark|status|restart|guard-status|guard-reset" ;;
esac
