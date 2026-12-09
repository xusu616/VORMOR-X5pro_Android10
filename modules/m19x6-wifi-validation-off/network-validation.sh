#!/system/bin/sh

MODULE_DIR=/data/adb/modules/m19x6_wifi_validation_off
STATE_DIR=/data/adb/m19x6_wifi_validation_off
HELPER=/data/adb/service.d/m19x6-wifi-validation-off.sh
ORIGINAL="$STATE_DIR/original-mode"
SETTINGS=/system/bin/settings
GETPROP=/system/bin/getprop
SERVICE=/system/bin/service
BUSYBOX=/data/adb/magisk/busybox

check_interfaces() {
  for executable in /system/bin/sh "$SETTINGS" "$GETPROP" "$SERVICE" "$BUSYBOX"; do
    test -x "$executable" || { echo "Required executable is missing: $executable" >&2; return 1; }
  done
  sdk=$("$GETPROP" ro.build.version.sdk) || return 1
  case "$sdk" in
    ''|*[!0-9]*) echo 'Android SDK property is missing or invalid.' >&2; return 1 ;;
  esac
  test "$sdk" -ge 26 || { echo 'AOSP Android 8.0+ is required.' >&2; return 1; }
  services=$("$SERVICE" check settings) || return 1
  case "$services" in
    *': found') ;;
    *) echo 'SettingsProvider service is unavailable.' >&2; return 1 ;;
  esac
  applets=$("$BUSYBOX" --list) || return 1
  printf '%s\n' "$applets" | grep -qx flock || { echo 'Magisk BusyBox flock is required.' >&2; return 1; }
  current=$("$SETTINGS" get global captive_portal_mode) || return 1
  valid_mode "$current" || return 1
  if test -f "$ORIGINAL"; then
    saved=$(cat "$ORIGINAL") || return 1
    valid_mode "$saved" || return 1
  fi
}

valid_mode() {
  case "$1" in
    null|0|1|2) return 0 ;;
    *) echo 'Unexpected captive_portal_mode. Setting was not changed.' >&2; return 1 ;;
  esac
}

write_mode() {
  expected=$1
  if test "$expected" = null; then
    "$SETTINGS" delete global captive_portal_mode || return 1
  else
    "$SETTINGS" put global captive_portal_mode "$expected" || return 1
  fi
  current=$("$SETTINGS" get global captive_portal_mode) || return 1
  test "$current" = "$expected" || { echo 'Validation setting readback failed.' >&2; return 1; }
}

apply_mode() {
  previous=$("$SETTINGS" get global captive_portal_mode) || return 1
  valid_mode "$previous" || return 1
  if test -f "$ORIGINAL"; then
    original=$(cat "$ORIGINAL") || return 1
    valid_mode "$original" || return 1
  else
    original=$previous
    # Publish the original value atomically while holding the operation lock.
    temporary="$STATE_DIR/original-mode.$$"
    (umask 077; printf '%s\n' "$original" > "$temporary") || return 1
    if ! mv "$temporary" "$ORIGINAL"; then
      rm -f "$temporary"
      return 1
    fi
  fi
  if ! write_mode 0; then
    echo 'Applying validation setting failed. Restoring the pre-operation value.' >&2
    write_mode "$previous" || echo 'Rollback failed. Original setting remains in the recovery file.' >&2
    return 1
  fi
  echo 'captive_portal_mode=0 verified.'
}

restore_mode() {
  test -f "$ORIGINAL" || return 0
  original=$(cat "$ORIGINAL") || return 1
  valid_mode "$original" || return 1
  current=$("$SETTINGS" get global captive_portal_mode) || return 1
  # Another owner changed this setting after the module. Preserve that newer choice.
  if test "$current" != 0; then
    echo 'A newer validation setting is present. Keeping it.'
  else
    write_mode "$original" || return 1
    echo 'Original validation setting restored and verified.'
  fi
  rm -f "$ORIGINAL"
}

operation=${1:-boot}
case "$operation" in
  --check) check_interfaces; exit $? ;;
  --enable|--restore) ;;
  boot)
    # SettingsProvider is unavailable during Magisk's early removal stage.
    # This helper survives module removal and recovers after Android has booted.
    test -x "$GETPROP" || exit 1
    while true; do
      completed=$("$GETPROP" sys.boot_completed) || exit 1
      test "$completed" = 1 && break
      sleep 2
    done ;;
  *) echo 'Unknown validation helper operation.' >&2; exit 1 ;;
esac

if test "$operation" = boot; then exec > "$STATE_DIR/action.log" 2>&1; fi
# Restore also works after an OS change. Only enabling needs an AOSP version check.
if test "$operation" = --enable; then check_interfaces || exit 1; fi
# Keep boot, installation, and the Action button from changing the baseline concurrently.
exec 9> "$STATE_DIR/operation.lock" || exit 1
"$BUSYBOX" flock -x 9 || exit 1

case "$operation" in
  --enable) apply_mode ;;
  --restore) restore_mode ;;
  boot)
    if test -d "$MODULE_DIR" && ! test -f "$MODULE_DIR/disable" && ! test -f "$MODULE_DIR/remove"; then
      check_interfaces || exit 1
      apply_mode
    else
      restore_mode || exit 1
      if ! test -d "$MODULE_DIR"; then rm -f "$HELPER"; fi
    fi ;;
esac
