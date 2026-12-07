#!/system/bin/sh
# ROM bootstrap mount for configured Apps2SD storage, before package scanning.
set -eu
MODDIR=${1:?An explicit storage configuration directory is required}
. "$MODDIR/identity.conf"
PARTITION=/dev/block/mmcblk1p3
MOUNTPOINT=/data/sdext2
PARTSYS=/sys/block/mmcblk1/mmcblk1p3
writable_owned=0
mount_owned=0
echo "$(/system/bin/date) Starting identity-checked p3 mount" >> "$MODDIR/mount.log"

mount_source() {
    while read -r source target type options remainder; do
        if [ "$target" = "$1" ]; then
            printf '%s\n' "$source"
            return 0
        fi
    done < /proc/mounts
    return 1
}

mount_options() {
    while read -r source target type options remainder; do
        if [ "$target" = "$1" ]; then
            printf '%s\n' "$options"
            return 0
        fi
    done < /proc/mounts
    return 1
}

fail() {
    echo "BLOCKED: $1" >> "$MODDIR/mount.log"
    # Roll back only resources successfully acquired by this invocation.
    if [ "$mount_owned" = 1 ]; then
        if [ "$(mount_source "$MOUNTPOINT")" = "$PARTITION" ]; then
            if /system/bin/umount "$MOUNTPOINT"; then
                mount_owned=0
            else
                echo 'Rollback could not unmount owned p3; preserving its block state' >> "$MODDIR/mount.log"
            fi
        fi
    fi
    if [ "$writable_owned" = 1 ] && [ "$mount_owned" = 0 ]; then
        /system/bin/blockdev --setro "$PARTITION" || echo 'Could not restore p3 block read-only' >> "$MODDIR/mount.log"
    fi
    /system/bin/setprop sys.apps2sd.mount_state blocked
    exit 1
}

# All external identity and ownership checks run before any block-state change.
[ "$(/system/bin/getprop ro.hardware)" = mt6580 ] || fail 'Unexpected hardware'
[ "$(/system/bin/getprop ro.build.version.sdk)" = 29 ] || fail 'Android 10 is required'
[ "$(mount_source /data)" = /dev/block/loop7 ] || fail 'Expected isolated loop7 /data'
[ -b "$PARTITION" ] || fail 'SD p3 block device is missing'
[ "$(/system/bin/cat /sys/block/mmcblk1/device/cid)" = "$EXPECTED_CID" ] || fail 'SD CID mismatch'
[ "$(/system/bin/cat /sys/block/mmcblk1/size)" = "$EXPECTED_DISK_SECTORS" ] || fail 'SD capacity mismatch'
[ "$(/system/bin/cat "$PARTSYS/start")" = "$EXPECTED_START" ] || fail 'p3 start sector mismatch'
[ "$(/system/bin/cat "$PARTSYS/size")" = "$EXPECTED_SECTORS" ] || fail 'p3 length mismatch'
actual_uuid=$(/system/bin/blkid -c /dev/null -w /dev/null -s UUID -o value "$PARTITION") || fail 'Could not read p3 UUID'
[ "$actual_uuid" = "$EXPECTED_UUID" ] || fail 'p3 UUID mismatch'
actual_type=$(/system/bin/blkid -c /dev/null -w /dev/null -s TYPE -o value "$PARTITION") || fail 'Could not read p3 filesystem type'
[ "$actual_type" = ext4 ] || fail 'p3 is not ext4'
[ ! -L "$MOUNTPOINT" ] || fail 'Mountpoint is a symbolic link'
if [ "$(/system/bin/getprop sys.apps2sd.mount_owner)" = rom ]; then
    [ "$(mount_source "$MOUNTPOINT")" = "$PARTITION" ] || fail 'ROM storage owner has an unexpected mount source'
    [ "$(/system/bin/getprop sys.apps2sd.mount_state)" = ready ] || fail 'ROM storage owner is not ready'
    echo 'READY: matching p3 is already managed by ROM bootstrap' >> "$MODDIR/mount.log"
    exit 0
fi
if mount_source "$MOUNTPOINT" >/dev/null; then
    fail 'Mountpoint already has another mount owner'
fi
while read -r source target remainder; do
    [ "$source" != "$PARTITION" ] || fail 'p3 is already mounted elsewhere'
done < /proc/mounts

# Known Apps2SD startup locations must not compete with this module. Global
# post-fs-data scripts already ran by this point; disable them before installing.
for directory in /data/adb/post-fs-data.d /data/adb/service.d /system/etc/init.d /system/su.d /su/su.d; do
    for filename in 00000000apps2sd.sh 00000000apps2sd-main.sh 13-apps2sd.sh; do
        [ ! -e "$directory/$filename" ] || fail 'Another Apps2SD startup mount script exists'
    done
done

if [ -e "$MOUNTPOINT" ]; then
    [ -d "$MOUNTPOINT" ] || fail 'Mountpoint is not a directory'
else
    /system/bin/mkdir "$MOUNTPOINT" || fail 'Cannot create mountpoint'
    /system/bin/chown 0:0 "$MOUNTPOINT" || fail 'Cannot own mountpoint'
    /system/bin/chmod 0711 "$MOUNTPOINT" || fail 'Cannot set mountpoint permissions'
    /system/bin/restorecon "$MOUNTPOINT" || fail 'Cannot label mountpoint'
fi
/system/bin/setprop sys.apps2sd.mount_state mounting
/system/bin/blockdev --setrw "$PARTITION" || fail 'Cannot make matched p3 writable'
writable_owned=1
[ "$(/system/bin/cat "$PARTSYS/ro")" = 0 ] || fail 'p3 stayed block read-only'
/system/bin/mount -t ext4 -o rw,nosuid,nodev,noatime "$PARTITION" "$MOUNTPOINT" || fail 'ext4 p3 mount failed'
mount_owned=1
[ "$(mount_source "$MOUNTPOINT")" = "$PARTITION" ] || fail 'Mounted source differs from matched p3'
options=$(mount_options "$MOUNTPOINT") || fail 'Cannot inspect mounted p3 options'
case ",$options," in
    *,rw,*) ;;
    *) fail 'p3 mount is not writable' ;;
esac
# A new ext4 filesystem exposes its own previously unlabeled root inode here.
# Label only that mounted root; Apps2SD owns labels of any later linked data.
/system/bin/restorecon "$MOUNTPOINT" || fail 'Cannot label the mounted p3 root'
/system/bin/setprop sys.apps2sd.mount_state ready
echo 'READY: matching p3 is mounted rw at /data/sdext2' >> "$MODDIR/mount.log"
