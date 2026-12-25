#!/system/bin/sh
# 开机后检查是否稳定；不常驻，不重启任何系统服务。分两步：
#   一进桌面就看：开机到现在音频服务、解码服务都没重启过，就先报“已生效”，并跑游戏杜比自检；
#   再观察 80 秒：没有服务重启才算稳定，清零开机计数、装 App；有问题就下次开机停用。
M=${0%/*}
. "$M/common.sh"
R="$M/.runtime"
mkdir -p "$R"
exec > "$R/service.log" 2>&1
rm -f "$R/atmoscheck.log"   # 上次开机的结果，留着会被当成这次的
P=$(preinit_dir) || { echo 'NO_PREINIT'; exit 0; }
# AC4 多声道开关（解码器补丁读这个属性，每解一帧都看，什么时候设都生效）；属性重启就清，所以每次开机设一次。
# 不放在 post-fs-data.sh：那时 init 在等脚本，setprop 可能卡住开机。
if is_active && [ "$(conf AC4_MC)" != 0 ] && [ "$(conf FIX_SPAT)" != 0 ]; then
    setprop debug.mio.dolby.ac4mc 12 && echo 'AC4_MC 12'
    # 没有对象的 AC4（IMS）默认原样双声道（0）；设为 1 时交 12 声道给空间音频（每首第一帧看一次）
    if [ "$(conf AC4_IMS)" = 1 ]; then setprop debug.mio.dolby.ac4ims 1 && echo 'AC4_IMS 1'; else setprop debug.mio.dolby.ac4ims 0; fi
    # 没有对象的 AC4（IMS）调音档位（默认 2；仅 IMS 生效，播放中每 12 帧重读一次）
    t=$(conf_tune AC4_TUNE)
    [ -n "$t" ] || t=2
    setprop debug.mio.dolby.ac4tune "$t" && echo "AC4_TUNE $t"
fi
# 空间音频的头部模型（NoMount 路径规则，重启就清，所以每次开机设一次；耳机连上前设好就行）
if is_active; then
    /system/bin/sh "$M/hrir.sh" | tail -n 1
fi
n=0
while [ "$(getprop sys.boot_completed)" != 1 ] && [ "$n" -lt 240 ]; do n=$((n+1)); sleep 1; done
[ "$(getprop sys.boot_completed)" = 1 ] || { echo 'BOOT_NOT_COMPLETED'; note '开机没有完成'; exit 0; }
if ! is_active; then
    why=$(cat "$P/skip" 2>/dev/null)
    set_status "未生效：${why:-没有运行早期检查}"
    echo "INACTIVE $why"
    note "本次开机没有生效：${why:-没有运行早期检查}"
    # 杜比没生效时，别让手机两头都没有音效
    /system/bin/sh "$M/oplus-center.sh" restore
    exit 0
fi
set -- $(cat "$P/boot_try" 2>/dev/null)
echo "completed ${2:-1}" > "$P/boot_try.tmp" && mv -f "$P/boot_try.tmp" "$P/boot_try" && sync
set_status '已开机，正在检查稳定性'

tab=$(printf '\t')
sha() { set -- $(sha256sum "$1" 2>/dev/null); echo "$1"; }
pid_of() { getprop "init.svc_debug_pid.$1"; }
# 进程启动时间比首次启动晚 2 秒以上，说明中途重启过
restarted() {
    local pid ticks first
    pid=$(pid_of "$1")
    first=$(getprop "ro.boottime.$1")
    [ -n "$pid" ] && [ -r "/proc/$pid/stat" ] || return 0
    case "$first" in ''|*[!0-9]*) return 1 ;; esac
    ticks=$(sed 's/.*) //' "/proc/$pid/stat" | cut -d' ' -f20)
    # 手机 shell 只有 32 位整数，所以去掉末 7 位来换算，不做除法
    first=${first%???????}
    [ $((ticks - first)) -gt 200 ]
}
audio_restarted() {
    for s in vendor.audio-hal-aidl audioserver; do
        if restarted "$s"; then bad="音频服务异常或重启过：$s"; return 0; fi
    done
    return 1
}
audio_pids() { echo "$(pid_of vendor.audio-hal-aidl) $(pid_of audioserver)"; }
codec_running() { [ "$(getprop init.svc.mio-dolby-codec)" = running ]; }
vintf_kept() {
    while IFS="$tab" read -r source target stock ours label; do
        [ "$(sha "$target")" = "$ours" ] || { bad="系统清单没有保持替换：$target"; return 1; }
    done < "$P/vintf.tsv"
}
# 游戏杜比全景声自检：不开游戏，按游戏的参数放一小段静音 5.1.2，看链路通不通（见 atmoscheck.sh）
game_check() { [ "$(conf_tune ATMOS_GAME)" = 0 ] || /system/bin/sh "$M/atmoscheck.sh"; }
bad=
# 服务在开机动画时就已启动，到这里都跑了十几秒；一次都没重启过，就不用再等
if ! audio_restarted && codec_running && ! restarted mio-dolby-codec && vintf_kept; then
    echo 'READY'
    set_status '已生效，正在观察稳定性'
    game_check
fi
# 自检自己弄重启的音频服务不算在稳定检查里（自检结果会写明），所以从这里开始比
pids=$(audio_pids)
if [ -z "$bad" ]; then
    sleep 60
    codec_running || bad='杜比解码服务没有运行'
    first_pid=$(pid_of mio-dolby-codec)
fi
if [ -z "$bad" ]; then
    sleep 20
    [ "$(pid_of mio-dolby-codec)" = "$first_pid" ] || bad='杜比解码服务反复重启'
fi
if [ -z "$bad" ] && [ "$(audio_pids)" != "$pids" ]; then bad='音频服务重启过'; fi
[ -n "$bad" ] || vintf_kept
# 补存漏掉的崩溃记录，并确认解码日志在记（已在运行就没有作用）
setprop ctl.start mio-dolby-crash
setprop ctl.start mio-dolby-log
setprop ctl.start mio-dolby-spat
if [ -n "$bad" ]; then
    echo "$bad" > "$P/blocked"
    sync
    set_status "不稳定，下次开机停用：$bad"
    echo "UNSTABLE $bad"
    note "开机检查没通过：$bad"
    exit 0
fi
rm -f "$P/boot_try" "$P/rebooted"
sync
set_status '已生效'
echo 'STABLE'
[ ! -e "$M/disable" ] && [ ! -e "$M/remove" ] && [ ! -e "$M/update" ] || exit 0
setprop ctl.start mio-dolby-info
if [ "$(conf FREEZE_OPLUS)" = 1 ]; then
    /system/bin/sh "$M/oplus-center.sh" disable
else
    /system/bin/sh "$M/oplus-center.sh" restore
fi
# 前面没跑（解码服务重启过一次），或那时系统忙没通过的，现在再跑一次；会弄重启音频服务的不再试
case "$(head -n 1 "$R/atmoscheck.log" 2>/dev/null)" in
    通过*|跳过*|*音频服务重启了) ;;
    *) game_check ;;
esac

# 杜比 App 只在确认稳定后安装；原来不在 /data/app 才记为由本模块安装
pkg_path() { "$BB" timeout -s TERM -k 1 5 pm path --user 0 "$1" </dev/null 2>/dev/null | sed -n 's/^package://p' | head -n 1; }
MARK="$R/app-installed-by-module"
before=$(pkg_path "$DOLBY_APP")
if [ -z "$before" ] && [ -z "$(pkg_path android)" ]; then
    echo 'APP_SKIP 包管理没有响应，下次开机再试'
    exit 0
fi
case "$before" in /data/app/*) ;; *) echo "$DOLBY_APP" > "$MARK" ;; esac
/system/bin/sh "$M/install-app.sh" && exit 0
case "$(pkg_path "$DOLBY_APP")" in ''|/data/app/*) ;; *) rm -f "$MARK" ;; esac
