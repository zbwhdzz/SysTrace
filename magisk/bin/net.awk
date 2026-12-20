# /proc/net/{tcp,tcp6,udp,udp6} -> "uid|proto|remote|state"
# -v proto=TCP -v v6=0/1
function h2d(s,  i,c,v) {
    v = 0
    for (i = 1; i <= length(s); i++) {
        c = index("0123456789abcdef", tolower(substr(s, i, 1))) - 1
        if (c < 0) c = 0
        v = v * 16 + c
    }
    return v
}
function ip4(h) {
    if (length(h) != 8) return "?"
    return h2d(substr(h,7,2)) "." h2d(substr(h,5,2)) "." h2d(substr(h,3,2)) "." h2d(substr(h,1,2))
}
# /proc/net/tcp6 是 4 个 32 位字、每字小端，拆成 8 组 16 位地址
function ip6(h,  i,g,b1,b2,b3,b4,o) {
    if (length(h) != 32) return "?"
    o = ""
    for (i = 0; i < 4; i++) {
        g  = substr(h, i*8 + 1, 8)
        b1 = h2d(substr(g,7,2)); b2 = h2d(substr(g,5,2))
        b3 = h2d(substr(g,3,2)); b4 = h2d(substr(g,1,2))
        if (i > 0) o = o ":"
        o = o sprintf("%x:%x", b1*256 + b2, b3*256 + b4)
    }
    return o
}
NR > 1 {
    st = $4
    if (st == "0A") next
    split($2, l, ":")
    split($3, r, ":")
    prt = h2d(r[2])
    if (prt == 0) next
    if (v6 == "1") printf "%s|%s|[%s]:%d|%s\n", $8, proto, ip6(r[1]), prt, st
    else           printf "%s|%s|%s:%d|%s\n", $8, proto, ip4(r[1]), prt, st
}
