#!/system/bin/sh
# 把各路原始流增量合并成「按天分桶的一条时间线」
# 输出：/data/adb/systrace/merged/merged-YYYYMMDD.tsv 与 latest.tsv
#
# 增量算法（v2）：
#   每个输入文件在 merged/.state 里记已处理到的字节偏移；每次只读新增部分，
#   解析成带 epoch 的小批次，按本地日期分桶；与当天已有文件用 sort -m 归并（线性），
#   不再每 10 分钟把全部历史重读重排。文件变小（轮转/截断）则偏移归零重读，输出端去重兜底。
#
# 用法：sh merge.sh

BASE=/data/adb/systrace
RAW=$BASE/raw
OUT=$BASE/merged
TMP=$BASE/.merge
BINDIR=${0%/*}
[ "$BINDIR" = "$0" ] && BINDIR=.

mkdir -p "$OUT" "$TMP" 2>/dev/null
rm -rf "$TMP"/* 2>/dev/null
W="$TMP/w.tsv"
true > "$W"
STATE=$OUT/.state
NEWSTATE=$TMP/state.new
true > "$NEWSTATE"

# ---------- 时区偏移 ----------
OFF=$(date +%z 2>/dev/null | tr -d '\r')
[ -z "$OFF" ] && OFF=+0800
TZS=$OFF
SIGN=1
case "$OFF" in -*) SIGN=-1 ;; esac
HH=$(echo "$OFF" | cut -c2-3 | sed 's/^0//')
MM=$(echo "$OFF" | cut -c4-5 | sed 's/^0//')
[ -z "$HH" ] && HH=0
[ -z "$MM" ] && MM=0
OFFSEC=$(( SIGN * (HH * 3600 + MM * 60) ))

echo "时区偏移: $TZS ($OFFSEC s)"

# 取某个输入文件已处理的偏移
get_off() {
    [ -f "$STATE" ] || { echo 0; return; }
    awk -F'\t' -v p="$1" '$1==p { print $2; exit }' "$STATE" 2>/dev/null
}

# 从一个文件里取出「偏移..size」区间的内容并解析成带 epoch 的行追加到 W
# 参数：$1=文件 $2=类型(logcat|kernel|exec|state|tsv) $3=cat $4=bid $5=bt
feed_file() {
    f="$1"; kind="$2"; c="$3"; bid="$4"; bt="$5"
    [ -f "$f" ] || return 0
    sz=$(stat -c %s "$f" 2>/dev/null); [ -z "$sz" ] && sz=0
    off=$(get_off "$f"); [ -z "$off" ] && off=0
    case "$off" in ''|*[!0-9]*) off=0 ;; esac
    [ "$sz" -lt "$off" ] && off=0
    [ "$sz" -le "$off" ] && { [ "$off" = "$sz" ] && echo "$f	$sz" >> "$NEWSTATE"; return 0; }
    case "$kind" in
        logcat)
            head -c "$sz" "$f" 2>/dev/null | tail -c +$((off + 1)) 2>/dev/null \
                | awk -f "$TMP/pc.awk" -v cat="$c" -v bid="$bid" -v off="$OFFSEC" -v tzs="$TZS" 2>/dev/null \
                | awk -F'\t' 'NF>=10 && $2 ~ /^[0-9]+$/ && $2+0 >= 1577836800000 && $2+0 <= 4102444800000 { print $2 "\t" $0 }' >> "$W" 2>/dev/null
            ;;
        kernel|exec)
            head -c "$sz" "$f" 2>/dev/null | tail -c +$((off + 1)) 2>/dev/null \
                | awk -f "$TMP/pk.awk" -v kind="$kind" -v bid="$bid" -v bt="$bt" \
                      -v off="$OFFSEC" -v tzs="$TZS" 2>/dev/null \
                | awk -F'\t' 'NF>=10 && $2 ~ /^[0-9]+$/ && $2+0 >= 1577836800000 && $2+0 <= 4102444800000 { print $2 "\t" $0 }' >> "$W" 2>/dev/null
            ;;
        *)
            head -c "$sz" "$f" 2>/dev/null | tail -c +$((off + 1)) 2>/dev/null \
                | awk -F'\t' 'NF>=10 && $2 ~ /^[0-9]+$/ && $2+0 >= 1577836800000 && $2+0 <= 4102444800000 { print $2 "\t" $0 }' >> "$W" 2>/dev/null
            ;;
    esac
    echo "$f	$sz" >> "$NEWSTATE"
}

# ---------- 1) 事件日志 / 框架日志 ----------
cat "$BINDIR/lib.awk" "$BINDIR/logcat.awk" > "$TMP/pc.awk" 2>/dev/null
CNT=0
for f in "$RAW"/events-*.log* "$RAW"/framework-*.log*; do
    [ -f "$f" ] || continue
    case "$f" in
        */events-*) CAT=EVT ;;
        *)          CAT=FRM ;;
    esac
    b=$(basename "$f"); b=${b#events-}; b=${b#framework-}; b=${b%%.log*}
    feed_file "$f" logcat "$CAT" "$b" 0
    CNT=$((CNT + 1))
done
echo "logcat 文件: $CNT"

# ---------- 2) 内核 / exec ----------
cat "$BINDIR/lib.awk" "$BINDIR/kernel.awk" > "$TMP/pk.awk" 2>/dev/null
for f in "$RAW"/kernel-*.log; do
    [ -f "$f" ] || continue
    b=$(basename "$f"); b=${b#kernel-}; b=${b%.log}
    bt=$(cat "$RAW/btime-$b" 2>/dev/null)
    [ -z "$bt" ] && bt=0
    feed_file "$f" kernel x "$b" "$bt"
done
for f in "$RAW"/exec-*.log; do
    [ -f "$f" ] || continue
    b=$(basename "$f"); b=${b#exec-}; b=${b%.log}
    bt=$(cat "$RAW/btime-$b" 2>/dev/null)
    [ -z "$bt" ] && bt=0
    feed_file "$f" exec x "$b" "$bt"
done

# ---------- 3) 状态差分（本身已是规范行） ----------
for f in "$RAW"/state-*.tsv; do
    [ -f "$f" ] || continue
    feed_file "$f" state x - 0
done

# ---------- 4) 若装了 LSPosed 侧模块，也并进来 ----------
for f in /data/system/systrace/live.tsv /data/system/systrace/archive/*.tsv; do
    [ -f "$f" ] || continue
    feed_file "$f" tsv x - 0
done

# ---------- 5) 增量归并 / 按天分桶 ----------
DAY=$(date +%Y%m%d 2>/dev/null)
[ -z "$DAY" ] && DAY=unknown
M="$OUT/merged-$DAY.tsv"

if [ -s "$W" ]; then
    # 批次内部排序去重
    S="$TMP/sorted.tsv"
    sort -n "$W" 2>/dev/null | awk -F'\t' '!seen[$0]++' > "$S" 2>/dev/null
    [ -s "$S" ] || cp -f "$W" "$S"

    # 按本地日期分桶：用 lib.awk 的 civdays 算 YYYYMMDD（toybox awk 没有 strftime）
    cat "$BINDIR/lib.awk" > "$TMP/day.awk" 2>/dev/null
    cat >> "$TMP/day.awk" <<EOF
BEGIN { FS="\t" }
{
    ep = \$1 + 0
    if (ep < 1577836800000 || ep > 4102444800000) next
    l = int(ep / 1000) + ($OFFSEC + 0)
    dd = int(l / 86400)
    d = civdays(dd)
    gsub(/-/, "", d)
    print \$0 >> ("$TMP/day-" d ".tsv")
}
EOF
    awk -f "$TMP/day.awk" "$S" 2>/dev/null

    for bf in "$TMP"/day-*.tsv; do
        [ -s "$bf" ] || continue
        d=${bf##*day-}; d=${d%.tsv}
        MF="$OUT/merged-$d.tsv"
        echo "$bf" >/dev/null
        if [ -s "$MF" ]; then
            awk -F'\t' '{ print $2 "\t" $0 }' "$MF" > "$TMP/old.tsv" 2>/dev/null
            if sort -m -n "$TMP/old.tsv" "$bf" > "$TMP/m.tsv" 2>/dev/null; then
                :
            else
                cat "$TMP/old.tsv" "$bf" | sort -n > "$TMP/m.tsv" 2>/dev/null
            fi
            awk -F'\t' '!seen[$0]++' "$TMP/m.tsv" 2>/dev/null | cut -f2- > "$TMP/out.tsv" 2>/dev/null
        else
            awk -F'\t' '!seen[$0]++' "$bf" 2>/dev/null | cut -f2- > "$TMP/out.tsv" 2>/dev/null
        fi
        [ -s "$TMP/out.tsv" ] && mv -f "$TMP/out.tsv" "$MF" 2>/dev/null
    done

fi

# latest.tsv 永远指向最新一天（优先今天）
if [ -s "$OUT/merged-$DAY.tsv" ]; then
    cp -f "$OUT/merged-$DAY.tsv" "$OUT/latest.tsv" 2>/dev/null
else
    newest=$(ls -t "$OUT"/merged-*.tsv 2>/dev/null | head -1)
    [ -n "$newest" ] && cp -f "$newest" "$OUT/latest.tsv" 2>/dev/null
fi

# ---------- 6) 更新偏移状态（同一路径保留最后一条） ----------
cat "$STATE" "$NEWSTATE" 2>/dev/null | awk -F'\t' 'NF>=2 { o[$1] = $2 } END { for (p in o) print p "\t" o[p] }' > "$STATE.tmp" 2>/dev/null \
    && mv -f "$STATE.tmp" "$STATE" 2>/dev/null

# ---------- 7) 清理 ----------
KD=$(sed -n 's/^keep_days *= *//p' "$BASE/config.ini" 2>/dev/null | head -1 | tr -d '\r ')
[ -z "$KD" ] && KD=7
find "$RAW"      -type f -mtime +"$KD" -delete 2>/dev/null
find "$OUT"      -type f -name 'merged-*.tsv' -mtime +"$KD" -delete 2>/dev/null
rm -rf "$TMP" 2>/dev/null

N=""
[ -f "$OUT/merged-$DAY.tsv" ] && N=$(wc -l < "$OUT/merged-$DAY.tsv" 2>/dev/null | tr -d ' ')
echo "已合并: $OUT/merged-$DAY.tsv  ($N 行)"
echo "最新副本: $OUT/latest.tsv"