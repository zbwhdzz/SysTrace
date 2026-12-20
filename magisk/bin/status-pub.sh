#!/system/bin/sh
# SysTrace 状态发布器：把「采集状态 / 本开机条数 / 最新一条」写到应用可直读的文件里。
# 这样审计台和流体云不需要每隔几秒就 su 一次；Magisk su 偶尔挂起时，通知也不会被卡住。
# 输出格式（单行、TAB 分隔、8 列）：
#   epochMs  state(running|paused)  totalLines  lastTime  boot  cat  act  target
BASE=/data/adb/systrace
RUN=$BASE/run
LIVE=/data/system/systrace/live.tsv
PUB=/data/local/tmp/systrace
PIDF=$PUB/status.pid
APKG=/data/user/0/com.systrace.hook
ADIR=$APKG/files
AFILE=$ADIR/island_status.tsv
PFILE=$PUB/status.tsv
CTRL=/data/adb/modules/systrace/bin/control.sh

mkdir -p "$PUB" 2>/dev/null
chmod 777 "$PUB" 2>/dev/null

# 单实例
if [ -f "$PIDF" ]; then
    OLD=$(cat "$PIDF" 2>/dev/null)
    if [ -n "$OLD" ] && kill -0 "$OLD" 2>/dev/null && tr '\0' ' ' < "/proc/$OLD/cmdline" 2>/dev/null | grep -q 'status-pub\.sh'; then
        exit 0
    fi
fi
echo $$ > "$PIDF" 2>/dev/null

APUID=""
ACTX=""
A_READY=0
A_DIR=""
PREF=$APKG/shared_prefs/systrace.xml
ISLAND_UID=""
ISLAND_KEEP=0

# ColorOS 的 Hans 会把切到后台的审计台进程整个冻进 cgroup.freeze（即使它有前台服务）：
# 冻结后 IslandService 的秒级轮询停摆，流体云通知里的条数和最新事件就一直停在切后台前。
# status-pub 常驻在 root 侧、不会被冻，每秒把审计台从 freezer 里解出来即可；
# 用户在设置里明确关掉流体云（island.on=false）时尊重设置，不再解冻。
refresh_island_keep() {
    ISLAND_UID=$(stat -c %u "$APKG" 2>/dev/null)
    case "$ISLAND_UID" in ''|*[!0-9]*) ISLAND_UID=""; ISLAND_KEEP=0; return 0 ;; esac
    if [ -f "$PREF" ] && grep -q 'island\.on[^>]*value="false"' "$PREF" 2>/dev/null; then
        ISLAND_KEEP=0
    else
        ISLAND_KEEP=1
    fi
}

setup_appdir() {
    [ -d "$APKG" ] || { A_READY=0; return 0; }
    NEWUID=$(stat -c %u "$APKG" 2>/dev/null)
    # toybox 的 ls -Zd 只输出两列：<context> <path>（不是 GNU 的 5 列），取第一列并校验格式
    NEWCTX=$(ls -Zd "$APKG" 2>/dev/null | awk '{print $1}')
    case "$NEWCTX" in u:object_r:*) ;; *) NEWCTX="" ;; esac

    NEWDIR=0
    if [ ! -d "$ADIR" ]; then
        mkdir -p "$ADIR" 2>/dev/null && NEWDIR=1
    fi
    # 只有首次、或应用重装导致 uid/SELinux 类别变化时，才 chown/chcon
    if [ "$NEWDIR" = "1" ] || [ "$NEWUID" != "$APUID" ] || [ "$NEWCTX" != "$ACTX" ]; then
        APUID=$NEWUID
        ACTX=$NEWCTX
        [ -n "$ACTX" ] && chcon "$ACTX" "$ADIR" 2>/dev/null
        [ -n "$APUID" ] && chown "$APUID:$APUID" "$ADIR" 2>/dev/null
        chmod 700 "$ADIR" 2>/dev/null
        A_READY=0
    fi
}
setup_appdir
refresh_island_keep

# 应用目录里的主文件：首次或 uid/context 变化时校准一次属性，之后每秒原地覆写，
# 不再每秒创建临时文件、chown、chcon、mv。
ensure_afile() {
    [ "$A_READY" = "1" ] && return 0
    [ -n "$APUID" ] && [ -n "$ACTX" ] && [ -d "$ADIR" ] || return 1
    : > "$AFILE" 2>/dev/null || return 1
    chown "$APUID:$APUID" "$AFILE" 2>/dev/null
    chcon "$ACTX" "$AFILE" 2>/dev/null
    chmod 644 "$AFILE" 2>/dev/null
    A_READY=1
    return 0
}

LAST_OFF=0
CNT=0
LAST_REST=""
N=0
while :; do
    N=$((N + 1))
    # 应用卸载重装后 uid / SELinux 类别可能变化：定期重新读取目录属性（只在变化时校准）
    [ $((N % 10)) -eq 0 ] && setup_appdir
    [ $((N % 10)) -eq 0 ] && refresh_island_keep

    # 把被 ColorOS Hans 冻结的审计台进程解出来，IslandService 的 1 秒轮询才能继续刷新流体云
    if [ "$ISLAND_KEEP" = "1" ] && [ -n "$ISLAND_UID" ]; then
        for FZ in /sys/fs/cgroup/apps/uid_${ISLAND_UID}/pid_*/cgroup.freeze; do
            [ -f "$FZ" ] || continue
            [ "$(cat "$FZ" 2>/dev/null)" = "1" ] && echo 0 > "$FZ" 2>/dev/null
        done
    fi

    STATE=running
    [ -f "$RUN/paused" ] && STATE=paused
    # 暂停兜底：若暂停命令被超时/异常打断，每 5 秒清一次漏网的采集进程
    if [ "$STATE" = "paused" ] && [ $((N % 5)) -eq 1 ] && [ -f "$CTRL" ]; then
        sh "$CTRL" enforce-pause >/dev/null 2>&1
    fi

    # 行数：只读上次之后新增的字节，不再每秒 wc -l 全文件。
    # 文件被截断/轮转（变小）或首次启动时才全量重算一次。
    SZ=$(stat -c %s "$LIVE" 2>/dev/null)
    case "$SZ" in ''|*[!0-9]*) SZ=0 ;; esac
    # 计数时排除「本应用流体云通知自身」产生的 NTF POST 行：否则通知一更新就多一行，
    # 条数变化又触发下一次通知，手机空闲时也会每 1.8 秒自激一条，永远停不下来。
    if [ "$SZ" -lt "$LAST_OFF" ]; then
        CNT=$(awk -F'\t' '
            !($7=="NTF" && $8=="POST" && $9=="com.systrace.hook" && index($10,"ch=systrace_live")>0) { n++ }
            END { print n+0 }
        ' "$LIVE" 2>/dev/null)
        case "$CNT" in ''|*[!0-9]*) CNT=0 ;; esac
        LAST_OFF=$SZ
    elif [ "$SZ" -gt "$LAST_OFF" ]; then
        # 只读到本次 stat 到的 SZ 为止：live.tsv 每秒都在追加，如果不截断，
        # tail 会读到更后面的字节，而 LAST_OFF 只前进到 SZ，下一轮把这段重叠再读一遍。
        STAT=$(tail -c +$((LAST_OFF + 1)) "$LIVE" 2>/dev/null | head -c $((SZ - LAST_OFF)) | awk -F'\t' '
            { n++; if ($7=="NTF" && $8=="POST" && $9=="com.systrace.hook" && index($10,"ch=systrace_live")>0) s++ }
            END { printf "%d %d", n+0, s+0 }
        ')
        ADD=${STAT%% *}
        SELF=${STAT##* }
        case "$ADD" in ''|*[!0-9]*) ADD=0 ;; esac
        case "$SELF" in ''|*[!0-9]*) SELF=0 ;; esac
        CNT=$((CNT + ADD - SELF))
        LAST_OFF=$SZ
    fi

    # 最新事件：最后 30 行里取最后一条「非本应用流体云通知」的记录。
    # 否则「通知更新 → 产生 NTF POST com.systrace.hook → 成为最新事件 → 再更新通知」会自激循环。
    CAND=$(tail -n 60 "$LIVE" 2>/dev/null | awk -F'\t' '
        !($7=="NTF" && $8=="POST" && $9=="com.systrace.hook" && index($10,"ch=systrace_live")>0) \
        && !($7=="FRM" && $8=="ActivityManager" && index($10,"Permission Denial: getTopApplicationInfo")>0) {
            t=$1; b=$3; c=$7; a=$8; g=$9; ok=1
        }
        END { if (ok) printf "%s\t%s\t%s\t%s\t%s", t, b, c, a, g }
    ')
    [ -n "$CAND" ] && LAST_REST=$CAND
    REST=$LAST_REST
    [ -z "$REST" ] && REST=$(printf '%s\t%s\t%s\t%s\t%s' "-" "-" "-" "-" "-")

    NOW=$(date +%s 2>/dev/null)
    [ -z "$NOW" ] && NOW=0
    LINE=$(printf '%s000\t%s\t%s\t%s' "$NOW" "$STATE" "$CNT" "$REST")

    # 1) /data/local/tmp 兜底（小文件原子替换）
    printf '%s\n' "$LINE" > "$PFILE.tmp" 2>/dev/null \
        && chmod 666 "$PFILE.tmp" 2>/dev/null \
        && mv -f "$PFILE.tmp" "$PFILE" 2>/dev/null
    chmod 666 "$PFILE" 2>/dev/null

    # 2) 应用私有目录主通道：属性校准一次，之后原地覆写
    if [ -d "$APKG" ]; then
        if ensure_afile; then
            printf '%s\n' "$LINE" > "$AFILE" 2>/dev/null || A_READY=0
        fi
    else
        A_READY=0
    fi
    sleep 1
done