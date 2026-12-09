#!/system/bin/sh

test "$BOOTMODE" = true || abort 'Install from the Magisk app in running Android.'
# Check the actual system interfaces before creating persistent state or helpers.
/system/bin/sh "$MODPATH/network-validation.sh" --check || abort 'Required AOSP/Magisk interfaces are unavailable. Installation refused.'

STATE_DIR=/data/adb/m19x6_wifi_validation_off
HELPER=/data/adb/service.d/m19x6-wifi-validation-off.sh
mkdir -p "$STATE_DIR" /data/adb/service.d || abort 'Cannot create module state directory.'
set_perm "$STATE_DIR" 0 0 0700 || abort 'Cannot protect the module state directory.'
STAGED_HELPER="$STATE_DIR/helper-new.$$"
cp "$MODPATH/network-validation.sh" "$STAGED_HELPER" || abort 'Cannot stage the boot helper.'
set_perm "$STAGED_HELPER" 0 0 0700 || abort 'Cannot protect the boot helper.'
mv "$STAGED_HELPER" "$HELPER" || abort 'Cannot install the boot helper.'
set_perm "$MODPATH/action.sh" 0 0 0755 || abort 'Cannot set the Action script permissions.'

# Save the setting before applying it, including when reinstalling this module.
if ! /system/bin/sh "$HELPER" --enable; then
  abort 'Could not apply validation mode. Recovery state was retained. See module README.'
fi
ui_print 'Internet validation setting verified. Reboot or reconnect Wi-Fi to refresh its status.'
ui_print 'Captive portal automatic login prompts are also disabled.'
ui_print 'Action restores the original setting and disables this module.'
