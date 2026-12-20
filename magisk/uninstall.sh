#!/system/bin/sh
# 卸载时收尾：停采集、关内核事件。日志文件保留，需要可手动 rm
BASE=/data/adb/systrace
RUN=$BASE/run

for p in "$RUN"/*.pid; do
    [ -f "$p" ] || continue
    kill "$(cat "$p" 2>/dev/null)" 2>/dev/null
    rm -f "$p"
done

for c in /sys/kernel/tracing /sys/kernel/debug/tracing; do
    [ -d "$c/events" ] || continue
    echo 0 > "$c/events/sched/sched_process_exec/enable" 2>/dev/null
done
