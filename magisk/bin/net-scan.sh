#!/system/bin/sh
# 网络连接采样：每 N 秒扫一次 /proc/net/{tcp,tcp6,udp,udp6}，按 uid 归属写进统一时间线。
# 纯读 /proc，不需要内核改动、不需要 eBPF；只记"谁连了哪个地址"，不记内容。

MODDIR=${0%/*}
BASE=/data/adb/systrace
RUN=$BASE/run
CFG=$BASE/config.ini
LIVE=/data/system/systrace/live.tsv
CACHE=$RUN/net.cache
MAP=$RUN/net.uidmap
TMP=$RUN/net.tmp
NEW=$RUN/net.new
AWK=$MODDIR/net.awk
[ -f "$AWK" ] || AWK=$BASE/bin/net.awk

cfg() { sed -n "s/^$1 *= *//p" "$CFG" 2>/dev/null | head -1 | tr -d '\r '; }

ENABLED=$(cfg net_scan); [ -z "$ENABLED" ] && ENABLED=1
[ "$ENABLED" = "1" ] || exit 0

INTERVAL=$(cfg net_interval); [ -z "$INTERVAL" ] && INTERVAL=10
KEEP=$(cfg net_keep_sec); [ -z "$KEEP" ] && KEEP=300

BOOTID=$(cat "$RUN/bootid" 2>/dev/null); [ -z "$BOOTID" ] && BOOTID=unknown
mkdir -p "$RUN" 2>/dev/null
touch "$CACHE" "$MAP" 2>/dev/null

build_map() {
    cmd package list packages -U 2>/dev/null \
        | sed -n 's/^package:\([^ ]*\) uid:\([0-9]*\).*/\2 \1/p' > "$MAP.tmp" 2>/dev/null
    [ -s "$MAP.tmp" ] && mv -f "$MAP.tmp" "$MAP"
}

snapshot() {
    for pair in "/proc/net/tcp:TCP:0" "/proc/net/tcp6:TCP6:1" "/proc/net/udp:UDP:0" "/proc/net/udp6:UDP6:1"; do
        p=${pair%%:*}; rest=${pair#*:}; proto=${rest%%:*}; v6=${rest##*:}
        [ -r "$p" ] || continue
        awk -v proto="$proto" -v v6="$v6" -f "$AWK" "$p" 2>/dev/null
    done
}

state_name() {
    case "$1" in
        01) echo ESTABLISHED ;;
        02) echo SYN_SENT ;;
        03) echo SYN_RECV ;;
        04) echo FIN_WAIT1 ;;
        05) echo FIN_WAIT2 ;;
        06) echo TIME_WAIT ;;
        07) echo CLOSE ;;
        08) echo CLOSE_WAIT ;;
        09) echo LAST_ACK ;;
        0B) echo CLOSING ;;
        *)  echo "$1" ;;
    esac
}

build_map
last_map=$(date +%s)

while :; do
    now=$(date +%s)
    if [ $((now - last_map)) -ge 3600 ]; then
        build_map
        last_map=$now
    fi

    snapshot 2>/dev/null | awk -F'|' '!seen[$0]++' > "$TMP" 2>/dev/null

    awk -F'|' -v now="$now" -v keep="$KEEP" '
        FILENAME==ARGV[1] { if ($1 != "") last[$1"|"$2"|"$3]=$4; next }
        {
            key=$1"|"$2"|"$3
            if (!(key in last) || now - last[key] >= keep) print
        }' "$CACHE" "$TMP" > "$NEW" 2>/dev/null

    if [ -s "$NEW" ]; then
        iso=$(date +%Y-%m-%dT%H:%M:%S.000%z)
        ms=$(awk -v s="$now" 'BEGIN{printf "%.0f", s*1000}')
        while IFS='|' read -r uid proto remote state; do
            [ -n "$uid" ] || continue
            case "$remote" in 127.0.0.1:*) continue ;; esac
            pkg=$(awk -v u="$uid" '$1==u{print $2; exit}' "$MAP" 2>/dev/null)
            [ -z "$pkg" ] && pkg="uid:$uid"
            st=$(state_name "$state")
            printf '%s\t%s\t%s\t0\t%s\t%s\tNET\tCONN\t%s\tproto=%s;state=%s\n' \
                "$iso" "$ms" "$BOOTID" "$uid" "$pkg" "$remote" "$proto" "$st" >> "$LIVE" 2>/dev/null
        done < "$NEW"
    fi

    awk -F'|' -v now="$now" '
        FILENAME==ARGV[1] { keep[$1"|"$2"|"$3]=$4; next }
        { keep[$1"|"$2"|"$3]=now }
        END { for (k in keep) if (now - keep[k] < 3600) print k"|"keep[k] }' \
        "$CACHE" "$NEW" > "$CACHE.tmp" 2>/dev/null
    [ -s "$CACHE.tmp" ] && mv -f "$CACHE.tmp" "$CACHE"

    sleep "$INTERVAL"
done
