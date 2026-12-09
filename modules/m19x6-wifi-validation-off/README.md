# AOSP Network Validation Off

用于 AOSP Android 8.0+ 的独立 Magisk 模块，将 Global 设置 `captive_portal_mode` 改为 `0`，跳过系统 HTTP/HTTPS 联网验证，消除由探测失败引起的“网络连接受限／无互联网”提示。模块保留原值，支持覆盖升级及恢复。

这个设置作用于系统联网验证，包含 Wi-Fi 和其他需要验证的网络。启用后公共 Wi-Fi 的自动认证页提示也会关闭，需要认证时可手动打开浏览器。实际网络故障仍需按路由、DNS 和目标服务排查。

## 获取与安装

克隆或下载本仓库后，本目录已包含可直接安装的 [AOSP-WiFi-Validation-Off-1.1.zip](AOSP-WiFi-Validation-Off-1.1.zip)。在 Magisk App 的“模块 → 从本地安装”中选择 ZIP，安装后重启或重新连接 Wi-Fi，让系统创建新的 NetworkMonitor。

本目录包含全部源码、许可证、打包工具和主机测试，可单独复制使用。使用 Python 3.10+ 重新打包只需要标准库，在该目录执行以下命令。

```sh
python build.py --output AOSP-WiFi-Validation-Off-1.1.zip
```

直接手动压缩时，ZIP 根目录需要包含 `module.prop`、`customize.sh`、`network-validation.sh` 和 `action.sh`，并保留 shell 脚本的 LF 换行。通过 Magisk App 安装即可。

模块显示名称已通用化，历史 ID `m19x6_wifi_validation_off` 保留，以覆盖升级 1.0 并继续使用原恢复记录。

## 兼容检查

参考 AOSP 8.0、Android 10 与当前 NetworkStack 的同一设置接口，不限制芯片、CPU 架构或机型。安装器在写设置、创建持久辅助脚本前检查下列条件，失败就明确拒绝安装。

- 通过运行中 Android 的 Magisk App 安装，`BOOTMODE=true`。
- `/system/bin/sh`、`/system/bin/settings`、`/system/bin/getprop`、`/system/bin/service` 可执行。
- `ro.build.version.sdk` 是有效数字且至少为 `26`。
- `service check settings` 确认 SettingsProvider 服务存在，目标设置可正常读取。
- Magisk 的 `/data/adb/magisk/busybox` 可执行且提供 `flock`，用于串行执行安装、启动与恢复操作。
- 当前设置和已有恢复值为 `null`、`0`、`1` 或 `2`。`null` 表示系统使用默认值，允许安装，恢复时删除该项以恢复原状态。

实际应用设置时检查写入结果并读回核对。失败就报告错误，尝试恢复本次操作前的值，并保留恢复记录。目录或文件创建失败同样中止安装。

模块使用 Android 的 `getprop`、`settings` 和 Binder 服务接口。必需命令路径缺失时拒绝安装。厂商自行改写 NetworkMonitor 后，仍可能接受该设置但采用不同的网络提示逻辑，写入验证通过只能确认设置接口可用，实际提示需在对应 ROM 上验收。

## 恢复与生命周期

- 在 Magisk 模块卡片点击“操作”，立即恢复原值并停用模块，然后重新连接 Wi-Fi 或重启。
- 在 Magisk 中直接停用或移除模块后，下一次启动完成时恢复原值。随后重新连接 Wi-Fi，让该连接读取恢复后的设置。
- 其他工具已将目标设置改为非 `0` 时，恢复操作保留该工具的新值。
- 重复安装保留首次保存的原值。停用并恢复后重新启用，会保存重新启用时的值。

原值在 `/data/adb/m19x6_wifi_validation_off/original-mode`，状态目录权限为 root 专用 `0700`，原值文件为 `0600`。1.0 的原值文件可直接读取。原值通过原子重命名保存，设置写入与恢复持有同一文件锁，避免本模块各入口同时修改状态。

Magisk 在移除模块时，SettingsProvider 可能尚未启动。因此恢复辅助脚本位于 `/data/adb/service.d/m19x6-wifi-validation-off.sh`，在模块目录之外完成恢复。每次启动等待 `sys.boot_completed=1` 后执行一次并退出。移除模块且确认恢复后，辅助脚本删除自身。仅停用时保留辅助脚本，以支持重新启用。日志保留在状态目录的 `action.log`，内容为设置操作结果。

恢复失败时保留原值文件和辅助脚本。可在运行中的系统以 root 执行以下命令，再重新连接 Wi-Fi。

```sh
sh /data/adb/service.d/m19x6-wifi-validation-off.sh --restore
```

## 来源与验证范围

AOSP Android 8.0 使用 `CAPTIVE_PORTAL_MODE_IGNORE=0` 跳过探测。Android 10 和当前 NetworkStack 继续在初始化 NetworkMonitor 时读取相同的 Global 设置。

- [AOSP Android 8.0 NetworkMonitor](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android-8.0.0_r1/services/core/java/com/android/server/connectivity/NetworkMonitor.java)
- [AOSP Android 10 NetworkMonitor](https://android.googlesource.com/platform/packages/modules/NetworkStack/+/refs/heads/android10-dev/src/com/android/server/connectivity/NetworkMonitor.java)
- [AOSP 当前 NetworkMonitor](https://android.googlesource.com/platform/packages/modules/NetworkStack/+/refs/heads/main/src/com/android/server/connectivity/NetworkMonitor.java)
- [Magisk 模块、BusyBox 与启动脚本](https://topjohnwu.github.io/Magisk/guides.html)

主机测试在临时目录模拟 Android 命令，覆盖兼容检查、失败拒绝安装、设置写入及恢复、旧记录覆盖升级、重复安装、停用与移除恢复、外部修改保留，以及 ZIP 与源码一致性。在本目录执行以下命令，需要 Python 及 POSIX shell。Windows 可使用 Git for Windows 自带 Bash。

```sh
python -m unittest discover -s tests -v
```

截至 2026-12-09，1.1 完成主机验证，尚未在各版本 AOSP 或厂商 ROM 上逐一安装验收。
