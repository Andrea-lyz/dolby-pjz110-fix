#!/system/bin/sh
# 在 NoMount 加载模块文件之前运行，决定本次开机要不要加载。
M=${0%/*}
. "$M/common.sh"
R="$M/.runtime"
mkdir -p "$R"
exec > "$R/post-fs-data.log" 2>&1
rm -f "$R/refuse" "$R/refuse.boot"
touch "$M/skip_mount" || exit 1
P=$(preinit_dir)
if ! is_active; then
    echo "SKIP $(cat "$P/skip" 2>/dev/null)"
    exit 0
fi
problem=$(nomount_problem)
if [ -n "$problem" ]; then
    echo "$problem" > "$R/refuse"
    boot_id > "$R/refuse.boot"
    echo "REFUSE $problem"
    exit 0
fi
# 文件标签决定杜比进程能否读取，每次加载前重设一遍；同一种标签的一次设完，这时系统在等
tab=$(printf '\t')
bad=0
set --
while IFS="$tab" read -r source target size label; do
    set -- "$@" "$target" "$M/$source"
done < "$M/files.tsv"
while read -r label list; do
    [ -z "$label" ] || chcon "$label" $list || bad=$((bad+1))
done <<EOF
$(awk -F'\t' -v m="$M/" '{ f[$4] = f[$4] " " m $1 } END { for (l in f) print l f[l] }' "$M/files.tsv")
EOF
if [ "$#" -eq 0 ] || ! nm_add_system "$@"; then
    echo "NoMount 静态规则注册失败 UID=$NM_SYS_UID files=$(($#/2))" > "$R/refuse"
    boot_id > "$R/refuse.boot"
    echo "REFUSE $(cat "$R/refuse")"
    exit 1
fi
echo "LOAD label_failures=$bad"
# 游戏杜比全景声：系统 OpenSL ES 库要在 zygote 启动前换好（见 atmosgame.sh）
/system/bin/sh "$M/atmosgame.sh" | tail -n 1
