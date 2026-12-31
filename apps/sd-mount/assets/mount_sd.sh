#!/system/bin/sh

PATH=/system/bin:/system/xbin

[ "$(getprop ro.hardware)" = mt6580 ] || exit 21
[ -b /dev/block/mmcblk1p1 ] || exit 20
device=$(cat /sys/class/block/mmcblk1p1/dev) || exit 21
volume="public:$(printf '%s' "$device" | tr : ,)"

volume_state() {
    sm list-volumes public | awk -v volume="$volume" '$1 == volume { print $2; exit }'
}

case "$(volume_state)" in
    mounted) exit 10 ;;
    mounted_ro) exit 23 ;;
    checking) exit 24 ;;
    unmounted) ;;
    *) exit 21 ;;
esac

timeout -k 2 25 sm mount "$volume" || exit 22
case "$(volume_state)" in
    mounted) exit 0 ;;
    mounted_ro) exit 23 ;;
    checking) exit 24 ;;
    *) exit 22 ;;
esac
