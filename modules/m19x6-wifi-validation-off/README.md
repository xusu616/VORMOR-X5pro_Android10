# M19_X6 Wi-Fi 联网验证关闭模块

适用于本项目的 M19_X6 / MT6580 Android 10 移植系统，通过 Magisk App 从本地安装 ZIP。模块将 Global 设置 `captive_portal_mode` 改为 `0`，使新建的 NetworkMonitor 跳过 HTTP/HTTPS 联网验证并返回成功。安装后重启或重新连接 Wi-Fi，让系统重新创建网络状态。

该设置会关闭联网探测导致的“网络连接受限／无互联网”提示，同时关闭公共 Wi-Fi 的自动登录页提示。需要认证的公共 Wi-Fi 可以手动打开浏览器登录。断开接入点时的断线状态、路由器和实际网站的可达性仍由实际连接决定。

安装时保存原设置，包含原先没有设置值的情况。重复安装保留第一次保存的值。原值位于设备 `/data/adb/m19x6_wifi_validation_off/original-mode`，权限仅限 root。每次启动只执行一次，等待系统启动完成后退出。

## 恢复

- 在 Magisk 模块卡片点击“操作”，立即恢复原值并停用模块，然后重新连接 Wi-Fi 或重启。
- 在 Magisk 中直接停用或移除模块后，下一次启动完成时恢复原值。随后重新连接 Wi-Fi，让该连接读取恢复后的设置。
- 若其他工具已把该设置改为非 `0`，恢复时保留该工具设置。恢复失败保留原值文件，便于下次启动恢复。

Magisk 在移除模块时，SettingsProvider 可能尚未启动。因此恢复辅助脚本位于 `/data/adb/service.d/m19x6-wifi-validation-off.sh`，在模块目录之外完成恢复。移除模块且确认恢复后，辅助脚本删除自身。仅停用时保留辅助脚本，以支持以后重新启用。工作日志保留在上述状态目录的 `action.log`，内容仅含设置操作结果。

若安装中途报告失败，可在系统启动后以 root 执行下面命令恢复，再在 Magisk 中移除模块并重启。

```sh
sh /data/adb/service.d/m19x6-wifi-validation-off.sh --restore
```

## 依据与验证范围

Android 10 的 `CAPTIVE_PORTAL_MODE_IGNORE` 值为 `0`。NetworkMonitor 在实例初始化时读取该设置，关闭探测后 `isCaptivePortal()` 返回成功。

- [AOSP Android 10 Settings 定义](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android10-release/core/java/android/provider/Settings.java)
- [AOSP Android 10 NetworkMonitor](https://android.googlesource.com/platform/packages/modules/NetworkStack/+/refs/heads/android10-dev/src/com/android/server/connectivity/NetworkMonitor.java)
- [Magisk 模块与 service.d 生命周期](https://topjohnwu.github.io/Magisk/guides.html)

主机检查覆盖 shell 语法、首次安装与重复安装、原先无设置值、停用和移除恢复、外部修改保留、写入失败后的恢复。2026-12-07 制作时 ADB 设备未授权，尚未在实体机安装或验证提示消失。
