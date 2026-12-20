# 内核流解析 -> 10 列规范 TSV
# -v kind=kmsg : dmesg -w 输出，行首 [ 12.345678]
# -v kind=exec : trace_pipe 的 sched_process_exec 行
# 入参：-v bid= -v off= -v tzs= -v bt=<开机时刻 epoch 秒>

{
    if (kind == "kmsg") {
        if (!match($0, /^\[ *[0-9]+\.[0-9]+\]/)) next
        mono = substr($0, RSTART + 1, RLENGTH - 2) + 0
        body = substr($0, RSTART + RLENGTH)
        sub(/^ +/, "", body)

        # 周期性遥测/温度轮询/充电计费这类"一直在刷但没信息"的行，直接丢
        if (body ~ /oplus_dpi|mtk-board-ntc|init: Untracked process|mt[0-9]+-charger|OPLUS_CHG|dump_thermal_log|\[thermal\]|cm mgr thermal|Failed to get thermal|\[name:spm|Pending Wake|data_wakeup_hook|ccci_wakeup_hook|logd: Log (Load|Count)|logd: Total Log/) next

        # 内核消息只留"有信息量"的行：安全拒绝、崩溃、内存/温度/电源/存储/USB 异常、init 与驱动错误。
        # 厂商调试刷屏（传感器、显示、总线、TEE、性能调优）一律丢弃，否则一份日志全是噪声。
        if (body !~ /avc: *denied|audit|Call Trace|BUG:|panic|Opens? ?watchdog|watchdog.*(bite|timeout|hung|lockup)|hung ?task|lowmemorykiller|oom-kill|out of memory|overheat|thermal.*(trip|shutdown|critical)|init:.*(fail|denied|error|crash|timeout)|segfault|usb.*(disconnect|error|fail)|reset.*(fail|error)/) next

        cat = "KRN"
        if (body ~ /avc: *denied/) act = "AVC_DENY"
        else if (body ~ /audit/)   act = "AUDIT"
        else if (body ~ /Call Trace/) act = "OOPS"
        else act = "KMSG"

        tgt = "-"
        if (act == "AVC_DENY") {
            # avc: denied { read } for scontext=... tcontext=... tclass=...
            if (match(body, /tclass=[^ ]+/)) tgt = substr(body, RSTART + 7, RLENGTH - 7)
        }
        det = cut(body, 300)
    } else {
        if (!match($0, /[0-9]+\.[0-9]+: sched_process_exec:/)) next
        m = substr($0, RSTART, RLENGTH)
        sub(/:.*/, "", m)
        mono = m + 0

        tgt = "-"
        if (match($0, /filename=[^ ]+/)) tgt = substr($0, RSTART + 9, RLENGTH - 9)

        det = ""
        if (match($0, / pid=[0-9]+/))    det = "pid=" substr($0, RSTART + 5, RLENGTH - 5)
        if (match($0, / old_pid=[0-9]+/)) det = det ";old_pid=" substr($0, RSTART + 9, RLENGTH - 9)
        act = "EXEC"
        cat = "EXE"
        det = cut(det, 120)
    }

    e = bt + mono
    ms = int(e * 1000 + 0.5)
    ep = sprintf("%.0f", ms)
    printf "%s\t%s\t%s\t%d\t%s\t%s\t%s\t%s\t%s\t%s\n", \
        isotime(int(e), ms % 1000), ep, bid, 0, "0", "kernel", cat, act, esc(tgt), esc(det)
}
