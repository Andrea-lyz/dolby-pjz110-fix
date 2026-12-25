#!/system/bin/sh
# 游戏杜比全景声自检，不用开游戏：
# 用 atmosprobe 按游戏杜比插件的参数建一个 5.1.2 播放器、放 1 秒静音，再看这段时间的系统日志，
# 判断游戏会不会给开全景声、声音有没有走到该走的地方，结果第一行写进 .runtime/atmoscheck.log。
# 刚开机时系统忙，1 秒没通过不算数，再放 3 秒确认一次。
# 日志要边放边收：缓冲区只有 256 KB，刚进桌面时一两秒就刷掉一遍，放完再回头读会缺行，误判成没通过。
# 进桌面后由 service.sh 跑一次；WebUI 的“游戏”页显示结果，也能在那里重跑。
# 用法：atmoscheck.sh        跑一次
#       atmoscheck.sh status 输出上次结果的第一行
M=${0%/*}
. "$M/common.sh"
R="$M/.runtime"
mkdir -p "$R"
OUT="$R/atmoscheck.log"
if [ "$1" = status ]; then head -n 1 "$OUT" 2>/dev/null; exit 0; fi

# 结果：第一行是结论，后面是探针输出和相关日志，供排查
result() {
    { echo "$1"; echo "时间 $(date '+%m-%d %H:%M:%S')"; [ -z "$2" ] || echo "$2"; } > "$OUT.tmp" && mv -f "$OUT.tmp" "$OUT"
    echo "ATMOS_CHECK $1"
    exit 0
}
v=$(sed -n 's/^ATMOS_GAME=\([0-3]\).*/\1/p' "$M/config.conf" 2>/dev/null | tail -n 1)
[ -n "$v" ] || v=3
[ "$v" != 0 ] || result '跳过：设置为不改'
st=$(/system/bin/sh "$M/atmosgame.sh" status)
[ "${st##* }" = "$v" ] || result "没通过：开机时没换上系统库（$(grep ATMOS_GAME "$R/post-fs-data.log" 2>/dev/null | tail -n 1)）"
[ -x "$M/atmosprobe" ] || result '没通过：模块里缺少 atmosprobe'

TAGS='AudioMixer BufferProvider GameExtImpl libOpenSLES DlbDlbEffect DlbDapBufferAdapter'
has() { echo "$log" | grep -q "$1"; }
# 放几秒静音并判断：没问题时 bad 为空，否则是原因；detail 是探针输出和相关日志
try() {
    t=$(date '+%m-%d %H:%M:%S.000')
    "$BB" timeout -s KILL $(($1 + 30)) logcat -b main -v threadtime -T "$t" -s $TAGS > "$OUT.live" 2>/dev/null &
    reader=$!
    sleep 0.2
    probe=$("$BB" timeout -s KILL $(($1 + 12)) "$M/atmosprobe" "$1" 2>&1)
    # 系统忙时日志会晚到，最多等 3 秒
    for wait in 1 2 3 4 5 6; do
        judge "$1"
        [ -n "$bad" ] || break
        sleep 0.5
    done
    kill "$reader" 2>/dev/null
    wait "$reader" 2>/dev/null
    rm -f "$OUT.live"
}
judge() {
    log=$(grep -E 'create atmos channel|Do not support Atmos|isSupportAtmosGame|GAMEEXT, process type|DlbDapBufferAdapter: configure|DownmixBufferProvider|Created effect DAP_game' "$OUT.live" | cut -c1-220)
    detail="$probe
$log"
    buf=$(echo "$probe" | sed -n 's/.*buffers=\([0-9]*\).*/\1/p')
    bad=
    case "$probe" in
        *'create=0 realize=0'*)
            # 每秒应放约 100 个 10 ms 的缓冲；远少于此说明音轨卡住
            if [ "${buf:-0}" -lt $(($1 * 66)) ]; then bad="5.1.2 音轨卡住（$1 秒只放了 ${buf:-0} 个缓冲，应约 $(($1 * 100))）"
            elif [ "$v" != 3 ]; then :
            elif ! has 'GAMEEXT, process type, -1'; then bad='游戏能开全景声，但 AudioFlinger 没交给杜比游戏音效'
            elif ! has 'outChannelMask = 0x3'; then bad='杜比游戏音效没按 5.1.2 进、双声道出建起来'
            fi ;;
        *)
            if [ "$v" = 3 ] && ! has 'Found effect'; then
                bad='游戏会被拒——系统里找不到杜比游戏音效（DAP_game）。音效配置可能被别的音频模块覆盖，或游戏音效库没加载'
            else
                bad='游戏会被拒——系统建不出 5.1.2 播放器'
            fi ;;
    esac
}
audio=$(getprop init.svc_debug_pid.audioserver)
for sec in 1 3; do
    try "$sec"
    [ "$(getprop init.svc_debug_pid.audioserver)" = "$audio" ] || result '没通过：放 5.1.2 时音频服务重启了' "$detail"
    [ -n "$bad" ] || break
done
[ -z "$bad" ] || result "没通过：$bad" "$detail"
[ "$v" != 3 ] || result '通过：5.1.2 能由杜比游戏音效渲染成双声道' "$detail"
result '通过：游戏能开全景声' "$detail"
