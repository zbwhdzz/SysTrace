#!/system/bin/sh
# 我的标记底账管理：marks.tsv 每行直接保存一条被标记的原始 10 列日志（不随 live.tsv 轮转丢失）
# 用法：
#   mark.sh has <base64(rawLine)>   -> yes|no
#   mark.sh add <base64(rawLine)>   -> added|exists
#   mark.sh del <base64(rawLine)>   -> removed
FILE=/data/adb/systrace/marks.tsv
cmd=$1
b64=$2
[ -n "$cmd" ] && [ -n "$b64" ] || { echo usage; exit 1; }
if command -v base64 >/dev/null 2>&1; then
    raw=$(printf '%s' "$b64" | base64 -d 2>/dev/null)
else
    raw=$(printf '%s' "$b64" | toybox base64 -d 2>/dev/null)
fi
[ -n "$raw" ] || { echo bad; exit 1; }
mkdir -p /data/adb/systrace 2>/dev/null
[ -f "$FILE" ] || : > "$FILE"
case "$cmd" in
    has)
        if grep -F -x -q "$raw" "$FILE" 2>/dev/null; then echo yes; else echo no; fi
        ;;
    add)
        if grep -F -x -q "$raw" "$FILE" 2>/dev/null; then
            echo exists
        else
            printf '%s\n' "$raw" >> "$FILE"
            echo added
        fi
        ;;
    del)
        tmp="$FILE.tmp.$$"
        grep -F -x -v "$raw" "$FILE" > "$tmp" 2>/dev/null
        mv "$tmp" "$FILE" 2>/dev/null
        echo removed
        ;;
    *)
        echo usage
        exit 1
        ;;
esac