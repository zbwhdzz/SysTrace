#!/system/bin/sh
# 内核日志常驻：dmesg -w 断了就重连，错误写到 kernel.err 方便事后查
BASE=/data/adb/systrace
BOOTID=$(cat "$BASE/run/bootid" 2>/dev/null)
[ -z "$BOOTID" ] && BOOTID=unknown
OUT="$BASE/raw/kernel-$BOOTID.log"

while :; do
    # 单文件超过 64MB 就滚动一次（MTK 机型 dmesg 很吵，256MB 太大）
    sz=$(wc -c < "$OUT" 2>/dev/null | tr -d ' ')
    [ -z "$sz" ] && sz=0
    if [ "$sz" -gt 67108864 ]; then
        mv -f "$OUT" "$OUT.old" 2>/dev/null
    fi
    dmesg -w >> "$OUT" 2>>"$BASE/kernel.err"
    echo "$(date '+%Y-%m-%dT%H:%M:%S%z') dmesg 退出 rc=$?，10 秒后重连" >> "$BASE/kernel.err"
    sleep 10
done
