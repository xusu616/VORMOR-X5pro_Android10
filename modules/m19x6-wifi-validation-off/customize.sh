#!/system/bin/sh

test "$BOOTMODE" = true || abort 'Install from the Magisk app in running Android.'
test "$(getprop ro.build.version.sdk)" = 29 || abort 'This module targets Android 10.'
test "$(getprop ro.hardware)" = mt6580 || abort 'This module targets the M19_X6/MT6580 port.'

STATE_DIR=/data/adb/m19x6_wifi_validation_off
HELPER=/data/adb/service.d/m19x6-wifi-validation-off.sh
mkdir -p "$STATE_DIR" /data/adb/service.d || abort 'Cannot create module state directory.'
set_perm "$STATE_DIR" 0 0 0700
cp "$MODPATH/network-validation.sh" "$HELPER" || abort 'Cannot install the boot helper.'
set_perm "$HELPER" 0 0 0700
set_perm "$MODPATH/action.sh" 0 0 0755

# Save the setting before applying it, including when reinstalling this module.
if ! /system/bin/sh "$HELPER" --enable; then
  abort 'Could not apply validation mode. Recovery state was retained. See module README.'
fi
ui_print 'Internet validation is now disabled. Reboot or reconnect Wi-Fi to refresh its status.'
ui_print 'Captive portal automatic login prompts are also disabled.'
ui_print 'Action restores the original setting and disables this module.'
