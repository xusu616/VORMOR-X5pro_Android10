#!/system/bin/sh

PATH=/system/bin:/system/xbin
modules=/data/adb/modules
apps2sd=in.co.pricealert.apps2sd
database=/data/user/0/$apps2sd/databases/apps2sd.db
sdext=/data/sdext2

module_can_run() {
    [ -r "$1/$2" ] && [ ! -e "$1/disable" ] && [ ! -e "$1/remove" ]
}

p3_ready() {
    [ "$(getprop sys.apps2sd.mount_state)" = ready ] &&
        awk '$1 == "/dev/block/mmcblk1p3" && $2 == "/data/sdext2" &&
             $3 == "ext4" && $4 ~ /(^|,)rw(,|$)/ { found=1 }
             END { exit !found }' /proc/1/mounts
}

has_apks() {
    local paths line
    paths=$(pm path --user 0 "$1" 2>/dev/null) || return 1
    [ -n "$paths" ] || return 1
    while IFS= read -r line; do
        case "$line" in
            package:/*) [ -s "${line#package:}" ] || return 1 ;;
            *) return 1 ;;
        esac
    done <<EOF
$paths
EOF
}

linked_data_matches() {
    local path=$1 package=$2 uid=$3
    [ -d "$path" ] && [ ! -L "$path" ] &&
        [ "$(readlink -f "/data/data/$package")" = "$path" ] &&
        [ "$(stat -c %u "$path")" = "$uid" ]
}

# Stream every APK in the one code directory recorded by Apps2SD. Android
# verifies the expected package and signatures before committing the session.
restore_package() (
    local package=$1 source=$2 apk name bytes total=0 session output
    set -- "$source"/*.apk
    for apk do
        [ -f "$apk" ] && [ -s "$apk" ] && [ ! -L "$apk" ] || exit 1
        name=${apk##*/}
        case "$name" in *[!a-zA-Z0-9_.-]*) exit 1 ;; esac
        bytes=$(stat -c %s "$apk") || exit 1
        total=$((total + bytes))
    done

    output=$(pm install-create -r -f --user 0 --pkg "$package" -S "$total" 2>&1) || {
        log -t VormorSdMount "$package: $output"
        exit 1
    }
    session=$(printf '%s\n' "$output" | sed -n 's/^Success: created install session \[\([0-9][0-9]*\)\]$/\1/p')
    case "$session" in ''|*[!0-9]*) exit 1 ;; esac
    trap 'pm install-abandon "$session" >/dev/null 2>&1' EXIT

    for apk do
        bytes=$(stat -c %s "$apk") || exit 1
        output=$(timeout -k 2 120 pm install-write -S "$bytes" "$session" "${apk##*/}" - < "$apk" 2>&1) || {
            log -t VormorSdMount "$package: $output"
            exit 1
        }
    done
    output=$(timeout -k 2 120 pm install-commit "$session" 2>&1) || {
        log -t VormorSdMount "$package: $output"
        exit 1
    }
    trap - EXIT
    has_apks "$package"
)

mount_public_sd
public_status=$?
if [ "$public_status" -eq 21 ] && [ -b /dev/block/mmcblk1p1 ] &&
    module_can_run "$modules/m19x6_public_sd" service.sh; then
    sh "$modules/m19x6_public_sd/service.sh" >/dev/null 2>&1
    mount_public_sd
    public_status=$?
fi
printf 'P1 %s\n' "$public_status"

[ "$(getprop ro.hardware)" = mt6580 ] && [ "$(getprop ro.build.version.sdk)" = 29 ] || exit 0
[ -b /dev/block/mmcblk1p3 ] || exit 0
if ! p3_ready && module_can_run "$modules/m19x6_apps2sd_mount" post-fs-data.sh; then
    timeout -k 2 25 sh "$modules/m19x6_apps2sd_mount/post-fs-data.sh" >/dev/null 2>&1
fi
if ! p3_ready; then
    echo 'P3 unavailable'
    exit 0
fi

has_apks "$apps2sd" && [ -r "$database" ] || exit 0
[ -d "$sdext/apk" ] && [ ! -L "$sdext/apk" ] || exit 0
if ! records=$(sqlite3 -bail "file:$database?mode=ro" '
    SELECT apps.packageName, COALESCE(app_names.apkName, ""), COALESCE(apps.dataLinked, 0)
    FROM apps LEFT JOIN app_names ON apps.packageName = app_names.packageName
    WHERE apps.apkLinked = 1 AND apps.packageName != "xusu616.vormor.sdmount"
' 2>/dev/null); then
    echo 'RESTORE database'
    exit 0
fi
[ -n "$records" ] || exit 0

restored=0
skipped=0
failed=0
while IFS='|' read -r package previous data_linked; do
    case "$package" in
        ''|*[!a-zA-Z0-9_.]*) continue ;;
    esac
    has_apks "$package" && continue
    case "$previous" in
        /data/app/"$package"-*/base.apk) ;;
        *) skipped=$((skipped + 1)); continue ;;
    esac
    code=$(basename "${previous%/base.apk}")
    source=$sdext/apk/$code
    if [ "$previous" != "/data/app/$code/base.apk" ] || [ ! -s "$source/base.apk" ] ||
        [ -L "$source" ]; then
        skipped=$((skipped + 1))
        continue
    fi
    if [ "$data_linked" != 0 ]; then
        uid=$(pm list packages -u -U --user 0 "$package" | awk -v pkg="package:$package" '
            $1 == pkg && $2 ~ /^uid:[0-9]+$/ { sub(/^uid:/, "", $2); print $2; exit }
        ')
        if [ -z "$uid" ] || ! linked_data_matches "$sdext/data/$package" "$package" "$uid"; then
            log -t VormorSdMount "$package: cannot verify its existing data link and owner"
            skipped=$((skipped + 1))
            continue
        fi
    fi
    p3_ready || break
    has_apks "$package" && continue
    if restore_package "$package" "$source"; then
        restored=$((restored + 1))
    else
        failed=$((failed + 1))
    fi
done <<EOF
$records
EOF
printf 'RESTORE %s %s %s\n' "$restored" "$skipped" "$failed"
