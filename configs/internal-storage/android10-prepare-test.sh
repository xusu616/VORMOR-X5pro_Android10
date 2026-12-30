#!/system/bin/sh
# Dedicated internal-storage boot for the M19_X6 Android 10 layout.
set -eu
data_dev=/dev/block/mmcblk0p23
cache_dev=/dev/block/mmcblk0p22
data_mounted=0
cache_mounted=0
nvdata_seed=/mnt/a10-nvdata-seed
nvdata_copy=/data/local/tmp/android10-nvdata-trial
nvdata_owner=/data/local/tmp/android10-nvdata-trial.owner
nvdata_seed_mounted=0
nvdata_bind_mounted=0
compat_source=/android10-vendor-lib/libeffectsconfig.so
compat_target=/system/lib/vndk-27/libeffectsconfig.so
compat_bind_owned=0

log() {
    echo "android10-emmc: $1" > /dev/kmsg
}

mount_source() {
    while read -r source target options; do
        if [ "$target" = "$1" ]; then
            echo "$source"
            return 0
        fi
    done < /proc/mounts
    return 1
}

mount_root() {
    while read -r mount_id parent_id block_device root target remainder; do
        if [ "$target" = "$1" ]; then
            echo "$root"
            return 0
        fi
    done < /proc/self/mountinfo
    return 1
}

cleanup_owned_mount() {
    target=$1
    expected_source=$2
    expected_root=$3
    mounted=$4
    [ "$mounted" = 1 ] || return 0
    actual_source=$(mount_source "$target") || { log "cleanup could not identify $target mount"; return 1; }
    actual_root=$(mount_root "$target") || { log "cleanup could not identify $target filesystem root"; return 1; }
    if [ "$actual_source" != "$expected_source" ] || [ "$actual_root" != "$expected_root" ]; then
        log "cleanup refused for unrelated $target mount"
        return 1
    fi
    umount "$target" || { log "cleanup could not unmount $target"; return 1; }
}

fail() {
    log "$1; returning to recovery"
    cleanup_owned_mount "$compat_target" rootfs "$compat_source" "$compat_bind_owned" || :
    cleanup_owned_mount /vendor/nvdata "$data_dev" /local/tmp/android10-nvdata-trial "$nvdata_bind_mounted" || :
    cleanup_owned_mount "$nvdata_seed" /dev/block/mmcblk0p16 / "$nvdata_seed_mounted" || :
    cleanup_owned_mount /cache "$cache_dev" / "$cache_mounted" || :
    cleanup_owned_mount /data "$data_dev" / "$data_mounted" || :
    /system/bin/reboot recovery
    exit 1
}

check_storage() {
    partition=$1
    expected_start=$2
    expected_size=$3
    expected_label=$4
    sys=/sys/class/block/${partition##*/}
    [ -b "$partition" ] || fail "$partition is missing"
    [ "$(cat "$sys/start")" = "$expected_start" ] || fail "$partition start does not match M19_X6"
    [ "$(cat "$sys/size")" = "$expected_size" ] || fail "$partition size does not match M19_X6"
    fs_type=$(/system/bin/blkid -c /dev/null -w /dev/null -s TYPE -o value "$partition") || fail "cannot identify $partition filesystem"
    [ "$fs_type" = ext4 ] || fail "$partition is not ext4"
    label=$(/system/bin/blkid -c /dev/null -w /dev/null -s LABEL -o value "$partition") || fail "cannot read $partition label"
    [ "$label" = "$expected_label" ] || fail "$partition is not provisioned for Android 10 internal storage"
}

device_serial=$(/system/bin/getprop ro.boot.serialno) || fail "cannot read device boot serial"
[ -n "$device_serial" ] || fail "device boot serial is missing"
expected_owner=$device_serial:mmcblk0p16:v1

log "internal storage helper started"
/system/bin/blockdev --setro /dev/block/mmcblk0p2 || fail "cannot protect original NVRAM partition"
/system/bin/blockdev --setro /dev/block/mmcblk0p3 || fail "cannot protect original protect1 partition"
/system/bin/blockdev --setro /dev/block/mmcblk0p4 || fail "cannot protect original protect2 partition"
/system/bin/blockdev --setro /dev/block/mmcblk0p16 || fail "cannot protect original nvdata partition"
if mount_source /data >/dev/null || mount_source /cache >/dev/null; then
    fail "data or cache is already mounted before isolated preparation"
fi
if mount_source "$nvdata_seed" >/dev/null || mount_source /vendor/nvdata >/dev/null; then
    fail "NVRAM seed or target mountpoint is already occupied"
fi
[ -f "$compat_source" ] || fail "vendor effects parser compatibility file missing"
[ -f "$compat_target" ] || fail "VNDK27 effects parser target file missing"
if mount_source "$compat_target" >/dev/null; then
    fail "VNDK27 effects parser target is already independently mounted"
fi
check_storage "$data_dev" 12140544 3046400 a10-emmc-data
check_storage "$cache_dev" 11911168 229376 a10-emmc-cache
mount -o bind /fstab.android10-trial /vendor/etc/fstab.mt6580 || fail "cannot set Android 10 vold fstab"
mount -t ext4 -o nosuid,nodev,noatime "$data_dev" /data || fail "internal userdata mount failed"
data_mounted=1
[ "$(mount_source /data)" = "$data_dev" ] || fail "internal userdata has an unexpected mount source"
mount -t ext4 -o nosuid,nodev,noatime "$cache_dev" /cache || fail "internal cache mount failed"
cache_mounted=1
[ "$(mount_source /cache)" = "$cache_dev" ] || fail "internal cache has an unexpected mount source"
mkdir -p /data/local/tmp/android10-trial2 || fail "cannot create test boot-log directory"
mkdir -p "$nvdata_seed" || fail "cannot create original nvdata seed mountpoint"
mount -t ext4 -o ro,noload /dev/block/mmcblk0p16 "$nvdata_seed" || fail "cannot mount original nvdata seed read-only"
nvdata_seed_mounted=1
if [ -e "$nvdata_copy" ] || [ -L "$nvdata_copy" ]; then
    [ -d "$nvdata_copy" ] && [ ! -L "$nvdata_copy" ] || fail "test nvdata copy is not an owned directory"
    [ -f "$nvdata_owner" ] && [ ! -L "$nvdata_owner" ] || fail "test nvdata owner marker missing or invalid"
    actual_owner=$(cat "$nvdata_owner") || fail "cannot read test nvdata owner marker"
    [ "$actual_owner" = "$expected_owner" ] || fail "test nvdata owner marker does not match this device"
else
    [ ! -e "$nvdata_owner" ] && [ ! -L "$nvdata_owner" ] || fail "test nvdata owner marker exists without its copy"
    cp -a --preserve=all "$nvdata_seed" "$nvdata_copy" || fail "cannot copy original nvdata into isolated test data"
    [ -d "$nvdata_copy/APCFG" ] && [ -d "$nvdata_copy/media" ] || fail "new test nvdata copy lacks required directories"
    # A failed copy remains unmarked and will never be silently overwritten.
    sync || fail "cannot persist the new test nvdata copy"
    printf '%s\n' "$expected_owner" > "$nvdata_owner" || fail "cannot write test nvdata owner marker"
    sync || fail "cannot persist test nvdata owner marker"
fi
[ -d "$nvdata_copy/APCFG" ] && [ -d "$nvdata_copy/media" ] || fail "owned test nvdata copy lacks required directories"
mount -o bind "$nvdata_copy" /vendor/nvdata || fail "cannot bind isolated nvdata work directory"
nvdata_bind_mounted=1
[ "$(mount_source /vendor/nvdata)" = "$data_dev" ] || fail "isolated nvdata bind has an unexpected source"
[ "$(mount_root /vendor/nvdata)" = /local/tmp/android10-nvdata-trial ] || fail "isolated nvdata bind has an unexpected filesystem root"
umount "$nvdata_seed" || fail "cannot unmount original nvdata seed"
nvdata_seed_mounted=0
mount -o bind "$compat_source" "$compat_target" || fail "cannot bind the vendor-compatible VNDK27 effects parser"
compat_bind_owned=1
[ "$(mount_source "$compat_target")" = rootfs ] || fail "effects parser compatibility bind has an unexpected source"
[ "$(mount_root "$compat_target")" = "$compat_source" ] || fail "effects parser compatibility bind has an unexpected filesystem root"
log "internal userdata, cache, owned nvdata clone and VNDK27 effects parser ready; releasing storage gate"
setprop sys.android10.test_storage_ready 1 || fail "cannot release isolated storage gate"
