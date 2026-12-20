#!/system/bin/sh
# 输出「我的标记」（按原日志时间升序，App 倒序展示）：
#   marks.tsv 每行就是一条完整原日志（10 列），即使 live.tsv 轮转/截断后也能打开详情
#   只认 marks.tsv 底账，不再从 live 的旧 SYS·MARK 包装行反推，避免取消标记后被旧包装重新“复活”
BASE=/data/adb/systrace
MARKS=$BASE/marks.tsv
[ -f "$MARKS" ] || exit 0
awk -F'\t' 'NF >= 10 && !($7 == "SYS" && $8 == "MARK") && !seen[$0]++ { print }' "$MARKS" 2>/dev/null | sort