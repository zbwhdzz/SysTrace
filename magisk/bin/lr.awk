# 行缓冲写 raw 日志并按大小轮转（替代 logcat -f：后者整块缓冲，raw 会滞后几十秒）
# 用法: awk -v out=<文件> -v max=<字节> -v keep=<保留文件总数> -f lr.awk
BEGIN {
    if (out == "" || max <= 0) exit 1
    sz = 0
    cmd = "stat -c %s \"" out "\" 2>/dev/null"
    if ((cmd | getline s) > 0) sz = s + 0
    close(cmd)
}
{
    print >> out
    fflush(out)
    sz += length($0) + 1
    if (sz >= max) {
        close(out)
        last = keep - 1
        if (last < 1) last = 1
        cmd = "rm -f \"" out "." (last + 1) "\""
        for (i = last - 1; i >= 1; i--) {
            cmd = cmd "; [ -f \"" out "." i "\" ] && mv -f \"" out "." i "\" \"" out "." (i + 1) "\""
        }
        cmd = cmd "; [ -f \"" out "\" ] && mv -f \"" out "\" \"" out ".1\""
        system(cmd)
        sz = 0
    }
}
