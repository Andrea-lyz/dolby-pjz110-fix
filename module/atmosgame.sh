#!/system/bin/sh
# 游戏的杜比全景声（Dolby Atmos Game，例如三角洲行动）：
# 游戏里的杜比插件用 OpenSL ES 建一个 8 声道、48k、float、5.1.2 的播放器，建得出来才开全景声。
# 系统的 OpenSL ES（/system/lib64/libwilhelm.so）里 OPLUS 加了两处：
#   1. checkAtmosGameSupport（0x1e468）：ro.oplus.audio.effect.type 含 audiox（本机是 audiox_merge）就一律拒绝，
#      否则还要 libgameextimpl.so（本机没有）点头。改成“直接返回可以”（mov w0,#1; ret）。
#   2. 建 5.1.2 播放器时给音轨标 AUDIO_FLAG_NEVER_SPATIALIZE（0x1f0bc：mov w8,#0x8000），
#      音频策略因此不交给手机自带的空间音频，只按固定方式混成双声道。改成不标（mov w8,#0），用途仍是“游戏”。
# 拿手机上的原厂文件改这几个字节，再用 NoMount 的路径规则让系统读到改好的文件。规则只在内存里，重启就没了。
# 应用进程都从 zygote 分出来，zygote 一启动就加载了这个库，所以必须在 post-fs-data（zygote 之前）设好。
# 档位（config.conf 的 ATMOS_GAME）：0 不改；1 打开全景声并交给空间音频（默认）；2 只打开全景声（只改第 1 处）。
# 用法：atmosgame.sh        按设置设一次（开机时由 post-fs-data.sh 调用）
#       atmosgame.sh status 输出 "atmosgame <设置> <现在>"
M=${0%/*}
. "$M/common.sh"
NM="$NM_DIR/bin/nm"
L=/system/lib64/libwilhelm.so
STOCK_SHA=c08c48db4a1dff28c0c254fe6343d62593b59f640449eefb219bb8380db2e270   # PJZ110 17.0.1.202 原厂
OUT_SHA1=cfe814813c1f979687bef715d812fb0517d1f02a615319a279151783b83b8d65    # 两处都改
OUT_SHA2=db7ed8df42f65ac0b9b74a13f2b9dd31d46ffb23ea38fd49317eb56747660f50    # 只改第 1 处
LABEL=u:object_r:system_lib_file:s0
sha() { set -- $(sha256sum "$1" 2>/dev/null); echo "$1"; }
# 代码段文件偏移与地址相同；dd 用十进制
put() { printf "$2" | "$BB" dd of="$1" bs=1 seek="$3" count="$4" conv=notrunc 2>/dev/null; }

v=$(sed -n 's/^ATMOS_GAME=\([0-2]\).*/\1/p' "$M/config.conf" 2>/dev/null | tail -n 1)
[ -n "$v" ] || v=1
if [ "$1" = status ]; then
    case "$(sha "$L")" in
        "$OUT_SHA1") now=1 ;;
        "$OUT_SHA2") now=2 ;;
        *) now=0 ;;
    esac
    echo "atmosgame $v $now"
    exit 0
fi
fail() { echo "ATMOS_GAME $v fail $*"; exit 1; }   # 只记在开机日志里；原厂文件不同（如系统更新）属预期

# 先撤掉旧规则，下面才能读到真正的原厂文件
timeout 3 "$NM" rule del "$L" >/dev/null 2>&1
[ "$v" != 0 ] || { echo 'ATMOS_GAME 0 ok'; exit 0; }

eval want=\$OUT_SHA$v
OUT="$M/atmosgame/libwilhelm$v.so"
if [ "$(sha "$OUT")" != "$want" ]; then
    [ "$(sha "$L")" = "$STOCK_SHA" ] || fail '系统 OpenSL ES 库和适配的版本不同'
    mkdir -p "${OUT%/*}" || fail '建目录失败'
    rm -f "$OUT.tmp"
    cp "$L" "$OUT.tmp" && put "$OUT.tmp" '\040\000\200\122\300\003\137\326' 124008 8 || { rm -f "$OUT.tmp"; fail '生成文件出错'; }
    if [ "$v" = 1 ]; then put "$OUT.tmp" '\010\000\200\122' 127164 4 || { rm -f "$OUT.tmp"; fail '生成文件出错'; }; fi
    [ "$(sha "$OUT.tmp")" = "$want" ] && mv -f "$OUT.tmp" "$OUT" || { rm -f "$OUT.tmp"; fail '生成的文件校验不对'; }
fi
chown 0:0 "$OUT" && chmod 644 "$OUT" && chcon "$LABEL" "$OUT" || fail '设权限或标签失败'
timeout 3 "$NM" rule add "$L" "$OUT" >/dev/null 2>&1 || { timeout 3 "$NM" rule del "$L" >/dev/null 2>&1; fail 'NoMount 规则没加上'; }
if [ "$(sha "$L")" != "$want" ] || [ "$(stat -c %C "$L")" != "$LABEL" ]; then
    timeout 3 "$NM" rule del "$L" >/dev/null 2>&1
    fail '规则加上后读到的内容或标签不对'
fi
echo "ATMOS_GAME $v ok"
