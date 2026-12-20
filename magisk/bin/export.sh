#!/system/bin/sh
# SysTrace 外部存储导出器
# 作用：把 /data/system/systrace/live.tsv 增量镜像成外部存储里的 .log 文件，
#       用户在「文件管理 / MT 管理器 / USB 电脑」里直接打开 Download/SysTrace 就能拿到，不用进 /data。
# 不做的事：不改系统、不碰内核、不 hook，只读 live.tsv 追加写 /sdcard。

BASE=/data/adb/systrace
RUN=$BASE/run
CFG=$BASE/config.ini

cfg() { sed -n "s/^$1 *= *//p" "$CFG" 2>/dev/null | head -1 | tr -d '\r '; }

SRC=/data/system/systrace/live.tsv
OUTDIR=$(cfg export_dir);  [ -z "$OUTDIR" ] && OUTDIR=/sdcard/Download/SysTrace
INTERVAL=$(cfg export_interval); [ -z "$INTERVAL" ] && INTERVAL=5
MAXMB=$(cfg export_max_mb); [ -z "$MAXMB" ] && MAXMB=32
KEEP=$(cfg export_keep); [ -z "$KEEP" ] && KEEP=5
MERGED_SRC=$BASE/merged/latest.tsv
MERGED_OUT=$OUTDIR/systrace-merged.log
MERGED_EVERY=$(cfg export_merged_sec); [ -z "$MERGED_EVERY" ] && MERGED_EVERY=21600

OUT=$OUTDIR/systrace-live.log
OFF=$RUN/export.off
MERGE_STAMP=$RUN/export.merged.stamp

BB=$(command -v busybox 2>/dev/null)
[ -z "$BB" ] && [ -x /data/adb/magisk/busybox ] && BB=/data/adb/magisk/busybox
[ -z "$BB" ] && BB=""

sz() {   # 文件字节数
    [ -f "$1" ] || { echo 0; return; }
    if [ -n "$BB" ]; then "$BB" stat -c %s "$1" 2>/dev/null; else stat -c %s "$1" 2>/dev/null; fi
}

tailc() {  # $1=文件 $2=起始偏移(0基)  $3=字节数
    if [ -n "$BB" ]; then
        "$BB" tail -c +$(($2 + 1)) "$1" 2>/dev/null | "$BB" head -c "$3"
    else
        tail -c +$(($2 + 1)) "$1" 2>/dev/null | head -c "$3"
    fi
}

header() {
    cat <<'EOF'
# ============================================================
# SysTrace 系统活动日志（外部存储镜像，可直接打开/拷贝）
# 列：时间ISO <TAB> epoch毫秒 <TAB> bootid <TAB> pid <TAB> uid
#     <TAB> 进程名 <TAB> 类别 <TAB> 动作 <TAB> 目标 <TAB> 详情
# 类别：SET设置 OPS应用操作 PER权限 PRC进程 PKG安装包 ACT活动 WIN窗口
#       SYS系统 KRN内核 EVT事件 NTF通知 CLP剪贴板 NET网络 FRM框架 EXE执行
# 说明：本文件是增量镜像，实时刷新；历史段会自动切分到同目录时间戳文件。
# ============================================================
EOF
}

mkdir -p "$OUTDIR" 2>/dev/null
chmod 0777 "$OUTDIR" 2>/dev/null

# 首次创建：写表头，并把 live.tsv 已有的内容整份带上（超过 64MB 只带最后 16MB）
if [ ! -f "$OUT" ]; then
    header > "$OUT" 2>/dev/null
    S0=$(sz "$SRC")
    if [ "$S0" -le 67108864 ]; then
        cat "$SRC" >> "$OUT" 2>/dev/null
    else
        tailc "$SRC" $((S0 - 16777216)) 16777216 >> "$OUT"
    fi
    echo "$S0" > "$OFF"
fi
chmod 0666 "$OUT" 2>/dev/null

last_merged=0
while :; do
    # 1) 实时镜像
    S=$(sz "$SRC")
    O=$(cat "$OFF" 2>/dev/null); [ -z "$O" ] && O=0
    if [ "$S" -lt "$O" ]; then          # live.tsv 被重建/清空：从头再跟
        O=0
        printf '# ---- %s live.tsv 重置，重新开始 ----\n' "$(date '+%F %T')" >> "$OUT"
    fi
    LEN=$((S - O))
    if [ "$LEN" -gt 0 ]; then
        # 超过上限先切分，保证当前文件不会无限大
        CUR=$(sz "$OUT")
        if [ "$CUR" -gt $((MAXMB * 1024 * 1024)) ]; then
            mv -f "$OUT" "$OUTDIR/systrace-live-$(date '+%Y%m%d-%H%M%S').log" 2>/dev/null
            header > "$OUT" 2>/dev/null
            chmod 0666 "$OUT" 2>/dev/null
            ls -1t "$OUTDIR"/systrace-live-*.log 2>/dev/null | tail -n +$((KEEP + 1)) | while read -r f; do rm -f "$f"; done
        fi
        tailc "$SRC" "$O" "$LEN" >> "$OUT"
        echo "$S" > "$OFF"
    fi
    chmod 0666 "$OUT" 2>/dev/null

    # 2) 全量合并文件：低频刷新（默认 6 小时一次），避免频繁整份拷贝
    now=$(date +%s 2>/dev/null); [ -z "$now" ] && now=0
    if [ -f "$MERGED_SRC" ] && [ $((now - last_merged)) -ge "$MERGED_EVERY" ]; then
        MS=$(sz "$MERGED_SRC")
        OLD=$(cat "$MERGE_STAMP" 2>/dev/null); [ -z "$OLD" ] && OLD=-1
        if [ "$MS" != "$OLD" ]; then
            cp -f "$MERGED_SRC" "$MERGED_OUT.tmp" 2>/dev/null && mv -f "$MERGED_OUT.tmp" "$MERGED_OUT" 2>/dev/null
            chmod 0666 "$MERGED_OUT" 2>/dev/null
            echo "$MS" > "$MERGE_STAMP"
        fi
        last_merged=$now
    fi

    sleep "$INTERVAL"
done
