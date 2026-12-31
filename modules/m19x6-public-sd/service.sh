#!/system/bin/sh

set -eu
MODDIR=${0%/*}
PATH=/system/bin:/system/xbin

if [ "${1:-}" != --global ]; then
    exec /system/bin/nsenter -t 1 -m -- /system/bin/sh "$0" --global
fi
exec > "$MODDIR/status.log" 2>&1

disk=/dev/block/mmcblk1
partition=${disk}p1
fstab=/vendor/etc/fstab.mt6580
slot='/devices/mtk-msdc.0/11130000.msdc1/mmc_host/mmc1/*/block/mmcblk1'
basic_data=EBD0A0A2-B9E5-4433-87C0-68B6B72699C7
adopted=193D1EA4-B3CA-11E4-B075-10604B889DCF

skip() {
    echo "SKIPPED: $1"
    exit 0
}

fail() {
    echo "FAILED: $1"
    exit 1
}

[ -b "$partition" ] || skip 'No external SD p1'
[ "$(getprop ro.hardware)" = mt6580 ] && [ "$(getprop ro.build.version.sdk)" = 29 ] || skip 'Unexpected device or Android version'
case "$(readlink -f /sys/class/block/mmcblk1)" in
    /sys$slot) ;;
    *) skip 'Unexpected external SD controller';;
esac
grep -Eq '^/dev/block/mmcblk0p23[[:space:]]+/data[[:space:]]' /fstab.android10-trial || skip 'The internal storage boot is required'
cmp -s /fstab.android10-trial "$fstab" || skip 'The active fstab differs from the boot profile'
grep -Fq 'voldmanaged=sdcard1:' "$fstab" && skip 'The SD controller is already configured'

table=$(timeout -k 2 10 sgdisk --android-dump "$disk") || skip 'Cannot read the external SD partition table'
printf '%s\n' "$table" | awk -v basic="$basic_data" -v adopted="$adopted" '
    $1 == "DISK" && $2 == "gpt" { gpt = 1 }
    $1 == "PART" && $2 == 1 && toupper($3) == basic { public = 1 }
    $1 == "PART" && ($2 != 1 && toupper($3) == basic || toupper($3) == adopted) { other = 1 }
    END { exit !(gpt && public && !other) }
' || skip 'Expected p1 to be the only Android public partition on this GPT card'
part_id=$(cat /sys/class/block/mmcblk1p1/dev) || skip 'SD p1 disappeared'
awk -v dev="$part_id" '$3 == dev { mounted=1 } END { exit !mounted }' /proc/1/mountinfo && skip 'SD p1 already has a mount owner'
[ "$(blockdev --getro "$partition")" = 0 ] || skip 'SD p1 is read-only at the block layer'
metadata=$(timeout -k 2 10 blkid -c /dev/null -w /dev/null "$partition") || skip 'Cannot identify p1 filesystem'
echo "$metadata" | grep -q 'TYPE="vfat"' || skip 'SD p1 is not FAT'
timeout -k 2 45 fsck_msdos -n "$partition" || skip 'SD p1 did not pass the read-only FAT check'

# Magisk late_start runs independently of Android boot. Let initial storage setup finish.
timeout -k 2 60 /system/bin/sh -c 'until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 1; done' || skip 'Android boot is still in progress'
[ "$(getprop init.svc.vold)" = running ] || skip 'Android volume manager is not running'
previous_vold=$(pidof vold) || skip 'Cannot find the volume manager process'

work=$(mktemp -d /dev/m19x6-public-sd.XXXXXX) || fail 'Cannot stage the fstab on tmpfs'
candidate=$work/fstab.mt6580
trap 'rm -f "$candidate"; rmdir "$work"' EXIT
{ cat "$fstab"; printf '\n%s auto vfat defaults voldmanaged=sdcard1:auto\n' "$slot"; } > "$candidate" || fail 'Cannot prepare fstab'
chmod 0644 "$candidate"
chcon u:object_r:rootfs:s0 "$candidate" || fail 'Cannot label fstab for vold'
mount -o bind "$candidate" "$fstab" || fail 'Cannot apply the temporary fstab'
if ! setprop ctl.restart vold; then
    umount "$fstab" || fail 'Restart was refused and the fstab could not be rolled back'
    fail 'Android refused the vold restart'
fi

echo 'APPLIED: external SD controller registered in the temporary fstab'
volume_id=public:$(echo "$part_id" | tr : ,)
if timeout -k 2 35 /system/bin/sh -c '
    until [ "$(pidof vold)" != "$1" ] && sm list-volumes public 2>/dev/null | grep -Eq "^$2 mounted "; do
        sleep 1
    done
' _ "$previous_vold" "$volume_id"; then
    echo "READY: $volume_id mounted by Android"
else
    echo "PENDING: Android has not confirmed a mounted $volume_id"
fi
