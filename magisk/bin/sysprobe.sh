#!/system/bin/sh
# 系统态采样：WakeLock 持有者 / Doze 白名单 / 常连 VPN / 前台应用 / 锁屏状态 / 待触发闹钟数
# 全部是 dumpsys + settings 的只读查询，每 sys_interval 秒一次，只把「变化」写进统一时间线。
# 不做内核改动、不 hook、不推送通知。

MODDIR=${0%/*}
BASE=/data/adb/systrace
RUN=$BASE/run
CFG=$BASE/config.ini
LIVE=/data/system/systrace/live.tsv

CACHE=$RUN/sys.cache
NEW=$RUN/sys.new
ADD=$RUN/sys.add
REM=$RUN/sys.rem

cfg() { sed -n "s/^$1 *= *//p" "$CFG" 2>/dev/null | head -1 | tr -d '\r '; }

ENABLED=$(cfg sys_probe);   [ -z "$ENABLED" ]  && ENABLED=1
[ "$ENABLED" = "1" ] || exit 0
INTERVAL=$(cfg sys_interval); [ -z "$INTERVAL" ] && INTERVAL=120

BOOTID=$(cat "$RUN/bootid" 2>/dev/null); [ -z "$BOOTID" ] && BOOTID=unknown
mkdir -p "$RUN" 2>/dev/null

snapshot() {
    # 1) WakeLock 持有者（tag 名）
    dumpsys power 2>/dev/null \
        | sed -n "/Wake Locks: size=/,/^$/p" \
        | sed -n "s/.*'\([^']*\)'.*/wak|\1/p"
    # 2) Doze / 电池优化白名单
    dumpsys deviceidle whitelist 2>/dev/null \
        | sed -n 's/^ *//p' | grep -v '^$' | sed 's/^/doze|/'
    # 3) 常连 VPN（secure 设置）
    v=$(settings get secure always_on_vpn_app 2>/dev/null)
    [ -z "$v" ] && v=none
    echo "vpn|$v"
    # 4) 前台 Activity
    fg=$(dumpsys activity activities 2>/dev/null \
        | grep -m1 -E 'mResumedActivity|topResumedActivity' \
        | grep -oE '[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+/[a-zA-Z0-9_.$]+' | head -1)
    [ -z "$fg" ] && fg=unknown
    echo "fg|$fg"
    # 5) 锁屏
    lock=$(dumpsys window 2>/dev/null | grep -m1 -oE 'mDreamingLockscreen=(true|false)' | cut -d= -f2)
    [ -z "$lock" ] && lock=unknown
    echo "lock|$lock"
    # 6) 待触发闹钟批次数（只看总量变化，不展开每一条）
    al=$(dumpsys alarm 2>/dev/null | grep -m1 -oE 'Pending alarm batches: [0-9]+' | grep -oE '[0-9]+' | head -1)
    [ -z "$al" ] && al=unknown
    echo "alarm|$al"
}

emit() {   # $1=act $2=target $3=detail
    iso=$(date +%Y-%m-%dT%H:%M:%S.000%z 2>/dev/null)
    ms=$(awk -v s="$(date +%s)" 'BEGIN{printf "%.0f", s*1000}')
    printf '%s\t%s\t%s\t0\t0\tsysprobe\tSYS\t%s\t%s\t%s\n' \
        "$iso" "$ms" "$BOOTID" "$1" "$2" "$3" >> "$LIVE" 2>/dev/null
}

while :; do
snapshot | sort -u > "$NEW" 2>/dev/null
[ -s "$NEW" ] || { sleep "$INTERVAL"; continue; }

if [ ! -f "$CACHE" ]; then
    # 第一次跑只建基线，不刷屏
    mv -f "$NEW" "$CACHE" 2>/dev/null
else
    awk 'FILENAME==ARGV[1]{o[$0]=1;next} !($0 in o)' "$CACHE" "$NEW" > "$ADD" 2>/dev/null
    awk 'FILENAME==ARGV[1]{o[$0]=1;next} {n[$0]=1} END{for(k in o) if(!(k in n)) print k}' "$CACHE" "$NEW" > "$REM" 2>/dev/null

    if [ -s "$ADD" ]; then
        while IFS='|' read -r kind val; do
            [ -n "$kind" ] || continue
            case "$kind" in
                wak)   emit WAKE_START "$val" "holder=$val" ;;
                doze)  emit DOZE_ALLOW "$val" "battery_whitelist" ;;
                vpn)   emit VPN "$val" "always_on_vpn" ;;
                fg)    emit FOREGROUND "$val" "resumed_activity" ;;
                lock)  emit LOCKSCREEN "$val" "keyguard" ;;
                alarm) emit ALARM "$val" "pending_batches" ;;
            esac
        done < "$ADD"
    fi
    if [ -s "$REM" ]; then
        while IFS='|' read -r kind val; do
            case "$kind" in
                wak)  emit WAKE_END "$val" "released" ;;
                doze) emit DOZE_DENY "$val" "battery_whitelist" ;;
            esac
        done < "$REM"
    fi
    mv -f "$NEW" "$CACHE" 2>/dev/null
fi

sleep "$INTERVAL"
done
