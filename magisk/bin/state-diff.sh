#!/system/bin/sh
# 状态差分采集：每 N 秒给系统状态的「全量快照」做一次前后比对，
# 只把「变了的那几行」写成日志。
#
# 覆盖：已装应用、运行时权限授予表、AppOps 决策表、系统设置库
# 说明：不 hook、不改系统；时间精度 = 采集周期
#
# 用法：sh state-diff.sh   （常驻，由 service.sh 拉起）

BASE=/data/adb/systrace
RAW=$BASE/raw
SNAP=$BASE/snap
RUN=$BASE/run
TMP=$BASE/.sd
BINDIR=${0%/*}
[ "$BINDIR" = "$0" ] && BINDIR=.
mkdir -p "$SNAP" "$TMP" 2>/dev/null

CFG=$BASE/config.ini
cfg() { sed -n "s/^$1 *= *//p" "$CFG" 2>/dev/null | head -1 | tr -d '\r '; }

INTERVAL=$(cfg state_interval); [ -z "$INTERVAL" ] && INTERVAL=60
PERINT=$(cfg perm_interval); [ -z "$PERINT" ] && PERINT=300
DENY=$(cfg set_deny)

BOOTID=$(cat "$RUN/bootid" 2>/dev/null)
[ -z "$BOOTID" ] && BOOTID=$(cat /proc/sys/kernel/random/boot_id 2>/dev/null | tr -d '-' | cut -c1-8)
[ -z "$BOOTID" ] && BOOTID=unknown
OUT="$RAW/state-$BOOTID.tsv"

OFF=$(date +%z 2>/dev/null | tr -d '\r'); [ -z "$OFF" ] && OFF=+0800
TZS=$OFF
SIGN=1
case "$OFF" in -*) SIGN=-1 ;; esac
HH=$(echo "$OFF" | cut -c2-3 | sed 's/^0//'); [ -z "$HH" ] && HH=0
MM=$(echo "$OFF" | cut -c4-5 | sed 's/^0//'); [ -z "$MM" ] && MM=0
OFFSEC=$(( SIGN * (HH * 3600 + MM * 60) ))

cat "$BINDIR/lib.awk" "$BINDIR/state.awk" > "$TMP/p.awk" 2>/dev/null

ext_awk='
function ext(s, k,   a, b) {
    a = index(s, k "=\"")
    if (a == 0) return ""
    s = substr(s, a + length(k) + 2)
    b = index(s, "\"")
    if (b == 0) return ""
    return substr(s, 1, b - 1)
}
'

# ---------------- 各类快照的生产者 ----------------

produce_pkg() {
    awk '{ if (NF >= 2) print $1 "|" $2 }' /data/system/packages.list 2>/dev/null
}

# 运行时权限：这台 Android 17 的 runtime-permissions.xml 只剩 shared-user 声明，
# 真正的授予表在 access.abx（二进制），所以改从 dumpsys package 抽「runtime permissions」段
produce_per() {
    dumpsys package 2>/dev/null | awk '
    /Package \[/ {
        line = $0
        sub(/.*Package \[/, "", line)
        i = index(line, "]")
        pkg = (i > 1) ? substr(line, 1, i - 1) : ""
        inb = 0
        next
    }
    /runtime permissions:/ { inb = 1; next }
    inb == 1 && $0 !~ /^        / { inb = 0 }
    inb == 1 && /: granted=/ {
        line = $0
        sub(/^ +/, "", line)
        i = index(line, ": granted=")
        if (i == 0) next
        perm = substr(line, 1, i - 1)
        rest = substr(line, i + 10)
        g = substr(rest, 1, 4)
        if (g != "true" && g != "fals") next
        if (g == "fals") g = "false"
        if (pkg == "") next
        print pkg "|" perm "|" g
    }
    ' 2>/dev/null
}

# AppOps：用 dumpsys appops 的 Uid 状态表，uid 用 packages.list 反查包名
produce_ops() {
    awk '{ if (NF >= 2 && !($2 in seen)) { seen[$2] = 1; print $2 "|" $1 } }' \
        /data/system/packages.list 2>/dev/null > "$TMP/uidmap"
    dumpsys appops 2>/dev/null | awk -v mapf="$TMP/uidmap" '
    BEGIN {
        while ((getline line < mapf) > 0) {
            split(line, a, "|")
            if (!(a[1] in u2p)) u2p[a[1]] = a[2]
        }
        close(mapf)
    }
    /^  Uid [0-9]+:/ {
        u = $2; sub(/:/, "", u); next
    }
    /^ +[A-Z0-9_]+: mode=/ {
        if (u == "") next
        line = $0
        sub(/^ +/, "", line)
        i = index(line, ":")
        if (i == 0) next
        op = substr(line, 1, i - 1)
        rest = substr(line, i + 1)
        if (!match(rest, /mode=[^ ]+/)) next
        mode = substr(rest, RSTART + 5, RLENGTH - 5)
        p = (u in u2p) ? u2p[u] : "uid-" u
        print p "|" op "|" mode
    }
    ' 2>/dev/null
}

# 系统设置库：settings list 直接读数据库，比解 ABX 文件稳
produce_set() {
    for ns in secure system global; do
        settings list "$ns" 2>/dev/null | awk -v ns="$ns" -v deny="$DENY" '
        BEGIN {
            n = split(deny, d, ",")
            for (i = 1; i <= n; i++) if (d[i] != "") bad[d[i]] = 1
        }
        {
            i = index($0, "=")
            if (i < 2) next
            k = substr($0, 1, i - 1)
            v = substr($0, i + 1)
            if (k in bad) next
            print ns "|" k "|" v
        }
        '
    done
}

# ---------------- 单次比对 ----------------

snapshot() {   # $1=kind
    kind=$1
    cur="$TMP/$kind.cur"
    prev="$SNAP/$kind.prev"

    case "$kind" in
        pkg) produce_pkg > "$cur" ;;
        per) produce_per > "$cur" ;;
        ops) produce_ops > "$cur" ;;
        set) produce_set > "$cur" ;;
    esac

    sort -u "$cur" > "$cur.s" 2>/dev/null
    [ -s "$cur.s" ] && mv -f "$cur.s" "$cur"
    rm -f "$cur.s" 2>/dev/null
    n=$(wc -l < "$cur" 2>/dev/null | tr -d ' ')
    [ -z "$n" ] && n=0

    # 空快照（文件还没生成/读不到）直接跳过，避免把「读不到」当成「全被删了」
    if [ "$n" -eq 0 ]; then
        return 0
    fi

    NOW=$(date +%s 2>/dev/null); [ -z "$NOW" ] && NOW=0

    # 首次没有基线：只落一条 BASELINE，不把全量当成「新增」
    if [ -f "$prev" ]; then
        first=0
    else
        true > "$prev" 2>/dev/null
        first=1
    fi

    awk -f "$TMP/p.awk" -v kind="$kind" -v now="$NOW" -v first="$first" \
        -v off="$OFFSEC" -v tzs="$TZS" -v bid="$BOOTID" \
        "$prev" "$cur" 2>/dev/null | cut -f2- >> "$OUT"

    cp -f "$cur" "$prev" 2>/dev/null
    rm -f "$TMP"/*.cur 2>/dev/null
}

echo "state-diff 启动: interval=${INTERVAL}s perm_interval=${PERINT}s boot=$BOOTID"
if [ "$1" = "--once" ]; then
    snapshot pkg; snapshot per; snapshot ops; snapshot set
    exit 0
fi
LASTPER=0
while :; do
    snapshot pkg
    snapshot ops
    snapshot set
    NOWS=$(date +%s 2>/dev/null); [ -z "$NOWS" ] && NOWS=0
    if [ $((NOWS - LASTPER)) -ge "$PERINT" ]; then
        snapshot per
        LASTPER=$NOWS
    fi
    sleep "$INTERVAL"
done
