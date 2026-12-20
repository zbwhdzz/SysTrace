# 时间与格式化工具（纯 awk 实现，不依赖 strftime —— toybox awk 没有它）
# 调用方需通过 -v 传入 off（时区秒偏移）、tzs（如 +0800）

function pad2(n) { return sprintf("%02d", n) }

# 由「1970 起的天数」算出 YYYY-MM-DD（Howard Hinnant 公历算法）
function civdays(z,   era, doe, yoe, y, doy, mp, d, m) {
    z += 719468
    era = int(z / 146097)
    doe = z - era * 146097
    yoe = int((doe - int(doe / 1460) + int(doe / 36524) - int(doe / 146096)) / 365)
    y = yoe + era * 400
    doy = doe - (365 * yoe + int(yoe / 4) - int(yoe / 100))
    mp = int((5 * doy + 2) / 153)
    d = doy - int((153 * mp + 2) / 5) + 1
    m = mp + (mp < 10 ? 3 : -9)
    y += (m <= 2)
    return sprintf("%04d-%02d-%02d", y, m, d)
}

# 秒 + 毫秒 + 偏移 -> 2026-12-11T17:24:07.123+0800
function isotime(sec, ms,   l, dd, rem, hh, mi, ss) {
    l = sec + off
    dd = int(l / 86400)
    rem = l - dd * 86400
    hh = int(rem / 3600); rem -= hh * 3600
    mi = int(rem / 60);  ss = rem - mi * 60
    return civdays(dd) "T" pad2(hh) ":" pad2(mi) ":" pad2(ss) "." sprintf("%03d", ms) tzs
}

# 一行一条记录：把会破坏列结构的字符压成空格
function esc(s) { gsub(/[\t\r\n]/, " ", s); return s }

function cut(s, n) { if (length(s) > n) return substr(s, 1, n) "…"; return s }
