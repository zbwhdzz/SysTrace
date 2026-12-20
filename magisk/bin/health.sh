#!/system/bin/sh
# SysTrace 实时体检：进程存活 + 最近写入时间 + 坏行率 + Hook 自检 + 存储占用
BASE=/data/adb/systrace
MOD=/data/adb/modules/systrace
RUN=$BASE/run
PUB=/data/local/tmp/systrace
RAW=$BASE/raw
LIVE=/data/system/systrace/live.tsv
MERGED=$BASE/merged/latest.tsv
BOOTID=$(cat "$RUN/bootid" 2>/dev/null)
[ -z "$BOOTID" ] && BOOTID=$(cat /proc/sys/kernel/random/boot_id 2>/dev/null | tr -d '-' | cut -c1-8)
PAUSED=0
[ -f "$RUN/paused" ] && PAUSED=1

echo "== SysTrace 体检 $(date '+%m-%d %H:%M:%S') =="
if [ "$PAUSED" = "1" ]; then
    echo "状态：已暂停（用户暂停；只有 status-pub 应存活，其余停止是正常的）"
else
    echo "状态：运行中"
fi
echo "boot：$BOOTID"

echo
echo "== 采集链路 =="
check_proc() {
    name=$1
    pidfile=$2
    kw=$3
    pid=$(cat "$pidfile" 2>/dev/null)
    if [ "$PAUSED" = "1" ] && [ "$name" != "status-pub" ]; then
        echo "  [已暂停] $name"
        return 0
    fi
    if [ -z "$pid" ]; then
        echo "  [未启动] $name"
        return 0
    fi
    if kill -0 "$pid" 2>/dev/null && tr '\0' ' ' < "/proc/$pid/cmdline" 2>/dev/null | grep -q "$kw"; then
        echo "  [正常] $name (pid $pid)"
    else
        echo "  [掉线] $name (pid $pid 已不在)"
    fi
}
check_proc "watchdog"       "$RUN/service.pid"     "service.sh"
check_proc "status-pub"     "$PUB/status.pid"      "status-pub.sh"
check_proc "feed-events"    "$RUN/feed-events.pid" "live-feed.sh"
check_proc "feed-framework" "$RUN/feed-framework.pid" "live-feed.sh"
check_proc "feed-kernel"    "$RUN/feed-kernel.pid" "live-feed.sh"
# v3.45 起 events/framework 的 pid 是管道末端的 lr.awk（logcat 输出的行缓冲落盘器），不再是 logcat 本身
check_proc "events"         "$RUN/events.pid"      "lr.awk"
check_proc "framework"      "$RUN/framework.pid"   "lr.awk"
check_proc "kernel"         "$RUN/kernel.pid"      "kernel-loop.sh"
check_proc "state"          "$RUN/state.pid"       "state-diff.sh"
check_proc "net"            "$RUN/net.pid"         "net-scan.sh"
check_proc "sysprobe"       "$RUN/sysprobe.pid"    "sysprobe.sh"
check_proc "export"         "$RUN/export.pid"      "export.sh"

age_of() {
    f=$1
    [ -f "$f" ] || { echo "文件不存在"; return 0; }
    m=$(stat -c %Y "$f" 2>/dev/null)
    now=$(date +%s 2>/dev/null)
    case "$m" in ''|*[!0-9]*) echo "未知"; return 0 ;; esac
    case "$now" in ''|*[!0-9]*) echo "未知"; return 0 ;; esac
    a=$((now - m))
    [ "$a" -lt 0 ] && a=0
    if [ "$a" -lt 90 ]; then
        echo "${a} 秒前"
    elif [ "$a" -lt 5400 ]; then
        echo "$((a / 60)) 分钟前"
    else
        echo "$((a / 3600)) 小时前"
    fi
}

echo
echo "== 最近写入 =="
EV="$RAW/events-$BOOTID.log"
FW="$RAW/framework-$BOOTID.log"
KN="$RAW/kernel-$BOOTID.log"
[ -f "$KN" ] || KN="$KN.old"
ST=$(ls -t "$RAW"/state-*.tsv 2>/dev/null | head -1)
echo "  events 日志：$(age_of "$EV")"
echo "  framework 日志：$(age_of "$FW")"
echo "  kernel 日志：$(age_of "$KN")"
echo "  state 文件：$(age_of "$ST")"
echo "  live.tsv：$(age_of "$LIVE")"

echo
echo "== 数据完整性 =="
tail -n 6000 "$LIVE" 2>/dev/null | awk -F'\t' '
    { n++ }
    NF != 10 { bad++; if (sample == "") sample = substr($0, 1, 110) }
    END {
        if (n == 0) { print "  最近 6000 行：没有可检查的行"; exit }
        printf "  最近 %d 行：坏行 %d（%.2f%%）\n", n, bad + 0, (bad + 0) * 100.0 / n
        if (bad > 0) print "  样例：" sample
    }'
awk -F'\t' '
    {
        n++
        if (NF != 10) bad++
        if ($10 ~ /…$/) { tr++; by[$7 "|" $8]++ }
        if (first == "") first = $1
        last = $1
    }
    END {
        if (n == 0) { print "  全库：没有可检查的行"; exit }
        printf "  全库 %d 行：坏列 %d（%.2f%%）· 截断 %d（%.2f%%）\n", n, bad + 0, (bad + 0) * 100.0 / n, tr + 0, (tr + 0) * 100.0 / n
        if (tr > 0) {
            line = "  截断分布："
            # 找前三名（不依赖 sort）
            for (i = 0; i < 3; i++) {
                bk = ""; bv = -1
                for (k in by) if (!(k in used) && by[k] > bv) { bv = by[k]; bk = k }
                if (bk == "") break
                used[bk] = 1
                if (i > 0) line = line " · "
                line = line bk " " bv
            }
            print line
        }
        print "  时间范围：" first " ~ " last
    }
' "$LIVE" 2>/dev/null
echo "  截断上限：KRN 300B / EXE 120B / FRM·EVT 400B / SET·PER·OPS 200B（写盘前裁，末尾带 …）"
EV="$RAW/events-$BOOTID.log"; FW="$RAW/framework-$BOOTID.log"; KN="$RAW/kernel-$BOOTID.log"; STS="$RAW/state-$BOOTID.tsv"
r=""
[ -f "$EV" ] && r="$r events=有" || r="$r events=无"
[ -f "$FW" ] && r="$r framework=有" || r="$r framework=无"
[ -f "$KN" ] && r="$r kernel=有" || r="$r kernel=无"
[ -f "$STS" ] && r="$r state=有" || r="$r state=无"
echo "  当前开机 raw 回查：$r（kernel/framework/events 可看完整原文；state 自身按 200B 截断）"
awk -F'\t' -v bid="$BOOTID" '
    $3 == bid && $7 == "SYS" {
        if ($8 == "LOSS") l++
        else if ($8 == "GAP") g++
    }
    END { printf "  本开机 live 内：LOSS ×%d · GAP ×%d\n", l + 0, g + 0 }
' "$LIVE" 2>/dev/null

echo
echo "== 存储 =="
LIVE_SZ=$(stat -c %s "$LIVE" 2>/dev/null)
case "$LIVE_SZ" in ''|*[!0-9]*) LIVE_SZ=0 ;; esac
MSZ=$(stat -c %s "$MERGED" 2>/dev/null)
case "$MSZ" in ''|*[!0-9]*) MSZ=0 ;; esac
ARCH_K=$(du -sk /data/system/systrace/archive 2>/dev/null | awk '{print $1 + 0}')
case "$ARCH_K" in ''|*[!0-9]*) ARCH_K=0 ;; esac
LINES=$(wc -l < "$LIVE" 2>/dev/null | tr -d ' ')
case "$LINES" in ''|*[!0-9]*) LINES=0 ;; esac
awk -v a="$LIVE_SZ" -v c="$ARCH_K" -v m="$MSZ" -v ln="$LINES" 'BEGIN {
    printf "  live.tsv：%d 行 / %.1f MB（超过 24.0 MB 会截断保留最近 12 万行）\n", ln, a / 1048576
    printf "  merged/latest.tsv：%.1f MB\n", m / 1048576
    printf "  archive：%.1f MB\n", c / 1024
}'

echo
echo "== Hook 自检 =="
NOW=$(date +%s 2>/dev/null)
case "$NOW" in ''|*[!0-9]*) NOW=0 ;; esac
awk -F'\t' -v now="$NOW" -v bid="$BOOTID" '
    $3 == bid && $7 == "SYS" && $8 ~ /^HOOK_/ {
        n++
        if (($2 + 0) > mx) { mx = $2 + 0; act = $8; tgt = $9; tim = $1 }
    }
    END {
        if (n > 0) {
            age = (now > 0 && mx > 0) ? int((now - int(mx / 1000)) / 60) : 0
            if (age < 0) age = 0
            printf "  本开机 %d 条 HOOK_*；最后：%s %s %s（%d 分钟前）\n", n, tim, act, tgt, age
        } else {
            print "  当前 live.tsv 中找不到本开机 HOOK_* 行（可能已轮转，或 Hook 未加载）"
        }
    }
' "$LIVE" 2>/dev/null
GS=$(cat /data/system/systrace/guard.state 2>/dev/null)
if [ -n "$GS" ]; then
    echo "  guard.state：$GS"
else
    echo "  guard.state：正常（无异常记录）"
fi
if [ -f /data/system/systrace/GUARD_OFF ]; then
    echo "  [警告] GUARD_OFF 存在：Hook 保险丝已熔断，重启后生效"
fi
HG=$(tail -n 1 /data/adb/systrace/hook.log 2>/dev/null)
if [ -n "$HG" ]; then
    echo "  hook.log 末行：$HG"
fi