#!/system/bin/sh
# SysTrace 实时落地器 v1
# 作用：把壳层已经采到的 events / framework / kernel 原始流，实时解析成规范的 10 列 TSV，
#       直接追加进 /data/system/systrace/live.tsv —— 让审计台「实时」里也能看到
#       事件(EVT) / 框架(FRM) / 内核(KRN)，不再是空的。
# 只读 /data/adb/systrace/raw 下已有的日志文件，不 hook、不改系统、不碰内核镜像。
# 用法：sh live-feed.sh events|framework|kernel
KIND=$1
trap 'kill 0 2>/dev/null' EXIT INT TERM HUP
MODDIR=${0%/*}
BASE=/data/adb/systrace
RAW=$BASE/raw
RUN=$BASE/run
LIVE=/data/system/systrace/live.tsv
[ -f "$LIVE" ] || exit 0
BOOTID=$(cat "$RUN/bootid" 2>/dev/null)
[ -z "$BOOTID" ] && BOOTID=unknown

OFF=$(date +%z 2>/dev/null | tr -d '\r')
[ -z "$OFF" ] && OFF=+0800
SIGN=1
case "$OFF" in -*) SIGN=-1 ;; esac
HH=$(echo "$OFF" | cut -c2-3 | sed 's/^0//')
MM=$(echo "$OFF" | cut -c4-5 | sed 's/^0//')
[ -z "$HH" ] && HH=0
[ -z "$MM" ] && MM=0
OFFSEC=$(( SIGN * (HH * 3600 + MM * 60) ))

# 单实例：同一类流只允许一个落地进程，避免重复写入同一行
for p in $(ps -A -o PID,ARGS 2>/dev/null | grep -E "live-feed\.sh $KIND|run/lf-$KIND\.awk|tail .* -F $RAW/$KIND-" | grep -v grep | awk '{print $1}'); do
    [ "$p" = "$$" ] && continue
    kill -9 "$p" 2>/dev/null
done
case "$KIND" in
  events|framework)
    echo 'frmfilter && ($0 !~ /Start proc |ANR in |Force stop|Killing |has died|Update package|installed for user|removed for user|addWindow|removeWindow|FATAL EXCEPTION|Permission Denial/ || $0 ~ /Skipping manifest|Unable to start service Intent|Broadcasting:|Broadcast completed|async transactions|Flag disabled|Enqueued broadcast|getInstalledPackages|getTopApplicationInfo|window=Window.*Toast|addWindow: New client.*Toast/) { next }' > "$RUN/lf-$KIND.awk" 2>/dev/null
    cat "$MODDIR/lib.awk" "$MODDIR/logcat.awk" >> "$RUN/lf-$KIND.awk" 2>/dev/null
    echo '{ fflush() }' >> "$RUN/lf-$KIND.awk"
    if [ "$KIND" = "events" ]; then CAT=EVT; FRMF=0; else CAT=FRM; FRMF=1; fi
    F="$RAW/$KIND-$BOOTID.log"
    while :; do
      if [ -f "$F" ]; then
        # tail -n 0 -F：从当前文件末尾开始跟；raw 轮转（.log -> .log.1）后 -F 会重开新文件从头读。
        # raw 由 lr.awk 逐行 flush；不要再在管道里加 grep 中继（grep 会按 4KB 块缓冲导致延迟）。
        tail -n 0 -F "$F" 2>/dev/null | awk -f "$RUN/lf-$KIND.awk" -v cat="$CAT" -v bid="$BOOTID" -v frmfilter="$FRMF" -v off="$OFFSEC" -v tzs="$OFF" >> "$LIVE"
      fi
      sleep 5
    done
    ;;
  kernel)
    cat "$MODDIR/lib.awk" "$MODDIR/kernel.awk" > "$RUN/lf-kernel.awk" 2>/dev/null
    echo '{ fflush() }' >> "$RUN/lf-kernel.awk"
    F="$RAW/kernel-$BOOTID.log"
    BT=$(cat "$RAW/btime-$BOOTID" 2>/dev/null)
    [ -z "$BT" ] && BT=0
    while :; do
      if [ -f "$F" ]; then
        SZ=$(stat -c %s "$F" 2>/dev/null); [ -z "$SZ" ] && SZ=0
        tail -c +$((SZ + 1)) -F "$F" 2>/dev/null | awk -f "$RUN/lf-kernel.awk" -v kind=kmsg -v bid="$BOOTID" -v bt="$BT" -v off="$OFFSEC" -v tzs="$OFF" >> "$LIVE"
      fi
      sleep 5
    done
    ;;
esac