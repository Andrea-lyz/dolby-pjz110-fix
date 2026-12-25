#!/system/bin/sh
# 停用或恢复 OPLUS 音效中心。用法：oplus-center.sh disable|restore|enable|status
#   restore  只恢复由本模块停用的；你自己停用的不动（开机、卸载时用）
#   enable   不管是谁停用的都打开（在 WebUI 里拨开关时用）
#   status   输出 on 开着 / module 由本模块停用 / user 不是本模块停用的 / none 系统里没有
M=${0%/*}
. "$M/common.sh"
R="$M/.runtime"
APP=com.oplus.audio.effectcenter
STATE="$R/audioeffectcenter-disabled-by-module"
run_pm() { "$BB" timeout -s TERM -k 2 10 pm "$@" </dev/null 2>/dev/null; }
listed() { run_pm list packages "$@" --user 0 "$APP" | grep -Fx "package:$APP" >/dev/null; }

case "$1" in
disable)
    [ ! -e "$STATE" ] || { echo '之前已由本模块停用，不再重复操作。'; exit 0; }
    listed -s || { echo '没有找到 OPLUS 音效中心。'; exit 1; }
    if listed -d; then echo 'OPLUS 音效中心原本就已停用，保持不变。'; exit 0; fi
    # 先记账再停用，中途断电也能恢复
    mkdir -p "$R" && echo "$APP" > "$STATE" || exit 1
    run_pm disable-user --user 0 "$APP" >/dev/null
    if listed -d; then echo '已停用 OPLUS 音效中心。'; exit 0; fi
    if listed -e; then rm -f "$STATE"; fi
    echo '停用没有成功。'
    exit 1
    ;;
status)
    if listed -d; then if [ -e "$STATE" ]; then echo module; else echo user; fi
    elif listed -e; then echo on
    else echo none; fi
    exit 0
    ;;
restore|enable)
    [ "$1" = enable ] || [ -f "$STATE" ] || { echo '不需要恢复。'; exit 0; }
    run_pm enable --user 0 "$APP" >/dev/null
    if listed -e; then rm -f "$STATE"; echo '已恢复 OPLUS 音效中心。'; exit 0; fi
    if [ "$1" = enable ]; then echo '打开没有成功。'; else echo '恢复没有成功，下次开机再试。'; fi
    exit 1
    ;;
esac
exit 2
