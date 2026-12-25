#!/system/bin/sh
# WebUI 的后台：页面（webroot/）只通过这里读状态、改设置。
# 用法：webui.sh state               当前状态，一行一条，各栏用制表符隔开（只读）
#       webui.sh logs                各份日志（只读）
#       webui.sh games add 包名      加一个游戏；档位 3 已生效时马上放行，重开游戏即可，不用重启手机
#       webui.sh games remove 包名   移除一个游戏
#       webui.sh games sync          按名单重新放行（游戏重装后 UID 会变）
#       webui.sh oplus on|off        打开或停用 OPLUS 音效中心，马上生效，重启后保持
#       webui.sh check               重跑一次游戏杜比自检
#       webui.sh unblock             解除保护，下次开机再试一次
# 出错时把原因写到标准错误，返回非 0。
M=${0%/*}
. "$M/common.sh"
R="$M/.runtime"
P=$(preinit_dir)
G="$M/games.list"
GX_FILE="$M/atmosgame/libgameextimpl.so"
tab=$(printf '\t')
die() { echo "$*" >&2; exit 1; }
sha() { set -- $(sha256sum "$1" 2>/dev/null); echo "$1"; }

# item 分组 级别（good 正常 / bad 有问题 / off 没开）名称 说明
item() { echo "item$tab$1$tab$2$tab$3$tab$4"; }

services() {
    local s v bad
    for s in hwservicemanager mio-dolby-hidl mio-dolby-dms mio-dolby-codec vendor.audio-hal-aidl audioserver; do
        v=$(getprop "init.svc.$s")
        [ "$v" = running ] || bad="$bad；$s：${v:-没有启动}"
    done
    if [ -z "$bad" ]; then item run good 系统服务 '6 个都在运行'; else item run bad 系统服务 "${bad#；}"; fi
}

# 系统读到的每个文件都要和模块里的一模一样。一次算完两边的校验值，比逐个比对快得多
files() {
    { sed "s|^|$M/|" "$M/files.tsv" | cut -f1; cut -f2 "$M/files.tsv"; } | xargs sha256sum 2>/dev/null |
    awk -v m="$M/" '
        FNR == NR { split($0, f, "\t"); n++; src[n] = m f[1]; dst[n] = f[2]; next }
        { sum[$2] = $1 }
        END {
            for (i = 1; i <= n; i++) {
                if (sum[src[i]] != "" && sum[src[i]] == sum[dst[i]]) good++
                else if (++bad <= 5) list = list (list ? "；" : "：") dst[i]
            }
            if (n && !bad) printf "item\trun\tgood\t模块文件\t%d 个都已加载\n", good
            else printf "item\trun\tbad\t模块文件\t已加载 %d 个，没加载 %d 个%s\n", good, bad, list
        }' "$M/files.tsv" -
}

vintf() {
    local source target stock ours label bad way
    while IFS="$tab" read -r source target stock ours label; do
        if [ "$(sha "$target")" != "$ours" ]; then bad="$bad；没有替换：$target"
        elif grep -qF " $target " /proc/1/mountinfo; then way='（挂载方式）'; fi
    done < "$M/early/vintf.tsv"
    if [ -z "$bad" ]; then item run good 系统清单 "2 份都已替换$way"; else item run bad 系统清单 "${bad#；}"; fi
}

# 系统播放器日志里最后一条，去掉开头的开机秒数
player() { grep "$@" "$R/player.log" 2>/dev/null | tail -n 1 | sed 's/^[0-9]*s //; s/^空间音频：//'; }
player_item() { # 名称 日志 正常时的说明
    case "$2" in
        OK*) item feature good "$1" "$3" ;;
        '') item feature bad "$1" '系统播放器还没处理，没有记录' ;;
        *) item feature bad "$1" "$2" ;;
    esac
}

features() {
    local s i t h v
    if [ "$(conf FIX_AC3)" = 0 ]; then item feature off 'AC3 / E-AC3' '设置为不修'
    else player_item 'AC3 / E-AC3' "$(player -v 空间音频)" '系统播放器可以播放'; fi

    if [ "$(conf FIX_SPAT)" = 0 ]; then
        item feature off 空间音频 '设置为不配合'
    else
        case "$(getprop debug.mio.dolby.spat)" in
            0) s='现在没开' ;;
            1) s='耳机空间音频开着，没在处理' ;;
            2) s='耳机空间音频正在处理' ;;
            3) s='扬声器空间音频正在处理' ;;
            *) s= ;;
        esac
        if [ -z "$s" ]; then item feature bad 空间音频 '后台小程序没在运行，不知道开没开'
        else player_item 空间音频 "$(player 空间音频)" "已配合，$s"; fi
    fi

    if [ "$(conf AC4_MC)" = 0 ]; then item feature off AC4 '设置为一直双声道'
    elif [ "$(conf FIX_SPAT)" = 0 ]; then item feature off AC4 '一直双声道（FIX_SPAT=1 才会输出 7.1.4）'
    elif [ "$(getprop debug.mio.dolby.ac4mc)" = 12 ]; then
        if [ "$(getprop debug.mio.dolby.ac4ims)" = 1 ]; then i='也交给空间音频'; else i='原样双声道'; fi
        case "$(getprop debug.mio.dolby.ac4tune)" in
            1) t='调音 1（清澈均衡）' ;;
            2) t='调音 2（贴近杜比）' ;;
            3) t='调音 3（高响厚实）' ;;
            *) t='不调音' ;;
        esac
        item feature good AC4 "耳机空间音频开着时输出 7.1.4；没有对象的（IMS）$i，$t"
    else item feature bad AC4 '本次开机没打开多声道（模块没生效，或开机脚本还没跑）'; fi

    set -- $(/system/bin/sh "$M/hrir.sh" status 2>/dev/null)
    case "$3" in 1) h='SADIE II D1（KU100）' ;; 2) h='SADIE II D2（KEMAR）' ;; 3) h='FABIAN' ;; *) h='原厂' ;; esac
    if [ "$2" = "$3" ]; then item feature good 头部模型 "$h"
    else item feature bad 头部模型 "现在是$h，和设置（$2 档）不同。重启，或在杜比 App 里再选一次"; fi

    if [ "$(conf AUDIO_INFO)" = 0 ]; then item feature off 音频信息 '设置为不提供'
    elif [ "$(getprop init.svc.mio-dolby-info)" = running ]; then item feature good 音频信息 '后台小程序在运行'
    elif [ "$phase" = checking ]; then item feature off 音频信息 '开机确认稳定后启动'
    else item feature bad 音频信息 "后台小程序没在运行。$(tail -n 1 "$R/audioinfo.log" 2>/dev/null)"; fi

    echo "oplus$tab$(/system/bin/sh "$M/oplus-center.sh" status)"
}

# 每个游戏一行：game 包名 状态
#   ok 已放行   excluded 在 NoMount 里被排除，看不到模块   missing 没安装   closed 还没放行
games() {
    local rules
    rules=$("$NM_DIR/bin/nm" rule list 2>/dev/null)
    {
        awk '{ sub(/\r$/, "") } NF == 1 && $1 !~ /^#/ { print "G", $1 }' "$G" 2>/dev/null
        awk '{ print "P", $1, $2 }' /data/system/packages.list 2>/dev/null
        echo "$rules" | sed -n "s|^.* -> $GX_FILE \[UID: \([0-9][0-9]*\)\]\$|R \1|p"
        "$NM_DIR/bin/nm" uid list 2>/dev/null | grep -oE '[0-9]+' | sed 's/^/X /'
    } | awk '
        $1 == "G" && !seen[$2]++ { list[++n] = $2 }
        $1 == "P" { uid[$2] = $3 }
        $1 == "R" { rule[$2] = 1 }
        $1 == "X" { excluded[$2] = 1 }
        END {
            for (i = 1; i <= n; i++) {
                u = uid[list[i]]
                if (u == "") s = "missing"; else if (u in excluded) s = "excluded"; else if (u in rule) s = "ok"; else s = "closed"
                printf "game\t%s\t%s\n", list[i], s
            }
        }'
}

state() {
    local problem last
    echo "version$tab$(sed -n 's/^version=//p' "$M/module.prop")"
    if [ -n "$P" ] && [ -e "$P/blocked" ]; then echo "blocked$tab$(cat "$P/blocked")"; fi
    problem=$(nomount_problem)
    if [ -z "$problem" ]; then item run good NoMount 正常; else item run bad NoMount "$problem"; fi
    if is_active; then
        # service.sh 开机时重写这份日志；还没有结论就是还在观察
        last=$(grep -E '^(STABLE|UNSTABLE)' "$R/service.log" 2>/dev/null | tail -n 1)
        case "$last" in STABLE) phase=stable ;; UNSTABLE*) phase=unstable ;; *) phase=checking ;; esac
        echo "active$tab$phase$tab${last#*STABLE}"
        services
        files
        vintf
        features
    else
        # 没生效时系统是原样，逐项检查没有意义
        last=$(cat "$P/skip" 2>/dev/null)
        echo "active${tab}no$tab${last:-没有运行早期检查}"
    fi
    set -- $(/system/bin/sh "$M/atmosgame.sh" status 2>/dev/null)
    last=
    [ "$2" = "$3" ] || last=$(grep ATMOS_GAME "$R/post-fs-data.log" 2>/dev/null | tail -n 1)
    echo "gamemode$tab$2$tab$3$tab$last"
    echo "check$tab$(/system/bin/sh "$M/atmoscheck.sh" status 2>/dev/null)$tab$(sed -n 's/^时间 //p' "$R/atmoscheck.log" 2>/dev/null)"
    games
    # 带杜比全景声插件的游戏，添加时排在最前面。只认得出把库解压到安装目录的
    ls -d /data/app/*/*/lib/arm64/libDolbyAtmosRenderer.so 2>/dev/null |
        sed -n "s|^/data/app/[^/]*/\([A-Za-z0-9_.]*\)-.*|dolby$tab\1|p"
}

log() { echo; echo "—— $1"; if [ -s "$2" ]; then cat "$2"; else echo '（无记录）'; fi; }
logs() {
    log 早期检查 "$P/early.log"
    log 启动前检查 "$P/gate.log"
    log 文件加载 "$R/post-fs-data.log"
    log 稳定检查 "$R/service.log"
    log 系统播放器 "$R/player.log"
    log 空间音频 "$R/spat.log"
    log 游戏杜比自检 "$R/atmoscheck.log"
    log 音频信息 "$R/audioinfo.log"
    log '杜比 App 安装' "$R/app-install.log"
    echo; echo '—— 出错存档'; echo "存放在 $LOGS"
    if [ "$(conf SAVE_LOG)" = 0 ]; then echo '设置为不存'; else tail -n 10 "$LOGS/errors.log" 2>/dev/null || echo '（无记录）'; fi
    echo; echo '—— 近期相关错误'
    "$BB" timeout 5 logcat -b all -d -t 1500 2>/dev/null |
        grep -iE 'mio-dolby|dolbycodecservice|vendor\.dolby|swdap|avc: .*denied.*(dms|dolby|mediacodec)' | tail -n 25 | grep . || echo '（无记录）'
}

# 已经刷了新版、还没重启：设置是刷入时抄过去的，改的时候新版那份也要跟着改
NEXT="/data/adb/modules_update/$ID"

set_conf() { # 设置 值：只改 config.conf 里这一行，没有就补上
    local f
    for f in "$M/config.conf" "$NEXT/config.conf"; do
        [ -f "$f" ] || continue
        if grep -q "^$1=" "$f"; then sed "s/^$1=.*/$1=$2/" "$f"; else cat "$f"; echo "$1=$2"; fi > "$f.tmp" &&
            chmod 0644 "$f.tmp" && mv -f "$f.tmp" "$f" || { rm -f "$f.tmp"; return 1; }
    done
    [ "$(conf "$1")" = "$2" ]
}
set_oplus() {
    local action value message mark=.runtime/audioeffectcenter-disabled-by-module
    case "$1" in
        on) action=enable value=0 ;;
        off) action=disable value=1 ;;
        *) die '用法：webui.sh oplus on|off' ;;
    esac
    message=$(/system/bin/sh "$M/oplus-center.sh" "$action") || die "$message"
    # “由本模块停用”的记号也一样，卸载时靠它恢复
    if [ -d "$NEXT/.runtime" ]; then
        if [ -e "$M/$mark" ]; then cp "$M/$mark" "$NEXT/$mark"; else rm -f "$NEXT/$mark"; fi
    fi
    set_conf FREEZE_OPLUS "$value" || die '已经切换，但没能写进 config.conf，重启后会变回去'
}

save_games() { # 从标准输入读新名单
    cat > "$G.tmp" && chmod 0644 "$G.tmp" && mv -f "$G.tmp" "$G" || { rm -f "$G.tmp"; die '名单没有写进去'; }
    [ ! -f "$NEXT/games.list" ] || cp "$G" "$NEXT/games.list"
}
edit_games() {
    if [ "$1" != sync ]; then
        # 与 atmosgame.sh 认的包名一致
        echo "$2" | grep -qxE '[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+' || die '包名不对'
        [ -e "$G" ] || : > "$G"
    fi
    case "$1" in
        # 先去掉同名的再加，重复添加也只有一行；awk 会给没有换行的末行补上换行
        add) { awk -v p="$2" '{ l = $0; sub(/\r$/, "", l); gsub(/^[ \t]+|[ \t]+$/, "", l) } l != p' "$G"; echo "$2"; } | save_games ;;
        remove) awk -v p="$2" '{ l = $0; sub(/\r$/, "", l); gsub(/^[ \t]+|[ \t]+$/, "", l) } l != p' "$G" | save_games ;;
        sync) ;;
        *) die '用法：webui.sh games add|remove|sync [包名]' ;;
    esac || exit 1
    /system/bin/sh "$M/atmosgame.sh" games || die '名单已保存，但没能马上放行，重启后再看'
}

case "$1" in
    state) state ;;
    logs) logs ;;
    games) edit_games "$2" "$3" ;;
    oplus) set_oplus "$2" ;;
    check) /system/bin/sh "$M/atmoscheck.sh" ;;
    unblock)
        [ -n "$P" ] || die '找不到早期目录，请重新安装模块'
        rm -f "$P/blocked" "$P/boot_try" "$P/rebooted" && sync || die '没有解除成功'
        ;;
    *) die '用法：webui.sh state|logs|games|oplus|check|unblock' ;;
esac
