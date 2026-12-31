#!/system/bin/sh

[ "$BOOTMODE" = true ] || abort 'Install from the Magisk app in the running Android 10 port.'
[ "$(getprop ro.hardware)" = mt6580 ] && [ "$(getprop ro.build.version.sdk)" = 29 ] || abort 'The M19_X6 Android 10 port is required.'
grep -Eq '^/dev/block/mmcblk0p23[[:space:]]+/data[[:space:]]' /fstab.android10-trial || abort 'The Android 10 internal storage boot is required.'
touch "$MODPATH/skip_mount"
set_perm "$MODPATH/module.prop" 0 0 0644
set_perm "$MODPATH/service.sh" 0 0 0755
ui_print 'Vold will register p1 after a successful read-only FAT32 check.'
ui_print 'Disable the module and reboot to restore the original configuration.'
