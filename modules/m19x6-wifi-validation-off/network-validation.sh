#!/system/bin/sh

MODULE_DIR=/data/adb/modules/m19x6_wifi_validation_off
STATE_DIR=/data/adb/m19x6_wifi_validation_off
HELPER=/data/adb/service.d/m19x6-wifi-validation-off.sh
ORIGINAL="$STATE_DIR/original-mode"

valid_mode() {
  case "$1" in
    null|0|1|2) return 0 ;;
    *) echo 'Unexpected captive_portal_mode. Setting was not changed.' >&2; return 1 ;;
  esac
}

apply_mode() {
  if test -f "$ORIGINAL"; then
    original=$(cat "$ORIGINAL") || return 1
    valid_mode "$original" || return 1
  else
    original=$(settings get global captive_portal_mode) || return 1
    valid_mode "$original" || return 1
    # Publish the original value atomically. Reinstallation retains the first value.
    temporary="$STATE_DIR/original-mode.$$"
    (umask 077; printf '%s\n' "$original" > "$temporary") || return 1
    if ! ln "$temporary" "$ORIGINAL" 2>/dev/null; then
      rm -f "$temporary"
      test -f "$ORIGINAL" || return 1
      original=$(cat "$ORIGINAL") || return 1
      valid_mode "$original" || return 1
    else
      rm -f "$temporary"
    fi
  fi
  settings put global captive_portal_mode 0 || return 1
  current=$(settings get global captive_portal_mode) || return 1
  test "$current" = 0 || { echo 'Validation mode readback failed.' >&2; return 1; }
  echo 'captive_portal_mode=0 verified.'
}

restore_mode() {
  test -f "$ORIGINAL" || return 0
  original=$(cat "$ORIGINAL") || return 1
  valid_mode "$original" || return 1
  current=$(settings get global captive_portal_mode) || return 1
  # Another owner changed this setting after the module. Preserve that newer choice.
  if test "$current" != 0; then
    echo 'A newer validation setting is present. Keeping it.'
  else
    if test "$original" = null; then
      settings delete global captive_portal_mode || return 1
    else
      settings put global captive_portal_mode "$original" || return 1
    fi
    current=$(settings get global captive_portal_mode) || return 1
    test "$current" = "$original" || { echo 'Original mode readback failed.' >&2; return 1; }
    echo 'Original validation setting restored and verified.'
  fi
  rm -f "$ORIGINAL"
}

case "${1:-boot}" in
  --enable) apply_mode ;;
  --restore) restore_mode ;;
  boot)
    # Module removal runs before SettingsProvider starts. Recover in late_start
    # after boot instead, using state outside the removed module directory.
    while test "$(getprop sys.boot_completed)" != 1; do sleep 2; done
    exec > "$STATE_DIR/action.log" 2>&1
    if test -d "$MODULE_DIR" && ! test -f "$MODULE_DIR/disable" && ! test -f "$MODULE_DIR/remove"; then
      apply_mode
    else
      restore_mode || exit 1
      if ! test -d "$MODULE_DIR"; then rm -f "$HELPER"; fi
    fi
    ;;
  *) echo 'Unknown validation helper operation.' >&2; exit 1 ;;
esac
