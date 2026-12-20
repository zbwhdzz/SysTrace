# 状态差分 -> 规范 TSV
# 用法：awk -f lib.awk -f state.awk -v kind=pkg|per|ops|set -v now=<epoch> -v first=0|1
#        -v off= -v tzs= -v bid=  <prev快照> <cur快照>
#
# 关键点：权限/AppOps/设置这类「带值」的键，值变化要输出成一条 GRANT/REVOKE/MODE/WRITE，
#        而不是「删一条 + 加一条」，否则日志会翻倍变乱。

BEGIN { FS = "|" }

FILENAME == ARGV[1] {
    old[$0] = 1
    oldk[keyof($0)] = $0
    next
}
{
    new[$0] = 1
    ord[++n] = $0
    nk[keyof($0)] = $0
}

END {
    if (first == 1) {
        ep = sprintf("%.0f", now * 1000)
        printf "%s\t%s\t%s\t%s\t%d\t%s\t%s\t%s\t%s\t%s\t%s\n", \
            ep, isotime(now, 0), ep, bid, 0, "-", "-", \
            "SYS", "BASELINE", kind, "count=" (n + 0)
        exit
    }

    for (i = 1; i <= n; i++) {
        k = ord[i]
        if (k in old) continue
        kk = keyof(k)
        if (kk in oldk) emit("~", k, oldk[kk])
        else            emit("+", k, "")
    }

    for (o in old) {
        if (o in new) continue
        if (keyof(o) in nk) continue      # 已经作为「值变化」输出过
        emit("-", o, "")
    }
}

# 比较用的键：pkg 用整行（含 uid），其余只用前两段
function keyof(s,   a) {
    if (kind == "pkg") return s
    split(s, a, "|")
    return a[1] "|" a[2]
}

function emit(s, k, o,   a, b, cat, act, tgt, det, ep) {
    split(k, a, "|")

    if (kind == "pkg") {
        cat = "PKG"
        tgt = a[1]
        det = "uid=" a[2]
        act = (s == "+") ? "INSTALL" : "UNINSTALL"
    } else if (kind == "per") {
        cat = "PER"
        tgt = a[1] ":" a[2]
        if (s == "~") {
            split(o, b, "|")
            det = "granted=" a[3] ";was=" b[3]
            act = (a[3] == "true") ? "GRANT" : "REVOKE"
        } else if (s == "+") {
            det = "granted=" a[3]
            act = (a[3] == "true") ? "GRANT" : "DENY"
        } else {
            det = "granted=" a[3]
            act = "REMOVE"
        }
    } else if (kind == "ops") {
        cat = "OPS"
        tgt = a[1] ":" a[2]
        if (s == "~") {
            split(o, b, "|")
            det = "mode=" a[3] ";was=" b[3]
            act = "MODE"
        } else if (s == "+") {
            det = "mode=" a[3]
            act = "SET"
        } else {
            det = "mode=" a[3]
            act = "CLEAR"
        }
    } else {
        cat = "SET"
        tgt = a[1] "/" a[2]
        if (s == "~") {
            split(o, b, "|")
            det = "value=" a[3] ";was=" b[3]
            act = "WRITE"
        } else if (s == "+") {
            det = "value=" a[3]
            act = "WRITE"
        } else {
            det = "value=" a[3]
            act = "REMOVE"
        }
    }

    ep = sprintf("%.0f", now * 1000)
    printf "%s\t%s\t%s\t%s\t%d\t%s\t%s\t%s\t%s\t%s\t%s\n", \
        ep, isotime(now, 0), ep, bid, 0, "-", "-", \
        cat, act, esc(tgt), esc(cut(det, 200))
}
