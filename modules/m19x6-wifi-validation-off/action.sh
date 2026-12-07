#!/system/bin/sh

MODDIR=${0%/*}
touch "$MODDIR/disable" || exit 1
/system/bin/sh /data/adb/service.d/m19x6-wifi-validation-off.sh --restore || exit 1
echo 'Original setting restored. Module disabled. Reconnect Wi-Fi or reboot to refresh its status.'
