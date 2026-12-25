#!/system/bin/sh
# 在 KernelSU 里停用或卸载本模块后，恢复 OPLUS 音效中心。
# 那时模块自己的脚本不再运行，所以停用音效中心时由 oplus-center.sh 把这个文件放进 /data/adb/boot-completed.d，
# KernelSU 每次开机完成后都会运行它：模块还在用就什么都不做；恢复成功后删掉自己，没成功下次开机再试。
M=/data/adb/modules/dolby_pjz110_fix
APP=com.oplus.audio.effectcenter
if [ -e "$M/module.prop" ] && [ ! -e "$M/disable" ]; then exit 0; fi
run_pm() { timeout 10 pm "$@" </dev/null 2>/dev/null; }
listed() { run_pm list packages "$@" --user 0 "$APP" | grep -Fx "package:$APP" >/dev/null; }
for i in 1 2 3 4 5; do
    run_pm enable --user 0 "$APP" >/dev/null
    # 系统里已经没有它，也算完成
    if listed -e || { [ -n "$(run_pm path android)" ] && ! listed; }; then
        rm -f "$M/.runtime/audioeffectcenter-disabled-by-module" "$0"
        exit 0
    fi
    sleep 5
done
exit 1
